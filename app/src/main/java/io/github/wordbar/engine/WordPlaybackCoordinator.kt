package io.github.wordbar.engine

import io.github.wordbar.model.StatsCalculator
import java.time.LocalDate
import io.github.wordbar.data.DictPool
import io.github.wordbar.data.WordRepository
import io.github.wordbar.data.prefs.SettingsRepository
import io.github.wordbar.model.Accent
import io.github.wordbar.model.DisplayMode
import io.github.wordbar.model.DisplaySettings
import io.github.wordbar.model.PlaybackSnapshot
import io.github.wordbar.model.ListeningProgress
import io.github.wordbar.model.PlayOrder
import io.github.wordbar.model.StudySessionMode
import io.github.wordbar.model.WordEntry
import io.github.wordbar.model.WordChange
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

interface WidgetSyncBridge {
    fun requestSync(urgent: Boolean = true)
}

object NoOpWidgetSyncBridge : WidgetSyncBridge {
    override fun requestSync(urgent: Boolean) = Unit
}

enum class SessionStartResult { STARTED, EMPTY_UNLEARNED, EMPTY_LEARNED }

interface WordPlaybackCoordinator {
    val restoring: StateFlow<Boolean>
    val snapshot: StateFlow<PlaybackSnapshot>
    val settings: StateFlow<DisplaySettings>
    fun isCurrentReading(revision: Long): Boolean
    suspend fun ensureInitialized()
    suspend fun updateSettings(transform: (DisplaySettings) -> DisplaySettings): DisplaySettings
    suspend fun switchDict(dictKey: String)
    suspend fun prepareSession(mode: StudySessionMode): SessionStartResult
    suspend fun preparePlaylist(title: String, words: List<WordEntry>): Boolean
    suspend fun playlistIds(): List<Long>
    suspend fun seekPlaylist(wordId: Long)
    suspend fun restoreBookAfterPlaylistStops()
    suspend fun nextWord(
        recordStudyProgress: Boolean = true,
        allowAutoSpeak: Boolean = true,
        syncWidgetImmediately: Boolean = true,
        expectedRevision: Long? = null,
        canAutoAdvance: (() -> Boolean)? = null,
        requireHeard: Boolean = false,
    ): WordEntry?
    suspend fun prevWord(): WordEntry?
    suspend fun toggleFavorite(wordLower: String): Boolean
    /** 词书键为空时，播放时长只计入全局统计。 */
    suspend fun addStudySeconds(
        deltaSeconds: Int,
        dateKey: String = StatsCalculator.formatDate(LocalDate.now()),
        dictKey: String? = snapshot.value.let { if (it.playlistTitle == null) it.dictKey else null },
    )
    suspend fun jumpToWord(word: WordEntry)
    fun heard(revision: Long, manualEnd: Boolean = false)
    fun setPaused(paused: Boolean)
    fun togglePaused()
    fun setOverlayRunning(running: Boolean)
    fun speakCurrent(accentOverride: Accent? = null)
    fun speakText(text: String, accentOverride: Accent? = null)
    fun clearToast()
    suspend fun resetAllProgress()
    suspend fun refreshAfterExternalDataChange()
}

