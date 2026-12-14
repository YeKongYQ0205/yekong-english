package io.github.wordbar.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.wordbar.WordBarApplication
import io.github.wordbar.overlay.OverlayWordService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BootReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        // 读取设置需要异步完成，所有提前退出路径也必须通知系统广播已经处理完毕。
        val pendingResult = goAsync()
        val app = context.applicationContext as? WordBarApplication
        if (app == null) {
            pendingResult.finish()
            return
        }
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val settings = app.container.settingsRepository.getCurrent()
                if (settings.bootReminder) {
                    // 开机广播只发送恢复提醒，
                    // 等用户点击通知后再请求启动播放服务。
                    OverlayWordService.postResumeReminderNotification(context.applicationContext)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
