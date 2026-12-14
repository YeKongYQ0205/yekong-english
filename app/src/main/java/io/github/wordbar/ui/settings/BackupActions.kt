package io.github.wordbar.ui.settings

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.wordbar.R
import io.github.wordbar.data.*
import io.github.wordbar.di.AppContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

@Composable
internal fun BackupActions(container: AppContainer) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val restoring by container.coordinator.restoring.collectAsState()
    var pending by remember { mutableStateOf<FullBackupData?>(null) }
    var encrypted by remember { mutableStateOf<ByteArray?>(null) }
    var destination by remember { mutableStateOf<Uri?>(null) }
    var hasPrevious by remember { mutableStateOf(false) }

    LaunchedEffect(container, busy, restoring) {
        if (!busy && !restoring) {
            hasPrevious = withContext(Dispatchers.IO) {
                runCatching { container.hasPreviousBackup() }.getOrDefault(false)
            }
        }
    }

    fun message(text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()

    fun <T> process(operation: suspend () -> T, success: (T) -> Unit) {
        if (busy || restoring) return
        busy = true
        scope.launch {
            try {
                val result = withContext(NonCancellable + Dispatchers.IO) { runCatching { operation() } }
                result.onSuccess(success).onFailure { error ->
                    val reason = when (error) {
                        is BackupCapacityException -> error.message
                        is kotlinx.serialization.SerializationException -> "文件格式不正确"
                        is SecurityException -> "没有文件访问权限，请重新选择。"
                        is IllegalArgumentException -> when (error.cause) {
                            is java.security.GeneralSecurityException -> "密码错误或备份文件已损坏"
                            else -> "请检查备份格式、文件大小和访问权限。"
                        }
                        else -> null
                    }
                    message(reason ?: "操作失败，请检查文件和可用空间，再重试。")
                }
            } finally {
                busy = false
            }
        }
    }

    fun export(uri: Uri, password: CharArray?) {
        process({
            try {
                context.requireDocumentAccess(uri, write = true)
                val json = container.exportBackup()
                val bytes = if (password == null) json.encodeToByteArray() else BackupCipher.encrypt(json, password)
                val stream = context.contentResolver.openOutputStream(uri, "wt") ?: error("无法写入文件")
                stream.use { it.write(bytes) }
            } finally {
                password?.fill('\u0000')
            }
        }) { message("完整备份已导出") }
    }

    val plainExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
        if (it != null) export(it, null)
    }
    val secureExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) {
        destination = it
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) process({
            context.requireDocumentAccess(uri)
            val bytes = context.contentResolver.openInputStream(uri)?.use(::readBackupBytes) ?: error("无法读取文件")
            if (BackupCipher.isEncrypted(bytes)) bytes to null
            else null to DictImporterExporter.parseBackupForRestore(bytes.decodeToString(throwOnInvalidSequence = true))
        }) { (bytes, data) ->
            encrypted = bytes
            pending = data
        }
    }

    val appName = stringResource(R.string.app_name)
    SettingsActionRow(Icons.Rounded.Upload, "导出加密备份") {
        secureExport.launch("$appName-${LocalDate.now()}.wbk")
    }
    SettingsDivider()
    SettingsActionRow(Icons.Rounded.Upload, "导出明文 JSON 备份") {
        plainExport.launch("$appName-${LocalDate.now()}.json")
    }
    Text("明文文件包含学习记录、词书和个人设置。请妥善保管。", Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    SettingsDivider()
    SettingsActionRow(Icons.Rounded.Download, "导入恢复备份") { picker.launch(arrayOf("*/*")) }
    if (hasPrevious) {
        SettingsDivider()
        SettingsActionRow(Icons.Rounded.Download, "查看覆盖前的本机备份") {
            process({ container.readPreviousBackup() }) { pending = it }
        }
    }
    var confirmReset by remember { mutableStateOf(false) }
    SettingsDivider()
    SettingsActionRow(
        icon = Icons.Rounded.DeleteOutline,
        title = "清空学习记录",
        tint = MaterialTheme.colorScheme.error,
        onClick = { confirmReset = true },
    )
    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("清空学习记录") },
            text = { Text("将清空已学进度、学习统计、搜索历史与覆盖前的本机备份，生词本、自建单词本及导入词书将保留。") },
            confirmButton = {
                TextButton({
                    confirmReset = false
                    process({ container.clearLearningRecords() }) { message("已清空学习记录") }
                }) { Text("确认清空", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton({ confirmReset = false }) { Text("取消") } },
        )
    }
    if (busy || restoring) {
        AlertDialog(onDismissRequest = {}, title = { Text("正在处理数据…") },
            text = { LinearProgressIndicator(Modifier.fillMaxWidth()) }, confirmButton = {})
    } else if (destination != null || encrypted != null) {
        val output = destination
        PasswordDialog(output != null, onCancel = { destination = null; encrypted = null }) { password ->
            if (output != null) {
                destination = null
                export(output, password)
            } else {
                val bytes = checkNotNull(encrypted)
                process({
                    try {
                        DictImporterExporter.parseBackupForRestore(BackupCipher.decrypt(bytes, password))
                    } finally {
                        password.fill('\u0000')
                    }
                }) { encrypted = null; pending = it }
            }
        }
    }
    pending?.let { data ->
        RestoreDialog(data, dismiss = { pending = null }) { mode, extras ->
            pending = null
            process({ container.restoreBackup(data, mode, extras) }) { message("备份恢复完成") }
        }
    }
}

