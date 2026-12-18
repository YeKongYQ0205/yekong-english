package io.github.wordbar.update

import android.content.Context
import android.widget.Toast
import androidx.core.content.edit
import cn.jiguang.api.utils.JCollectionAuth
import cn.jpush.android.api.CmdMessage
import cn.jpush.android.api.CustomMessage
import cn.jpush.android.api.JPushInterface
import cn.jpush.android.data.JPushCollectControl
import cn.jpush.android.service.JCommonService
import cn.jpush.android.service.JPushMessageReceiver
import io.github.wordbar.BuildConfig
import io.github.wordbar.WordBarApplication
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus

internal object ReleasePush {
    const val available = true
    private var registration: PushRegistration? = null

    private fun registration(context: Context): PushRegistration {
        val app = context.applicationContext as WordBarApplication
        return registration ?: PushRegistration(
            app.container.appScope + Dispatchers.Main, AndroidPushService(app),
        ).also { registration = it }
    }

    fun enable(context: Context) = registration(context).enable()
    fun disable(context: Context) = registration(context).disable()
    fun command(command: Int, errorCode: Int) {
        registration?.command(command, errorCode)
    }
}

private class AndroidPushService(private val app: WordBarApplication) : PushRegistration.Service {
    private val preferences = app.getSharedPreferences("release_updates", Context.MODE_PRIVATE)
    override val consent: Boolean
        get() = app.container.updates.settings.value.let { it.automatic && it.asked && it.push }

    override var needsStop: Boolean
        get() = preferences.getBoolean("push_needs_stop", false)
        set(value) = preferences.edit { putBoolean("push_needs_stop", value) }

    // 仅在本机明确同意后调用。关闭不用于版本提醒的数据采集及其他推送功能。
    override fun initialize() {
        val controls = JPushCollectControl.Builder()
            .imei(false).imsi(false).mac(false).wifi(false).ssid(false).bssid(false).cell(false)
            .build()
        JPushInterface.setCollectControl(app, controls)
        JCollectionAuth.enableAutoWakeup(app, false)
        JPushInterface.setSmartPushEnable(app, false)
        JPushInterface.setGeofenceEnable(app, false)
        JPushInterface.setDataInsightsEnable(app, false)
        // JCore 5.0.4 起不再要求显式 setAuth，未同意时不得调用任何 SDK 接口。
        JPushInterface.init(app)
    }

    override fun query() = JPushInterface.getPushStatus(app)
    override fun resume() = JPushInterface.resumePush(app)
    override fun stop() = JPushInterface.stopPush(app)

    override fun failed() {
        app.container.updates.setPush(false)
        if (app.isInForeground.value) {
            Toast.makeText(app, "暂时无法启用极光推送，仍会自动检查更新。", Toast.LENGTH_LONG).show()
        }
    }
}

class UpdatePushService : JCommonService()

class ReleasePushReceiver : JPushMessageReceiver() {
    override fun onCommandResult(context: Context, message: CmdMessage?) {
        if (message == null) return
        val app = context.applicationContext as WordBarApplication
        val command = message.cmd
        val errorCode = message.errorCode
        app.container.appScope.launch(Dispatchers.Main) { ReleasePush.command(command, errorCode) }
    }

    override fun onMessage(context: Context, message: CustomMessage) {
        val version = releaseHint(message.message, BuildConfig.VERSION_NAME) ?: return
        val app = context.applicationContext as WordBarApplication
        val settings = app.container.updates.settings.value
        if (settings.automatic && settings.push) ReleaseCheckWorker.fromPush(app, version)
    }
}
