package io.github.wordbar.ui.stats

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wordbar.model.DailyStat
import io.github.wordbar.model.activeDay
import java.time.LocalDate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.modifiers.TextAutoSizeLayoutScope
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.offset
import io.github.wordbar.model.ActiveBookProgress
import io.github.wordbar.model.StatsSummary
import io.github.wordbar.model.longestStudyStreak
import kotlin.math.ceil

@Composable
internal fun StatText(
    text: String, size: Int, modifier: Modifier = Modifier, bold: Boolean = false,
    color: Color = MaterialTheme.colorScheme.onSurface,
    autoFit: Boolean = true,
) {
    // 优先遵循系统字号，仅在单行数据放不下时缩小字号。
    val minimum = with(LocalDensity.current) { 10.dp.toSp() }
    BasicText(text, modifier, maxLines = 1, overflow = TextOverflow.Ellipsis,
        style = TextStyle(color = color, fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal),
        autoSize = if (autoFit) StatAutoSize(minOf(minimum.value, 10f).sp, size.sp) else null)
}

/** 先测目标字号，只有单行放不下时才二分查找更小的字号。 */
private data class StatAutoSize(val minimum: TextUnit, val target: TextUnit) : TextAutoSize {
    override fun TextAutoSizeLayoutScope.getFontSize(constraints: Constraints, text: AnnotatedString): TextUnit {
        fun fits(size: TextUnit): Boolean {
            val result = performLayout(constraints, text, size)
            // 单行省略模式下，即使水平方向没有省略，字形底部也可能被矮卡片裁掉。
            return !result.hasVisualOverflow && result.lineCount == 1 && !result.isLineEllipsized(0) &&
                result.getLineBottom(0) <= constraints.maxHeight
        }
        if (fits(target)) return target
        var low = ceil(minimum.value).toInt()
        var high = target.value.toInt() - 1
        var best = minimum
        while (low <= high) {
            val middle = (low + high) / 2
            if (fits(middle.sp)) {
                best = middle.sp
                low = middle + 1
            } else high = middle - 1
        }
        return best
    }
}

@Composable
internal fun SplitCards(
    wide: Boolean, fraction: Float, gap: Dp,
    first: @Composable () -> Unit, second: @Composable () -> Unit,
) {
    if (wide) {
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(gap)) {
            Box(Modifier.weight(fraction).fillMaxHeight()) { first() }
            Box(Modifier.weight(1f - fraction).fillMaxHeight()) { second() }
        }
    } else {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(gap)) {
            Box(Modifier.weight(fraction).fillMaxWidth()) { first() }
            Box(Modifier.weight(1f - fraction).fillMaxWidth()) { second() }
        }
    }
}

@Composable
internal fun StatCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    // 只有内边距依赖尺寸，在测量时计算即可，避免每张卡片再组合一次。
    Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(21.dp))
        .layout { measurable, constraints ->
            val x = if (constraints.maxWidth < 330.dp.roundToPx()) 12.dp.roundToPx() else 17.dp.roundToPx()
            val y = when {
                constraints.maxHeight < 125.dp.roundToPx() -> 4.dp
                constraints.maxHeight < 200.dp.roundToPx() -> 9.dp
                else -> 15.dp
            }.roundToPx()
            val child = measurable.measure(constraints.offset(-2 * x, -2 * y))
            layout(constraints.constrainWidth(child.width + 2 * x), constraints.constrainHeight(child.height + 2 * y)) {
                child.placeRelative(x, y)
            }
        }, content = content)
}

@Composable
internal fun CardHeading(title: String, label: String, modifier: Modifier, onClick: () -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        StatText(title, 18, Modifier.weight(1f), bold = true)
        Row(Modifier.fillMaxHeight().clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
            StatText(label, 14, color = primary)
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(17.dp), primary)
        }
    }
}

@Composable
private fun Highlight(
    title: String, value: Int, lifetime: Boolean = false,
    onStudy: (() -> Unit)? = null,
    action: @Composable () -> Unit = {}, footer: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val sky = colors.primaryContainer
    BoxWithConstraints(Modifier.fillMaxSize().clip(RoundedCornerShape(21.dp)).background(sky)) {
        val compact = maxHeight < 185.dp
        MountainScene(Modifier.align(Alignment.CenterEnd).fillMaxWidth(if (lifetime) .53f else .62f)
            .fillMaxHeight(), sky, sky.luminance() < .5f)
        Column(Modifier.fillMaxSize().padding(if (compact) 10.dp else 16.dp)) {
            Row(Modifier.weight(.6f), verticalAlignment = Alignment.CenterVertically) {
                StatText(title, 16, bold = true, color = colors.primary)
                Spacer(Modifier.width(8.dp))
                action()
            }
            Row(Modifier.weight(1f).fillMaxWidth(.48f), verticalAlignment = Alignment.CenterVertically) {
                StatText("%,d".format(value), if (compact) 40 else 52,
                    Modifier.weight(1f, fill = false), bold = true)
                StatText(" 词", 16)
                if (onStudy != null) {
                    StatText("去学习 ›", 13, Modifier.weight(1.5f, fill = false)
                        .clickable(onClickLabel = "今天还没有学习记录，去学习页", onClick = onStudy)
                        .padding(6.dp), color = colors.primary)
                }
            }
            Box(Modifier.weight(if (lifetime) .55f else 1.15f).fillMaxWidth()
                .clip(RoundedCornerShape(if (lifetime) 9.dp else 15.dp))
                .then(if (lifetime) Modifier else Modifier.background(colors.surface)),
                contentAlignment = Alignment.CenterStart) { footer() }
        }
    }
}

