package io.github.wordbar.update

import android.Manifest
import android.app.ActivityManager
import android.app.Application
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import io.github.wordbar.BuildConfig
import io.github.wordbar.R
import io.github.wordbar.WordBarApplication
import io.github.wordbar.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.plus
import kotlinx.serialization.json.Json

private const val NOTICE_ID = 4207

internal fun createUpdates(context: Context, scope: CoroutineScope): Updates {
    val app = context.applicationContext as WordBarApplication
    return Updates(
        scope + Dispatchers.Main.immediate,
        AndroidUpdateDevice(app),
        ReleaseClient(BuildConfig.VERSION_NAME, app.cacheDir, { file, tag ->
            app.packageManager.checkUpgrade(app.packageName, file, tag)
        }),
    )
}

internal fun restoreReleasePush(app: WordBarApplication) {
    if (!ReleasePush.available) return
    val process = if (Build.VERSION.SDK_INT >= 28) {
        Application.getProcessName()
    } else {
        app.getSystemService(ActivityManager::class.java)?.runningAppProcesses
            ?.firstOrNull { it.pid == Process.myPid() }?.processName
    }
    if (process != app.packageName) return
    val prefs = app.container.updates.settings.value
    runCatching {
        if (prefs.automatic && prefs.push) ReleasePush.enable(app) else ReleasePush.disable(app)
    }
}

internal fun notificationsAvailable(context: Context): Boolean {
    val manager = context.getSystemService(NotificationManager::class.java) ?: return false
    return manager.areNotificationsEnabled() &&
        manager.getNotificationChannel(WordBarApplication.CHANNEL_UPDATES)?.importance != NotificationManager.IMPORTANCE_NONE
}

private class AndroidUpdateDevice(private val app: WordBarApplication) : UpdateDevice {
    private val preferences = app.getSharedPreferences("release_updates", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    override val foreground get() = app.isInForeground.value
    override val pushAvailable get() = ReleasePush.available
    override val canUpgrade by lazy {
        runCatching { app.packageManager.installedIdentity(app.packageName).isOfficial }.getOrDefault(false)
    }

    override fun load(): UpdatePreferences {
        val stored = preferences.getString("preferences", null)
        val value = stored?.let { runCatching { json.decodeFromString<UpdatePreferences>(it) }.getOrNull() }
            ?: UpdatePreferences(automatic = !BuildConfig.DEBUG)
        return if (pushAvailable && value.automatic && value.asked) value else value.copy(push = false)
    }

    override fun save(value: UpdatePreferences) {
        preferences.edit { putString("preferences", json.encodeToString(value)) }
    }

    override fun configure(value: UpdatePreferences, previous: UpdatePreferences?): Boolean {
        ReleaseCheckWorker.configure(app, value)
        if (!pushAvailable) return true
        if (value.push) {
            return runCatching { ReleasePush.enable(app) }.onFailure {
                Toast.makeText(app, "暂时无法启用极光推送，仍会自动检查更新。", Toast.LENGTH_LONG).show()
            }.isSuccess
        } else if (previous?.push == true) {
            runCatching { ReleasePush.disable(app) }
        }
        return true
    }

    override fun post(release: Release): Boolean {
        val manager = app.getSystemService(NotificationManager::class.java) ?: return false
        if (!notificationsAvailable(app)) return false
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(
                app, Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) return false
        val intent = Intent().setClassName(app, MainActivity.UPDATE_ENTRY)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val tap = PendingIntent.getActivity(
            app, NOTICE_ID, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(app, WordBarApplication.CHANNEL_UPDATES)
            .setSmallIcon(R.drawable.ic_stat_wordbar)
            .setContentTitle("夜空英语 ${release.version} 已发布")
            .setContentText("点击查看更新内容和安装包大小")
            .setContentIntent(tap)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        return runCatching { manager.notify(NOTICE_ID, notification) }.isSuccess
    }

    override fun clearNotification() {
        app.getSystemService(NotificationManager::class.java)?.cancel(NOTICE_ID)
    }
}
