package io.github.wordbar.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wordbar.model.WordEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/**
 * [WordListScaffold] 的输入分组。标题为空时可直接展示无分组词表。
 */
data class WordListSection(
    val headerTitle: String? = null,
    val words: List<WordEntry>,
)

/**
 * [WordListScaffold] 展开分组后交给 LazyColumn 的行。
 */
sealed interface WordListRow {
    val stableKey: String

    data class Header(
        val title: String,
        override val stableKey: String,
    ) : WordListRow

    data class Word(
        val entry: WordEntry,
        val wordKey: String,
        override val stableKey: String,
    ) : WordListRow
}

/**
 * 展开 [WordListSection] 后的列表和从零开始的跳转行号。
 */
data class MappedWordList(
    val rows: List<WordListRow>,
    // 滚动定位使用含分组标题的行号，播放队列则只计算单词。
    val firstRowIndexByWordLower: Map<String, Int>,
    val totalWordCount: Int,
    private val alphabetical: Boolean,
) {
    fun playlist(): List<WordEntry> = rows.mapNotNull { (it as? WordListRow.Word)?.entry }

    fun filterSuggestions(query: String, limit: Int = 50): List<WordEntry> {
        val trimmed = query.trim()
        if (trimmed.isEmpty() || limit <= 0) return emptyList()
        val lower = trimmed.lowercase()
        val results = mutableListOf<WordEntry>()
        firstRowIndexByWordLower[lower]?.let { results += (rows[it] as WordListRow.Word).entry }

        // 前缀命中足以填满一页时，无需再查子串和释义。
        if (alphabetical) {
            val index = rows.binarySearch { (it as WordListRow.Word).wordKey.compareTo(lower) }
            var i = if (index < 0) -index - 1 else index + 1
            while (i < rows.size && results.size < limit) {
                val row = rows[i++] as WordListRow.Word
                if (!row.wordKey.startsWith(lower)) break
                results += row.entry
            }
        }
        if (results.size == limit) return results

        val substrings = mutableListOf<WordEntry>()
        val meanings = linkedMapOf<String, WordEntry>()
        for ((index, row) in rows.withIndex()) {
            if (row !is WordListRow.Word) continue
            val key = row.wordKey
            if (key.isEmpty() || key == lower) continue
            when {
                key.startsWith(lower) -> {
                    if (!alphabetical && firstRowIndexByWordLower[key] == index) results += row.entry
                    if (results.size == limit) return results
                }
                key.contains(lower) -> {
                    if (substrings.size < limit && firstRowIndexByWordLower[key] == index) substrings += row.entry
                }
                meanings.size < limit && row.entry.trans.any { it.tran.contains(trimmed, ignoreCase = true) } ->
                    meanings.putIfAbsent(key, row.entry)
            }
        }
        results += substrings.take(limit - results.size)
        results += meanings.values.take(limit - results.size)
        return results
    }
}

/**
 * 把分组词表映射为稳定的列表行，并按匹配优先级生成搜索建议。
 */
object WordListRowMapper {

    fun flatten(sections: List<WordListSection>): MappedWordList {
        val total = sections.sumOf { it.words.size }
        val rows = ArrayList<WordListRow>(total + sections.size)
        val firstRows = HashMap<String, Int>(total)
        val repeats = HashMap<String, Int>()
        var alphabetical = true
        var previous = ""

        sections.forEachIndexed { sectionIndex, section ->
            if (section.words.isEmpty()) return@forEachIndexed

            val headerTitle = section.headerTitle
            if (!headerTitle.isNullOrBlank()) {
                alphabetical = false
                val headerKey = "hdr_$sectionIndex"
                rows += WordListRow.Header(title = headerTitle, stableKey = headerKey)
            }

            section.words.forEach { entry ->
                val key = normalizeWordLower(entry)
                if (key <= previous) alphabetical = false
                previous = key
                val base = "w_${sectionIndex}_${entry.id}_$key"
                val stableKey = if (key.isNotEmpty() && firstRows.putIfAbsent(key, rows.size) == null) {
                    base
                } else {
                    // 仅为重复拼写记录出现次数，以区分同名单词的行标识。
                    val n = (repeats[base] ?: 0) + 1
                    repeats[base] = n
                    "dup${n}_$base"
                }
                rows += WordListRow.Word(entry, key, stableKey)
            }
        }
        return MappedWordList(rows, firstRows, total, alphabetical)
    }
}

