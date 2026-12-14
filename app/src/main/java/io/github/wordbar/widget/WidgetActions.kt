package io.github.wordbar.widget

import android.content.Context
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.action.ActionCallback
import io.github.wordbar.WordBarApplication

object WidgetActionKeys {
    val WORD_LOWER = ActionParameters.Key<String>("word_lower")
}

// 桌面操作可能在应用界面打开前触发，先恢复队列再执行切词或收藏。
private suspend fun withCoordinator(
    context: Context,
    block: suspend (io.github.wordbar.engine.WordPlaybackCoordinator) -> Unit,
) {
    val app = context.applicationContext as? WordBarApplication ?: return
    val coordinator = app.container.coordinator
    coordinator.ensureInitialized()
    block(coordinator)
}

class PrevWordAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        withCoordinator(context) { it.prevWord() }
    }
}

class NextWordAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        withCoordinator(context) { it.nextWord(recordStudyProgress = true, allowAutoSpeak = true, syncWidgetImmediately = true) }
    }
}

class ToggleFavoriteAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        withCoordinator(context) { coordinator ->
            val word = parameters[WidgetActionKeys.WORD_LOWER]
                ?: coordinator.snapshot.value.currentWord?.wordLower
                ?: return@withCoordinator
            coordinator.toggleFavorite(word)
        }
    }
}

class SpeakWordAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        withCoordinator(context) { coordinator ->
            coordinator.speakCurrent()
        }
    }
}
