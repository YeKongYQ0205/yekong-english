package io.github.wordbar.overlay

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

// 分开验证可见学习时间与实际发声时间，防止跨日或取消时丢失余量。
@OptIn(ExperimentalCoroutinesApi::class)
class StudyTimerAccumulatorTest {
    @Test fun listeningCarriesFractionsAcrossWordsAndExcludesStalls() {
        val counter = ListeningTime()
        assertEquals(0, counter.finish("CET4", 450, true))
        assertEquals(0, counter.finish("CET4", 30_000, false))
        assertEquals(1, counter.finish("CET4", 650, true))
        assertEquals(0, counter.finish("CET6", 950, true))
        assertEquals(1, counter.finish("CET6", 100, true))
    }


    @Test
    fun timerSplitsAtMidnightAndDiscardsPendingTimeWhenRestoring() = runTest {
        val timer = StudyTimerAccumulator(today = {
            LocalDate.of(2026, 1, if (testScheduler.currentTime < 2_000L) 1 else 2)
        })
        val flushed = mutableListOf<Pair<String, Int>>()
        val active = MutableStateFlow(true)
        var restoring = false
        val job = launch {
            timer.observeAndTrack(active, this@runTest, restoring = { restoring }) { seconds, date ->
                flushed += date to seconds
            }
        }
        advanceTimeBy(4_500L)
        active.value = false
        runCurrent()
        assertEquals(listOf("2026-01-01" to 2, "2026-01-02" to 2), flushed)

        active.value = true
        advanceTimeBy(1_500L)
        restoring = true
        active.value = false
        runCurrent()
        assertEquals(2, flushed.size)
        assertEquals(0, timer.pendingCount())
        job.cancel()
    }

    @Test
    fun onlyBarAndDetailCardCountAsStudy() {
        assertEquals(
            listOf(OverlayDisplayMode.BAR, OverlayDisplayMode.EXPANDED),
            OverlayDisplayMode.entries.filter { it.countsAsStudy },
        )
    }


    @Test
    fun defaultFlushLimitsUnsavedStudyTimeToFiveSeconds() {
        val timer = StudyTimerAccumulator()
        val persisted = (1..5).sumOf { timer.tick(isActive = true) }
        assertEquals(5, persisted)
    }

    @Test
    fun cancellingObserverDrainsRemainingSecondsOnce() = runTest {
        val timer = StudyTimerAccumulator()
        val flushed = mutableListOf<Int>()
        val job = launch {
            timer.observeAndTrack(MutableStateFlow(true), this@runTest) { seconds, _ -> flushed.add(seconds) }
        }
        advanceTimeBy(2_500L)
        job.cancel()
        runCurrent()
        assertEquals(listOf(2), flushed)
        assertEquals(0, timer.drain())
    }

    @Test
    fun tickWhileInactiveAccumulatesZeroSecondsAndZeroPending() {
        val accumulator = StudyTimerAccumulator(flushThresholdSeconds = 30)

        repeat(45) {
            assertEquals(0, accumulator.tick(isActive = false))
        }
        assertEquals(0, accumulator.pendingCount())
        assertEquals(0, accumulator.drain())
    }

    @Test
    fun ticksAccumulateAndAutoFlushAt30Seconds() {
        val accumulator = StudyTimerAccumulator(flushThresholdSeconds = 30)

        repeat(29) { index ->
            assertEquals(0, accumulator.tick(isActive = true))
            assertEquals(index + 1, accumulator.pendingCount())
        }

        assertEquals(30, accumulator.tick(isActive = true))
        assertEquals(0, accumulator.pendingCount())

        repeat(29) {
            assertEquals(0, accumulator.tick(isActive = true))
        }
        assertEquals(30, accumulator.tick(isActive = true))
        assertEquals(0, accumulator.pendingCount())
    }

    @Test
    fun drainFlushesPartialSecondsAndResetsPending() {
        val accumulator = StudyTimerAccumulator(flushThresholdSeconds = 30)

        repeat(12) {
            assertEquals(0, accumulator.tick(isActive = true))
        }
        assertEquals(12, accumulator.pendingCount())

        assertEquals(12, accumulator.drain())
        assertEquals(0, accumulator.pendingCount())
        assertEquals(0, accumulator.drain())
    }

    @Test
    fun observeAndTrackFlushesEvery30sAndImmediatelyOnPauseOrScreenOff() = runTest {
        val accumulator = StudyTimerAccumulator(flushThresholdSeconds = 30)
        val activeFlow = MutableStateFlow(true)
        val flushed = mutableListOf<Int>()

        val job = launch {
            accumulator.observeAndTrack(
                activeFlow = activeFlow,
                flushScope = this@runTest,
                onFlush = { seconds, _ -> flushed.add(seconds) },
            )
        }

        runCurrent()
        advanceTimeBy(29_000L)
        runCurrent()
        assertEquals(emptyList<Int>(), flushed)
        assertEquals(29, accumulator.pendingCount())

        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(listOf(30), flushed)
        assertEquals(0, accumulator.pendingCount())

        // 再学习 14 秒后模拟暂停、熄屏或锁屏。
        advanceTimeBy(14_000L)
        runCurrent()
        assertEquals(14, accumulator.pendingCount())

        activeFlow.value = false
        runCurrent()
        assertEquals(listOf(30, 14), flushed)
        assertEquals(0, accumulator.pendingCount())

        // 暂停 60 秒期间不应累计或提交时长。
        advanceTimeBy(60_000L)
        runCurrent()
        assertEquals(listOf(30, 14), flushed)
        assertEquals(0, accumulator.pendingCount())

        // 恢复 5 秒后模拟服务销毁，结清剩余秒数。
        activeFlow.value = true
        runCurrent()
        advanceTimeBy(5_000L)
        runCurrent()
        assertEquals(5, accumulator.pendingCount())

        val onDestroyFlush = accumulator.drain()
        assertEquals(5, onDestroyFlush)
        assertEquals(0, accumulator.pendingCount())

        job.cancel()
    }

    @Test
    fun observeAndTrackStartingInactiveProducesZeroFlushes() = runTest {
        val accumulator = StudyTimerAccumulator(flushThresholdSeconds = 30)
        val activeFlow = MutableStateFlow(false)
        val flushed = mutableListOf<Int>()

        val job = launch {
            accumulator.observeAndTrack(
                activeFlow = activeFlow,
                flushScope = this@runTest,
                onFlush = { seconds, _ -> flushed.add(seconds) },
            )
        }

        runCurrent()
        advanceTimeBy(120_000L)
        runCurrent()

        assertEquals(emptyList<Int>(), flushed)
        assertEquals(0, accumulator.pendingCount())
        assertEquals(0, accumulator.drain())

        job.cancel()
    }
}
