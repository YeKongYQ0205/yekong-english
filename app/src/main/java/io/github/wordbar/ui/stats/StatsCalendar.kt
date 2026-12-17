package io.github.wordbar.ui.stats

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.wordbar.model.DailyStat
import io.github.wordbar.model.activeDay
import java.time.LocalDate
import androidx.compose.foundation.border
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import io.github.wordbar.data.WordRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.YearMonth

@Composable
internal fun CalendarSection(
    history: List<DailyStat>, today: LocalDate, selection: String, select: (String) -> Unit,
    repo: WordRepository, dictKey: String?, wide: Boolean, gap: Dp, short: Boolean,
) {
    val date = LocalDate.parse(selection)
    val month = YearMonth.from(date)
    val historyByDate = remember(history) { history.associateBy { it.dateKey } }
    val selected = historyByDate[selection] ?: DailyStat(selection)
    // 旧备份可能只有首次学习日期。补出的数量仅用于当前统计范围的日历，不写回历史。
    val recovered = remember(dictKey) { mutableStateMapOf<String, Int>() }
    fun statFor(day: String): DailyStat {
        val stat = historyByDate[day] ?: DailyStat(day)
        val known = recovered[day] ?: 0
        return if (known > stat.learnedCount) stat.copy(learnedCount = known) else stat
    }
    val dates = remember(month) { (1..month.lengthOfMonth()).map { month.atDay(it) } }
    val weeks = remember(dates) {
        (List<LocalDate?>(dates.first().dayOfWeek.value - 1) { null } + dates).chunked(7)
    }
    // 常规尺寸下日期只有一至两位，不必逐格探测字号。
    val fitDates = short || LocalDensity.current.fontScale > 1f || LocalWindowInfo.current.containerDpSize.width < 280.dp
    val count = dates.count { it <= today && statFor(it.toString()).activeDay }
    val colors = MaterialTheme.colorScheme
    var showWords by rememberSaveable(selection, dictKey) { mutableStateOf(false) }
    SplitCards(wide, if (wide) .62f else .75f, gap, first = {
        StatCard {
            Row(Modifier.fillMaxWidth().height(if (short) 28.dp else 44.dp),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                IconButton({ select(month.minusMonths(1).atEndOfMonth().toString()) }) {
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "上个月")
                }
                StatText("${date.year} 年 ${date.monthValue} 月", 16,
                    Modifier.weight(1.5f, false).clickable(onClickLabel = "回到今天") { select(today.toString()) },
                    bold = true)
                StatText("已学 $count 天", 13, Modifier.weight(1f, false), color = colors.onSurfaceVariant)
                IconButton({ select(minOf(month.plusMonths(1).atEndOfMonth(), today).toString()) },
                    enabled = month < YearMonth.from(today)) {
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "下个月")
                }
            }
            Row(Modifier.height(if (short) 16.dp else 24.dp)) {
                "一二三四五六日".forEach { day ->
                    Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                        StatText(day.toString(), 13, color = colors.onSurfaceVariant, autoFit = fitDates)
                    }
                }
            }
            weeks.forEach { week ->
                Row(Modifier.fillMaxWidth().weight(1f)) {
                    repeat(7) { col ->
                        val day = week.getOrNull(col)
                        if (day == null) {
                            Spacer(Modifier.weight(1f))
                        } else {
                            val item = statFor(day.toString())
                            CalendarCell(Modifier.weight(1f).fillMaxHeight().padding(if (short) 1.dp else 2.dp),
                                day, item, day == date, day <= today, fitDates) { select(day.toString()) }
                        }
                    }
                }
            }
            if (!wide) Row(Modifier.fillMaxWidth().height(if (short) 16.dp else 25.dp), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                StatText("颜色越深，新学越多", 13, color = colors.onSurfaceVariant)
                StatText("● 仅回顾或计时", 13, color = colors.secondary)
            }
        }
    }) {
        StatCard {
            val title = "${date.monthValue}月${date.dayOfMonth}日" + if (date == today) " · 今天" else ""
            CardHeading(title, if (wide) "新词" else "查看新词", Modifier.weight(.75f)) { showWords = true }
            val stat = statFor(selection)
            if (wide) {
                ChartMetric.entries.forEach { metric ->
                    Row(Modifier.weight(.5f).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        StatText(metric.label, 14, Modifier.weight(1f), color = colors.onSurfaceVariant)
                        StatText("${metric.display(metric.value(stat))} ${metric.unit}", 16, bold = true)
                    }
                }
            } else if (short) {
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    ChartMetric.entries.forEach { metric ->
                        StatText("${metric.label} ${metric.display(metric.value(stat))} ${metric.unit}", 13,
                            Modifier.weight(1f, false), bold = true)
                    }
                }
            } else {
                Box(Modifier.weight(1f)) { DayMetrics(stat) }
            }
        }
    }
    if (showWords) NewWordsSheet(repo, dictKey, selected, onLoaded = {
        if (it > selected.learnedCount) recovered[selection] = it
    }) { showWords = false }
}

@Composable
private fun CalendarCell(
    modifier: Modifier, day: LocalDate, item: DailyStat, selected: Boolean, enabled: Boolean,
    fitDate: Boolean, onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val n = item.learnedCount
    val bg = when {
        !enabled -> Color.Transparent
        n >= 35 -> colors.primary
        n >= 20 -> colors.primary.copy(alpha = .38f)
        n > 0 -> colors.primaryContainer
        else -> colors.background
    }
    val shape = RoundedCornerShape(9.dp)
    val cell = modifier.clip(shape).background(bg)
        .then(if (selected) Modifier.border(2.dp, colors.onSurface, shape) else Modifier)
        .selectable(selected, enabled = enabled, onClick = onClick)
        .semantics {
            contentDescription = "$day，新学 $n 词，回顾 ${item.reviewedCount} 次，${formatMinutes(item.studySeconds)}"
        }
        .then(if (n == 0 && item.activeDay) Modifier.drawBehind {
            drawCircle(colors.secondary, 2.dp.toPx(), Offset(size.width / 2, size.height - 4.dp.toPx()))
        } else Modifier)
    StatText(day.dayOfMonth.toString(), 14, cell.wrapContentSize(), bold = n >= 35, autoFit = fitDate, color = when {
        !enabled -> colors.onSurfaceVariant.copy(alpha = .48f)
        n >= 35 -> colors.onPrimary
        else -> colors.onSurface
    })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NewWordsSheet(
    repo: WordRepository, dictKey: String?, stat: DailyStat, onLoaded: (Int) -> Unit, close: () -> Unit,
) {
    val words by produceState<DayWords?>(null, repo, dictKey, stat.dateKey, stat.learnedCount) {
        val result = withContext(Dispatchers.IO) { repo.dayWords(stat, dictKey) }
        onLoaded(result.count)
        value = result
    }
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 16.dp)) {
            val result = words
            if (result == null) {
                Text("正在读取词条…", Modifier.padding(vertical = 12.dp))
            } else {
                Text("${stat.dateKey} · 新学 ${result.count} 词", fontWeight = FontWeight.Bold)
                if (result.count == 0) {
                    Text("这一天没有新学记录。", Modifier.padding(vertical = 12.dp))
                } else if (result.entries.size < result.count) {
                    Text("有 ${result.count - result.entries.size} 个历史词条已无法找到。", Modifier.padding(vertical = 8.dp))
                }
                LazyColumn {
                    items(result.entries) { word ->
                        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                            Text(word.word, fontWeight = FontWeight.SemiBold)
                            Text(word.summaryTrans(), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                    }
                }
            }
        }
    }
}
