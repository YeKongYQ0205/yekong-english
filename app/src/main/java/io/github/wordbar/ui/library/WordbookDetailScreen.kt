package io.github.wordbar.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import io.github.wordbar.model.WordbookIds
import io.github.wordbar.ui.components.WordListSection
import io.github.wordbar.ui.components.WordSearchField
import io.github.wordbar.ui.components.bounceClickable
import io.github.wordbar.ui.components.rememberWordSearch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 展示默认生词本或指定自建单词本中的词条。
 */
@Composable
fun WordbookDetailScreen(
    bookId: String,
    container: AppContainer,
    onBack: () -> Unit,
    onNavigateToWordDetail: (WordEntry) -> Unit,
    onListen: (String, List<WordEntry>) -> Unit,
) {
    val wordbooks by remember(container) {
        container.wordRepository.observeWordbooks()
    }.collectAsState(initial = emptyList())
    val wordsState by remember(container, bookId) {
        container.wordRepository.observeWordsInWordbook(bookId)
    }.collectAsState(initial = null)

    val bookMeta = remember(wordbooks, bookId) {
        wordbooks.firstOrNull { it.id == bookId }
    }
    // 默认生词本和星标共享成员关系，按固定标识识别，避免依赖显示名称。
    val isDefaultBook = bookId == WordbookIds.DEFAULT_VOCAB || (bookMeta?.isDefault == true)
    val title = bookMeta?.name ?: if (isDefaultBook) WordbookIds.DEFAULT_VOCAB_NAME else "单词本"

    val isLoading = wordsState == null
    val words = wordsState.orEmpty()
    val sections = remember(words) {
        if (words.isEmpty()) emptyList() else listOf(WordListSection(headerTitle = null, words = words))
    }

    var showAddWordSheet by remember { mutableStateOf(false) }

    LibraryWordList(
        container = container,
        title = title,
        sections = sections,
        onListen = if (isLoading) null else { words -> onListen("单词本 · $title", words) },
        onBack = onBack,
        onNavigateToWordDetail = onNavigateToWordDetail,
        customWordbookId = if (isDefaultBook) null else bookId,
        extraTopBarAction = if (!isDefaultBook) {
            {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .bounceClickable(pressedScale = 0.90f) { showAddWordSheet = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = "添加单词",
                        tint = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        } else {
            null
        },
        emptyText = if (isLoading) "" else "暂无收录单词",
    )

    if (showAddWordSheet && !isDefaultBook) {
        AddWordsToWordbookSheet(
            bookId = bookId,
            bookName = title,
            existingWordLowers = remember(words) { words.mapTo(HashSet()) { it.wordLower.trim().lowercase() } },
            container = container,
            onDismiss = { showAddWordSheet = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddWordsToWordbookSheet(
    bookId: String,
    bookName: String,
    existingWordLowers: Set<String>,
    container: AppContainer,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val searchFocusRequester = remember { FocusRequester() }

    var query by remember { mutableStateOf("") }
    val results = rememberWordSearch(container.wordRepository, query)

    LaunchedEffect(Unit) {
        searchFocusRequester.requestFocus()
        keyboardController?.show()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = {
            BottomSheetDefaults.DragHandle(color = MaterialTheme.colorScheme.outlineVariant)
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(bottom = 12.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "添加单词",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = bookName,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = "完成",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .bounceClickable {
                            focusManager.clearFocus()
                            keyboardController?.hide()
                            onDismiss()
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            WordSearchField(
                query = query,
                onQueryChange = { query = it },
                focusRequester = searchFocusRequester,
                placeholder = "搜索要添加的英文或中文",
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                background = MaterialTheme.colorScheme.background,
            )

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 180.dp, max = 380.dp),
            ) {
                when {
                    query.isBlank() -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(180.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "输入英文或中文搜索词条",
                                fontSize = 14.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    results.complete && results.words.isEmpty() -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(180.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "未找到相关单词",
                                fontSize = 14.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    else -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(vertical = 6.dp),
                        ) {
                            items(
                                items = results.words,
                                key = { word -> "add_${word.wordLower}" },
                            ) { word ->
                                val lowerKey = word.wordLower.trim().lowercase()
                                val isAdded = lowerKey in existingWordLowers
                                AddWordSearchRow(
                                    entry = word,
                                    isAdded = isAdded,
                                    onToggle = {
                                        container.appScope.launch(Dispatchers.IO) {
                                            if (isAdded) {
                                                container.wordRepository.removeWordFromWordbook(bookId, lowerKey)
                                            } else {
                                                container.wordRepository.addWordToWordbook(bookId, lowerKey)
                                            }
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AddWordSearchRow(
    entry: WordEntry,
    isAdded: Boolean,
    onToggle: () -> Unit,
) {
    val meaning = remember(entry) { entry.summaryTrans() }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .bounceClickable(pressedScale = 0.99f, onClick = onToggle)
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.word,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (meaning.isNotBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = meaning,
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        if (isAdded) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                    )
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = if (isAdded) Icons.Rounded.Check else Icons.Rounded.Add,
                    contentDescription = null,
                    tint = if (isAdded) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = if (isAdded) "已添加" else "添加",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (isAdded) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )
            }
        }
        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 20.dp),
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
        )
    }
}
