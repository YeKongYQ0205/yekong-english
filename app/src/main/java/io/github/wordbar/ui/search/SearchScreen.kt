package io.github.wordbar.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wordbar.di.AppContainer
import io.github.wordbar.model.WordEntry
import io.github.wordbar.ui.components.AnimatedStarButton
import io.github.wordbar.ui.components.WordSearchTopBar
import io.github.wordbar.ui.components.WordbookPickerSheet
import io.github.wordbar.ui.components.bounceClickable
import io.github.wordbar.ui.components.rememberWordSearch
import kotlinx.coroutines.launch

private data class SearchPickerTarget(
    val wordLower: String,
    val displayWord: String,
)

/**
 * 全屏搜索提供历史记录、延迟查询的候选词和收藏操作。
 */
@Composable
fun SearchScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onNavigateToWordDetail: (Long) -> Unit,
) {
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusRequester = remember { FocusRequester() }

    // 搜索结果可来自多本词书，星标按规范化拼写在同名单词间同步。
    val favoriteLowers by remember(container) {
        container.wordRepository.observeDefaultFavoriteLowers()
    }.collectAsState(initial = emptySet())

    val history by remember(container) {
        container.wordRepository.observeSearchHistory()
    }.collectAsState(initial = emptyList())

    var query by rememberSaveable { mutableStateOf("") }
    val results = rememberWordSearch(container.wordRepository, query)
    var pickerTarget by remember { mutableStateOf<SearchPickerTarget?>(null) }

    LaunchedEffect(Unit) {
        if (query.isEmpty()) {
            focusRequester.requestFocus()
            keyboardController?.show()
        }
    }

    @Composable
    fun ResultRow(entry: WordEntry?, wordLower: String, display: String) {
        SearchWordRow(
            word = display,
            meaning = entry?.summaryTrans().orEmpty(),
            isStarred = wordLower in favoriteLowers,
            onClick = {
                focusManager.clearFocus()
                keyboardController?.hide()
                if (entry == null) {
                    query = display
                } else {
                    container.appScope.launch { container.wordRepository.recordSearchHistory(entry) }
                    onNavigateToWordDetail(entry.id)
                }
            },
            onToggleStar = { container.appScope.launch { container.coordinator.toggleFavorite(wordLower) } },
            onLongPressStar = { pickerTarget = SearchPickerTarget(wordLower, display) },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        WordSearchTopBar(
            query = query,
            onQueryChange = { query = it },
            focusRequester = focusRequester,
            placeholder = "输入要查询的英文或中文",
            verticalPadding = 10.dp,
            onCancel = {
                focusManager.clearFocus()
                keyboardController?.hide()
                onBack()
            },
        )

        if (query.isBlank()) {
            if (history.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "搜索历史",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "清空",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .bounceClickable(pressedScale = 0.94f) {
                                container.appScope.launch {
                                    container.wordRepository.clearSearchHistory()
                                }
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 16.dp),
                ) {
                    items(
                        items = history,
                        key = { (item, _) -> "hist_${item.wordLower}" },
                    ) { (item, entry) ->
                        ResultRow(entry, entry?.wordLower ?: item.wordLower, entry?.word ?: item.displayWord)
                    }
                }
            }
        } else {
            if (results.complete && results.words.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = 48.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "未找到相关单词",
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 16.dp),
                ) {
                    items(
                        items = results.words,
                        key = { word -> "res_${word.id}" },
                    ) { word ->
                        ResultRow(word, word.wordLower, word.word)
                    }
                }
            }
        }
    }

    pickerTarget?.let { target ->
        WordbookPickerSheet(
            wordLower = target.wordLower,
            displayWord = target.displayWord,
            container = container,
            onDismiss = { pickerTarget = null },
        )
    }
}

@Composable
private fun SearchWordRow(
    word: String,
    meaning: String,
    isStarred: Boolean,
    onClick: () -> Unit,
    onToggleStar: () -> Unit,
    onLongPressStar: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .bounceClickable(pressedScale = 0.985f, onClick = onClick)
            .padding(start = 20.dp, end = 12.dp, top = 11.dp, bottom = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = word,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.alignByBaseline(),
            )
            if (meaning.isNotBlank()) {
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = meaning,
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .alignByBaseline(),
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        AnimatedStarButton(
            isStarred = isStarred,
            onClick = onToggleStar,
            onLongClick = onLongPressStar,
        )
    }
}