private fun normalizeWordLower(entry: WordEntry): String {
    return entry.wordLower.trim().lowercase().ifEmpty { entry.word.trim().lowercase() }
}

private data class PendingWordJump(
    val targetIndex: Int,
    val nonce: Int,
)

private val StringSetSaver = listSaver<Set<String>, String>(
    save = { it.toList() },
    restore = { it.toSet() },
)

/**
 * 多个词表共用的列表，支持搜索定位、短暂高亮、统一隐藏释义、
 * 行内展开、点读、收藏、选择单词本和查看详情。
 */
@Composable
fun WordListScaffold(
    title: String,
    sections: List<WordListSection>,
    favoriteLowers: Set<String>,
    preferUk: Boolean,
    hidePron: Boolean,
    onBack: () -> Unit,
    onSpeak: (WordEntry) -> Unit,
    onStarClick: (WordEntry) -> Unit,
    onStarLongClick: (WordEntry) -> Unit,
    onOpenDetail: (WordEntry) -> Unit,
    modifier: Modifier = Modifier,
    titleContent: (@Composable () -> Unit)? = null,
    subHeaderTrailing: (@Composable () -> Unit)? = null,
    extraTopBarAction: (@Composable () -> Unit)? = null,
    allStarredOverride: Boolean = false,
    onListen: ((List<WordEntry>) -> Unit)? = null,
    emptyText: String = "暂无单词",
) {
    val listState = rememberLazyListState()
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val searchFocusRequester = remember { FocusRequester() }

    val mapped = remember(sections) { WordListRowMapper.flatten(sections) }

    var showAllDefinitions by rememberSaveable { mutableStateOf(false) }
    var expandedWordLowers by rememberSaveable(stateSaver = StringSetSaver) {
        mutableStateOf(emptySet())
    }
    var isSearching by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }

    var highlightedWordLower by remember { mutableStateOf<String?>(null) }
    var highlightNonce by remember { mutableIntStateOf(0) }
    var pendingJump by remember { mutableStateOf<PendingWordJump?>(null) }

    val trimmedQuery = searchQuery.trim()
    val suggestions = remember(isSearching, sections, trimmedQuery) {
        if (!isSearching || trimmedQuery.isEmpty()) {
            emptyList()
        } else {
            mapped.filterSuggestions(trimmedQuery)
        }
    }

    fun closeSearch() {
        isSearching = false
        searchQuery = ""
        focusManager.clearFocus()
        keyboardController?.hide()
    }

    fun handleSuggestionClick(word: WordEntry) {
        val wordKey = normalizeWordLower(word)
        closeSearch()
        if (wordKey.isEmpty()) return

        expandedWordLowers = expandedWordLowers + wordKey
        val targetIndex = mapped.firstRowIndexByWordLower[wordKey] ?: return
        val nextNonce = highlightNonce + 1
        highlightNonce = nextNonce
        highlightedWordLower = wordKey
        pendingJump = PendingWordJump(targetIndex = targetIndex, nonce = nextNonce)
    }

    BackHandler(enabled = isSearching) {
        closeSearch()
    }

    LaunchedEffect(isSearching) {
        if (isSearching) {
            searchFocusRequester.requestFocus()
            keyboardController?.show()
        }
    }

    LaunchedEffect(pendingJump?.nonce) {
        val jump = pendingJump ?: return@LaunchedEffect
        try {
            if (jump.targetIndex in mapped.rows.indices) {
                listState.animateScrollToItem(jump.targetIndex)
            }
        } catch (_: CancellationException) {
            // 手势可中断滚动动画，只有当前协程也被取消时才继续抛出取消异常。
            coroutineContext.ensureActive()
        }
        delay(1200L)
        if (highlightNonce == jump.nonce) {
            highlightedWordLower = null
        }
    }

    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .then(if (isSearching) Modifier.imePadding() else Modifier),
        ) {
            val search = updateTransition(isSearching, label = "list_search")
            val expansion by search.searchExpansion { it }
            Box {
                if (!isSearching || !search.currentState) {
                    val toolbar = if (isSearching) Modifier.disableDuringExit() else Modifier
                    Box(toolbar.graphicsLayer { alpha = (1f - expansion * 2f).coerceIn(0f, 1f) }) {
                        WordListNormalTopBar(
                            title = title,
                            titleContent = titleContent,
                            showAllDefinitions = showAllDefinitions,
                            extraTopBarAction = extraTopBarAction,
                            onBack = onBack,
                            onOpenSearch = { isSearching = true },
                            onToggleShowAll = { showAllDefinitions = !showAllDefinitions },
                        )
                    }
                }
                if (isSearching || search.currentState) {
                    WordSearchTopBar(
                        query = searchQuery,
                        onQueryChange = { searchQuery = it },
                        focusRequester = searchFocusRequester,
                        placeholder = "搜索词表内单词",
                        onCancel = ::closeSearch,
                        expansion = { expansion },
                        iconInset = 12.dp + 40.dp + 2.dp + 20.dp, // 边距、释义按钮、间距及搜索按钮半宽
                        active = isSearching,
                    )
                }
            }

            // 各词表加载期间传入空提示。保留工具栏和筛选操作，等数据就绪再显示词数和搜索结果。
            val waitingForWords = mapped.rows.isEmpty() && emptyText.isEmpty()
            val opacity by animateFloatAsState(if (waitingForWords) 0f else 1f, tween(160), label = "word_list")
            // 键盘弹出后若只剩一两行，优先给候选词留出可点击的空间。
            BoxWithConstraints {
                if (!isSearching || maxHeight >= 112.dp) {
                    WordListSubHeader(
                        totalWordCount = mapped.totalWordCount.takeUnless { waitingForWords },
                        countAlpha = { opacity },
                        trailing = subHeaderTrailing,
                    )
                }
            }

            if (waitingForWords) return@Column
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .graphicsLayer { alpha = opacity },
            ) {
                if (mapped.rows.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 24.dp, vertical = 24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = emptyText,
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = if (onListen != null && !isSearching) 96.dp else 24.dp),
                    ) {
                        items(
                            items = mapped.rows,
                            key = { it.stableKey },
                            contentType = { row ->
                                when (row) {
                                    is WordListRow.Header -> "header"
                                    is WordListRow.Word -> "word"
                                }
                            },
                        ) { row ->
                            when (row) {
                                is WordListRow.Header -> {
                                    WordListHeaderRow(title = row.title)
                                }
                                is WordListRow.Word -> {
                                    val entry = row.entry
                                    val wordKey = row.wordKey
                                    val isIndividuallyExpanded = wordKey in expandedWordLowers
                                    val isExpanded = showAllDefinitions || isIndividuallyExpanded
                                    val isHighlighted = highlightedWordLower == wordKey
                                    val isStarred = allStarredOverride || wordKey in favoriteLowers

                                    WordListItemRow(
                                        entry = entry,
                                        isExpanded = isExpanded,
                                        isIndividuallyActive = isIndividuallyExpanded || isHighlighted,
                                        isHighlighted = isHighlighted,
                                        isStarred = isStarred,
                                        preferUk = preferUk,
                                        hidePron = hidePron,
                                        onToggleExpand = {
                                            expandedWordLowers = if (isIndividuallyExpanded) {
                                                expandedWordLowers - wordKey
                                            } else {
                                                expandedWordLowers + wordKey
                                            }
                                        },
                                        onSpeak = { onSpeak(entry) },
                                        onStarClick = { onStarClick(entry) },
                                        onStarLongClick = { onStarLongClick(entry) },
                                        onOpenDetail = { onOpenDetail(entry) },
                                    )
                                }
                            }
                        }
                    }
                }

                if (!isSearching && onListen != null && mapped.totalWordCount > 0) {
                    Button(
                        onClick = { onListen(mapped.playlist()) },
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp),
                        contentPadding = PaddingValues(horizontal = 26.dp, vertical = 14.dp),
                    ) {
                        Icon(Icons.Rounded.Headphones, null, Modifier.size(21.dp))
                        Spacer(Modifier.width(10.dp))
                        Text("随身听 · ${mapped.totalWordCount} 词", fontSize = 16.sp)
                    }
                }
                if (isSearching && trimmedQuery.isNotEmpty()) {
                    WordListSuggestionsOverlay(
                        suggestions = suggestions,
                        onSelectSuggestion = ::handleSuggestionClick,
                    )
                }
            }
        }
    }
}

