package io.github.wordbar.update

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.wordbar.R
import io.github.wordbar.WordBarApplication
import io.github.wordbar.system.PermissionHelper

@Composable
internal fun AboutAppDialog(updates: Updates, dismiss: () -> Unit) {
    val context = LocalContext.current
    val prefs by updates.settings.collectAsState()
    var notifications by remember { mutableStateOf(notificationsAvailable(context)) }
    LifecycleResumeEffect(context) {
        notifications = notificationsAvailable(context)
        onPauseOrDispose {}
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.app_name)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("当前版本 ${updates.currentVersion}", color = MaterialTheme.colorScheme.primary)
                Text("词书进度各自独立。学习记录保存在本机，换机前请在「备份与恢复」中导出备份。")
                HorizontalDivider()
                UpdateSwitch("自动检查更新", prefs.automatic, updates::setAutomatic)
                Text(
                    "启动时和后台定期访问 GitHub，确认后才下载安装包。",
                    style = MaterialTheme.typography.bodySmall,
                )
                if (prefs.automatic && updates.pushAvailable) {
                    UpdateSwitch("接收新版推送", prefs.push) { enabled ->
                        if (enabled) {
                            dismiss()
                            updates.requestPush()
                        } else {
                            updates.setPush(false)
                        }
                    }
                    Text("使用极光推送，发布后尽快提醒。关闭后仍会定期检查。", style = MaterialTheme.typography.bodySmall)
                }
                if (prefs.automatic && !notifications) {
                    TextButton(onClick = { context.openNotificationSettings() }) {
                        Text("开启系统通知以接收后台提醒")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                dismiss()
                updates.checkNow()
            }) { Text("检查更新") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("知道了") } },
    )
}

@Composable
private fun UpdateSwitch(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f).padding(end = 12.dp), style = MaterialTheme.typography.titleSmall)
        Switch(checked = checked, onCheckedChange = null)
    }
}

// 权限结果可能在同意弹窗关闭后才返回，让页面持有回调。
@Composable
internal fun rememberUpdateNotificationRequest(): () -> Unit {
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) Toast.makeText(context, "通知未开启，仍可在应用内查看更新。", Toast.LENGTH_LONG).show()
    }
    return {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else if (!notificationsAvailable(context)) {
            context.openNotificationSettings()
        }
    }
}

@Composable
internal fun PushConsentDialog(updates: Updates, requestNotifications: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = updates::dismiss,
        title = { Text("接收新版发布提醒？") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("开启后，夜空英语收到新版消息会向 GitHub 核对版本，再提醒你查看更新。")
                Text(
                    "极光推送由深圳市和讯华谷信息技术有限公司提供。你同意后，极光 SDK 会收集设备标识符、设备和系统信息、应用信息及网络信息，用于投递消息和保障服务安全。学习记录不会用于推送。",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text("不开启也会定期检查更新。可随时在「设置 → 关于应用」中更改。")
                TextButton(onClick = {
                    context.openScreen(Intent(Intent.ACTION_VIEW, "https://www.jiguang.cn/license/privacy".toUri()))
                }) { Text("阅读极光隐私政策") }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                updates.setPush(true)
                if (updates.settings.value.push) requestNotifications()
            }) { Text("同意并开启") }
        },
        dismissButton = { TextButton(onClick = updates::dismiss) { Text("不开启") } },
    )
}

private fun Context.openNotificationSettings() {
    val intent = if (getSystemService(android.app.NotificationManager::class.java)?.areNotificationsEnabled() == true) {
        Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            .putExtra(Settings.EXTRA_CHANNEL_ID, WordBarApplication.CHANNEL_UPDATES)
    } else {
        PermissionHelper.notificationSettingsIntent(this)
    }
    openScreen(intent)
}

internal fun Context.openScreen(intent: Intent): Boolean = runCatching {
    startActivity(intent)
}.onFailure {
    Toast.makeText(this, "无法打开此页面，请检查系统设置。", Toast.LENGTH_LONG).show()
}.isSuccess
