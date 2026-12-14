package io.github.wordbar.overlay

import android.app.AppOpsManager
import android.app.ForegroundServiceStartNotAllowedException
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.wordbar.R
import io.github.wordbar.WordBarApplication
import io.github.wordbar.di.AppContainer
import io.github.wordbar.engine.ReadingCycle
import io.github.wordbar.engine.ReadingFrame
import io.github.wordbar.engine.ReadingProgress
import io.github.wordbar.engine.WordPlaybackCoordinator
import io.github.wordbar.model.DisplaySettings
import io.github.wordbar.model.ListeningProgress
import io.github.wordbar.model.PlaybackSnapshot
import io.github.wordbar.overlay.ui.OverlayRoot
import io.github.wordbar.ui.MainActivity
import io.github.wordbar.ui.ResumeOverlayActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal val OverlayDisplayMode.countsAsStudy: Boolean
    get() = this == OverlayDisplayMode.BAR || this == OverlayDisplayMode.EXPANDED

internal val OverlayDisplayMode.holdsReading: Boolean
    get() = this != OverlayDisplayMode.BAR

private val PlaybackSnapshot.playing: Boolean
    get() = hasStudyWord && !isPaused

class OverlayWordService : Service() {

    private data class ScreenState(val interactive: Boolean, val locked: Boolean)

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var app: WordBarApplication
    private lateinit var container: AppContainer
    private lateinit var coordinator: WordPlaybackCoordinator
    private lateinit var windowController: OverlayWindowController

    private val overlayModeFlow = MutableStateFlow(OverlayDisplayMode.BAR)
    // 贴边按钮暂时代替单词时，保留当前词的手动揭晓状态。
    private val revealedWord = mutableStateOf<Pair<Long, MeaningReveal>?>(null)
    private val dockSideState = mutableStateOf(DockSide.RIGHT)
    private val screenState = MutableStateFlow(ScreenState(interactive = true, locked = false))
    private val mediaSilent = MutableStateFlow(false)
    private val attaching = MutableStateFlow(false)
    private var attachFailed = false
    private val temporarilyHidden = MutableStateFlow(false)
    private val overlayPermission = MutableStateFlow(false)
    private val overlayVisibleFlow = MutableStateFlow(false)

    private val appOps by lazy { getSystemService(AppOpsManager::class.java) }
    private val permissionListener = AppOpsManager.OnOpChangedListener { _, _ ->
        serviceScope.launch { overlayPermission.value = Settings.canDrawOverlays(this@OverlayWordService) }
    }

