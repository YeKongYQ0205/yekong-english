package io.github.wordbar.widget

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.wordbar.WordBarApplication
import io.github.wordbar.engine.WordPlaybackCoordinator
import java.util.concurrent.TimeUnit

class WidgetRefreshWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? WordBarApplication ?: return Result.success()
        if (!GlanceWidgetSyncHelper.hasAnyWidgets(app)) {
            cancel(app)
            return Result.success()
        }
        val coordinator = app.container.coordinator
        coordinator.ensureInitialized()
        if (!coordinator.rotateIdleBookWidget()) {
            GlanceWidgetSyncHelper.syncAllIfPresent(app)
        }
        return Result.success()
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "wordbar_widget_periodic_refresh"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<WidgetRefreshWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork(UNIQUE_WORK_NAME)
        }
    }
}

// 后台轮换只更新空闲词卡，不记学习进度。切词前再次确认用户尚未开始播放。
internal suspend fun WordPlaybackCoordinator.rotateIdleBookWidget(): Boolean {
    fun canRotate() = snapshot.value.let { !it.isOverlayRunning && it.playlistTitle == null }
    if (!canRotate()) return false
    nextWord(recordStudyProgress = false, allowAutoSpeak = false, canAutoAdvance = ::canRotate)
    return true
}
