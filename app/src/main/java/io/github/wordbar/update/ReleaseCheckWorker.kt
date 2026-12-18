package io.github.wordbar.update

import android.content.Context
import android.os.Build
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import io.github.wordbar.WordBarApplication
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

class ReleaseCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as WordBarApplication
        val hint = inputData.getString(VERSION)
        val success = withContext(Dispatchers.Main.immediate) { app.container.updates.background(hint) }
        return if (success || runAttemptCount >= 3) Result.success() else Result.retry()
    }

    companion object {
        private const val PERIODIC = "wordbar_release_periodic"
        private const val PUSH = "wordbar_release_push"
        private const val VERSION = "version"
        private val connected = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        internal fun configure(context: Context, value: UpdatePreferences) {
            val work = WorkManager.getInstance(context)
            if (!value.push) {
                work.cancelUniqueWork(PUSH)
                work.cancelAllWorkByTag(PUSH)
            }
            if (!value.automatic) {
                work.cancelUniqueWork(PERIODIC)
                return
            }
            val request = PeriodicWorkRequestBuilder<ReleaseCheckWorker>(6, TimeUnit.HOURS)
                .setInitialDelay(6, TimeUnit.HOURS)
                .setConstraints(connected)
                .build()
            work.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        internal fun fromPush(context: Context, version: String) {
            // 自定义消息只提供版本提示，GitHub 返回的正式发布信息才决定是否提醒。
            val request = OneTimeWorkRequestBuilder<ReleaseCheckWorker>()
                .addTag(PUSH)
                .setConstraints(connected)
                .setInputData(workDataOf(VERSION to version))
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .apply {
                    // 旧系统加急任务需要启动前台服务，避免为一次检查常驻通知。
                    if (Build.VERSION.SDK_INT >= 31) {
                        setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                    }
                }
                .build()
            // 同版消息合并；迟到的旧消息不能取消新版仍在等待网络或重试的任务。
            WorkManager.getInstance(context).enqueueUniqueWork("$PUSH:$version", ExistingWorkPolicy.KEEP, request)
        }
    }
}
