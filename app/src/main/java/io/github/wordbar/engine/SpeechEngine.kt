package io.github.wordbar.engine

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import io.github.wordbar.model.Accent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import java.util.Locale

enum class TtsAvailability {
    INITIALIZING,
    READY,
    MISSING_ENGLISH_VOICE,
    UNAVAILABLE,
}

interface SpeechEngine {
    val muted: StateFlow<Boolean>
    val availability: StateFlow<TtsAvailability>
    fun speak(text: String, accent: Accent, duckAudio: Boolean, speechRate: Float = 0.92f)
    suspend fun speakAndWait(
        text: String,
        accent: Accent,
        duckAudio: Boolean,
        speechRate: Float,
        chinese: Boolean,
    ): Boolean
    fun stop()
    fun release()
}

private fun englishLocales(accent: Accent) = if (accent == Accent.UK) {
    listOf(Locale.UK, Locale.US, Locale.ENGLISH)
} else {
    listOf(Locale.US, Locale.UK, Locale.ENGLISH)
}

internal fun selectSpeechLanguage(
    accent: Accent,
    chinese: Boolean,
    availability: MutableStateFlow<TtsAvailability>,
    setLanguage: (Locale) -> Int,
): Boolean {
    val locales = if (chinese) listOf(Locale.SIMPLIFIED_CHINESE, Locale.CHINESE) else englishLocales(accent)
    if (locales.any { setLanguage(it) >= TextToSpeech.LANG_AVAILABLE }) return true
    if (!chinese) availability.value = TtsAvailability.MISSING_ENGLISH_VOICE
    return false
}

/** 同一次请求负责等待语音引擎初始化和接收最终的发音回调。 */
internal class SpeechRequests(
    private val lock: Any,
    private val tapScope: CoroutineScope,
    private val interrupt: (resetEngine: Boolean) -> Unit,
) {
    class Request(val id: String, val waiting: Boolean) {
        val submitted = CompletableDeferred<Unit>()
        val completed = CompletableDeferred<Boolean>()
        var interruptedByTap = false
        var startedAtMs: Long? = null
        var playedMs = 0L
    }

    private val sessionMute = MutableStateFlow(false)
    val muted = sessionMute.asStateFlow()

    fun setMuted(enabled: Boolean) = synchronized(lock) {
        sessionMute.value = enabled
        if (enabled) stop()
    }

    private var counter = 0L
    private var stopGeneration = 0L
    var active: Request? = null
        private set

    fun canRecheck(initializing: Boolean): Boolean = !initializing && active == null

    // 所有状态变更共用引擎锁，包括协程取消后的清理。
    fun begin(waiting: Boolean = true): Request {
        if (!waiting) active?.interruptedByTap = true
        interruptActive()
        val request = Request("wb_${++counter}", waiting)
        active = request
        // 点读的调用方不会等待初始化或朗读结束。
        // 因此点读也需要设置超时，并在清理前核对请求标识。
        if (!waiting) tapScope.launch { await(request) }
        return request
    }

    // 一次请求失败后、重试前，用户可能已经切换了单词。
    // 此时系统没有正在发声的请求可供取消。
    fun stop() {
        stopGeneration++
        interruptActive()
    }

    fun interruptActive(resetEngine: Boolean = false) {
        val previous = active ?: return
        interrupt(resetEngine)
        finish(previous.id, false)
    }

    fun finish(id: String?, success: Boolean) {
        val current = active ?: return
        if (current.id != id) return
        active = null
        current.completed.complete(success)
        current.submitted.complete(Unit)
    }

    suspend fun read(retryOnce: Boolean = false, submit: () -> Request?): Boolean {
        val generation = synchronized(lock) { stopGeneration }
        var canRetry = retryOnce
        while (true) {
            currentCoroutineContext().ensureActive()
            val request = synchronized(lock) {
                if (muted.value || generation != stopGeneration) return false
                active?.takeUnless { it.waiting } ?: submit()
            }
            if (request != null && !request.waiting) {
                // 单独点读会接管语音输出。
                // 取消自动朗读轮次时要保留这次独立的点读。
                if (withTimeoutOrNull(35_000L) { request.completed.await() } == null) return false
                continue
            }
            if (request != null && await(request)) return true
            if (request?.interruptedByTap == true) {
                // 等替代请求提交完毕，再重试同一个字母。
                yield()
                continue
            }
            if (!canRetry) return false
            canRetry = false
            // 给正在重启的系统语音服务留出短暂且可取消的等待时间。
            delay(300L)
        }
    }

    suspend fun await(request: Request): Boolean {
        var timedOut = false
        try {
            timedOut = withTimeoutOrNull(5_000L) { request.submitted.await() } == null
            if (timedOut) return false
            val result = withTimeoutOrNull(30_000L) { request.completed.await() }
            timedOut = result == null
            return result ?: false
        } finally {
            synchronized(lock) {
                if (active === request) interruptActive(resetEngine = timedOut)
            }
        }
    }
}

