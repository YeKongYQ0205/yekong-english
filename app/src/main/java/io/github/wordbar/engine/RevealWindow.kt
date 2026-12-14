package io.github.wordbar.engine

import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.delay

/** 播放器与悬浮条共用揭晓后的阅读时间，切到下一词时旧期限自动失效。 */
internal class RevealWindow(private val clock: TimeSource = TimeSource.Monotonic) {
    private var latest: Pair<Long, TimeMark>? = null

    private var dockedAt: TimeMark? = null

    // 停靠期间朗读协程会取消，将阅读截止时间顺延这段不可见的时长。
    fun setDocked(docked: Boolean) {
        if (docked) {
            if (dockedAt == null) dockedAt = clock.markNow()
        } else {
            val start = dockedAt ?: return
            latest = latest?.let { (revision, mark) -> revision to (mark + start.elapsedNow()) }
            dockedAt = null
        }
    }

    fun reveal(revision: Long) {
        latest = revision to clock.markNow()
    }

    suspend fun awaitReadingTime(revision: Long) {
        while (true) {
            val (word, mark) = latest ?: return
            if (word != revision) return
            val remaining = 2_000L - mark.elapsedNow().inWholeMilliseconds
            if (remaining <= 0L) return
            delay(remaining)
        }
    }
}