@Composable
internal fun TodayCard(stat: DailyStat, goal: Int, onGoal: () -> Unit, onStudy: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Highlight("今日新学", stat.learnedCount, onStudy = onStudy.takeUnless { stat.activeDay }, action = {
        Box(Modifier.fillMaxHeight().clickable(onClickLabel = "编辑每日新学目标", onClick = onGoal),
            contentAlignment = Alignment.Center) {
            val label = when {
                goal == 0 -> "设目标"
                stat.learnedCount >= goal -> "已达标 · $goal"
                else -> "目标 $goal"
            }
            StatText(label, 13, Modifier.background(colors.surface, CircleShape)
                .padding(horizontal = 8.dp, vertical = 2.dp), color = colors.primary)
        }
    }) {
        DayMetrics(stat, showNew = false)
    }
}

@Composable
internal fun DayMetrics(stat: DailyStat, showNew: Boolean = true) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxSize().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        ChartMetric.entries.drop(if (showNew) 0 else 1).forEachIndexed { index, metric ->
            if (index > 0) Box(Modifier.width(1.dp).fillMaxHeight(.74f).background(colors.surfaceVariant))
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center) {
                StatText(metric.display(metric.value(stat)).toString(), 24,
                    Modifier.weight(1.6f, fill = false), bold = true)
                StatText("${metric.label}（${metric.unit}）", 13, Modifier.weight(1f, fill = false),
                    color = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun BookCard(
    modifier: Modifier, book: ActiveBookProgress?, remaining: Int?, recent: Int,
    onOpenBook: () -> Unit, onStudy: () -> Unit, onSwitch: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var details by rememberSaveable(book?.dictKey) { mutableStateOf(false) }
    StatCard(modifier) {
        Row(Modifier.weight(.42f), verticalAlignment = Alignment.CenterVertically) {
            StatText("在学词书", 18, Modifier.weight(1f), bold = true)
            Box(Modifier.fillMaxHeight().clickable(onClick = onSwitch).padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center) {
                StatText("换本词书", 14, color = colors.primary)
            }
            Row(Modifier.fillMaxHeight().clickable { details = true },
                verticalAlignment = Alignment.CenterVertically) {
                StatText("查看进度", 14, color = colors.primary)
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(17.dp), colors.primary)
            }
        }
        if (book == null) return@StatCard
        val fraction = (book.learnedCount.toFloat() / book.totalCount.coerceAtLeast(1)).coerceIn(0f, 1f)
        Row(Modifier.weight(1f).fillMaxWidth().clickable(onClickLabel = "查看本书单词", onClick = onOpenBook),
            horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            ProgressRing(fraction, Modifier.sizeIn(maxWidth = 98.dp, maxHeight = 98.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.SpaceEvenly) {
                StatText(book.dictName, 17, Modifier.weight(1.25f, false), bold = true)
                StatText("已学 %,d / %,d 词".format(book.learnedCount, book.totalCount),
                    15, Modifier.weight(1f, false))
                val hint = when {
                    book.totalCount == 0 -> "词书为空，换本词书"
                    book.unlearnedCount == 0 -> "已学完，去回顾"
                    remaining != null -> "剩余 ${book.unlearnedCount} 词 · 约需 $remaining 天"
                    else -> "剩余 ${book.unlearnedCount} 词"
                }
                StatText(hint, 13, Modifier.weight(1f, false).then(when {
                    book.totalCount == 0 -> Modifier.clickable(onClick = onSwitch)
                    book.unlearnedCount == 0 -> Modifier.clickable(onClick = onStudy)
                    else -> Modifier
                }), color = colors.onSurfaceVariant)
            }
        }
    }
    if (details && book != null) {
        BookProgressSheet(book, remaining, recent, close = { details = false }) {
            details = false
            onOpenBook()
        }
    }
}

@Composable
private fun ProgressRing(fraction: Float, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val progress by animateFloatAsState(fraction, label = "book")
    Box(modifier.aspectRatio(1f), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().padding(6.dp)) {
            val stroke = Stroke(width = size.minDimension * .098f, cap = StrokeCap.Round)
            drawCircle(colors.primaryContainer, style = stroke)
            drawArc(colors.primary, -90f, 360f * progress, false, style = stroke)
        }
        val percent = if (fraction > 0 && fraction < .01f) "<1%" else "${(fraction * 100).toInt()}%"
        StatText(percent, 23, Modifier.padding(horizontal = 10.dp), bold = true)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BookProgressSheet(
    book: ActiveBookProgress, remaining: Int?, recent: Int, close: () -> Unit, onOpenBook: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val fraction = (book.learnedCount.toFloat() / book.totalCount.coerceAtLeast(1)).coerceIn(0f, 1f)
    val estimate = when {
        book.totalCount == 0 -> "词书为空"
        book.unlearnedCount == 0 -> "已学完"
        remaining != null -> "$remaining 天"
        else -> "暂无估算"
    }
    ModalBottomSheet(onDismissRequest = close, containerColor = colors.surface,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            StatText("在学词书 · ${book.dictName}", 18, bold = true)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically) {
                ProgressRing(fraction, Modifier.sizeIn(maxWidth = 105.dp).clickable(onClick = onOpenBook))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("本书已学" to "${book.learnedCount} 词", "剩余" to "${book.unlearnedCount} 词",
                        "近 7 天新学" to "$recent 词", "预计还需" to estimate).forEach { (label, value) ->
                        Row {
                            StatText(label, 14, Modifier.weight(1f), color = colors.onSurfaceVariant)
                            StatText(value, 15, Modifier.weight(.9f, false), bold = true)
                        }
                    }
                }
            }
            StatText("按本书近 7 天的日均新学量估算", 13, color = colors.onSurfaceVariant)
            TextButton(onOpenBook) { Text("查看本书单词") }
        }
    }
}

