package io.github.wordbar.update

import android.content.Intent
import android.provider.Settings
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.launch

@Composable
internal fun UpdateDialogs(updates: Updates) {
    val state by updates.dialog.collectAsState()
    val context = LocalContext.current
    val requestNotifications = rememberUpdateNotificationRequest()
    when (val page = state) {
        null -> Unit
        UpdateDialog.Consent -> PushConsentDialog(updates, requestNotifications)
        UpdateDialog.Checking -> UpdatePrompt("正在检查更新", updates::dismiss) {
            Text("正在连接 GitHub Releases…")
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        UpdateDialog.Restoring -> UpdatePrompt("正在校验安装包", updates::dismiss) {
            Text("正在重新核对已下载的安装包…")
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        UpdateDialog.Current -> UpdatePrompt("已是最新版本", updates::dismiss, "知道了") {
            Text("当前版本 ${updates.currentVersion}，没有可用的正式版更新。")
        }
        is UpdateDialog.Failure -> UpdatePrompt("更新未完成", updates::dismiss, "关闭", "重试", updates::checkNow) {
            Text(page.reason)
            ReleasesLink()
        }
        is UpdateDialog.Available -> {
            val release = page.release
            UpdatePrompt(
                "发现新版本 ${release.version}", updates::postpone, "稍后提醒",
                if (updates.canUpgrade) "立即更新" else null, updates::download,
                onDismissRequest = updates::dismiss,
            ) {
                val size = Formatter.formatShortFileSize(context, release.size)
                Text("当前 ${updates.currentVersion}  ·  安装包 $size", color = MaterialTheme.colorScheme.primary)
                Text(release.notes.ifBlank { "可前往 GitHub 查看完整发布说明。" })
                ReleasesLink()
                Text(
                    if (updates.canUpgrade) "更新前建议先导出备份。下载并校验通过后，由你确认安装。"
                    else "当前应用的包名或签名与正式版不同，无法覆盖安装。请先导出备份。",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        is UpdateDialog.Downloading -> {
            val total = page.release.size
            val progress = page.bytes.toFloat() / total
            val title = if (page.bytes == total) "正在校验安装包" else "正在下载 ${page.release.version}"
            UpdatePrompt(title, updates::dismiss, "取消下载") {
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                Text("${page.bytes * 100 / total}%  ·  ${Formatter.formatShortFileSize(context, total)}")
            }
        }
        is UpdateDialog.Ready -> InstallPrompt(page.apk, updates)
    }
}

@Composable
private fun InstallPrompt(apk: DownloadedApk, updates: Updates) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var allowed by remember { mutableStateOf(context.packageManager.canRequestPackageInstalls()) }
    var busy by remember { mutableStateOf(false) }
    LifecycleResumeEffect(context) {
        allowed = context.packageManager.canRequestPackageInstalls()
        onPauseOrDispose {}
    }
    UpdatePrompt(
        "安装包已校验", updates::postpone, "稍后提醒",
        if (allowed) "继续安装" else "去授权",
        onDismissRequest = updates::dismiss,
        onAction = {
            if (!context.packageManager.canRequestPackageInstalls()) {
                if (updates.prepareForPermission(apk)) {
                    context.openScreen(
                        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri()),
                    )
                }
            } else if (!busy) {
                busy = true
                scope.launch {
                    if (updates.verifyForInstall(apk) && context.openScreen(installIntent(context, apk.file))) {
                        updates.dismiss()
                    }
                    busy = false
                }
            }
        },
    ) {
        Text("夜空英语 ${apk.release.version} 的 SHA-256、包名、版本和签名已通过校验。")
        if (allowed) {
            Text("继续后，请在系统安装页面确认更新。")
        } else {
            Text("请在系统设置中允许夜空英语安装应用，然后返回此处继续。安装完成后可关闭授权。")
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}

@Composable
private fun ReleasesLink() {
    val context = LocalContext.current
    TextButton(onClick = { context.openScreen(Intent(Intent.ACTION_VIEW, RELEASES_PAGE.toUri())) }) {
        Text("查看 GitHub 发布页")
    }
}

@Composable
private fun UpdatePrompt(
    title: String,
    dismiss: () -> Unit,
    dismissText: String = "取消",
    action: String? = null,
    onAction: () -> Unit = {},
    onDismissRequest: () -> Unit = dismiss,
    body: @Composable () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(title) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) { body() }
        },
        confirmButton = {
            if (action != null) {
                TextButton(onClick = onAction) { Text(action) }
            } else {
                TextButton(onClick = dismiss) { Text(dismissText) }
            }
        },
        dismissButton = {
            if (action != null) TextButton(onClick = dismiss) { Text(dismissText) }
        },
    )
}
