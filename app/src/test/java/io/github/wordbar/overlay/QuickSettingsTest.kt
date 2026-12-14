package io.github.wordbar.overlay

import io.github.wordbar.model.*
import org.junit.Assert.*
import org.junit.Test

// 界面偏好不应打断朗读，切词时长和自动发音的变化则需要立即生效。
class QuickSettingsTest {
    @Test fun silentFollowAndTimedShareOneDurationWithoutChangingTheReadPause() {
        val follow = DisplaySettings(afterReadSec = 1, staySec = 8)
        val longer = follow.adjustStay(1)
        assertTrue(longer.afterReadHalf)
        assertEquals(1, longer.afterReadSec)
        assertEquals(8, longer.staySec)

        val silent = longer.copy(autoSpeak = false).adjustStay(1)
        assertEquals(9, silent.staySec)
        assertTrue(silent.afterReadHalf)
        val timed = silent.copy(autoSpeak = true, displayMode = DisplayMode.FLASH)
        assertEquals(8, timed.adjustStay(-1).staySec)
        val manual = timed.copy(displayMode = DisplayMode.MANUAL)
        assertNull(manual.activeStay)
        assertEquals(manual, manual.adjustStay(-1))
    }

    @Test fun timeButtonsStopAtHalfSecondAndWholeSecondBounds() {
        val upper = DisplaySettings(afterReadSec = 2)
        assertEquals(upper, upper.adjustStay(1))
        val lower = DisplaySettings(autoSpeak = false, staySec = 2)
        assertEquals(lower, lower.adjustStay(-1))
    }

    @Test fun floatingBarPreferenceDoesNotInvalidateTheCurrentUtterance() {
        val normal = DisplaySettings()
        val audio = normal.copy(backgroundListening = true)
        assertEquals(normal.forPlayback(), audio.forPlayback())
    }

    @Test fun quickRevealSelectionMatchesSettingsWithoutClobberingOtherPreferences() {
        val before = DisplaySettings(delayMeaning = true, lockPosition = true)
        val tap = before.withReveal(MeaningReveal.TAP)
        assertTrue(tap.hideTrans)
        assertFalse(tap.delayMeaning)
        assertEquals(before, tap.withReveal(MeaningReveal.DELAYED))
        assertEquals(MeaningReveal.IMMEDIATE, tap.withReveal(MeaningReveal.IMMEDIATE).reveal)
    }

    @Test fun displayChangesShouldNotRestartSpeechButTimingAndAutoSpeakMust() {
        val initial = DisplaySettings()
        assertEquals(initial.forPlayback(), initial.copy(fontSizeSp = 16, hidePron = true, animationMs = 350).forPlayback())
        assertNotEquals(initial.forPlayback(), initial.copy(afterReadHalf = true).forPlayback())
        assertNotEquals(initial.forPlayback(), initial.copy(autoSpeak = false).forPlayback())
        assertNotEquals(initial.forPlayback(), initial.copy(staySec = 20).forPlayback())
        val plans = initial.plans
        assertEquals(initial.forPlayback(), initial.copy(plans = plans.save(
            plans.all.last().withGap(0, 2000), activate = false
        )).forPlayback())
        assertNotEquals(initial.forPlayback(), initial.copy(plans = plans.save(
            plans.active.withGap(0, 2000)
        )).forPlayback())
    }

    @Test fun defaultAnimationFollowsGestureWhileExplicitOffAppliesEverywhere() {
        assertEquals(WordAnimation.FADE, WordAnimation.DEFAULT.resolve(WordChange.AUTO))
        assertEquals(WordAnimation.HORIZONTAL, WordAnimation.DEFAULT.resolve(WordChange.PREVIOUS))
        WordChange.entries.forEach {
            assertEquals(WordAnimation.NONE, WordAnimation.NONE.resolve(it))
        }
    }
}