@Composable
internal fun WeekCard(modifier: Modifier, summary: StatsSummary, open: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    StatCard(modifier) {
        CardHeading("连续学习 ${summary.streakDays} 天", "学习日历", Modifier.weight(.6f)) {
            open(summary.days.last().dateKey)
        }
        Row(Modifier.fillMaxWidth().weight(1f)) {
            summary.days.takeLast(7).forEachIndexed { i, stat ->
                val today = i == 6
                val date = LocalDate.parse(stat.dateKey)
                val bg = when {
                    !stat.activeDay -> colors.surfaceVariant
                    today -> colors.primary
                    else -> colors.secondaryContainer
                }
                Column(Modifier.weight(1f).fillMaxHeight().clickable { open(stat.dateKey) }
                    .semantics { contentDescription = "$date，" + if (stat.activeDay) "已学习" else "未学习" },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceEvenly) {
                    StatText("一二三四五六日"[date.dayOfWeek.value - 1].toString(), 13,
                        Modifier.weight(.65f, false), color = if (today) colors.primary else colors.onSurfaceVariant)
                    Box(Modifier.weight(1f, false).sizeIn(maxWidth = 30.dp, maxHeight = 30.dp).aspectRatio(1f, matchHeightConstraintsFirst = true)
                        .background(bg, CircleShape), contentAlignment = Alignment.Center) {
                        if (stat.activeDay) Icon(Icons.Rounded.Check, null, Modifier.fillMaxSize(.64f),
                            if (today) colors.onPrimary else colors.secondary)
                    }
                }
            }
        }
    }
}

@Composable
internal fun LifetimeSection(
    summary: StatsSummary, history: List<DailyStat>, bookName: String?,
    wide: Boolean, gap: Dp, calendar: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val days = remember(history) { history.count { it.activeDay } }
    val longest = remember(history) { longestStudyStreak(history) }
    val reviews = remember(history) { history.sumOf { it.reviewedCount.toLong() } }
    val average = summary.totalLearnedWords.toDouble() / days.coerceAtLeast(1)
    val minutes = formatMinutesCount(summary.totalStudySeconds)
    val duration = if (minutes >= 60) "${minutes / 60} 小时 ${minutes % 60} 分" else "$minutes 分钟"
    val scores = listOf(
        "学习天数" to "$days 天", "累计时长" to duration,
        "连续学习" to "${summary.streakDays} 天", "最长连续" to "$longest 天",
        "累计回顾" to "$reviews 次", "日均新学" to "%.1f 词".format(average),
    )
    SplitCards(wide, if (wide) .41f else .38f, gap, first = {
        Highlight("累计已学", summary.totalLearnedWords, lifetime = true) {
            StatText(bookName ?: "全部词书 · 按拼写去重", 13, Modifier.background(colors.surface, CircleShape)
                .padding(horizontal = 9.dp, vertical = 3.dp), color = colors.onSurfaceVariant)
        }
    }) {
        StatCard {
            scores.chunked(2).forEach { pair ->
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { (title, value) ->
                        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.Center) {
                            StatText(title, 14, Modifier.weight(1f, false), color = colors.onSurfaceVariant)
                            StatText(value, 24, Modifier.weight(1.65f, false), bold = true)
                        }
                    }
                }
            }
            Box(Modifier.weight(.7f).fillMaxWidth().clickable(onClick = calendar),
                contentAlignment = Alignment.Center) {
                StatText("查看学习日历  ›", 14, color = colors.primary)
            }
        }
    }
}
