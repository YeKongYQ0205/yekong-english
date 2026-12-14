package io.github.wordbar.ui.player

import io.github.wordbar.model.PlaybackSnapshot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

// 替换定时器后旧任务不能停止新的会话，暂停播放仍计入倒计时。
@OptIn(ExperimentalCoroutinesApi::class)
class SleepTimerTest {
    private val playback = MutableStateFlow(PlaybackSnapshot(isOverlayRunning = true))

    @Test fun replacementStopsOnceAtTheNewDeadlineEvenIfPaused() = runTest {
        var stops = 0
        val timer = SleepTimer(this, playback) { stops++ }
        timer.set(1)
        advanceTimeBy(30_000L)
        timer.set(2)
        playback.value = playback.value.copy(isPaused = true)
        advanceTimeBy(119_999L)
        assertEquals(0, stops)
        assertEquals(1, timer.remainingMinutes.value)
        advanceTimeBy(1L)
        runCurrent()
        assertEquals(1, stops)
        assertNull(timer.remainingMinutes.value)
    }

    @Test fun stoppingPlaybackCancelsTheTimerBeforeANewSession() = runTest {
        var stops = 0
        val timer = SleepTimer(this, playback) { stops++ }
        timer.set(1)
        advanceTimeBy(1_000L)
        playback.value = playback.value.copy(isOverlayRunning = false)
        runCurrent()
        assertNull(timer.remainingMinutes.value)
        playback.value = playback.value.copy(isOverlayRunning = true)
        advanceTimeBy(60_000L)
        assertEquals(0, stops)
    }

    @Test fun turningTimerOffLeavesPlaybackAlone() = runTest {
        var stops = 0
        val timer = SleepTimer(this, playback) { stops++ }
        timer.set(1)
        advanceTimeBy(1_000L)
        timer.set(null)
        assertNull(timer.remainingMinutes.value)
        advanceTimeBy(60_000L)
        assertEquals(0, stops)
    }
}
