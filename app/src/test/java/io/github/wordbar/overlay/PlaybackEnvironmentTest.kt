package io.github.wordbar.overlay

import io.github.wordbar.model.PlaybackSnapshot
import io.github.wordbar.model.DisplayMode
import io.github.wordbar.model.DisplaySettings
import org.junit.Assert.assertEquals
import io.github.wordbar.model.WordEntry
import io.github.wordbar.engine.ReadingCycle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// 只有仍然看得到单词时才允许无声切词，停靠和锁屏分别验证。
class PlaybackEnvironmentTest {
    @Test fun dockingSuspendsPlaybackWithoutCountingStudyOrRequiringSound() {
        val dock = OverlayDisplayMode.EDGE_DOCKED
        assertTrue(dock.holdsReading)
        assertFalse(dock.countsAsStudy)
        assertFalse(outside.inBackground(false, dock))
        assertFalse(outside.copy(keyguardLocked = true).inBackground(false, dock))
        assertTrue(outside.inBackground(false, OverlayDisplayMode.BAR))
        assertFalse(OverlayDisplayMode.BAR.holdsReading)
    }

    @Test fun muteOverridesManualAndFollowButLeavesStoredPreferencesIntact() {
        for (mode in DisplayMode.entries) {
            val original = DisplaySettings(displayMode = mode, staySec = 8, hideTrans = true)
            val silent = original.forSession(muted = true)
            assertEquals(DisplayMode.FLASH, silent.displayMode)
            assertFalse(silent.autoSpeak)
            assertEquals(8, silent.activeStay?.units)
            assertEquals(MeaningReveal.TAP, silent.reveal)
            assertEquals(mode, original.forSession(muted = false).displayMode)
            assertTrue(original.autoSpeak)
        }
    }

    private val outside = PlaybackEnvironment(
        appForeground = false,
        screenInteractive = true,
        keyguardLocked = false,
        overlayGranted = true,
    )

    @Test fun pausingKeepsTheWindowUntilTheStudySessionEnds() {
        val word = WordEntry(1, "book", "cat", "cat", "", "", emptyList(), emptyList(), emptyList())
        val paused = PlaybackSnapshot(currentWord = word, isPaused = true, isOverlayRunning = true)
        assertTrue(outside.showsOverlay(false, paused.hasStudyWord))
        assertFalse(outside.showsOverlay(false, paused.copy(isOverlayRunning = false).hasStudyWord))
        assertFalse(outside.showsOverlay(false, paused.copy(currentWord = null).hasStudyWord))
    }

    @Test fun floatingBarRequiresAnActiveOutsidePresentation() {
        assertTrue(outside.showsOverlay(backgroundListening = false, hasWord = true))
        assertFalse(outside.showsOverlay(backgroundListening = true, hasWord = true))
        assertFalse(outside.showsOverlay(backgroundListening = false, hasWord = false))
        for (hidden in listOf(
            outside.copy(appForeground = true),
            outside.copy(screenInteractive = false),
            outside.copy(keyguardLocked = true),
            outside.copy(overlayGranted = false),
        )) {
            assertFalse(hidden.showsOverlay(backgroundListening = false, hasWord = true))
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun zeroVolumeContinuesTheTimerWithoutCreditThroughScreenOffAndKeyguard() = runTest {
        val word = WordEntry(1, "book", "cat", "cat", "", "", emptyList(), emptyList(), emptyList())
        val timer = DisplaySettings(displayMode = DisplayMode.FLASH, staySec = 5, autoSpeak = false)
        for (where in listOf(
            outside.copy(appForeground = true, screenInteractive = false),
            outside.copy(screenInteractive = false, keyguardLocked = true),
            outside.copy(keyguardLocked = true),
        )) {
            val output = where.output(barAvailable = true, speechEnabled = true, zeroVolume = true)
            assertEquals(PlaybackOutput.TIMER, output)
            assertFalse(output.creditAllowed)
            val cycle = ReadingCycle(word, timer, testScheduler.timeSource)
            val start = testScheduler.currentTime
            assertTrue(cycle.run({}, { output.requiresSpeech }) { error("zero volume should skip TTS") })
            assertEquals(5000L, testScheduler.currentTime - start)
        }
    }

    @Test fun raisingVolumeResumesSpeechWhileSessionMuteStillPauses() {
        val locked = outside.copy(keyguardLocked = true)
        assertFalse(locked.output(false, speechEnabled = true, zeroVolume = true).requiresSpeech)
        val audible = locked.output(false, speechEnabled = true, zeroVolume = false)
        assertTrue(audible.requiresSpeech)
        assertTrue(audible.creditAllowed)
        for (zero in listOf(true, false)) {
            assertEquals(PlaybackOutput.PAUSE, locked.output(false, speechEnabled = false, zeroVolume = zero))
        }
        val inside = locked.copy(appForeground = true, keyguardLocked = false)
        assertEquals(PlaybackOutput.VISIBLE, inside.output(false, speechEnabled = false, zeroVolume = true))
    }

    @Test fun hiddenWordsNeedBackgroundPlaybackEvenWhileActivityIsStopping() {
        val inside = outside.copy(appForeground = true, overlayGranted = false)
        assertFalse(inside.inBackground(barAvailable = true))
        assertTrue(inside.copy(screenInteractive = false).inBackground(barAvailable = true))
        assertTrue(inside.copy(keyguardLocked = true).inBackground(barAvailable = true))
        assertTrue(outside.inBackground(barAvailable = false))
        assertTrue(outside.copy(keyguardLocked = true).inBackground(barAvailable = true))
        assertTrue(outside.copy(screenInteractive = false).inBackground(barAvailable = true))
        assertFalse(outside.inBackground(barAvailable = true))
        assertTrue(outside.copy(overlayGranted = false).inBackground(barAvailable = true))
    }
}
