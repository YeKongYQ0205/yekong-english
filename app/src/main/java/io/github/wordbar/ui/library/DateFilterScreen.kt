package io.github.wordbar.ui.library

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.wordbar.di.AppContainer
import io.github.wordbar.model.DateWordCount
import io.github.wordbar.model.StatsCalculator
import io.github.wordbar.model.WordEntry
import io.github.wordbar.ui.components.BounceSurface
import io.github.wordbar.ui.components.WordListSection
import io.github.wordbar.ui.components.bounceClickable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

/**
 * [DateFilterScreen] 按年份组织的学习日期数据。
 */
data class DateYearGroup(
    val yearLabel: String,
    val dates: List<DateWordCount>,
)

/**
 * 相对 [today] 显示今天、昨天和前天，其余日期显示月日。
 * 跨年时由 [includeYearIfDifferent] 决定是否显示年份，无法解析的日期按原样返回。
 */
fun formatFriendlyDate(
    dateKey: String,
    today: LocalDate = LocalDate.now(),
    includeYearIfDifferent: Boolean = true,
): String {
    val parsed = runCatching { LocalDate.parse(dateKey.trim()) }.getOrNull() ?: return dateKey
    return when {
        parsed == today -> "今天"
        parsed == today.minusDays(1) -> "昨天"
        parsed == today.minusDays(2) -> "前天"
        parsed.year == today.year || !includeYearIfDifferent -> "${parsed.monthValue}月${parsed.dayOfMonth}日"
        else -> "${parsed.year}年${parsed.monthValue}月${parsed.dayOfMonth}日"
    }
}

/**
 * 按从近到远的顺序返回今天、昨天和前天的 ISO 日期键。
 */
fun recentThreeDateKeys(today: LocalDate = LocalDate.now()): List<String> = listOf(
    StatsCalculator.formatDate(today),
    StatsCalculator.formatDate(today.minusDays(1)),
    StatsCalculator.formatDate(today.minusDays(2)),
)

/**
 * 只保留学习数量为正的日期，按年份分组并从近到远排序。
 */
fun groupDateCountsByYear(dateCounts: List<DateWordCount>): List<DateYearGroup> {
    if (dateCounts.isEmpty()) return emptyList()
    val validSorted = dateCounts
        .filter { it.count > 0 && it.dateKey.isNotBlank() }
        .sortedByDescending { it.dateKey }
    if (validSorted.isEmpty()) return emptyList()

    val grouped = LinkedHashMap<String, MutableList<DateWordCount>>()
    for (item in validSorted) {
        val year = runCatching { LocalDate.parse(item.dateKey.trim()).year }.getOrNull()
        val label = if (year != null) "${year}年" else "其他"
        grouped.getOrPut(label) { mutableListOf() }.add(item)
    }
    return grouped.entries.map { (yearLabel, items) ->
        DateYearGroup(yearLabel = yearLabel, dates = items)
    }
}

/**
 * 将日期与词条配对的记录转为按日期倒序排列的 [WordListSection]，标题使用易读日期。
 */
fun buildLearnedDateSections(
    pairs: List<Pair<String, WordEntry>>,
    today: LocalDate = LocalDate.now(),
): List<WordListSection> {
    if (pairs.isEmpty()) return emptyList()
    val grouped = LinkedHashMap<String, MutableList<WordEntry>>()
    for ((dateKey, entry) in pairs) {
        if (dateKey.isBlank()) continue
        grouped.getOrPut(dateKey) { mutableListOf() }.add(entry)
    }
    return grouped.entries
        .sortedByDescending { it.key }
        .map { (dateKey, words) ->
            WordListSection(
                headerTitle = "${formatFriendlyDate(dateKey, today)}  ${words.size}词",
                words = words,
            )
        }
}

