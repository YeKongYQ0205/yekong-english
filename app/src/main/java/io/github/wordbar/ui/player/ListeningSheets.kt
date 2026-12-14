package io.github.wordbar.ui.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wordbar.di.AppContainer
import io.github.wordbar.engine.WordPlaybackCoordinator
import io.github.wordbar.model.Accent
import io.github.wordbar.model.DisplayMode
import io.github.wordbar.model.DisplaySettings
import io.github.wordbar.model.PlaybackSnapshot
import io.github.wordbar.model.PlayOrder
import io.github.wordbar.model.WordEntry
import io.github.wordbar.model.definition
import io.github.wordbar.overlay.MeaningReveal
import io.github.wordbar.overlay.forSession
import io.github.wordbar.overlay.reveal
import io.github.wordbar.overlay.withReveal
import io.github.wordbar.ui.components.SegmentedRow
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlaylistSheet(container: AppContainer, snapshot: PlaybackSnapshot, order: PlayOrder, onDismiss: () -> Unit) {
    val coordinator = container.coordinator
    // 先取得队列中的词条 ID，再按可见行加载单词，避免一次性读取整本书的详情。
    var ids by remember { mutableStateOf<List<Long>?>(null) }
    LaunchedEffect(snapshot.queueTotal, snapshot.dictKey, snapshot.playlistTitle, snapshot.sessionMode, order) {
        ids = coordinator.playlistIds()
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Text("播放列表", Modifier.padding(horizontal = 24.dp, vertical = 12.dp), style = MaterialTheme.typography.titleLarge)
        val queue = ids
        when {
            queue == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            queue.isEmpty() -> Text("列表为空", Modifier.padding(24.dp))
            else -> LazyColumn(
                state = rememberLazyListState(initialFirstVisibleItemIndex = (snapshot.queueIndex - 3).coerceIn(queue.indices)),
                modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp),
            ) {
                itemsIndexed(queue, key = { _, id -> id }) { index, id ->
                    var word by remember(id) { mutableStateOf<String?>(null) }
                    LaunchedEffect(id) { word = container.wordRepository.getWordById(id)?.word.orEmpty() }
                    val current = snapshot.currentWord?.id == id
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
                            .clickable(enabled = !word.isNullOrEmpty()) {
                                container.appScope.launch { coordinator.seekPlaylist(id) }
                                onDismiss()
                            }.padding(horizontal = 24.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("${index + 1}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                        Text(
                            text = word?.ifBlank { "词条不可用" } ?: "…",
                            modifier = Modifier.weight(1f).padding(horizontal = 16.dp),
                            fontSize = 18.sp,
                            fontWeight = if (current) FontWeight.Bold else FontWeight.Normal,
                            color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        )
                        if (current) Icon(Icons.Rounded.Check, "当前单词", tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ListeningDetail(
    word: WordEntry,
    settings: DisplaySettings,
    coordinator: WordPlaybackCoordinator,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(word.word, style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.primary)
            for (accent in Accent.entries) {
                val phonetic = if (accent == Accent.US) word.usPhonetic else word.ukPhonetic
                val label = if (accent == Accent.US) "美音" else "英音"
                Row(
                    Modifier.heightIn(min = 48.dp).clickable {
                        coordinator.speakText(word.word, accent)
                    },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.VolumeUp, "朗读$label")
                    Text(label)
                    if (!settings.hidePron && phonetic.isNotBlank()) Text("/$phonetic/")
                }
            }
            word.trans.filter { it.tran.isNotBlank() }.forEach { Text(it.definition(), fontSize = 18.sp) }
            word.sentences.filter { it.en.isNotBlank() }.forEach {
                ExampleLine(it.en, it.cn) { coordinator.speakText(it.en) }
            }
            word.exams.filter { it.en.isNotBlank() }.forEach {
                ExampleLine(it.en, it.src.ifBlank { "真题例句" }) { coordinator.speakText(it.en) }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun ExampleLine(example: String, subtitle: String, onSpeak: () -> Unit) {
    HorizontalDivider()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(example, fontSize = 18.sp, lineHeight = 27.sp)
            if (subtitle.isNotBlank()) Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton(onClick = onSpeak) { Icon(Icons.AutoMirrored.Rounded.VolumeUp, "朗读例句") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ListeningOptions(
    container: AppContainer,
    settings: DisplaySettings,
    remaining: Int?,
    onDismiss: () -> Unit,
    onStop: () -> Unit,
) {
    fun update(transform: (DisplaySettings) -> DisplaySettings) {
        container.appScope.launch { container.coordinator.updateSettings(transform) }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp)) {
            Text("播放设置", style = MaterialTheme.typography.titleLarge)
            val muted by container.speechEngine.muted.collectAsState()
            if (muted) {
                TextButton(onClick = { container.speechEngine.setMuted(false) }) {
                    Text("解除静音 · 恢复原播放设置")
                }
            } else {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 64.dp)
                        .toggleable(settings.autoSpeak, role = Role.Switch) { enabled ->
                            update { it.copy(autoSpeak = enabled) }
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("切词时自动朗读", Modifier.weight(1f))
                    Switch(checked = settings.autoSpeak, onCheckedChange = null)
                }
            }
            OptionMenu("朗读方案", settings.plans.active.name, settings.plans.all.map { it.name }) { index ->
                val id = settings.plans.all[index].id
                update { it.copy(plans = it.plans.select(id)) }
            }
            Text("切词方式", modifier = Modifier.padding(bottom = 8.dp))
            SegmentedRow(
                options = DisplayMode.entries.map { it to it.label },
                selected = settings.forSession(muted).displayMode,
                enabled = !muted,
            ) { mode -> update { it.copy(displayMode = mode) } }
            if (muted) {
                Text("静音中，按定时切词", modifier = Modifier.padding(top = 4.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("中文释义", modifier = Modifier.padding(top = 16.dp, bottom = 8.dp))
            SegmentedRow(
                options = MeaningReveal.entries.map { it to it.label },
                selected = settings.reveal,
            ) { reveal -> update { it.withReveal(reveal) } }
            val orders = listOf(PlayOrder.SEQ to "顺序", PlayOrder.RAND to "随机")
            OptionMenu("播放顺序", orders.first { it.first == settings.playOrder }.second,
                orders.map { it.second }) { index ->
                update { it.copy(playOrder = orders[index].first) }
            }
            var speed by remember(settings.speechRate) { mutableFloatStateOf(settings.speechRate) }
            Text("语速　${"%.2f".format(speed)}×")
            Slider(
                value = speed, onValueChange = { speed = it },
                valueRange = 0.6f..1.4f,
                onValueChangeFinished = { update { it.copy(speechRate = speed) } },
            )
            val timers = listOf(null, 10, 15, 30, 45, 60)
            OptionMenu("定时停止", remaining?.let { "剩余 $it 分钟" } ?: "关闭",
                timers.map { it?.let { n -> "$n 分钟" } ?: "关闭" }) { container.sleepTimer.set(timers[it]) }
            HorizontalDivider()
            TextButton(onClick = onStop, modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                Icon(Icons.Rounded.Stop, null, tint = MaterialTheme.colorScheme.error)
                Text("停止随身听", color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun OptionMenu(title: String, current: String, choices: List<String>, onSelect: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable { expanded = true },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title)
        Spacer(Modifier.width(12.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            Text(current, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                choices.forEachIndexed { index, choice ->
                    DropdownMenuItem(text = { Text(choice) }, onClick = {
                        expanded = false
                        onSelect(index)
                    })
                }
            }
        }
        Icon(Icons.Rounded.KeyboardArrowDown, null)
    }
}
