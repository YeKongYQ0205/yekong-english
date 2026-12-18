package io.github.wordbar.update

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

private const val HOUR = 60 * 60 * 1000L
private const val HINT_PREFIX = "yekong-release:"

internal fun releaseHint(message: String?, current: String): String? {
    if (message == null || message.length > 48 || !message.startsWith(HINT_PREFIX)) return null
    return message.removePrefix(HINT_PREFIX).takeIf { isNewer(it, current) }
}

// 只记录此设备的提醒状态，不随学习备份迁移到其他设备。
@Serializable
internal data class UpdatePreferences(
    val automatic: Boolean = true,
    val push: Boolean = false,
    val asked: Boolean = false,
    val lastCheck: Long = 0,
    val reminded: String? = null,
    val remindedAt: Long = 0,
    val notified: Boolean = false,
    val pendingInstall: PendingInstall? = null,
) {
    fun recent(now: Long) = lastCheck > 0 && now - lastCheck in 0 until HOUR

    // 系统通知每版只发一次。用户点「稍后提醒」时才重新允许 24 小时后通知。
    fun postponed(tag: String, now: Long, foreground: Boolean) =
        tag == reminded && ((!foreground && notified) || now - remindedAt in 0 until 24 * HOUR)
}

internal interface UpdateDevice {
    val foreground: Boolean
    val pushAvailable: Boolean
    val canUpgrade: Boolean
    fun load(): UpdatePreferences
    fun save(value: UpdatePreferences)
    fun configure(value: UpdatePreferences, previous: UpdatePreferences?): Boolean
    fun post(release: Release): Boolean
    fun clearNotification()
}

internal sealed interface UpdateDialog {
    data object Consent : UpdateDialog
    data object Checking : UpdateDialog
    data object Restoring : UpdateDialog
    data object Current : UpdateDialog
    data class Available(val release: Release) : UpdateDialog
    data class Downloading(val release: Release, val bytes: Long) : UpdateDialog
    data class Ready(val apk: DownloadedApk) : UpdateDialog
    data class Failure(val reason: String) : UpdateDialog
}

