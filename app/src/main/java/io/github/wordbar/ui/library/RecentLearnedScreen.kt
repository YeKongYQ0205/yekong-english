package io.github.wordbar.ui.library

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.ArrowDropUp
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wordbar.di.AppContainer
import io.github.wordbar.model.WordEntry
import io.github.wordbar.ui.components.WordListSection
import io.github.wordbar.ui.components.bounceClickable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class RecentDayOption(
    val offset: Int,
    val label: String,
    val dateKey: String,
)

/**
 * 显示本地最近三个自然日的已学词，顶部可切换日期。
 */
@Composable
fun RecentLearnedScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onNavigateToWordDetail: (Long) -> Unit,
    onListen: (String, List<WordEntry>) -> Unit,
) {
    val today = rememberCurrentLocalDate()
    // 最近三天按自然日生成，即使某天没有学习也保留对应的日期。
    val dayOptions = remember(today) {
        val keys = recentThreeDateKeys(today)
        listOf(
            RecentDayOption(offset = 0, label = "今天", dateKey = keys[0]),
            RecentDayOption(offset = 1, label = "昨天", dateKey = keys[1]),
            RecentDayOption(offset = 2, label = "前天", dateKey = keys[2]),
        )
    }
    val dateKeySet = remember(dayOptions) { dayOptions.mapTo(LinkedHashSet()) { it.dateKey } }

    // 观察已学数量，浏览期间有新增记录时重新加载。
    val recentCountSignal by remember(container, dateKeySet) {
        container.wordRepository.observeRecentLearnedCount(dateKeySet)
    }.collectAsState(initial = null)

    var selectedOffset by rememberSaveable { mutableIntStateOf(0) }
    var dropdownExpanded by remember { mutableStateOf(false) }
    var wordsByDate by remember { mutableStateOf<Map<String, List<WordEntry>>>(emptyMap()) }
    var isLoading by remember { mutableStateOf(true) }

    LaunchedEffect(container, dateKeySet, recentCountSignal) {
        if (recentCountSignal == null) return@LaunchedEffect
        isLoading = true
        val pairs = withContext(Dispatchers.IO) {
            container.wordRepository.getLearnedWordsByDates(dateKeySet)
        }
        wordsByDate = pairs.groupBy({ it.first }, { it.second })
        isLoading = false
    }

    BackHandler(enabled = dropdownExpanded) {
        dropdownExpanded = false
    }

    val activeDay = dayOptions.getOrElse(selectedOffset) { dayOptions.first() }
    val activeWords = remember(wordsByDate, activeDay.dateKey) {
        wordsByDate[activeDay.dateKey].orEmpty()
    }
    val sections = remember(activeWords) {
        if (activeWords.isEmpty()) emptyList() else listOf(WordListSection(headerTitle = null, words = activeWords))
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        LibraryWordList(
            container = container,
            title = activeDay.label,
            titleContent = {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .bounceClickable(pressedScale = 0.94f) {
                            dropdownExpanded = !dropdownExpanded
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = activeDay.label,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Icon(
                        imageVector = if (dropdownExpanded) Icons.Rounded.ArrowDropUp else Icons.Rounded.ArrowDropDown,
                        contentDescription = if (dropdownExpanded) "收起日期选择" else "切换日期",
                        tint = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.size(22.dp),
                    )
                }
            },
            sections = sections,
            onListen = if (isLoading) null else { words -> onListen("近日已学 · ${activeDay.label}", words) },
            onBack = onBack,
            onNavigateToWordDetail = onNavigateToWordDetail,
            emptyText = if (isLoading) "" else "${activeDay.label}暂无已学单词",
        )

        if (dropdownExpanded) {
            RecentDayDropdownOverlay(
                options = dayOptions,
                countsByDate = wordsByDate.mapValues { it.value.size },
                selectedOffset = activeDay.offset,
                onSelect = { offset ->
                    selectedOffset = offset
                    dropdownExpanded = false
                },
                onDismiss = { dropdownExpanded = false },
            )
        }
    }
}

@Composable
private fun RecentDayDropdownOverlay(
    options: List<RecentDayOption>,
    countsByDate: Map<String, Int>,
    selectedOffset: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize(),
    ) {
        // 透明区域覆盖状态栏和顶部栏，点击标题区域即可收起日期菜单。
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                )
                .statusBarsPadding()
                .height(60.dp),
        )

        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
                options.forEachIndexed { index, option ->
                    val selected = option.offset == selectedOffset
                    val count = countsByDate[option.dateKey] ?: 0
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                if (selected) {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                                } else {
                                    Color.Transparent
                                },
                            )
                            .bounceClickable(pressedScale = 0.99f) { onSelect(option.offset) }
                            .padding(horizontal = 24.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${option.label}  ${count}词",
                            fontSize = 16.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            modifier = Modifier.weight(1f),
                        )
                        if (selected) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = "已选中",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    if (index < options.lastIndex) {
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 20.dp),
                            thickness = 0.5.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                        )
                    }
                }
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.45f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
        )
    }
}
