package io.github.wordbar

import android.app.Activity
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Bundle
import io.github.wordbar.di.AppContainer
import io.github.wordbar.update.restoreReleasePush
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

// 进程可能由桌面组件或后台服务先启动，共享依赖由 Application 统一持有。
class WordBarApplication : Application() {

    lateinit var container: AppContainer
        private set

    private val foreground = MutableStateFlow(false)
    internal val isInForeground = foreground.asStateFlow()

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            private var started = 0

            override fun onActivityStarted(activity: Activity) {
                started++
                foreground.value = true
            }

            override fun onActivityStopped(activity: Activity) {
                started--
                if (started == 0 && !activity.isChangingConfigurations) foreground.value = false
            }

            override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
        createNotificationChannels()
        restoreReleasePush(this)
    }

    private fun createNotificationChannels() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val overlayChannel = NotificationChannel(
            CHANNEL_OVERLAY,
            getString(R.string.channel_overlay_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.channel_overlay_desc)
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
        }
        val reminderChannel = NotificationChannel(
            CHANNEL_REMINDER,
            getString(R.string.channel_reminder_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = getString(R.string.channel_reminder_desc)
        }
        manager.createNotificationChannel(overlayChannel)
        manager.createNotificationChannel(reminderChannel)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_UPDATES,
                getString(R.string.channel_updates_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { description = getString(R.string.channel_updates_desc) },
        )
    }

    companion object {
        const val CHANNEL_OVERLAY = "wordbar_overlay_service"
        const val CHANNEL_REMINDER = "wordbar_boot_reminder"
        const val CHANNEL_UPDATES = "wordbar_updates"
    }
}
