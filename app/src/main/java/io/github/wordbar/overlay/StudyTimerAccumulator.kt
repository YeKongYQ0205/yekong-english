package io.github.wordbar.overlay

import io.github.wordbar.model.StatsCalculator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * 在内存中累计有效学习秒数，达到 [flushThresholdSeconds] 后批量提交。
 * 停止计时、跨日或取消观察时，结清尚未提交的部分。
 */
class StudyTimerAccumulator(
    val flushThresholdSeconds: Int = DEFAULT_FLUSH_THRESHOLD_SECONDS,
    private val today: () -> LocalDate = { LocalDate.now() },
) {
    private val lock = Any()
    private var pendingSeconds: Int = 0

    init {
        require(flushThresholdSeconds > 0) { "flushThresholdSeconds must be positive" }
    }

    /**
     * 仅在 [isActive] 为真时累计一秒。
     * 达到 [flushThresholdSeconds] 时返回本批秒数并清零，
     * 未达阈值或未在学习时返回零。
     */
    fun tick(isActive: Boolean): Int = synchronized(lock) {
        if (!isActive) return 0
        pendingSeconds += 1
        if (pendingSeconds >= flushThresholdSeconds) {
            val toFlush = pendingSeconds
            pendingSeconds = 0
            toFlush
        } else {
            0
        }
    }

    /**
     * 取出并清零待提交的秒数，无待提交记录时返回零。
     */
    fun drain(): Int = synchronized(lock) {
        val toFlush = pendingSeconds
        pendingSeconds = 0
        toFlush
    }

    fun pendingCount(): Int = synchronized(lock) { pendingSeconds }

    /**
     * 观察 [activeFlow]，只在学习期间按秒累计，达到阈值或停止计时时，
     * 在 [flushScope] 中通过 [onFlush] 提交。恢复备份期间跳过写入。
     * 暂停计时时挂起等待状态变化，避免周期性唤醒。
     */
    suspend fun observeAndTrack(
        activeFlow: Flow<Boolean>,
        flushScope: CoroutineScope,
        tickIntervalMs: Long = 1_000L,
        restoring: () -> Boolean = { false },
        onFlush: suspend (Int, String) -> Unit,
    ) {
        fun flush(seconds: Int, date: LocalDate) {
            if (seconds > 0 && !restoring()) {
                flushScope.launch { onFlush(seconds, StatsCalculator.formatDate(date)) }
            }
        }
        activeFlow
            .distinctUntilChanged()
            .collectLatest { isActive ->
                if (!isActive) return@collectLatest
                var date = today()
                try {
                    while (currentCoroutineContext().isActive) {
                        delay(tickIntervalMs)
                        // 跨日时，已完成的一秒归入该秒开始时的日期。
                        flush(tick(isActive = true), date)
                        val now = today()
                        if (now != date) {
                            flush(drain(), date)
                            date = now
                        }
                    }
                } finally {
                    // 学习暂停和服务销毁都会执行此处的收尾。
                    flush(drain(), date)
                }
            }
    }

    companion object {
        const val DEFAULT_FLUSH_THRESHOLD_SECONDS = 5
    }
}

internal class ListeningTime {
    private var currentBook: String? = null
    private var remainingMs = 0L

    // 只累计成功播放的时长，同一词书内不足一秒的余数留给下一词。
    fun finish(book: String?, durationMs: Long, success: Boolean): Int {
        if (book != currentBook) {
            remainingMs = 0
            currentBook = book
        }
        if (!success || durationMs <= 0L) return 0
        val total = remainingMs + durationMs
        remainingMs = total % 1000L
        return (total / 1000L).toInt()
    }
}
