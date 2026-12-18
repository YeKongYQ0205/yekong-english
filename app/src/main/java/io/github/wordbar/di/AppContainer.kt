package io.github.wordbar.di

import android.content.Context
import io.github.wordbar.data.DictImporterExporter
import io.github.wordbar.data.RollbackStore
import io.github.wordbar.data.CustomBookBundle
import io.github.wordbar.data.checkBackupCapacity
import io.github.wordbar.data.importCustomBook
import io.github.wordbar.data.snapshotJson
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import androidx.room.withTransaction
import io.github.wordbar.data.RoomWordRepository
import io.github.wordbar.data.WordRepository
import io.github.wordbar.data.catalog.CatalogDatabase
import io.github.wordbar.data.prefs.DataStoreSettingsRepository
import io.github.wordbar.data.FullBackupData
import io.github.wordbar.data.RestoreMode
import io.github.wordbar.data.user.RestoreReceipt
import java.util.UUID
import io.github.wordbar.data.user.UserDatabase
import io.github.wordbar.engine.AndroidSpeechEngine
import io.github.wordbar.engine.DefaultWordPlaybackCoordinator
import io.github.wordbar.engine.ReadingFrame
import io.github.wordbar.engine.StudyQueueEngine
import io.github.wordbar.engine.WidgetSyncBridge
import io.github.wordbar.engine.WordPlaybackCoordinator
import io.github.wordbar.widget.DebouncedWidgetSyncBridge
import io.github.wordbar.widget.GlanceWidgetSyncHelper
import io.github.wordbar.update.createUpdates
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    internal val updates by lazy { createUpdates(appContext, appScope) }

    internal val revealWindow = io.github.wordbar.engine.RevealWindow()
    internal val readingProgress = MutableStateFlow<ReadingFrame?>(null)
    internal val sleepTimer by lazy {
        io.github.wordbar.ui.player.SleepTimer(appScope, coordinator.snapshot) {
            io.github.wordbar.overlay.OverlayWordService.stop(appContext)
        }
    }

    val profilePhoto by lazy { io.github.wordbar.ui.profile.ProfilePhoto(appContext) }

    val catalogDatabase: CatalogDatabase by lazy { CatalogDatabase.create(appContext) }
    val userDatabase: UserDatabase by lazy { UserDatabase.create(appContext) }

    val wordRepository: WordRepository by lazy {
        RoomWordRepository(
            catalogDao = catalogDatabase.catalogDao(),
            userDao = userDatabase.userDao(),
            runInUserTransaction = { block -> userDatabase.withTransaction { block() } },
        )
    }

    val settingsRepository by lazy {
        DataStoreSettingsRepository(appContext) { userDatabase.restoreDao().committedToken() }
    }

    private val backupLock = Mutex()
    private val previousBackup = RollbackStore(appContext.noBackupFilesDir) {
        userDatabase.restoreDao().rollbackSlot()
    }

    suspend fun hasPreviousBackup() = backupLock.withLock { previousBackup.exists() }

    suspend fun readPreviousBackup() = backupLock.withLock {
        DictImporterExporter.parseLocalSnapshot(previousBackup.read())
    }

    private suspend fun snapshotJson(local: Boolean = false): String {
        val settings = settingsRepository.getCurrent()
        return userDatabase.withTransaction { wordRepository.snapshotJson(settings, local) }
    }

    suspend fun importBook(book: CustomBookBundle) = backupLock.withLock {
        wordRepository.importCustomBook(settingsRepository.getCurrent(), book)
    }

    suspend fun exportBackup(): String = backupLock.withLock { snapshotJson() }

    suspend fun clearLearningRecords() = backupLock.withLock {
        coordinator.resetAllProgress()
        previousBackup.clear()
    }

    suspend fun restoreBackup(data: FullBackupData, mode: RestoreMode, includeExtras: Boolean) =
        backupLock.withLock {
            coordinatorImpl.withRestoreLock {
                if (mode == RestoreMode.OVERWRITE) {
                    previousBackup.replace(snapshotJson(local = true)) { slot ->
                        applyBackup(data, mode, includeExtras, slot)
                    }
                } else applyBackup(data, mode, includeExtras, null)
            }
        }

    // 设置和 Room 分属两个存储。用同一令牌关联暂存的设置与事务结果，便于中断后恢复。
    private suspend fun applyBackup(
        data: FullBackupData, mode: RestoreMode, includeExtras: Boolean, rollbackSlot: String?,
    ) {
        val selected = if (includeExtras) data else data.copy(settings = null, customBooks = emptyList())
        val settings = selected.settings
        val mergedSettings = if (mode == RestoreMode.MERGE_LATEST) settings ?: settingsRepository.getCurrent() else null
        suspend fun restore(beforeCommit: suspend () -> Unit) {
            wordRepository.restoreLearningData(selected, mode) {
                // 此时仍在 Room 事务内，设置尚未发布，数据也尚未提交。
                if (mergedSettings != null) wordRepository.checkBackupCapacity(mergedSettings)
                if (rollbackSlot != null) userDatabase.restoreDao().selectRollbackSlot(rollbackSlot)
                beforeCommit()
            }
        }
        if (settings == null) {
            restore {}
        } else {
            val token = UUID.randomUUID().toString()
            settingsRepository.restoringSettings(token, settings) { stage ->
                restore {
                    userDatabase.restoreDao().record(RestoreReceipt(token))
                    stage()
                }
            }
        }
    }

    val speechEngine: AndroidSpeechEngine by lazy {
        AndroidSpeechEngine(appContext)
    }

    internal val preview by lazy { io.github.wordbar.ui.settings.ReadingPreview(speechEngine) }

    val queueEngine: StudyQueueEngine by lazy {
        StudyQueueEngine()
    }

    val widgetSyncBridge: WidgetSyncBridge by lazy {
        DebouncedWidgetSyncBridge(
            scope = appScope,
            debounceMs = 150L,
            performSync = { GlanceWidgetSyncHelper.syncAllIfPresent(appContext) },
        )
    }

    val coordinatorImpl: DefaultWordPlaybackCoordinator by lazy {
        DefaultWordPlaybackCoordinator(
            repository = wordRepository,
            settingsRepository = settingsRepository,
            queueEngine = queueEngine,
            speechEngine = speechEngine,
            widgetSyncBridge = widgetSyncBridge,
        )
    }

    val coordinator: WordPlaybackCoordinator
        get() = coordinatorImpl
}
