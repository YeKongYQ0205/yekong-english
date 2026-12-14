package io.github.wordbar.widget

import android.content.Context
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.updateAll
import io.github.wordbar.engine.WidgetSyncBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class DebouncedWidgetSyncBridge(
    private val scope: CoroutineScope,
    private val debounceMs: Long = 150L,
    private val backgroundThrottleMs: Long = 30_000L,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
    private val performSync: suspend () -> Unit,
) : WidgetSyncBridge {

    private var pendingJob: Job? = null
    private var pendingUrgent: Boolean = false
    private var lastSyncMillis: Long = Long.MIN_VALUE

    override fun requestSync(urgent: Boolean) {
        synchronized(this) {
            // 已排队的用户操作优先刷新，自动切词不能用更长的节流时间覆盖它。
            if (!urgent && pendingUrgent && pendingJob?.isActive == true) {
                return
            }
            val now = clockMillis()
            val delayMs = if (urgent) {
                debounceMs
            } else {
                val elapsed = if (lastSyncMillis == Long.MIN_VALUE) backgroundThrottleMs else (now - lastSyncMillis).coerceAtLeast(0L)
                val remaining = (backgroundThrottleMs - elapsed).coerceAtLeast(0L)
                maxOf(debounceMs, remaining)
            }
            pendingJob?.cancel()
            pendingUrgent = urgent
            pendingJob = scope.launch {
                delay(delayMs)
                synchronized(this@DebouncedWidgetSyncBridge) {
                    pendingUrgent = false
                    lastSyncMillis = clockMillis()
                }
                runCatching { performSync() }
            }
        }
    }
}

object GlanceWidgetSyncHelper {
    suspend fun hasAnyWidgets(context: Context): Boolean {
        val manager = GlanceAppWidgetManager(context.applicationContext)
        val compactIds = runCatching { manager.getGlanceIds(WordBarCompactWidget::class.java) }.getOrDefault(emptyList())
        val cardIds = runCatching { manager.getGlanceIds(WordBarCardWidget::class.java) }.getOrDefault(emptyList())
        return compactIds.isNotEmpty() || cardIds.isNotEmpty()
    }

    suspend fun syncAllIfPresent(context: Context) {
        val appContext = context.applicationContext
        val manager = GlanceAppWidgetManager(appContext)
        val compactIds = runCatching { manager.getGlanceIds(WordBarCompactWidget::class.java) }.getOrDefault(emptyList())
        if (compactIds.isNotEmpty()) {
            WordBarCompactWidget().updateAll(appContext)
        }
        val cardIds = runCatching { manager.getGlanceIds(WordBarCardWidget::class.java) }.getOrDefault(emptyList())
        if (cardIds.isNotEmpty()) {
            WordBarCardWidget().updateAll(appContext)
        }
    }
}