// 页面跨过午夜后需要更新相对日期，避免“今天”仍指向昨天。
@Composable
internal fun rememberCurrentLocalDate(): LocalDate {
    var today by remember { mutableStateOf(LocalDate.now()) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val now = LocalDate.now()
                if (now != today) {
                    today = now
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return today
}

private val DateSetSaver = listSaver<Set<String>, String>(
    save = { it.toList() },
    restore = { it.toSet() },
)

/**
 * 供 [AllLearnedScreen] 选择多个学习日期，按年份分组。
 */
@Composable
fun DateFilterScreen(
    container: AppContainer,
    initialSelectedDates: Set<String>,
    onConfirm: (Set<String>) -> Unit,
    onBack: () -> Unit,
) {
    val today = rememberCurrentLocalDate()
    var dateCounts by remember { mutableStateOf<List<DateWordCount>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var selectedDates by rememberSaveable(stateSaver = DateSetSaver) {
        mutableStateOf(initialSelectedDates)
    }

    LaunchedEffect(container) {
        isLoading = true
        dateCounts = withContext(Dispatchers.IO) {
            container.wordRepository.getLearnedDateCounts()
        }
        isLoading = false
    }

    val yearGroups = remember(dateCounts) { groupDateCountsByYear(dateCounts) }
    val availableDateKeys = remember(dateCounts) {
        dateCounts.asSequence().filter { it.count > 0 }.mapTo(LinkedHashSet()) { it.dateKey }
    }
    val effectiveSelectedDates = remember(selectedDates, availableDateKeys, isLoading) {
        if (isLoading) selectedDates else selectedDates.intersect(availableDateKeys)
    }
    val selectedWordCount = remember(dateCounts, effectiveSelectedDates) {
        dateCounts.sumOf { if (it.dateKey in effectiveSelectedDates) it.count else 0 }
    }
    val allSelected = availableDateKeys.isNotEmpty() && effectiveSelectedDates.size == availableDateKeys.size

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .height(48.dp),
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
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
                Text(
                    text = "按日期筛选",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.Center),
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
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
                        text = "已选 $selectedWordCount 词",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (availableDateKeys.isNotEmpty()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (effectiveSelectedDates.isNotEmpty() && !allSelected) {
                            Text(
                                text = "清空",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .bounceClickable(pressedScale = 0.94f) {
                                        selectedDates = emptySet()
                                    }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                        Text(
                            text = if (allSelected) "清空" else "全选",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .bounceClickable(pressedScale = 0.94f) {
                                    selectedDates = if (allSelected) emptySet() else availableDateKeys.toSet()
                                }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                if (!isLoading && yearGroups.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "暂无已学记录",
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 16.dp),
                    ) {
                        yearGroups.forEach { group ->
                            item(key = "year_${group.yearLabel}", contentType = "year") {
                                Text(
                                    text = group.yearLabel,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 6.dp),
                                )
                            }
                            items(
                                items = group.dates,
                                key = { "date_${it.dateKey}" },
                                contentType = { "date" },
                            ) { item ->
                                val checked = item.dateKey in effectiveSelectedDates
                                DateFilterRow(
                                    label = "${formatFriendlyDate(item.dateKey, today, includeYearIfDifferent = false)}  ${item.count}词",
                                    checked = checked,
                                    onToggle = {
                                        selectedDates = if (checked) {
                                            effectiveSelectedDates - item.dateKey
                                        } else {
                                            effectiveSelectedDates + item.dateKey
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.background,
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                    ) {
                        BounceSurface(
                            onClick = { onConfirm(effectiveSelectedDates) },
                            enabled = !isLoading,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp),
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                            border = null,
                            pressedScale = 0.97f,
                        ) {
                            Text(
                                text = "确定",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DateFilterRow(
    label: String,
    checked: Boolean,
    onToggle: () -> Unit,
) {
    val boxColor by animateColorAsState(
        targetValue = if (checked) MaterialTheme.colorScheme.primary else Color.Transparent,
        animationSpec = tween(150),
        label = "date_check_bg",
    )
    val borderColor by animateColorAsState(
        targetValue = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
        animationSpec = tween(150),
        label = "date_check_border",
    )

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .bounceClickable(pressedScale = 0.99f, onClick = onToggle)
                .padding(horizontal = 20.dp, vertical = 15.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(boxColor)
                    .border(1.5.dp, borderColor, RoundedCornerShape(6.dp)),
                contentAlignment = Alignment.Center,
            ) {
                androidx.compose.animation.AnimatedVisibility(
                    visible = checked,
                    enter = scaleIn(animationSpec = tween(140)),
                    exit = scaleOut(animationSpec = tween(120)),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = if (checked) "已选中" else null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
            Spacer(modifier = Modifier.width(16.dp))
            Text(
                text = label,
                fontSize = 16.sp,
                fontWeight = FontWeight.Normal,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 20.dp),
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
        )
    }
}