class DefaultWordPlaybackCoordinator(
    private val repository: WordRepository,
    private val settingsRepository: SettingsRepository,
    private val queueEngine: StudyQueueEngine,
    private val speechEngine: SpeechEngine,
    @Volatile var widgetSyncBridge: WidgetSyncBridge = NoOpWidgetSyncBridge,
) : WordPlaybackCoordinator {

    private val mutex = Mutex()
    private val restoreState = MutableStateFlow(false)
    override val restoring = restoreState.asStateFlow()

    internal suspend fun withRestoreLock(restore: suspend () -> Unit) {
        check(restoreState.compareAndSet(false, true)) { "正在恢复备份" }
        try {
            mutex.withLock {
                withContext(NonCancellable) {
                    interruptForNavigation()
                    initialized = false
                    playlist = null
                    clearSessionHistoryLocked()
                    try {
                        restore()
                    } finally {
                        initializeLocked(settingsRepository.getCurrent())
                        widgetSyncBridge.requestSync()
                    }
                }
            }
        } finally {
            restoreState.value = false
        }
    }
    private var initialized = false
    private var currentDictName: String = "大学英语四级"
    private var lastPersistedWordId: Long = -1L

    // 会话内保存前进和回退历史，回看刚学过的词时保留已学状态。
    private val recentBackStack = ArrayDeque<Long>()
    private val forwardRedoStack = ArrayDeque<Long>()
    private var activeOverrideWordId: Long? = null
    private class Playlist(
        val title: String,
        val words: List<WordEntry>,
        val queue: StudyQueueEngine,
    ) {
        private val wordsById = words.associateBy { it.id }
        private var playOrder: PlayOrder? = null

        fun applyOrder(order: PlayOrder) {
            if (playOrder == order) return
            val currentId = queue.currentId()
            queue.rebuild(wordsById.keys.toLongArray(), order)
            currentId?.let { queue.seekTo(it) }
            playOrder = order
        }

        fun currentWord(): WordEntry? = queue.currentId()?.let(wordsById::get)

        fun matches(title: String, words: List<WordEntry>): Boolean = this.title == title && this.words == words
    }
    private var playlist: Playlist? = null
    private var retainedPlaylist: Playlist? = null

    private val _settings = MutableStateFlow(DisplaySettings())
    override val settings: StateFlow<DisplaySettings> = _settings.asStateFlow()

    private val _snapshot = MutableStateFlow(PlaybackSnapshot())
    override val snapshot: StateFlow<PlaybackSnapshot> = _snapshot.asStateFlow()

    // 数据库发布下一词之前，stop() 就可能唤醒正在等待语音结果的协程。
    @Volatile private var interruptedRevision = -1L

    override fun isCurrentReading(revision: Long): Boolean =
        !restoring.value && !speechEngine.muted.value && _settings.value.autoSpeak && _snapshot.value.revision == revision && interruptedRevision != revision

    private fun interruptForNavigation() {
        val current = _snapshot.value
        if (!current.isOverlayRunning) return
        interruptedRevision = current.revision
        speechEngine.stop()
    }

    override suspend fun ensureInitialized() {
        mutex.withLock {
            ensureInitLocked()
            restoreStoppedPlaylistLocked()
        }
    }

    override suspend fun preparePlaylist(title: String, words: List<WordEntry>): Boolean = mutex.withLock {
        if (words.isEmpty() || restoring.value) return@withLock false
        ensureInitLocked()
        val current = playlist?.takeIf { it.matches(title, words) }
        if (current != null && !_snapshot.value.playlistStopped) return@withLock true
        val cfg = _settings.value
        val next = current ?: retainedPlaylist?.takeIf { it.matches(title, words) }
            ?: Playlist(title, words.toList(), queueEngine.newEmptyQueue())
        next.applyOrder(cfg.playOrder)
        withContext(NonCancellable) {
            interruptForNavigation()
            playlist = next
            retainedPlaylist = null
            publishCurrentLocked(cfg, clearPlaylistStop = true)
            widgetSyncBridge.requestSync(urgent = true)
        }
        true
    }

    override suspend fun restoreBookAfterPlaylistStops() = mutex.withLock {
        restoreStoppedPlaylistLocked()
    }

    private suspend fun restoreStoppedPlaylistLocked() {
        if (!_snapshot.value.playlistStopped) return
        val stopped = playlist ?: return
        withContext(NonCancellable) {
            playlist = null
            try {
                publishCurrentLocked(_settings.value)
            } catch (error: Throwable) {
                playlist = stopped
                throw error
            }
            retainedPlaylist = stopped
            widgetSyncBridge.requestSync(urgent = true)
        }
    }

    override suspend fun playlistIds(): List<Long> = mutex.withLock {
        ensureInitLocked()
        (playlist?.queue ?: queueEngine).activeIds()
    }

    override suspend fun seekPlaylist(wordId: Long) {
        if (restoring.value) return
        mutex.withLock {
            if (restoring.value) return@withLock
            ensureInitLocked()
            val list = playlist
            val queue = list?.queue ?: queueEngine
            val currentId = if (list == null) currentBookWordIdLocked() else queue.currentId()
            if (currentId == wordId || !queue.seekTo(wordId)) return@withLock
            withContext(NonCancellable) {
                interruptForNavigation()
                if (list == null) clearSessionHistoryLocked()
                finishNavigationLocked(null, allowAutoSpeak = false, syncWidgetImmediately = true, change = WordChange.AUTO)
            }
        }
    }

    override suspend fun updateSettings(
        transform: (DisplaySettings) -> DisplaySettings,
    ): DisplaySettings = mutex.withLock {
        val old = _settings.value
        val updated = settingsRepository.update(transform)
        _settings.value = updated
        if (!updated.autoSpeak) {
            _snapshot.update { it.copy(listeningProgress = ListeningProgress.NONE) }
        }
        if (old.autoSpeak && !updated.autoSpeak) speechEngine.stop()
        when {
            !initialized -> initializeLocked(updated)
            updated.dictKey != old.dictKey || updated.sessionMode != old.sessionMode -> {
                clearPlaylistLocked()
                clearSessionHistoryLocked()
                if (updated.dictKey != old.dictKey) clearCursorLocked()
                reloadQueueLocked(updated, restoreLastWord = true)
            }
            updated.playOrder != old.playOrder -> {
                val id = currentBookWordIdLocked()
                reloadQueueLocked(updated, allowAutoFallback = false, publish = false)
                if (activeOverrideWordId == null && id != null) queueEngine.seekTo(id)
                val list = playlist
                if (list == null) {
                    publishCurrentLocked(_settings.value)
                } else {
                    list.applyOrder(updated.playOrder)
                    _snapshot.update { it.copy(queueIndex = list.queue.position().first) }
                }
            }
        }
        widgetSyncBridge.requestSync(urgent = true)
        _settings.value
    }

    override suspend fun switchDict(dictKey: String) = mutex.withLock {
        switchDictLocked(dictKey, publish = true)
        initialized = true
        widgetSyncBridge.requestSync(urgent = true)
    }

    private suspend fun switchDictLocked(dictKey: String, publish: Boolean) {
        clearPlaylistLocked()
        clearSessionHistoryLocked()
        clearCursorLocked()
        val updated = settingsRepository.update { it.copy(dictKey = dictKey, lastWordId = -1L) }
        _settings.value = updated
        reloadQueueLocked(updated, restoreLastWord = true, publish = publish)
    }

    override suspend fun prepareSession(mode: StudySessionMode): SessionStartResult = mutex.withLock {
        val initialPool = ensureInitLocked()
        val cfg = _settings.value
        val pool = initialPool ?: repository.loadDictPool(cfg.dictKey)
        currentDictName = pool.dictName

        val targetIds = pool.idsFor(mode)
        if (targetIds.isEmpty()) {
            return@withLock if (mode == StudySessionMode.LEARN) SessionStartResult.EMPTY_UNLEARNED
                else SessionStartResult.EMPTY_LEARNED
        }

        val previousBookWord = currentBookWordIdLocked().takeIf { cfg.sessionMode == mode }
        clearPlaylistLocked()
        clearSessionHistoryLocked()
        val nextCfg = applyPoolLocked(pool, cfg, mode, targetIds)
        (settingsRepository.bookCursor(nextCfg) ?: previousBookWord)?.let { queueEngine.seekTo(it) }
        val word = publishCurrentLocked(nextCfg)
        persistLastWordIdLocked(word?.id ?: -1L)
        widgetSyncBridge.requestSync(urgent = true)
        SessionStartResult.STARTED
    }

    override suspend fun nextWord(
        recordStudyProgress: Boolean,
        allowAutoSpeak: Boolean,
        syncWidgetImmediately: Boolean,
        expectedRevision: Long?,
        canAutoAdvance: (() -> Boolean)?,
        requireHeard: Boolean,
    ): WordEntry? {
        if (restoring.value) return snapshot.value.currentWord
        val origin = snapshot.value
        return mutex.withLock {
            ensureInitLocked()
            val snapshot = _snapshot.value
            if (expectedRevision != null &&
                (expectedRevision != snapshot.revision || snapshot.isPaused || !snapshot.isOverlayRunning ||
                    (_settings.value.displayMode == DisplayMode.MANUAL && !speechEngine.muted.value))
            ) return@withLock snapshot.currentWord
            if (origin.isOverlayRunning && (!snapshot.isOverlayRunning || snapshot.revision != origin.revision)) {
                return@withLock snapshot.currentWord
            }
            if (canAutoAdvance?.invoke() == false) return@withLock snapshot.currentWord
            val readsAloud = _settings.value.autoSpeak && !speechEngine.muted.value
            // 按词书定时学习时，只要单词可见且计时完成，即使媒体音量为零也可计入学习。
            // 媒体控制、临时播放列表和提前跳过的朗读仍需以实际发声为准。
            val requiresHeard = requireHeard || snapshot.playlistTitle != null ||
                (snapshot.isOverlayRunning && readsAloud && expectedRevision == null)
            val manualEnd = snapshot.listeningProgress == ListeningProgress.MANUAL_END
            val heard = snapshot.listeningProgress != ListeningProgress.NONE && readsAloud
            val credit = recordStudyProgress && (!requiresHeard || heard)
            // 等待锁时允许取消。一旦开始记录进度，即使状态发布导致收集协程被取消，
            // 也要完成游标和历史记录的同步更新。
            withContext(NonCancellable) {
                val next = advanceLocked(credit, allowAutoSpeak && !origin.isOverlayRunning, syncWidgetImmediately, expectedRevision != null)
                if (manualEnd && _snapshot.value.isOverlayRunning) setPaused(false)
                next
            }
        }
    }

    private suspend fun advanceLocked(
        recordStudyProgress: Boolean,
        allowAutoSpeak: Boolean,
        syncWidgetImmediately: Boolean,
        automatic: Boolean,
    ): WordEntry? {
        interruptForNavigation()
        val change = if (automatic) WordChange.AUTO else WordChange.NEXT
        val list = playlist
        if (list != null) {
            if (recordStudyProgress) {
                list.currentWord()?.let { repository.recordLearnedWordReviewed(it.wordLower) }
            }
            list.queue.nextId()
            return finishNavigationLocked(null, allowAutoSpeak, syncWidgetImmediately, change)
        }
        val mode = _settings.value.sessionMode
        val currentId = currentBookWordIdLocked()
        var toast: String? = null
        if (forwardRedoStack.isNotEmpty()) {
            currentId?.let { pushHistory(recentBackStack, it) }
            val next = forwardRedoStack.removeLast()
            activeOverrideWordId = if (queueEngine.seekTo(next)) null else next
        } else {
            // 预装词库在运行期间固定，导入的词书却可能在播放中被替换。
            val current = currentId?.let { id ->
                _snapshot.value.currentWord?.takeIf { it.id == id && id < WordRepository.CUSTOM_ID_OFFSET }
                    ?: repository.getWordById(id)
            }
            val learning = mode == StudySessionMode.LEARN
            val remove = learning && recordStudyProgress && current != null
            val wrapped = if (remove) {
                pushHistory(recentBackStack, current.id)
                repository.markWordLearned(current.wordLower, dictKey = current.dictKey)
                queueEngine.removeAllAndAdvance(current.id)
            } else {
                if (!learning && recordStudyProgress && current != null) repository.recordWordReviewed(current.wordLower, dictKey = current.dictKey)
                queueEngine.nextId().second
            }
            activeOverrideWordId = null
            if (wrapped) {
                val exhausted = remove && queueEngine.size() == 0
                reloadQueueLocked(_settings.value, allowAutoFallback = learning, publish = false)
                if (exhausted && _settings.value.sessionMode == StudySessionMode.REVIEW) {
                    if (recentBackStack.lastOrNull() == queueEngine.currentId()) recentBackStack.removeLast()
                    toast = "本词书已学完，切换回顾"
                }
            }
            val nextId = queueEngine.currentId()
            if (!remove && current != null && nextId != null && nextId != current.id) {
                pushHistory(recentBackStack, current.id)
            }
        }
        return finishNavigationLocked(toast, allowAutoSpeak, syncWidgetImmediately, change)
    }

    override suspend fun prevWord(): WordEntry? {
        val origin = snapshot.value
        if (restoring.value) return origin.currentWord
        return mutex.withLock {
            val current = snapshot.value
            if (restoring.value || origin.isOverlayRunning != current.isOverlayRunning ||
                origin.revision != current.revision
            ) return@withLock current.currentWord
            ensureInitLocked()
            withContext(NonCancellable) {
                previousLocked(allowStandalone = !origin.isOverlayRunning)
            }
        }
    }

    private suspend fun previousLocked(allowStandalone: Boolean): WordEntry? {
        interruptForNavigation()
        val list = playlist
        if (list != null) {
            list.queue.prevId()
        } else if (recentBackStack.isNotEmpty()) {
            val curId = currentBookWordIdLocked()
            if (curId != null) {
                pushHistory(forwardRedoStack, curId)
            }
            activeOverrideWordId = recentBackStack.removeLast()
        } else {
            forwardRedoStack.clear()
            activeOverrideWordId = null
            queueEngine.prevId()
        }
        return finishNavigationLocked(null, allowAutoSpeak = allowStandalone, syncWidgetImmediately = true, change = WordChange.PREVIOUS)
    }

    private suspend fun finishNavigationLocked(
        toast: String?, allowAutoSpeak: Boolean, syncWidgetImmediately: Boolean, change: WordChange,
    ): WordEntry? {
        val cfg = _settings.value
        val word = publishCurrentLocked(cfg, toast, change)
        if (playlist == null) persistLastWordIdLocked(word?.id ?: -1L)
        if (!_snapshot.value.isOverlayRunning && allowAutoSpeak && word != null && cfg.autoSpeak) {
            speechEngine.speak(word.word, cfg.accent, cfg.duckAudio, cfg.speechRate)
        }
        widgetSyncBridge.requestSync(urgent = syncWidgetImmediately)
        return word
    }

    override suspend fun toggleFavorite(wordLower: String): Boolean = mutex.withLock {
        ensureInitLocked()
        val key = wordLower.trim().lowercase()
        if (key.isEmpty()) return@withLock false
        val isFav = repository.toggleDefaultFavorite(key)
        val cur = _snapshot.value.currentWord
        if (cur != null && cur.wordLower == key) {
            _snapshot.update { it.copy(isCurrentFavorite = isFav) }
        }
        widgetSyncBridge.requestSync(urgent = true)
        isFav
    }

    override suspend fun addStudySeconds(deltaSeconds: Int, dateKey: String, dictKey: String?) {
        if (deltaSeconds <= 0 || restoring.value) return
        mutex.withLock {
            repository.addStudySeconds(deltaSeconds, dateKey, dictKey)
        }
    }

    override suspend fun jumpToWord(word: WordEntry) = mutex.withLock {
        ensureInitLocked()
        clearPlaylistLocked()
        val cfg = _settings.value
        val dictChanged = word.dictKey.isNotBlank() && word.dictKey != cfg.dictKey
        if (dictChanged) {
            switchDictLocked(word.dictKey, publish = false)
        } else {
            val curId = currentBookWordIdLocked()
            if (curId != null && curId != word.id) {
                pushHistory(recentBackStack, curId)
            }
            forwardRedoStack.clear()
            activeOverrideWordId = null
        }
        queueEngine.focusWord(word.id)
        val activeCfg = _settings.value
        publishCurrentLocked(activeCfg, toast = "已定位到 ${word.word}")
        persistLastWordIdLocked(word.id)
        widgetSyncBridge.requestSync(urgent = true)
    }

    // 语音回调可能晚于切词或暂停，只有当前轮次仍在播放时才能记为已听。
    override fun heard(revision: Long, manualEnd: Boolean) {
        _snapshot.update { current ->
            if (current.revision != revision || !current.isOverlayRunning || current.isPaused ||
                !_settings.value.autoSpeak || !isCurrentReading(revision)) current
            else current.copy(
                listeningProgress = if (manualEnd) ListeningProgress.MANUAL_END else ListeningProgress.HEARD,
                isPaused = manualEnd,
            )
        }
    }

    override fun setPaused(paused: Boolean) {
        // 由悬浮窗先取消正在等待语音的协程，再停止发声。
        // 在此提前停止会被误判为语音失败，触发无声计时。
        if (paused && !_snapshot.value.isOverlayRunning) speechEngine.stop()
        _snapshot.update {
            if (!paused && it.listeningProgress == ListeningProgress.MANUAL_END) {
                it.copy(isPaused = false, listeningProgress = ListeningProgress.NONE)
            } else it.copy(isPaused = paused)
        }
        widgetSyncBridge.requestSync(urgent = true)
    }

    override fun togglePaused() {
        setPaused(!_snapshot.value.isPaused)
    }

    override fun setOverlayRunning(running: Boolean) {
        _snapshot.update {
            it.copy(
                isOverlayRunning = running,
                listeningProgress = ListeningProgress.NONE,
                toastMessage = null,
                // 服务可能尚未报告运行状态就已经启动失败。
                playlistStopped = !running && it.playlistTitle != null,
            )
        }
    }

    override fun speakCurrent(accentOverride: Accent?) {
        val word = _snapshot.value.currentWord?.word ?: return
        speakText(word, accentOverride)
    }

    override fun speakText(text: String, accentOverride: Accent?) {
        val cfg = _settings.value
        val cleaned = text.trim()
        if (speechEngine.muted.value || cleaned.isEmpty()) return
        when (speechEngine.availability.value) {
            TtsAvailability.MISSING_ENGLISH_VOICE -> {
                _snapshot.update { it.copy(toastMessage = "缺少英文语音包，请到设置页安装") }
                return
            }
            TtsAvailability.UNAVAILABLE -> {
                _snapshot.update { it.copy(toastMessage = "请在发音设置中启用语音服务") }
                return
            }
            TtsAvailability.INITIALIZING, TtsAvailability.READY -> Unit
        }
        speechEngine.speak(cleaned, accentOverride ?: cfg.accent, cfg.duckAudio, cfg.speechRate)
    }

    override fun clearToast() {
        _snapshot.update { it.copy(toastMessage = null) }
    }

    override suspend fun resetAllProgress() = mutex.withLock {
        ensureInitLocked()
        clearPlaylistLocked()
        retainedPlaylist = null
        clearSessionHistoryLocked()
        repository.resetAllLearningData()
        settingsRepository.clearBookCursors()
        clearCursorLocked()
        reloadQueueLocked(_settings.value)
        widgetSyncBridge.requestSync(urgent = true)
    }

    private suspend fun clearCursorLocked() {
        settingsRepository.saveLastWordId(-1L)
        lastPersistedWordId = -1L
    }

    override suspend fun refreshAfterExternalDataChange() = mutex.withLock {
        clearSessionHistoryLocked()
        initializeLocked(settingsRepository.getCurrent())
        widgetSyncBridge.requestSync(urgent = true)
    }

    private suspend fun ensureInitLocked(): DictPool? =
        if (initialized) null else initializeLocked(settingsRepository.getCurrent())

    private suspend fun initializeLocked(cfg: DisplaySettings): DictPool {
        clearPlaylistLocked()
        retainedPlaylist = null
        val wasSpeaking = _settings.value.autoSpeak
        _settings.value = cfg
        if (initialized && wasSpeaking && !cfg.autoSpeak) speechEngine.stop()
        lastPersistedWordId = settingsRepository.getLastWordId()
        val pool = reloadQueueLocked(cfg, restoreLastWord = true)
        initialized = true
        return pool
    }

    private suspend fun reloadQueueLocked(
        cfg: DisplaySettings,
        restoreLastWord: Boolean = false,
        allowAutoFallback: Boolean = true,
        publish: Boolean = true,
    ): DictPool {
        val pool = repository.loadDictPool(cfg.dictKey)
        currentDictName = pool.dictName

        var effectiveMode = cfg.sessionMode
        var targetIds = pool.idsFor(effectiveMode)
        if (allowAutoFallback && targetIds.isEmpty() && pool.orderedIds.isNotEmpty()) {
            effectiveMode = if (effectiveMode == StudySessionMode.LEARN) StudySessionMode.REVIEW else StudySessionMode.LEARN
            targetIds = pool.orderedIds
        }

        val effectiveCfg = applyPoolLocked(pool, cfg, effectiveMode, targetIds)
        if (restoreLastWord) {
            val target = settingsRepository.bookCursor(effectiveCfg)
                ?: lastPersistedWordId.takeIf { it > 0L } ?: effectiveCfg.lastWordId
            // seekTo 会拒绝已失效、已删除或不属于当前模式的词条编号。
            if (target > 0L) queueEngine.seekTo(target)
        }
        if (publish) publishCurrentLocked(effectiveCfg)
        return pool
    }

    private suspend fun applyPoolLocked(
        pool: DictPool,
        cfg: DisplaySettings,
        mode: StudySessionMode,
        ids: LongArray,
    ): DisplaySettings {
        val updated = if (pool.dictKey == cfg.dictKey && mode == cfg.sessionMode) cfg else {
            settingsRepository.update { it.copy(dictKey = pool.dictKey, sessionMode = mode) }
        }
        _settings.value = updated
        queueEngine.rebuild(ids, updated.playOrder)
        return updated
    }

    private suspend fun publishCurrentLocked(
        cfg: DisplaySettings,
        toast: String? = null,
        change: WordChange = WordChange.AUTO,
        clearPlaylistStop: Boolean = false,
    ): WordEntry? {
        val list = playlist
        val word = if (list == null) {
            currentBookWordIdLocked()?.let { repository.getWordById(it) }
        } else {
            list.currentWord()
        }
        val isFav = word?.let { repository.isWordInDefaultVocab(it.wordLower) } ?: false
        val bookProgress = repository.getActiveBookProgress(cfg.dictKey)
        val todayStat = repository.getTodayDailyStat(dictKey = cfg.dictKey.takeIf { list == null })
        val (pos, total) = (list?.queue ?: queueEngine).position()

        _snapshot.update { prev ->
            prev.copy(
                revision = prev.revision + 1,
                listeningProgress = ListeningProgress.NONE,
                change = change,
                currentWord = word,
                isCurrentFavorite = isFav,
                dictKey = cfg.dictKey,
                dictName = currentDictName,
                sessionMode = cfg.sessionMode,
                playlistTitle = list?.title,
                playlistStopped = list != null && !clearPlaylistStop && prev.playlistStopped,
                queueIndex = pos,
                queueTotal = total,
                activeBookLearnedCount = bookProgress.learnedCount,
                activeBookUnlearnedCount = bookProgress.unlearnedCount,
                activeBookTotalCount = bookProgress.totalCount,
                todayLearned = todayStat?.learnedCount ?: 0,
                todayReviewed = todayStat?.reviewedCount ?: 0,
                toastMessage = toast,
            )
        }
        return word
    }

    private fun currentBookWordIdLocked(): Long? = activeOverrideWordId ?: queueEngine.currentId()

    private fun clearPlaylistLocked() {
        if (playlist == null) return
        interruptForNavigation()
        playlist = null
    }

    private fun clearSessionHistoryLocked() {
        recentBackStack.clear()
        forwardRedoStack.clear()
        activeOverrideWordId = null
    }

    private fun pushHistory(stack: ArrayDeque<Long>, wordId: Long) {
        if (stack.lastOrNull() == wordId) return
        if (stack.size >= MAX_HISTORY_SIZE) {
            stack.removeFirst()
        }
        stack.addLast(wordId)
    }

    private fun DictPool.idsFor(mode: StudySessionMode): LongArray {
        val learned = mode == StudySessionMode.REVIEW
        if (progressById.isEmpty()) return if (learned) longArrayOf() else orderedIds
        val ids = LongArray(orderedIds.size)
        var count = 0
        for (id in orderedIds) {
            if ((progressById[id]?.isLearned == true) == learned) ids[count++] = id
        }
        return if (count == ids.size) ids else ids.copyOf(count)
    }

    // 持久化的是词条 ID，队列索引会随随机排序和已学词移除而变化。
    private suspend fun persistLastWordIdLocked(wordId: Long) {
        if (wordId > 0L) settingsRepository.saveBookCursor(_settings.value, wordId)
        if (lastPersistedWordId == wordId) return
        lastPersistedWordId = wordId
        settingsRepository.saveLastWordId(wordId)
    }

    private companion object {
        const val MAX_HISTORY_SIZE = 50
    }
}