@Composable
private fun WordListNormalTopBar(
    title: String,
    titleContent: (@Composable () -> Unit)?,
    showAllDefinitions: Boolean,
    extraTopBarAction: (@Composable () -> Unit)?,
    onBack: () -> Unit,
    onOpenSearch: () -> Unit,
    onToggleShowAll: () -> Unit,
) {
    CenteredTopBarLayout(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .height(48.dp),
        leading = {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .bounceClickable(pressedScale = 0.90f, onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                    contentDescription = "返回",
                    tint = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.size(28.dp),
                )
            }
        },
        center = {
            if (titleContent != null) {
                titleContent()
            } else {
                Text(
                    text = title,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        trailing = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                extraTopBarAction?.invoke()
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .bounceClickable(pressedScale = 0.90f, onClick = onOpenSearch),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = "搜索词表",
                        tint = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .bounceClickable(pressedScale = 0.90f, onClick = onToggleShowAll),
                    contentAlignment = Alignment.Center,
                ) {
                    SelectionIcon(
                        selected = showAllDefinitions,
                        inactiveIcon = Icons.Rounded.VisibilityOff,
                        activeIcon = Icons.Rounded.Visibility,
                        description = if (showAllDefinitions) "隐藏全部释义" else "显示全部释义",
                        tint = MaterialTheme.colorScheme.onBackground,
                        activeTint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        },
    )
}

@Composable
private fun CenteredTopBarLayout(
    leading: @Composable () -> Unit,
    center: @Composable () -> Unit,
    trailing: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    Layout(
        modifier = modifier,
        content = {
            Box(contentAlignment = Alignment.CenterStart) { leading() }
            Box(contentAlignment = Alignment.Center) { center() }
            Box(contentAlignment = Alignment.CenterEnd) { trailing() }
        },
    ) { measurables, constraints ->
        val totalWidth = constraints.maxWidth
        val looseConstraints = constraints.copy(minWidth = 0, minHeight = 0)
        val leadingPlaceable = measurables[0].measure(looseConstraints)
        val trailingPlaceable = measurables[2].measure(looseConstraints)
        val gapPx = 8.dp.roundToPx()
        val maxCenterWidth = (totalWidth - leadingPlaceable.width - trailingPlaceable.width - gapPx * 2)
            .coerceAtLeast(0)
        val centerPlaceable = measurables[1].measure(
            looseConstraints.copy(maxWidth = maxCenterWidth),
        )
        val layoutHeight = maxOf(
            constraints.minHeight,
            leadingPlaceable.height,
            centerPlaceable.height,
            trailingPlaceable.height,
        )

        layout(totalWidth, layoutHeight) {
            leadingPlaceable.placeRelative(
                x = 0,
                y = (layoutHeight - leadingPlaceable.height) / 2,
            )
            trailingPlaceable.placeRelative(
                x = totalWidth - trailingPlaceable.width,
                y = (layoutHeight - trailingPlaceable.height) / 2,
            )
            val minCenterX = leadingPlaceable.width + gapPx
            val maxCenterX = (totalWidth - trailingPlaceable.width - gapPx - centerPlaceable.width)
                .coerceAtLeast(minCenterX)
            val idealCenterX = (totalWidth - centerPlaceable.width) / 2
            centerPlaceable.placeRelative(
                x = idealCenterX.coerceIn(minCenterX, maxCenterX),
                y = (layoutHeight - centerPlaceable.height) / 2,
            )
        }
    }
}

@Composable
private fun WordListSubHeader(
    totalWordCount: Int?,
    countAlpha: () -> Float,
    trailing: (@Composable () -> Unit)?,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        if (totalWordCount == null) {
            Spacer(Modifier.height(24.dp))
        } else Row(
            modifier = Modifier.graphicsLayer { alpha = countAlpha() },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(14.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)),
            )
            Text(
                text = "$totalWordCount 词",
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        trailing?.invoke()
    }
}

@Composable
private fun WordListHeaderRow(
    title: String,
) {
    Text(
        text = title,
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 6.dp),
    )
}