@Composable
private fun PasswordDialog(creating: Boolean, onCancel: () -> Unit, submit: (CharArray) -> Unit) {
    // 口令只在当前界面使用，不能写入系统保存的界面状态。
    var password by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    val valid = if (creating) password.length >= 10 && password == repeat else password.isNotEmpty()
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(if (creating) "设置备份密码" else "解锁备份") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (creating) Text("至少 10 个字符。请保存好密码，遗忘后无法找回。")
                OutlinedTextField(password, { password = it.take(256) }, label = { Text("备份密码") },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                if (creating) OutlinedTextField(repeat, { repeat = it.take(256) }, label = { Text("确认密码") },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    isError = repeat.isNotEmpty() && password != repeat)
            }
        },
        confirmButton = { TextButton({ submit(password.toCharArray()) }, enabled = valid) {
            Text(if (creating) "加密导出" else "解锁")
        } },
        dismissButton = { TextButton(onCancel) { Text("取消") } },
    )
}

@Composable
private fun RestoreDialog(data: FullBackupData, dismiss: () -> Unit, apply: (RestoreMode, Boolean) -> Unit) {
    var extras by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("确定覆盖本机记录？") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (data.progress.isEmpty()) Text("此备份没有单词进度。", color = MaterialTheme.colorScheme.error)
                    Text("将替换学习进度、每日统计和" +
                        (if (data.isLegacyWordbookFormat) "默认生词本" else "全部单词本") +
                        "，并清空搜索历史。覆盖前会在本机保留最近一份备份，搜索历史无法恢复。")
                }
            },
            confirmButton = { TextButton({ apply(RestoreMode.OVERWRITE, extras) }) {
                Text("确认覆盖", color = MaterialTheme.colorScheme.error)
            } },
            dismissButton = { TextButton({ confirm = false }) { Text("返回") } },
        )
        return
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("恢复备份") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${data.progress.size} 条词进度 · ${data.dailyStats.size} 天记录 · ${data.wordbooks.size} 个单词本 · ${data.customBooks.size} 本导入词书")
                if (data.settings != null || data.customBooks.isNotEmpty()) {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Checkbox(extras, { extras = it })
                        Text("同时恢复设置与导入词书")
                    }
                    Text("勾选后，即使选择智能合并，也会替换备份中包含的设置和同标识词书。", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { TextButton({ apply(RestoreMode.MERGE_LATEST, extras) }) { Text("智能合并") } },
        dismissButton = {
            Row {
                TextButton({ confirm = true }) { Text("覆盖恢复", color = MaterialTheme.colorScheme.error) }
                TextButton(dismiss) { Text("取消") }
            }
        },
    )
}
