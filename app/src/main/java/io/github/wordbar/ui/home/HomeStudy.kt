package io.github.wordbar.ui.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue

internal fun bookCompletion(learned: Int, remaining: Int): Float =
    (learned.toFloat() / (learned + remaining).coerceAtLeast(1)).coerceIn(0f, 1f)

internal class SearchPull(private val threshold: Float) {
    var fraction by mutableFloatStateOf(0f)
        private set
    val ready get() = fraction >= 1f

    fun move(distance: Float) {
        fraction = (distance / threshold).coerceIn(0f, 1f)
    }

    // 只有松手瞬间仍超过阈值才打开搜索，反向滑回可取消本次操作。
    fun release(): Boolean {
        val open = ready
        fraction = 0f
        return open
    }
}