// 所有入口在主线程汇合。WorkManager、启动检查和手动检查共享同一把锁，文件和网络留在 IO 线程。
internal class Updates(
    private val scope: CoroutineScope,
    private val device: UpdateDevice,
    private val client: ReleaseClient,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val checks = Mutex()
    private val state = MutableStateFlow<UpdateDialog?>(null)
    private val prefs = MutableStateFlow(device.load())
    private var userJob: Job? = null
    private var pendingRelease: Release? = null
    private var checkAfterDialog = false
    private var configured = false
    val dialog = state.asStateFlow()
    val settings = prefs.asStateFlow()
    val pushAvailable get() = device.pushAvailable
    val canUpgrade get() = device.canUpgrade
    val currentVersion get() = client.version

    private fun save(value: UpdatePreferences) {
        prefs.value = value
        device.save(value)
    }

    private fun configure(previous: UpdatePreferences?) {
        val requested = prefs.value
        if (!device.configure(requested, previous) && requested.push) {
            save(requested.copy(push = false))
            device.configure(prefs.value, requested)
        }
    }

    fun onStart() {
        if (!configured) {
            configure(null)
            configured = true
        }
        if (restorePendingInstall() || !prefs.value.automatic ||
            state.value == UpdateDialog.Checking || state.value == UpdateDialog.Restoring
        ) return
        if (pushAvailable && !prefs.value.asked && state.value == null) {
            requestPush()
        } else if (!showPendingRelease()) {
            scope.launch { background(null) }
        }
    }

    fun setAutomatic(enabled: Boolean) {
        val old = prefs.value
        save(old.copy(automatic = enabled, push = enabled && old.push))
        configure(old)
        if (enabled) {
            scope.launch { background(null) }
        } else {
            pendingRelease = null
            device.clearNotification()
        }
    }

    fun requestPush() {
        if (!pushAvailable || !prefs.value.automatic || state.value != null) return
        save(prefs.value.copy(asked = true))
        state.value = UpdateDialog.Consent
    }

    fun setPush(enabled: Boolean) {
        if (enabled && (!pushAvailable || state.value != UpdateDialog.Consent || !prefs.value.automatic)) return
        val old = prefs.value
        save(old.copy(push = enabled, asked = true))
        configure(old)
        if (state.value == UpdateDialog.Consent) {
            state.value = null
            if (!resumePendingAction()) scope.launch { background(null) }
        }
    }

    // 仅在网络失败或 GitHub 尚未显示推送所指版本时请求后台任务重试。
    suspend fun background(hint: String?): Boolean = checks.withLock {
        val before = prefs.value
        val now = clock()
        if (!before.automatic || (hint != null && !before.push)) return true
        if (hint == null && before.recent(now)) return true
        if (hint != null && !isNewer(hint, currentVersion)) return true
        if (hint != null && before.postponed(hint, now, device.foreground)) return true
        val release = try {
            withContext(io) { client.latest() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return false
        }
        if (!prefs.value.automatic || (hint != null && !prefs.value.push)) return true
        if (hint != null && (release == null || isNewer(hint, release.version))) return false
        if (release == null) {
            pendingRelease = null
            if (state.value is UpdateDialog.Available) state.value = null
            device.clearNotification()
        } else if (hint != null && prefs.value.reminded?.let { isNewer(it, release.version) } == true) {
            // 旧消息触发的过期响应不能替换已发出的新版通知。
            return true
        } else if (!prefs.value.postponed(release.version, clock(), device.foreground)) {
            offerRelease(release)
            return true
        }
        save(prefs.value.copy(lastCheck = clock()))
        true
    }

    // 检查与展示分开。旧结果可以刷新，正在进行的下载、安装和授权由用户先处理。
    private fun offerRelease(release: Release) {
        if (pendingRelease?.let { isNewer(it.version, release.version) } == true) return
        val current = state.value
        val activeVersion = when (current) {
            is UpdateDialog.Downloading -> current.release.version
            is UpdateDialog.Ready -> current.apk.release.version
            is UpdateDialog.Available -> current.release.version
            else -> prefs.value.pendingInstall?.version
        }
        if (activeVersion != null && !isNewer(release.version, activeVersion)) {
            save(prefs.value.copy(lastCheck = clock()))
            return
        }
        pendingRelease = release
        if (showPendingRelease()) return
        if (!device.foreground && device.post(release)) {
            if (current == null) pendingRelease = null
            recordReminder(release, notified = true)
        } else {
            // 未能展示或通知，若进程中途退出，下一次启动也应立即重查。
            save(prefs.value.copy(lastCheck = 0))
        }
    }

    private fun showPendingRelease(): Boolean {
        val release = pendingRelease ?: return false
        if (!device.foreground || !prefs.value.automatic) return false
        when (state.value) {
            null, UpdateDialog.Current, is UpdateDialog.Available, is UpdateDialog.Failure -> Unit
            else -> return false
        }
        pendingRelease = null
        device.clearNotification()
        state.value = UpdateDialog.Available(release)
        val alreadyNotified = prefs.value.reminded == release.version && prefs.value.notified
        recordReminder(release, notified = alreadyNotified)
        return true
    }

    fun checkNow() {
        if (state.value == UpdateDialog.Checking) return
        // 点击通知可能先于 onStart。保留这次主动检查，用户处理完授权或安装后再执行。
        if (restorePendingInstall() || state.value is UpdateDialog.Downloading ||
            state.value is UpdateDialog.Ready || state.value == UpdateDialog.Restoring ||
            state.value == UpdateDialog.Consent
        ) {
            checkAfterDialog = true
            return
        }
        checkAfterDialog = false
        userJob?.cancel()
        state.value = UpdateDialog.Checking
        userJob = scope.launch {
            checks.withLock {
                perform("无法连接 GitHub，请检查网络后重试。") {
                    val release = withContext(io) { client.latest() }
                    pendingRelease = null
                    device.clearNotification()
                    save(prefs.value.copy(lastCheck = clock()))
                    if (release == null) UpdateDialog.Current else UpdateDialog.Available(release)
                }
            }
        }
    }

    fun download() {
        val release = (state.value as? UpdateDialog.Available)?.release ?: return
        if (!canUpgrade) return
        state.value = UpdateDialog.Downloading(release, 0)
        userJob = scope.launch {
            perform("下载未完成，请检查网络和存储空间后重试。") {
                val apk = withContext(io) {
                    client.download(release) { bytes ->
                        val current = state.value
                        if (current is UpdateDialog.Downloading && current.release === release) {
                            state.compareAndSet(current, current.copy(bytes = bytes))
                        }
                    }
                }
                UpdateDialog.Ready(apk)
            }
        }
    }

    // 离开应用去系统授权前保存。自动检查即使关闭，也应能继续用户发起的安装。
    fun prepareForPermission(apk: DownloadedApk): Boolean {
        if (state.value != UpdateDialog.Ready(apk)) return false
        save(prefs.value.copy(pendingInstall = client.pendingInstall(apk)))
        return true
    }

    private fun restorePendingInstall(): Boolean {
        val pending = prefs.value.pendingInstall ?: return false
        if (state.value != null) return false
        if (pending.fromVersion != currentVersion || !canUpgrade) {
            forgetInstall()
            return false
        }
        state.value = UpdateDialog.Restoring
        userJob = scope.launch {
            perform("安装包已失效，请重新下载。") {
                UpdateDialog.Ready(withContext(io) { client.restoreForInstall(pending) })
            }
            if (state.value is UpdateDialog.Failure) forgetInstall()
        }
        return true
    }

    private fun forgetInstall() {
        if (prefs.value.pendingInstall != null) save(prefs.value.copy(pendingInstall = null))
    }

    suspend fun verifyForInstall(apk: DownloadedApk): Boolean {
        try {
            withContext(io) { client.verify(apk) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            if (state.compareAndSet(UpdateDialog.Ready(apk), failure(e, "安装包已失效，请重新下载。"))) {
                forgetInstall()
            }
            return false
        }
        return state.value == UpdateDialog.Ready(apk)
    }

    fun postpone() = closeDialog(postpone = true)

    fun dismiss() = closeDialog(postpone = false)

    private fun closeDialog(postpone: Boolean) {
        userJob?.cancel()
        forgetInstall()
        val release = when (val current = state.value) {
            UpdateDialog.Consent -> return setPush(false)
            is UpdateDialog.Available -> current.release
            is UpdateDialog.Ready -> current.apk.release
            else -> null
        }
        if (postpone && release != null && pendingRelease == null &&
            prefs.value.reminded?.let { isNewer(it, release.version) } != true
        ) {
            save(prefs.value.copy(reminded = release.version, remindedAt = clock(), notified = false))
        }
        state.value = null
        resumePendingAction()
    }

    private fun resumePendingAction(): Boolean {
        if (!checkAfterDialog) return showPendingRelease()
        checkNow()
        return true
    }

    private fun recordReminder(release: Release, notified: Boolean) {
        val now = clock()
        save(prefs.value.copy(lastCheck = now, reminded = release.version, remindedAt = now, notified = notified))
    }

    private suspend fun perform(message: String, block: suspend () -> UpdateDialog) {
        val result = try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure(e, message)
        }
        // 阻塞式网络读取可能在取消后才以 IOException 结束，不能覆盖下一次操作。
        currentCoroutineContext().ensureActive()
        state.value = result
    }

    private fun failure(e: Exception, fallback: String) =
        UpdateDialog.Failure((e as? UpdateFailure)?.message ?: fallback)
}
