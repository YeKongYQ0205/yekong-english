package io.github.wordbar.widget

import android.content.Context
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import io.github.wordbar.WordBarApplication
import kotlinx.coroutines.launch

class WordBarCompactWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = WordBarCompactWidget()

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        WidgetRefreshWorker.schedule(context)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        cancelWorkerIfNoWidgets(context)
    }
}

class WordBarCardWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = WordBarCardWidget()

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        WidgetRefreshWorker.schedule(context)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        cancelWorkerIfNoWidgets(context)
    }
}

// 两种尺寸共用一个刷新任务，最后一个组件移除后才能取消。
private fun cancelWorkerIfNoWidgets(context: Context) {
    val app = context.applicationContext as? WordBarApplication ?: return
    app.container.appScope.launch {
        if (!GlanceWidgetSyncHelper.hasAnyWidgets(app)) {
            WidgetRefreshWorker.cancel(app)
        }
    }
}