@Composable
private fun WordListItemRow(
    entry: WordEntry,
    isExpanded: Boolean,
    isIndividuallyActive: Boolean,
    isHighlighted: Boolean,
    isStarred: Boolean,
    preferUk: Boolean,
    hidePron: Boolean,
    onToggleExpand: () -> Unit,
    onSpeak: () -> Unit,
    onStarClick: () -> Unit,
    onStarLongClick: () -> Unit,
    onOpenDetail: () -> Unit,
) {
    val bgTarget = when {
        isHighlighted -> MaterialTheme.colorScheme.primaryContainer
        isIndividuallyActive -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        else -> Color.Transparent
    }
    val rowBackground by animateColorAsState(
        targetValue = bgTarget,
        animationSpec = tween(durationMillis = if (isHighlighted) 200 else 320),
        label = "word_list_row_bg",
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(rowBackground)
            .bounceClickable(
                pressedScale = 0.99f,
                hapticFeedback = false,
                onClick = onToggleExpand,
            )
            .animateContentSize(
                animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
            ),
    ) {
        if (!isExpanded) {
            Text(
                text = entry.word,
                fontSize = 17.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
            )
        } else {
            val phonetic = remember(entry, preferUk) { entry.primaryPhonetic(preferUk) }
            val meaning = remember(entry) { entry.summaryTrans() }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 10.dp, top = 12.dp, bottom = 12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = entry.word,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isIndividuallyActive) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (!hidePron && phonetic.isNotBlank()) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "/$phonetic/",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .bounceClickable(pressedScale = 0.88f, onClick = onSpeak),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                            contentDescription = "朗读 ${entry.word}",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(17.dp),
                        )
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (meaning.isNotBlank()) {
                        Text(
                            text = meaning,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    AnimatedStarButton(
                        isStarred = isStarred,
                        onClick = onStarClick,
                        onLongClick = onStarLongClick,
                        iconSize = 20.dp,
                    )
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .bounceClickable(pressedScale = 0.88f, onClick = onOpenDetail),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = "查看释义详情",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }

        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 20.dp),
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
        )
    }
}

@Composable
private fun WordListSuggestionsOverlay(
    suggestions: List<WordEntry>,
    onSelectSuggestion: (WordEntry) -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.surface,
    ) {
        if (suggestions.isEmpty()) {
            EmptySearchResult()
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 6.dp),
            ) {
                items(
                    items = suggestions,
                    key = { word -> "sug_${normalizeWordLower(word)}" },
                ) { word ->
                    WordListSuggestionRow(
                        entry = word,
                        onClick = { onSelectSuggestion(word) },
                    )
                }
            }
        }
    }
}

@Composable
private fun WordListSuggestionRow(
    entry: WordEntry,
    onClick: () -> Unit,
) {
    val meaning = remember(entry) { entry.summaryTrans() }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .bounceClickable(pressedScale = 0.985f, onClick = onClick)
                .padding(horizontal = 20.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = entry.word,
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
        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 20.dp),
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
        )
    }
}
