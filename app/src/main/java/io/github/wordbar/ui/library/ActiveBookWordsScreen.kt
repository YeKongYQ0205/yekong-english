package io.github.wordbar.ui.library

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.github.wordbar.di.AppContainer
import io.github.wordbar.model.WordEntry
import io.github.wordbar.ui.components.WordListSection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 按字母顺序显示在学词书，可筛选已学和未学词。
 */
@Composable
fun ActiveBookWordsScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onNavigateToWordDetail: (Long) -> Unit,
) {
    val settings by container.coordinator.settings.collectAsState()
    val snapshot by container.coordinator.snapshot.collectAsState()

    val activeBookProgress by remember(container, settings.dictKey) {
        container.wordRepository.observeActiveBookProgress(settings.dictKey)
    }.collectAsState(initial = null)

    // 切换词书期间设置与播放快照可能先后更新，标题和词表应指向同一本书。
    val effectiveDictKey = activeBookProgress?.dictKey ?: settings.dictKey
    val title = activeBookProgress?.dictName?.takeIf { it.isNotBlank() }
        ?: snapshot.dictName.ifBlank { "在学词书" }

    var words by remember { mutableStateOf<List<WordEntry>>(emptyList()) }
    var learned by remember(effectiveDictKey) { mutableStateOf(emptySet<Long>()) }
    var filter by rememberSaveable(effectiveDictKey) { mutableStateOf(0) }
    var isLoading by remember { mutableStateOf(true) }

    LaunchedEffect(container, effectiveDictKey) {
        isLoading = true
        words = withContext(Dispatchers.IO) {
            container.wordRepository.getActiveBookWordsAlphabetical(effectiveDictKey)
        }
        isLoading = false
    }

    LaunchedEffect(effectiveDictKey, activeBookProgress?.learnedCount) {
        learned = withContext(Dispatchers.IO) {
            container.wordRepository.loadDictPool(effectiveDictKey).progressById.filterValues { it.isLearned }.keys
        }
    }
    val sections = remember(words, filter, learned) {
        val visible = if (filter == 0) words else words.filter { (it.id in learned) == (filter == 1) }
        if (visible.isEmpty()) emptyList() else listOf(WordListSection(headerTitle = null, words = visible))
    }

    LibraryWordList(
        container = container,
        title = title,
        sections = sections,
        onBack = onBack,
        onNavigateToWordDetail = onNavigateToWordDetail,
        emptyText = if (isLoading) "" else listOf("当前词书暂无单词", "还没有已学单词", "没有未学单词")[filter],
        extraTopBarAction = {
            val choices = listOf("全部", "已学", "未学")
            var expanded by remember { mutableStateOf(false) }
            Box {
                TextButton({ expanded = true }) { Text("${choices[filter]} ▾") }
                DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                    choices.forEachIndexed { i, label ->
                        DropdownMenuItem(text = { Text(label) }, onClick = { filter = i; expanded = false })
                    }
                }
            }
        },
    )
}
