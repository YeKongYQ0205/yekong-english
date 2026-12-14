package io.github.wordbar.ui.settings

import io.github.wordbar.engine.ReadingCycle
import io.github.wordbar.engine.SpeechEngine
import io.github.wordbar.model.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal val sampleWords = listOf(
    WordEntry(-1, "", "harbor", "harbor", "ˈhɑːrbər", "ˈhɑːbə", listOf(TransItem("n", "港口")), emptyList(), emptyList()),
    WordEntry(-2, "", "tide", "tide", "taɪd", "taɪd", listOf(TransItem("n", "潮汐")), emptyList(), emptyList()),
)

/** 试听先等待播放服务释放语音引擎，结束后保留用户原先的暂停状态。 */
internal class ReadingPreview(private val speech: SpeechEngine) {
    private val speaker = Mutex()
    private val previewing = MutableStateFlow(false)
    val active = previewing.asStateFlow()

    suspend fun <T> withSpeaker(action: suspend () -> T): T = speaker.withLock { action() }

    suspend fun play(settings: DisplaySettings, plan: ReadingPlan, onStep: (Int) -> Unit) {
        if (speech.muted.value || !previewing.compareAndSet(false, true)) return
        try {
            withSpeaker {
                val cfg = settings.copy(
                    plans = settings.plans.save(plan), displayMode = DisplayMode.MANUAL,
                    autoSpeak = true, hideTrans = false, delayMeaning = false,
                )
                ReadingCycle(sampleWords.first(), cfg).run({ onStep(it.stepIndex) }) { step ->
                    val success = speech.speakAndWait(
                        step.text, cfg.accent, cfg.duckAudio,
                        if (step.letter != null) cfg.spellingRate else cfg.speechRate, step.chinese,
                    )
                    check(success || step.chinese) { "英文语音不可用" }
                    success
                }
            }
        } finally {
            previewing.value = false
        }
    }
}
