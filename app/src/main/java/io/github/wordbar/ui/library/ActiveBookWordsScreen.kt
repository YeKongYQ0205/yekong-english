package io.github.wordbar.ui.library

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.wordbar.data.WordRepository
import io.github.wordbar.di.AppContainer
import io.github.wordbar.model.WordEntry
import io.github.wordbar.ui.components.MenuChevron
import io.github.wordbar.ui.components.WordListSection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// 仅保留在这个词表的返回栈条目中，退出词表即释放，不把整本词书写入保存状态。
private class ActiveBookListState : ViewModel() {
    var words by mutableStateOf<List<WordEntry>?>(null)
}

/**
 * 按字母顺序显示在学词书，可筛选已学和未学词。
 */
@Composable
fun ActiveBookWordsScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onNavigateToWordDetail: (WordEntry) -> Unit,
) {
    val settings by container.coordinator.settings.collectAsState()
    val snapshot by container.coordinator.snapshot.collectAsState()

    val activeBookProgress by remember(container, settings.dictKey) {
        container.wordRepository.observeActiveBookProgress(settings.dictKey)
    }.collectAsState(initial = null, context = Dispatchers.Default)

    // 切换词书期间设置与播放快照可能先后更新，标题和词表应指向同一本书。
    val effectiveDictKey = activeBookProgress?.dictKey ?: settings.dictKey
    val title = activeBookProgress?.dictName?.takeIf { it.isNotBlank() }
        ?: snapshot.dictName.ifBlank { "在学词书" }

    val state = viewModel(key = effectiveDictKey) { ActiveBookListState() }
    val words = state.words.orEmpty()
    var filter by rememberSaveable(effectiveDictKey) { mutableIntStateOf(0) }

    LaunchedEffect(container, effectiveDictKey) {
        // 内置词书只读，自定义词书返回时仍要读取可能更新的内容。
        if (state.words != null && !effectiveDictKey.startsWith(WordRepository.CUSTOM_BOOK_PREFIX)) {
            return@LaunchedEffect
        }
        state.words = withContext(Dispatchers.IO) {
            container.wordRepository.getActiveBookWordsAlphabetical(effectiveDictKey)
        }
    }

    // “全部”不需要学习记录。仅在筛选时观察本书的已学拼写，无需重建播放队列。
    val learned = if (filter == 0) emptySet() else key(effectiveDictKey) {
        remember(container, effectiveDictKey) {
            container.wordRepository.observeBookLearnedLowers(effectiveDictKey)
        }.collectAsState(initial = null, context = Dispatchers.Default).value
    }
    val sections = remember(words, filter, learned) {
        val visible = when {
            filter == 0 -> words
            learned == null -> emptyList()
            else -> words.filter { (it.wordLower in learned) == (filter == 1) }
        }
        if (visible.isEmpty()) emptyList() else listOf(WordListSection(headerTitle = null, words = visible))
    }

    LibraryWordList(
        container = container,
        title = title,
        sections = sections,
        onBack = onBack,
        onNavigateToWordDetail = onNavigateToWordDetail,
        emptyText = if (state.words == null || learned == null) "" else listOf("当前词书暂无单词", "还没有已学单词", "没有未学单词")[filter],
        extraTopBarAction = {
            val choices = listOf("全部", "已学", "未学")
            var expanded by remember { mutableStateOf(false) }
            Box {
                TextButton({ expanded = true }) {
                    Text(choices[filter])
                    MenuChevron(expanded, Modifier.size(18.dp))
                }
                DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                    choices.forEachIndexed { i, label ->
                        DropdownMenuItem(text = { Text(label) }, onClick = { filter = i; expanded = false })
                    }
                }
            }
        },
    )
}
