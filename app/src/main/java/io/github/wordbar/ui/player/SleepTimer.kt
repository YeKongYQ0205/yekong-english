package io.github.wordbar.ui.player

import io.github.wordbar.model.PlaybackSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** 定时器跟随播放服务。收起播放器后继续倒计时，停止会话后失效。 */
internal class SleepTimer(
    private val scope: CoroutineScope,
    private val playback: StateFlow<PlaybackSnapshot>,
    private val stop: () -> Unit,
) {
    private val remaining = MutableStateFlow<Int?>(null)
    val remainingMinutes = remaining.asStateFlow()
    private var job: Job? = null

    @Synchronized
    fun set(minutes: Int?) {
        job?.cancel()
        remaining.value = minutes
        if (minutes == null) return
        job = scope.launch {
            for (left in minutes - 1 downTo 0) {
                val ended = withTimeoutOrNull(60_000L) { playback.first { !it.isOverlayRunning } }
                synchronized(this@SleepTimer) {
                    // 超时后到更新状态前，用户可能已替换定时器并取消当前任务。
                    if (!isActive) return@launch
                    if (ended != null || !playback.value.isOverlayRunning) {
                        remaining.value = null
                        return@launch
                    }
                    remaining.value = left.takeIf { it > 0 }
                    if (left == 0) stop()
                }
            }
        }
    }
}