    private var listeningSession: ListeningSession? = null
    private var initialized = false
    private var starting = false
    private var startJob: Job? = null
    private var pauseOnStart = false
    private var notificationContent: ListeningNotification? = null
    private val audioManager by lazy { getSystemService(AudioManager::class.java) }
    private val powerManager by lazy { getSystemService(PowerManager::class.java) }
    private val keyguardManager by lazy { getSystemService(KeyguardManager::class.java) }
    private val listeningLock by lazy {
        powerManager?.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK, "WordBar:Listening",
        )?.apply { setReferenceCounted(false) }
    }

    private val studyTimerAccumulator = StudyTimerAccumulator()
    private val listeningTime = ListeningTime()
    private var stateObserversJob: Job? = null
    private var autoDockedByLandscape = false
    private var screenReceiver: ScreenStateReceiver? = null

    override fun onBind(intent: Intent?): IBinder? = null

    private fun refreshScreenState() {
        screenState.value = ScreenState(
            interactive = powerManager?.isInteractive == true,
            locked = keyguardManager?.isKeyguardLocked != false,
        )
    }

    override fun onCreate() {
        super.onCreate()
        app = application as WordBarApplication
        container = app.container
        coordinator = container.coordinator
        windowController = OverlayWindowController(this) {
            collapseToBar()
        }

        refreshScreenState()
        overlayPermission.value = Settings.canDrawOverlays(this)
        appOps?.startWatchingMode(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, packageName, permissionListener)

        screenReceiver = ScreenStateReceiver(::refreshScreenState).also { receiver ->
            // 部分设备由独立 UID 的 SystemUI 发送 USER_PRESENT。这里只订阅三种受保护的系统广播。
            ContextCompat.registerReceiver(
                this,
                receiver,
                ScreenStateReceiver.createIntentFilter(),
                ContextCompat.RECEIVER_EXPORTED,
            )
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action != ACTION_START) {
            if (action != null && (initialized || starting)) handleCommand(action) else stopSelf()
            return START_NOT_STICKY
        }
        if (initialized || starting) return START_NOT_STICKY

        starting = true
        if (!startForegroundSafely(ListeningNotification(pauseOnStart))) {
            stopSelf()
            return START_NOT_STICKY
        }
        startJob = serviceScope.launch {
            coordinator.ensureInitialized()
            currentCoroutineContext().ensureActive()
            coordinator.setOverlayRunning(true)
            coordinator.setPaused(pauseOnStart)
            initialized = true
            starting = false
            observeStateUpdates()
        }
        return START_NOT_STICKY
    }

    private fun handleCommand(action: String) {
        if (action == ACTION_STOP) {
            startJob?.cancel()
            stopSelf()
            return
        }
        if (!initialized) {
            when (action) {
                ACTION_PLAY -> pauseOnStart = false
                ACTION_PAUSE -> pauseOnStart = true
                ACTION_TOGGLE_PAUSE -> pauseOnStart = !pauseOnStart
            }
            return
        }
        if (overlayModeFlow.value == OverlayDisplayMode.EDGE_DOCKED &&
            (action == ACTION_PLAY || action == ACTION_TOGGLE_PAUSE)) {
            restoreFromDock()
            coordinator.setPaused(false)
            return
        }
        when (action) {
            ACTION_PLAY -> coordinator.setPaused(false)
            ACTION_PAUSE -> coordinator.setPaused(true)
            ACTION_TOGGLE_PAUSE -> coordinator.togglePaused()
            ACTION_PREVIOUS -> serviceScope.launch { coordinator.prevWord() }
            ACTION_NEXT_WORD -> serviceScope.launch {
                coordinator.nextWord(allowAutoSpeak = false, syncWidgetImmediately = true, requireHeard = true)
            }
            ACTION_SPEAK -> coordinator.speakCurrent()
        }
    }

    private suspend fun setOverlayVisible(visible: Boolean) {
        if (!visible) {
            attachFailed = false
            overlayVisibleFlow.value = false
            windowController.detach()
            // 锁屏时已经贴边暂停的单词应继续暂停。
            if (overlayModeFlow.value != OverlayDisplayMode.EDGE_DOCKED || app.isInForeground.value) {
                overlayModeFlow.value = OverlayDisplayMode.BAR
                autoDockedByLandscape = false
            }
            return
        }
        if (windowController.isAttached) return
        attachFailed = false
        try {
            for (wait in listOf(0L, 250L, 750L)) {
                delay(wait)
                if (!Settings.canDrawOverlays(this)) {
                    overlayPermission.value = false
                    return
                }
                try {
                    attachOverlayWindow()
                    overlayVisibleFlow.value = windowController.isAttached
                    return
                } catch (error: RuntimeException) {
                    if (error !is WindowManager.BadTokenException &&
                        error !is WindowManager.InvalidDisplayException && error !is SecurityException) throw error
                    attaching.value = true
                    Log.w("WordBar", "Unable to attach floating bar", error)
                }
            }
            attachFailed = true
            Toast.makeText(this, "悬浮条显示失败，请检查悬浮窗权限后重试", Toast.LENGTH_LONG).show()
        } finally {
            attaching.value = false
        }
    }

    private fun attachOverlayWindow() {
        val cfg = coordinator.settings.value
        windowController.attach(
            initialXFraction = cfg.overlayXFraction,
            initialYPx = cfg.overlayYPx,
            widthFraction = cfg.barWidthFraction,
        ) { panelOnly ->
            val snap by coordinator.snapshot.collectAsState()
            val settings by coordinator.settings.collectAsState()
            val muted by container.speechEngine.muted.collectAsState()
            val overlayMode by overlayModeFlow.collectAsState()
            val overlayVisible by overlayVisibleFlow.collectAsState()
            val frame by container.readingProgress.collectAsState()

            OverlayRoot(
                panelOnly = panelOnly,
                snapshot = snap,
                progress = frame?.takeIf { it.revision == snap.revision }?.progress ?: ReadingProgress(),
                settings = settings,
                mode = overlayMode,
                dockSide = dockSideState.value,
                onBarMeasured = windowController::onBarMeasured,
                onClose = { stopSelf() },
                onHide = { temporarilyHidden.value = true },
                revealed = revealedWord.value == (snap.revision to settings.reveal),
                onReveal = {
                    revealedWord.value = snap.revision to settings.reveal
                    container.revealWindow.reveal(snap.revision)
                },
                isScreenInteractive = overlayVisible,
                onTapBar = {
                    if (overlayModeFlow.value == OverlayDisplayMode.QUICK_MENU) {
                        collapseToBar()
                        return@OverlayRoot
                    }
                    if (settings.tapToSpeak && overlayModeFlow.value == OverlayDisplayMode.BAR) {
                        coordinator.speakCurrent()
                    }
                    if (overlayModeFlow.value == OverlayDisplayMode.EXPANDED) {
                        collapseToBar()
                    } else {
                        expandCard()
                    }
                },
                onLongPressBar = {
                    if (overlayModeFlow.value != OverlayDisplayMode.QUICK_MENU) openQuickMenu()
                },
                onChange = { transform ->
                    serviceScope.launch { coordinator.updateSettings(transform) }
                },
                onSwipeNext = {
                    serviceScope.launch {
                        coordinator.nextWord(recordStudyProgress = true, allowAutoSpeak = true, syncWidgetImmediately = true)
                    }
                },
                onSwipePrev = { serviceScope.launch { coordinator.prevWord() } },
                onDragStart = windowController::beginGesture,
                onReadRawTouch = { windowController.currentRawTouch() },
                onDragTo = windowController::dragTo,
                onDragEnd = {
                    val (xFrac, yPx, docked) = windowController.finishDrag()
                    if (docked != null) {
                        autoDockedByLandscape = false
                        dockSideState.value = docked
                        overlayModeFlow.value = OverlayDisplayMode.EDGE_DOCKED
                    }
                    serviceScope.launch {
                        coordinator.updateSettings { cur ->
                            cur.copy(overlayXFraction = xFrac, overlayYPx = yPx)
                        }
                    }
                },
                onTapRestoreFromDock = ::restoreFromDock,
                onPrev = { serviceScope.launch { coordinator.prevWord() } },
                onTogglePause = { coordinator.togglePaused() },
                onNext = {
                    serviceScope.launch {
                        coordinator.nextWord(recordStudyProgress = true, allowAutoSpeak = true, syncWidgetImmediately = true)
                    }
                },
                onSpeak = { accent -> coordinator.speakCurrent(accentOverride = accent) },
                onSpeakText = { text -> coordinator.speakText(text) },
                onToggleFavorite = {
                    val w = snap.currentWord?.wordLower ?: return@OverlayRoot
                    serviceScope.launch { coordinator.toggleFavorite(w) }
                },
                onOpenSettings = { openSettingsScreen() },
                muted = muted,
                onToggleMute = {
                    container.speechEngine.setMuted(!muted)
                    if (!muted) coordinator.setPaused(false)
                    collapseToBar()
                },
                onToastConsumed = { coordinator.clearToast() },
            )
        }

        if (overlayModeFlow.value == OverlayDisplayMode.EDGE_DOCKED && !autoDockedByLandscape) {
            windowController.setMode(OverlayDisplayMode.EDGE_DOCKED, dockSideState.value)
        } else if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE && cfg.autoDockLandscape) {
            autoDockedByLandscape = true
            windowController.setMode(OverlayDisplayMode.EDGE_DOCKED, dockSideState.value)
            overlayModeFlow.value = OverlayDisplayMode.EDGE_DOCKED
        } else {
            autoDockedByLandscape = false
            overlayModeFlow.value = OverlayDisplayMode.BAR
        }
    }

    private fun observeStateUpdates() {
        val environment = combine(app.isInForeground, screenState, overlayPermission) { foreground, screen, permission ->
            PlaybackEnvironment(foreground, screen.interactive, screen.locked, permission)
        }
        stateObserversJob?.cancel()
        stateObserversJob = serviceScope.launch {
            launch {
                app.isInForeground.collect { foreground ->
                    refreshScreenState()
                    if (foreground) {
                        temporarilyHidden.value = false
                        if (!windowController.isAttached) overlayModeFlow.value = OverlayDisplayMode.BAR
                    }
                    overlayPermission.value = Settings.canDrawOverlays(this@OverlayWordService)
                }
            }
            launch {
                combine(environment, coordinator.snapshot, coordinator.settings, coordinator.restoring, temporarilyHidden) {
                        where, snap, settings, restoring, hidden ->
                    where.showsOverlay(settings.backgroundListening || hidden, snap.hasStudyWord && !restoring)
                }.distinctUntilChanged().collectLatest(::setOverlayVisible)
            }
            launch {
                combine(coordinator.snapshot, container.preview.active, coordinator.restoring, coordinator.settings,
                    container.speechEngine.muted) { snap, preview, restoring, settings, muted ->
                    (snap.playing && !preview && !restoring) to (settings.autoSpeak && !muted)
                }.distinctUntilChanged().collectLatest { (playing, autoSpeak) ->
                    if (playing) monitorAudio(autoSpeak)
                }
            }
            launch { observeReading() }
            launch {
                combine(coordinator.snapshot, overlayModeFlow) { snapshot, mode ->
                    snapshot.listeningNotification(mode)
                }.distinctUntilChanged().collect(::updateNotification)
            }
            launch {
                coordinator.settings
                    .map { it.barWidthFraction }
                    .distinctUntilChanged()
                    .collectLatest { frac ->
                        windowController.updateWidthFraction(frac)
                    }
            }
            launch {
                val visuallyActive = combine(environment, overlayVisibleFlow, overlayModeFlow, coordinator.snapshot) {
                        where, visible, mode, snap ->
                    snap.playing && tracksVisibleStudy(where, visible, mode)
                }
                // 改为另一词书或播放列表计时前，先结清原统计范围内的时长。
                coordinator.snapshot.map { it.studyBook }.distinctUntilChanged().collectLatest { book ->
                    studyTimerAccumulator.observeAndTrack(
                        activeFlow = combine(visuallyActive, container.preview.active, coordinator.restoring) {
                                active, preview, restoring -> active && !preview && !restoring
                        },
                        flushScope = container.appScope,
                        restoring = { coordinator.restoring.value },
                        onFlush = { deltaSeconds, dateKey ->
                            runCatching { coordinator.addStudySeconds(deltaSeconds, dateKey, book) }
                        },
                    )
                }
            }
        }
    }

    private val PlaybackSnapshot.studyBook: String?
        get() = dictKey.takeIf { playlistTitle == null }

    private fun playbackEnvironment(): PlaybackEnvironment = screenState.value.let { screen ->
        PlaybackEnvironment(app.isInForeground.value, screen.interactive, screen.locked, overlayPermission.value)
    }

    private fun tracksVisibleStudy(where: PlaybackEnvironment, visible: Boolean, mode: OverlayDisplayMode): Boolean =
        mode != OverlayDisplayMode.EDGE_DOCKED && !where.inBackground(visible && mode.countsAsStudy)

    private fun tracksVisibleStudy(): Boolean =
        tracksVisibleStudy(playbackEnvironment(), overlayVisibleFlow.value, overlayModeFlow.value)

    private fun volumeMuted(): Boolean =
        audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) == 0

    private fun speechEnabled() = !container.speechEngine.muted.value && coordinator.settings.value.autoSpeak

    // 将可见单词交给悬浮窗显示时，避免短暂进入暂停状态。
    private fun playbackOutput(zeroVolume: Boolean): PlaybackOutput {
        val where = playbackEnvironment()
        val requested = where.showsOverlay(
            coordinator.settings.value.backgroundListening || temporarilyHidden.value,
            coordinator.snapshot.value.hasStudyWord,
        )
        return where.output(requested && !attachFailed, speechEnabled(), zeroVolume, overlayModeFlow.value)
    }

    // 只在播放期间采样媒体音量，静音时按可见时长计时。
    private suspend fun monitorAudio(autoSpeak: Boolean) {
        refreshScreenState()
        val lock = listeningLock
        try {
            while (currentCoroutineContext().isActive) {
                mediaSilent.value = autoSpeak && volumeMuted()
                when (playbackOutput(mediaSilent.value)) {
                    PlaybackOutput.PAUSE -> {
                        coordinator.setPaused(true)
                        break
                    }
                    PlaybackOutput.AUDIO, PlaybackOutput.TIMER -> if (lock?.isHeld == false) lock.acquire(10 * 60_000L)
                    PlaybackOutput.VISIBLE -> if (lock?.isHeld == true) lock.release()
                }
                delay(500L)
            }
        } finally {
            if (lock?.isHeld == true) lock.release()
        }
    }

    // 切词或改变朗读参数才重建轮次。暂时展开面板只挂起播放，保留当前步骤和剩余间隔。
    private suspend fun observeReading() {
        val speech = container.speechEngine
        val panelHold = combine(overlayModeFlow, attaching) { mode, pending ->
            container.revealWindow.setDocked(mode == OverlayDisplayMode.EDGE_DOCKED)
            mode.holdsReading || pending
        }.distinctUntilChanged()
        // 仅改变展示方式时，沿用当前协程、朗读游标和倒计时。
        val playback = combine(coordinator.settings, mediaSilent, speech.muted) { settings, silent, muted ->
            settings.forSession(muted).forPlayback().let { if (silent) it.copy(autoSpeak = false) else it }
        }.distinctUntilChanged()
        var previous: Pair<Long, DisplaySettings>? = null
        var cycle: ReadingCycle? = null
        combine(coordinator.snapshot, playback, panelHold, container.preview.active, coordinator.restoring) {
                snap, cfg, holding, preview, restoring ->
            val ready = snap.playing && !holding && !preview && !restoring
            Triple(snap.revision to cfg, snap.currentWord, ready)
        }.distinctUntilChanged().collectLatest { (key, word, active) ->
            val (revision, cfg) = key
            if (previous != key) {
                if (previous?.second?.reveal != cfg.reveal) revealedWord.value = null
                previous = key
                cycle = null
                container.readingProgress.value = null
            }
            if (!active) {
                if ((coordinator.snapshot.value.isPaused || overlayModeFlow.value == OverlayDisplayMode.EDGE_DOCKED)
                    && !container.preview.active.value) speech.stop()
                return@collectLatest
            }
            val current = cycle ?: word?.let { ReadingCycle(it, cfg).also { created -> cycle = created } }
                ?: return@collectLatest
            // 音量变化会替换当前朗读轮次。旧轮次必须用自己的配置判断能否计时，
            // 避免音量刚恢复时，旧的无声轮次把新朗读误判为失败并暂停。
            fun output() = playbackOutput(zeroVolume = !cfg.autoSpeak)
            if (output() == PlaybackOutput.PAUSE) {
                coordinator.setPaused(true)
                return@collectLatest
            }
            fun checkReading() {
                if (!coordinator.isCurrentReading(revision) || coordinator.snapshot.value.isPaused) {
                    throw CancellationException("Reading interrupted")
                }
            }
            val advance = container.preview.withSpeaker {
                current.run({ container.readingProgress.value = ReadingFrame(revision, it) }, { output().requiresSpeech }) { step ->
                    checkReading()
                    val book = coordinator.snapshot.value.studyBook
                    val date = java.time.LocalDate.now().toString()
                    val audible = !volumeMuted()
                    // 发声前后都检查可见性，减少后台听词与屏幕学习重复计时的机会。
                    val backgroundSpeech = !tracksVisibleStudy()
                    val duration = speech.playMeasured(
                        step.textFor(overlayVisibleFlow.value), cfg.accent, cfg.duckAudio,
                        if (step.letter != null) cfg.spellingRate else cfg.speechRate,
                        step.chinese,
                    )
                    checkReading()
                    if (duration != null && audible && !volumeMuted()) {
                        coordinator.heard(revision)
                        if (backgroundSpeech && !tracksVisibleStudy()) {
                            val seconds = listeningTime.finish(book, duration, true)
                            if (seconds > 0) container.appScope.launch {
                                runCatching { coordinator.addStudySeconds(seconds, date, book) }
                            }
                        }
                    }
                    duration != null
                }
            }
            if (overlayModeFlow.value.holdsReading) return@collectLatest
            if (current.manualCompleted) {
                if (coordinator.snapshot.value.listeningProgress == ListeningProgress.HEARD) {
                    cycle = null
                    coordinator.heard(revision, manualEnd = true)
                }
                return@collectLatest
            }
            if (output().requiresSpeech && !advance) {
                coordinator.setPaused(true)
                return@collectLatest
            }
            if (advance) {
                container.revealWindow.awaitReadingTime(revision)
                val target = output()
                if (target == PlaybackOutput.PAUSE || (current.silent && target.requiresSpeech)) {
                    coordinator.setPaused(true)
                    return@collectLatest
                }
                coordinator.nextWord(
                    recordStudyProgress = target.creditAllowed,
                    requireHeard = target != PlaybackOutput.VISIBLE,
                    syncWidgetImmediately = false,
                    expectedRevision = revision,
                    canAutoAdvance = {
                        !coordinator.restoring.value && !container.preview.active.value &&
                            cfg == coordinator.settings.value.forSession(speech.muted.value).forPlayback()
                                .copy(autoSpeak = speechEnabled() && !volumeMuted()) &&
                            !overlayModeFlow.value.holdsReading && !attaching.value &&
                            (!output().requiresSpeech || !current.silent)
                    },
                )
            }
        }
    }

    private fun restoreFromDock() {
        autoDockedByLandscape = false
        collapseToBar()
    }

    private fun openQuickMenu() {
        windowController.setMode(OverlayDisplayMode.QUICK_MENU)
        overlayModeFlow.value = OverlayDisplayMode.QUICK_MENU
    }

    private fun expandCard() {
        windowController.setMode(OverlayDisplayMode.EXPANDED)
        overlayModeFlow.value = OverlayDisplayMode.EXPANDED
    }

    private fun collapseToBar() {
        if (overlayModeFlow.value == OverlayDisplayMode.BAR) return
        windowController.setMode(OverlayDisplayMode.BAR)
        overlayModeFlow.value = OverlayDisplayMode.BAR
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!windowController.isAttached) return
        val cfg = coordinator.settings.value
        val isLandscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
        if (isLandscape && cfg.autoDockLandscape && overlayModeFlow.value != OverlayDisplayMode.EDGE_DOCKED) {
            autoDockedByLandscape = true
            windowController.setMode(OverlayDisplayMode.EDGE_DOCKED, dockSideState.value)
            overlayModeFlow.value = OverlayDisplayMode.EDGE_DOCKED
        } else if (!isLandscape && autoDockedByLandscape && overlayModeFlow.value == OverlayDisplayMode.EDGE_DOCKED) {
            autoDockedByLandscape = false
            windowController.setMode(OverlayDisplayMode.BAR)
            overlayModeFlow.value = OverlayDisplayMode.BAR
        } else {
            windowController.reclampForDisplayChange()
        }
    }

    override fun onDestroy() {
        initialized = false
        listeningSession?.release()
        listeningSession = null
        screenReceiver?.let { runCatching { unregisterReceiver(it) } }
        screenReceiver = null
        appOps?.stopWatchingMode(permissionListener)
        windowController.detach()
        stateObserversJob?.cancel()
        container.readingProgress.value = null
        container.revealWindow.setDocked(false)
        if (!container.preview.active.value) container.speechEngine.stop()
        coordinator.setOverlayRunning(false)
        container.speechEngine.setMuted(false)
        container.appScope.launch {
            runCatching { coordinator.restoreBookAfterPlaylistStops() }
            container.widgetSyncBridge.requestSync(urgent = true)
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun openSettingsScreen() {
        collapseToBar()
        val intent = Intent(this, MainActivity::class.java).apply {
            action = MainActivity.ACTION_OPEN_SETTINGS
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        runCatching { startActivity(intent) }
    }

    private fun startForegroundSafely(content: ListeningNotification): Boolean {
        return try {
            val notification = buildNotification(content)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            notificationContent = content
            getSystemService(NotificationManager::class.java)?.cancel(REMINDER_NOTIFICATION_ID)
            true
        } catch (e: Exception) {
            postResumeReminderNotification(this)
            false
        }
    }

    private fun updateNotification(content: ListeningNotification) {
        if (notificationContent == content) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.notify(NOTIFICATION_ID, buildNotification(content))
        notificationContent = content
    }

    private fun buildNotification(content: ListeningNotification): Notification {
        val open = Intent(this, MainActivity::class.java).apply {
            action = MainActivity.ACTION_OPEN_PLAYER
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val openIntent = PendingIntent.getActivity(this, 10, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val session = listeningSession ?: ListeningSession(this, ::handleCommand, ::serviceActionPendingIntent)
            .also { listeningSession = it }
        return session.notification(content, openIntent)
    }

    private fun serviceActionPendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, OverlayWordService::class.java).setAction(action)
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        const val NOTIFICATION_ID = 1001
        const val REMINDER_NOTIFICATION_ID = 1002

        const val ACTION_START = "io.github.wordbar.ACTION_START"
        const val ACTION_STOP = "io.github.wordbar.ACTION_STOP"
        const val ACTION_TOGGLE_PAUSE = "io.github.wordbar.ACTION_TOGGLE_PAUSE"
        const val ACTION_NEXT_WORD = "io.github.wordbar.ACTION_NEXT_WORD"
        const val ACTION_SPEAK = "io.github.wordbar.ACTION_SPEAK"

        const val ACTION_PLAY = "io.github.wordbar.PLAY"
        const val ACTION_PAUSE = "io.github.wordbar.PAUSE"
        const val ACTION_PREVIOUS = "io.github.wordbar.PREVIOUS"
        fun startSafely(context: Context): Boolean {
            val intent = Intent(context, OverlayWordService::class.java).setAction(ACTION_START)
            return try {
                ContextCompat.startForegroundService(context, intent)
                true
            } catch (e: Exception) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && e is ForegroundServiceStartNotAllowedException) {
                    postResumeReminderNotification(context)
                }
                false
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, OverlayWordService::class.java).setAction(ACTION_STOP)
            context.stopService(intent)
        }

        fun postResumeReminderNotification(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            val resumeIntent = Intent(context, ResumeOverlayActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            val pi = PendingIntent.getActivity(
                context,
                20,
                resumeIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notif = NotificationCompat.Builder(context, WordBarApplication.CHANNEL_REMINDER)
                .setSmallIcon(R.drawable.ic_stat_wordbar)
                .setContentTitle("恢复背单词")
                .setContentText("轻点继续上次的学习方式")
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build()
            nm.notify(REMINDER_NOTIFICATION_ID, notif)
        }
    }
}