class AndroidSpeechEngine(
    context: Context,
) : SpeechEngine {

    private data class PendingSpeak(
        val text: String,
        val accent: Accent,
        val duckAudio: Boolean,
        val speechRate: Float,
        val chinese: Boolean,
    )

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val _availability = MutableStateFlow(TtsAvailability.INITIALIZING)
    override val availability: StateFlow<TtsAvailability> = _availability.asStateFlow()

    @Volatile
    private var tts: TextToSpeech? = null
    @Volatile
    private var initialized = false
    @Volatile
    private var pendingSpeak: PendingSpeak? = null
    @Volatile
    private var currentFocusRequest: AudioFocusRequest? = null
    private val requests = SpeechRequests(this, CoroutineScope(Dispatchers.Main)) { resetEngine ->
        pendingSpeak = null
        abandonFocus()
        if (resetEngine) failInit() else runCatching { tts?.stop() }
    }

    override val muted get() = requests.muted
    internal fun setMuted(enabled: Boolean) = requests.setMuted(enabled)

    private fun buildAudioAttributes(): AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val mainHandler = Handler(Looper.getMainLooper())
    private val releaseFocus = Runnable {
        synchronized(this) {
            if (requests.active == null) abandonFocus()
        }
    }

    @Synchronized
    private fun ensureInit() {
        if (tts != null) return
        _availability.value = TtsAvailability.INITIALIZING
        runCatching {
            // 部分引擎在构造期间就报告失败，需等实例赋值后再处理，
            // 并忽略重试前旧引擎发来的回调。
            lateinit var created: TextToSpeech
            created = TextToSpeech(appContext) { status ->
                mainHandler.post {
                    synchronized(this) {
                        if (tts === created) onTtsInitialized(created, status)
                    }
                }
            }
            tts = created
        }.onFailure { failInit() }
    }

    private fun failInit() {
        initialized = false
        pendingSpeak = null
        val failed = tts
        tts = null
        runCatching { failed?.shutdown() }
        _availability.value = TtsAvailability.UNAVAILABLE
        requests.finish(requests.active?.id, false)
    }

    private fun onTtsInitialized(engine: TextToSpeech, status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            failInit()
            return
        }
        initialized = true
        runCatching { engine.setAudioAttributes(buildAudioAttributes()) }
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                val started = android.os.SystemClock.elapsedRealtime()
                mainHandler.post {
                    synchronized(this@AndroidSpeechEngine) {
                        requests.active?.takeIf { it.id == utteranceId }?.startedAtMs = started
                    }
                }
            }
            override fun onDone(utteranceId: String?) {
                onFinished(utteranceId, true)
            }
            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                onFinished(utteranceId, false)
            }
            @Suppress("OVERRIDE_DEPRECATION")
            override fun onError(utteranceId: String?) {
                onFinished(utteranceId, false)
            }
            override fun onError(utteranceId: String?, errorCode: Int) {
                onFinished(utteranceId, false)
            }
        })
        val hasEnglish = evaluateEnglishVoice(engine)
        val pending = pendingSpeak
        pendingSpeak = null
        if (!hasEnglish) requests.finish(requests.active?.id, false)
        else if (pending != null) speakInternal(engine, pending)
    }

    private fun evaluateEnglishVoice(engine: TextToSpeech): Boolean {
        val hasEnglish = runCatching {
            englishLocales(Accent.US).any { engine.isLanguageAvailable(it) >= TextToSpeech.LANG_AVAILABLE }
        }.getOrElse {
            failInit()
            return false
        }
        _availability.value = if (hasEnglish) TtsAvailability.READY else TtsAvailability.MISSING_ENGLISH_VOICE
        return hasEnglish
    }

    @Synchronized
    fun recheckAvailability() {
        val initializing = _availability.value == TtsAvailability.INITIALIZING && tts != null
        if (!requests.canRecheck(initializing)) return
        // 系统可能已安装语音数据或切换了默认引擎。
        release()
        ensureInit()
    }

    override fun speak(text: String, accent: Accent, duckAudio: Boolean, speechRate: Float) {
        submit(PendingSpeak(text.trim(), accent, duckAudio, speechRate, chinese = false), waiting = false)
    }

    override suspend fun speakAndWait(
        text: String,
        accent: Accent,
        duckAudio: Boolean,
        speechRate: Float,
        chinese: Boolean,
    ): Boolean = playMeasured(text, accent, duckAudio, speechRate, chinese) != null

    // 失败、超时和取消的请求都不计入听词时长。
    internal suspend fun playMeasured(
        text: String, accent: Accent, duckAudio: Boolean, speechRate: Float, chinese: Boolean,
    ): Long? {
        val speech = PendingSpeak(text.trim(), accent, duckAudio, speechRate, chinese)
        var owner: SpeechRequests.Request? = null
        val completed = requests.read(retryOnce = !chinese) {
            submit(speech, waiting = true).also { owner = it }
        }
        return if (completed) owner?.playedMs else null
    }

    @Synchronized
    private fun submit(speech: PendingSpeak, waiting: Boolean): SpeechRequests.Request? {
        if (muted.value || speech.text.isEmpty()) return null
        // 系统回收语音服务后，旧对象仍非空，setLanguage 也可能误报为缺少英文语音。
        // 下一次请求重新绑定，避免整个进程一直复用已断开的连接。
        if (initialized && _availability.value != TtsAvailability.READY) failInit()
        ensureInit()
        val engine = tts ?: return null
        val request = requests.begin(waiting)
        if (!initialized) {
            pendingSpeak = speech
        } else {
            speakInternal(engine, speech)
        }
        return request
    }

    // 请求标识用于关联异步回调，过期回调不能结束后来接管语音引擎的请求。
    private fun speakInternal(engine: TextToSpeech, speech: PendingSpeak) {
        val request = requests.active ?: return
        runCatching {
            if (!selectSpeechLanguage(speech.accent, speech.chinese, _availability, engine::setLanguage)) {
                requests.interruptActive()
                return
            }
            engine.setSpeechRate(speech.speechRate.coerceIn(0.60f, 1.40f))
            mainHandler.removeCallbacks(releaseFocus)
            if (speech.duckAudio) requestDuckFocus() else abandonFocus()
            if (engine.speak(speech.text, TextToSpeech.QUEUE_FLUSH, null, request.id) == TextToSpeech.SUCCESS) {
                request.submitted.complete(Unit)
                return
            }
        }
        if (!speech.chinese) _availability.value = TtsAvailability.UNAVAILABLE
        requests.interruptActive()
    }

    private fun requestDuckFocus() {
        val am = audioManager ?: return
        synchronized(this) {
            if (currentFocusRequest != null) return
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(buildAudioAttributes())
                .setAcceptsDelayedFocusGain(false)
                .setWillPauseWhenDucked(false)
                .build()
            if (am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) currentFocusRequest = req
        }
    }

    private fun onFinished(utteranceId: String?, success: Boolean) {
        val ended = android.os.SystemClock.elapsedRealtime()
        // 清空队列、停止或释放引擎后，仍可能收到迟到的 Binder 回调。
        mainHandler.post {
            synchronized(this) {
                val request = requests.active ?: return@post
                if (request.id != utteranceId) return@post
                if (success) request.startedAtMs?.let { request.playedMs = (ended - it).coerceAtLeast(0L) }
                if (success && request.waiting && currentFocusRequest != null) {
                    // 避免拼读相邻字母时反复压低和恢复其他音频的音量。
                    mainHandler.postDelayed(releaseFocus, 350L)
                } else {
                    abandonFocus()
                }
                requests.finish(utteranceId, success)
            }
        }
    }

    private fun abandonFocus() {
        synchronized(this) {
            val req = currentFocusRequest ?: return
            currentFocusRequest = null
            runCatching { audioManager?.abandonAudioFocusRequest(req) }
        }
    }

    @Synchronized
    override fun stop() {
        requests.stop()
        mainHandler.removeCallbacks(releaseFocus)
        abandonFocus()
    }

    @Synchronized
    override fun release() {
        stop()
        runCatching { tts?.shutdown() }
        tts = null
        initialized = false
    }
}
