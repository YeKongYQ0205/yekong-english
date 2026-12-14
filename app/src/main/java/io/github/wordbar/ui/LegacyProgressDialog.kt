package io.github.wordbar.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.wordbar.di.AppContainer
import io.github.wordbar.model.DictMeta
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun LegacyProgressDialog(container: AppContainer) {
    val repo = container.wordRepository
    val pending by remember(repo) { repo.pendingAssignment() }.collectAsState(initial = 0)
    if (pending == 0) return
    var books by remember { mutableStateOf<List<DictMeta>?>(null) }
    var selected by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(pending) {
        books = runCatching { withContext(Dispatchers.IO) { repo.getAllDicts() } }.getOrNull()
        if (books == null) error = "未能读取词书，可重启重试。"
    }
    // 空键表示用户选择跳过关联，保留全局进度且不再重复询问。
    fun finish(key: String?) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    container.coordinatorImpl.withRestoreLock { repo.assignLegacy(key) }
                }
            } catch (_: Exception) {
                error = "关联失败，请重试。全局记录已保留。"
            } finally {
                busy = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = {},
        title = { Text("关联旧版学习记录") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                Text("旧版有 ${pending} 个已学词未记录来源。选择一本词书，只将其中匹配的词标为已学。回顾和时长保留在全局。")
                Spacer(Modifier.height(12.dp))
                books?.filter { it.totalCount > 0 }?.forEach { book ->
                    val checked = selected == book.key
                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
                        .selectable(checked, enabled = !busy, role = Role.RadioButton) { selected = book.key },
                        verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(checked, onClick = null)
                        Text(book.name, Modifier.padding(start = 10.dp))
                    }
                }
                Text("跳过后，旧记录只保留在全局，之后不再提示。", color = MaterialTheme.colorScheme.onSurfaceVariant)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        dismissButton = { TextButton({ finish(null) }, enabled = !busy) { Text("跳过") } },
        confirmButton = { Button({ finish(selected) }, enabled = selected != null && !busy) { Text("关联到此书") } },
    )
}
