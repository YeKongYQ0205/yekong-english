package io.github.wordbar.ui.settings

import io.github.wordbar.engine.SpeechEngine
import io.github.wordbar.engine.TtsAvailability
import io.github.wordbar.model.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

// 方案试听可独立于自动朗读开关，但仍需遵守当前会话的静音状态。
@OptIn(ExperimentalCoroutinesApi::class)
class ReadingPreviewTest {
    private class Voice : SpeechEngine {
        override val muted = MutableStateFlow(false)
        val heard = mutableListOf<String>()
        override val availability = MutableStateFlow(TtsAvailability.READY)
        override fun speak(text: String, accent: Accent, duckAudio: Boolean, speechRate: Float) = error("Expected sequencing")
        override suspend fun speakAndWait(
            text: String, accent: Accent, duckAudio: Boolean, speechRate: Float, chinese: Boolean,
        ): Boolean {
            heard.add(text)
            return true
        }
        override fun stop() {}
        override fun release() {}
    }

    @Test fun fullMuteAlsoBlocksDrafts() = runTest {
        val voice = Voice()
        voice.muted.value = true
        val settings = DisplaySettings()
        ReadingPreview(voice).play(settings, settings.plans.active) { fail("preview ran while muted") }
        assertTrue(voice.heard.isEmpty())
    }

    @Test fun manualPreviewStillWorksWithPhoneticsAndAutoSpeechDisabled() = runTest {
        val voice = Voice()
        val preview = ReadingPreview(voice)
        val current = DisplaySettings(autoSpeak = false, hidePron = true)
        preview.play(current, current.plans.all[1]) {}
        assertEquals(listOf("harbor", "港口"), voice.heard)
        assertFalse(preview.active.value)
    }

    @Test fun cancellationReleasesSpeakerAndDraftPreviewHonorsOwnGaps() = runTest {
        val voice = Voice()
        val preview = ReadingPreview(voice)
        val initial = DisplaySettings(autoSpeak = false, hideTrans = true)
        val draft = initial.plans.all[1].withGap(0, 300)
        val job = launch { preview.play(initial, draft) {} }
        runCurrent()
        job.cancelAndJoin()
        assertFalse(preview.active.value)
        val steps = mutableListOf<Int>()
        preview.play(initial, draft) { steps.add(it) }
        assertEquals(300L, currentTime)
        assertEquals(listOf("harbor", "harbor", "港口"), voice.heard)
        assertEquals(listOf(0, 1), steps.distinct())
        assertFalse(preview.active.value)
        assertEquals("full", initial.plans.active.id)
    }
}
