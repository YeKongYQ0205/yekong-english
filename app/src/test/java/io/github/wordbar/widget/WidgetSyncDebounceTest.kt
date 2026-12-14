package io.github.wordbar.widget

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

// 用虚拟时间区分短时间连点的合并刷新与自动切词的后台限频。
@OptIn(ExperimentalCoroutinesApi::class)
class WidgetSyncDebounceTest {

    @Test
    fun rapidRequestsCoalesceIntoSingleSyncAfterDebounceWindow() = runTest {
        var executions = 0
        val bridge = DebouncedWidgetSyncBridge(
            scope = this,
            debounceMs = 150L,
            performSync = { executions++ },
        )

        repeat(5) {
            bridge.requestSync()
            advanceTimeBy(40L)
        }
        assertEquals(0, executions)

        advanceTimeBy(160L)
        advanceUntilIdle()
        assertEquals(1, executions)

        // 随后单独触发一次，应再执行一次同步。
        bridge.requestSync()
        advanceTimeBy(200L)
        advanceUntilIdle()
        assertEquals(2, executions)
    }

    @Test
    fun nonUrgentAutoCycleSyncsAreThrottledWhileUrgentRunsImmediately() = runTest {
        var executions = 0
        val bridge = DebouncedWidgetSyncBridge(
            scope = this,
            debounceMs = 150L,
            backgroundThrottleMs = 30_000L,
            clockMillis = { testScheduler.currentTime },
            performSync = { executions++ },
        )

        // 此前没有同步记录，首次普通请求应在防抖等待结束后执行。
        bridge.requestSync(urgent = false)
        advanceTimeBy(200L)
        assertEquals(1, executions)

        // 5 秒后再次发出普通请求，需等到 30 秒限频窗口结束。
        advanceTimeBy(5_000L)
        bridge.requestSync(urgent = false)
        advanceTimeBy(5_000L)
        assertEquals(1, executions)

        // 用户的紧急操作可跳过限频，防抖 150 毫秒后执行。
        bridge.requestSync(urgent = true)
        advanceTimeBy(200L)
        assertEquals(2, executions)
    }
}
