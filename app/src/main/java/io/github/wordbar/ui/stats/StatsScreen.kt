package io.github.wordbar.ui.stats

import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wordbar.data.DictImporterExporter
import io.github.wordbar.data.BackupCapacityException
import io.github.wordbar.data.CustomBookBundle
import io.github.wordbar.data.readImportText
import io.github.wordbar.data.requireDocumentAccess
import io.github.wordbar.data.WordRepository
import io.github.wordbar.di.AppContainer
import io.github.wordbar.model.ActiveBookProgress
import io.github.wordbar.model.DailyStat
import io.github.wordbar.model.DictMeta
import io.github.wordbar.model.remainingStudyDays
import androidx.compose.foundation.clickable
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.StrokeCap
import java.time.LocalDate
import io.github.wordbar.ui.components.TabPages
import io.github.wordbar.ui.components.MenuChevron
import io.github.wordbar.ui.components.bounceClickable
import io.github.wordbar.ui.components.movingIndicator
import io.github.wordbar.ui.components.slidingIndicator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class ChartMetric(val label: String, val unit: String, val value: (DailyStat) -> Int) {
    LEARNED("新学", "词", { it.learnedCount }),
    REVIEWED("回顾", "次", { it.reviewedCount }),
    TIME("时长", "分钟", { it.studySeconds });

    fun display(raw: Int) = if (this == TIME) formatMinutesCount(raw) else raw
}

internal fun formatMinutesCount(seconds: Int): Int {
    if (seconds <= 0) return 0
    return ((seconds.toLong() + 30L) / 60L).coerceAtLeast(1L).toInt()
}

internal fun formatMinutes(seconds: Int): String = "${formatMinutesCount(seconds)} 分钟"

/** 隐藏页保留上一次结果，离开时取消收集，回到统计页再订阅最新数据。 */
@Composable
internal fun <T> Flow<T>.statsState(active: Boolean, initial: T) =
    (if (active) this else emptyFlow()).collectAsState(initial, Dispatchers.Default)

private enum class OverviewStage { THEME, HEADER, TODAY, BOOK, WEEK }

@Composable
fun StatsScreen(
    container: AppContainer,
    onOpenStudy: () -> Unit,
    onOpenBook: () -> Unit,
    active: Boolean = true,
) {
    val repo = container.wordRepository
    val settings by container.coordinator.settings.collectAsState()
    val key = settings.dictKey
    // 切换统计范围时，汇总、趋势和日历必须使用相同的词书范围。
    var bookOnly by rememberSaveable { mutableStateOf(false) }
    var page by rememberSaveable { mutableIntStateOf(0) }
    var picker by rememberSaveable { mutableStateOf(false) }
    var today by remember { mutableStateOf(LocalDate.now()) }
    if (active) LaunchedEffect(Unit) {
        while (true) {
            today = LocalDate.now()
            kotlinx.coroutines.delay(30_000)
        }
    }
    val loadedBook by androidx.compose.runtime.key(key) {
        remember(key) { repo.observeActiveBookProgress(key) }.statsState(active, initial = null)
    }
    // 进度到达前只关心播放快照里的词书信息，切词不需要刷新整个统计页。
    val book = loadedBook ?: run {
        val snapshot by container.coordinator.snapshot.collectAsState()
        val fallback by remember(key) {
            derivedStateOf(structuralEqualityPolicy()) {
                snapshot.takeIf { it.dictKey == key && it.activeBookTotalCount > 0 }?.let {
                    ActiveBookProgress(key, it.dictName, it.activeBookTotalCount, it.activeBookLearnedCount)
                }
            }
        }
        fallback
    }
    val emptyHistory = remember(today) { StatsHistory(emptyList(), today) }
    val bookHistory by androidx.compose.runtime.key(key) {
        remember(repo, key, today) { repo.observeStatsHistory(key, today) }
            .statsState(active && (bookOnly || page == 0), emptyHistory)
    }
    val globalHistory by remember(repo, today) { repo.observeStatsHistory(null, today) }
        .statsState(active && !bookOnly, emptyHistory)
    val globalCount by remember(repo) { repo.observeLifetimeCount() }.statsState(active && !bookOnly && page == 3, 0)
    val stats = if (bookOnly) bookHistory else globalHistory
    val history = stats.days
    val summary = stats.summary
    val count = if (bookOnly) book?.learnedCount ?: 0 else globalCount
    val remaining = remember(book, bookHistory) {
        book?.let { remainingStudyDays(it, bookHistory.days, bookHistory.today) }
    }

    // 只在后台分帧预排版。用户提前进入时，首帧就展示全部卡片，离开后保留完整布局。
    var prepared by remember { mutableStateOf(OverviewStage.THEME) }
    LaunchedEffect(active) {
        if (active) {
            prepared = OverviewStage.WEEK
        } else {
            for (next in OverviewStage.entries.drop(prepared.ordinal + 1)) {
                withFrameNanos { }
                prepared = next
            }
        }
    }

    val scope = rememberCoroutineScope()
    var goalDialog by rememberSaveable { mutableStateOf(false) }
    var selection by rememberSaveable(today) { mutableStateOf(today.toString()) }
    val baseColors = MaterialTheme.colorScheme
    val dark = baseColors.background.luminance() < .5f
    val colors = remember(baseColors) {
        baseColors.copy(
            primary = if (dark) Color(0xFFA1C8FF) else Color(0xFF1258C4),
            onPrimary = if (dark) Color(0xFF1A2638) else Color.White,
            primaryContainer = if (dark) Color(0xFF263E62) else Color(0xFFE1EDFF),
            background = if (dark) Color(0xFF101722) else Color(0xFFF4F7FC),
            surface = if (dark) Color(0xFF1A2638) else Color.White,
            onSurface = if (dark) Color(0xFFF5F7FC) else Color(0xFF152338),
            onSurfaceVariant = if (dark) Color(0xFFADBED4) else Color(0xFF536681),
            surfaceVariant = if (dark) Color(0xFF2A3850) else Color(0xFFE7EDF6),
            secondary = if (dark) Color(0xFF89DFD1) else Color(0xFF0A796B),
            secondaryContainer = if (dark) Color(0xFF163E42) else Color(0xFFE4F6F0),
        )
    }
    MaterialTheme(colorScheme = colors) {
        BoxWithConstraints(Modifier.fillMaxSize().background(colors.background).statusBarsPadding()) {
            val stage = if (active) OverviewStage.WEEK else prepared
            if (stage < OverviewStage.HEADER) return@BoxWithConstraints
            val wide = maxWidth > maxHeight && maxHeight < 440.dp
            val compact = maxHeight < 590.dp
            val short = maxHeight < 460.dp
            val gap = if (maxHeight < 500.dp) 7.dp else if (compact) 10.dp else 14.dp
            Column(Modifier.fillMaxSize().padding(horizontal = if (compact) 12.dp else 16.dp)) {
                StatsHeader(wide, compact, bookOnly, book?.dictName.orEmpty(), page,
                    onScope = { bookOnly = it }, onPage = { page = it })
                if (stage < OverviewStage.TODAY && page == 0) return@Column
                TabPages(page, Modifier.weight(1f).fillMaxWidth().padding(vertical = gap), retained = 0) { activePage ->
                    when (activePage) {
                        0 -> SplitCards(wide, .43f, gap, first = {
                            if (stage >= OverviewStage.TODAY) TodayCard(summary.days.last(), settings.dailyGoal,
                                onGoal = { goalDialog = true }, onOpenStudy)
                        }) {
                            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(gap)) {
                                if (stage >= OverviewStage.BOOK) BookCard(Modifier.weight(1.32f), book, remaining,
                                    bookHistory.recentLearned, onOpenBook, onOpenStudy, onSwitch = { picker = true })
                                else Spacer(Modifier.weight(1.32f))
                                if (stage >= OverviewStage.WEEK) WeekCard(Modifier.weight(1f), summary) {
                                    selection = it
                                    page = 2
                                } else Spacer(Modifier.weight(1f))
                            }
                        }
                        1 -> TrendSection(summary.days, wide)
                        2 -> CalendarSection(history, today, selection, { selection = it },
                            repo, key.takeIf { bookOnly }, wide, gap, short)
                        3 -> LifetimeSection(summary.copy(totalLearnedWords = count), history,
                            book?.dictName.takeIf { bookOnly }, wide, gap) { page = 2 }
                    }
                }
            }
        }
        if (active && goalDialog) GoalDialog(settings.dailyGoal, { goalDialog = false }) { value ->
            goalDialog = false
            scope.launch { container.coordinator.updateSettings { it.copy(dailyGoal = value) } }
        }
    }
    if (active && picker) DictPickerSheet(container, key) { picker = false }
}

@Composable
private fun StatsHeader(
    wide: Boolean, compact: Boolean, bookOnly: Boolean, name: String, page: Int,
    onScope: (Boolean) -> Unit, onPage: (Int) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val tabs: @Composable (Modifier) -> Unit = { modifier ->
        val labels = listOf("概览", "趋势", "日历", "累计")
        Row(modifier.selectableGroup().height(if (compact) 42.dp else 48.dp)
            .movingIndicator(page.toFloat(), labels.size) { x, cell, stretch ->
                val width = cell * .42f + stretch
                val height = 3.dp.toPx()
                drawRoundRect(colors.primary, Offset(x - width / 2, size.height - height),
                    Size(width, height), CornerRadius(height / 2))
            }) {
            labels.forEachIndexed { index, label ->
                val active = index == page
                Box(
                    Modifier.weight(1f).fillMaxHeight().selectable(
                        selected = active, role = Role.Tab, interactionSource = null, indication = null,
                    ) { onPage(index) },
                    contentAlignment = Alignment.Center,
                ) {
                    StatText(label, 16, bold = active, color = if (active) colors.primary else colors.onSurfaceVariant)
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth().height(if (compact) 44.dp else 58.dp),
        verticalAlignment = Alignment.CenterVertically) {
        StatText("学习统计", if (compact) 22 else 26, Modifier.weight(1f), bold = true)
        if (wide) tabs(Modifier.weight(2f))
        Box {
            Row(Modifier.fillMaxHeight().clickable(onClickLabel = "切换统计范围") { expanded = true },
                verticalAlignment = Alignment.CenterVertically) {
                StatText(if (bookOnly) "当前词书" else "全部词书", 14, color = colors.primary)
                MenuChevron(expanded, tint = colors.primary)
            }
            DropdownMenu(expanded, { expanded = false }) {
                Text("旧版未分书的回顾与时长仅计入全部词书。", Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    fontSize = 12.sp, color = colors.onSurfaceVariant)
                listOf("全部词书", "当前词书 · $name").forEachIndexed { i, label ->
                    DropdownMenuItem(text = { Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        trailingIcon = { if (bookOnly == (i == 1)) Icon(Icons.Rounded.Check, "已选择") },
                        onClick = { onScope(i == 1); expanded = false })
                }
            }
        }
    }
    if (!wide) tabs(Modifier.fillMaxWidth())
    HorizontalDivider(color = colors.surfaceVariant)
}

@Composable
private fun GoalDialog(goal: Int, close: () -> Unit, save: (Int) -> Unit) {
    var input by rememberSaveable { mutableStateOf(if (goal > 0) goal.toString() else "") }
    val parsed = parseDailyGoal(input)
    AlertDialog(onDismissRequest = close, title = { Text("每日新学目标") },
        text = {
            OutlinedTextField(
                value = input,
                onValueChange = { if (it.length <= 3 && it.all(Char::isDigit)) input = it },
                singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                label = { Text("每天新学词数") },
                supportingText = { Text("可设 1–999 词，填 0 关闭目标。") },
            )
        },
        dismissButton = { TextButton(close) { Text("取消") } },
        confirmButton = { TextButton({ parsed?.let(save) }, enabled = parsed != null) { Text("保存") } },
    )
}

@Composable
private fun Choices(labels: List<String>, index: Int, modifier: Modifier, select: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(modifier.selectableGroup().background(colors.surfaceVariant, RoundedCornerShape(13.dp))
        .padding(3.dp).slidingIndicator(index, labels.size, colors.surface),
        verticalAlignment = Alignment.CenterVertically) {
        labels.forEachIndexed { i, label ->
            val chosen = index == i
            Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(10.dp))
                .selectable(chosen, role = Role.RadioButton) { select(i) }, contentAlignment = Alignment.Center) {
                StatText(label, 14, bold = chosen,
                    color = if (chosen) colors.primary else colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun TrendSection(history: List<DailyStat>, wide: Boolean) {
    var range by rememberSaveable { mutableIntStateOf(7) }
    var metric by rememberSaveable { mutableStateOf(ChartMetric.LEARNED) }
    var offset by rememberSaveable(range) { mutableIntStateOf(0) }
    val days = history.takeLast(range)
    val selected = (days.lastIndex - offset).coerceIn(days.indices)
    val active = days[selected]
    val (total, delta, average) = trendValues(history, range, metric)
    val colors = MaterialTheme.colorScheme
    val controls: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                StatText("学习趋势", 18, Modifier.weight(1f), bold = true)
                Choices(listOf("7 天", "30 天"), if (range == 7) 0 else 1,
                    Modifier.width(124.dp).fillMaxHeight()) { range = if (it == 0) 7 else 30 }
            }
            Choices(ChartMetric.entries.map { it.label }, metric.ordinal,
                Modifier.fillMaxWidth().weight(1f)) { metric = ChartMetric.entries[it] }
            Row(Modifier.weight(1.65f).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    StatText("$total", 48, Modifier.weight(1f, false), bold = true)
                    StatText(" ${metric.unit}", 15)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1.3f), horizontalAlignment = Alignment.End) {
                    StatText("日均 %.1f ${metric.unit}".format(average), 13,
                        Modifier.weight(1f, false), color = colors.onSurfaceVariant)
                    StatText("比前 $range 天 ${if (delta > 0) "+" else ""}$delta ${metric.unit}", 13,
                        Modifier.weight(1f, false), color = colors.onSurfaceVariant)
                }
            }
        }
    }
    val graph: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier) {
            StudyBarChart(Modifier.weight(1f), days, metric, selected) { offset = days.lastIndex - it }
            Row(Modifier.fillMaxWidth().height(if (wide) 38.dp else 52.dp)
                .background(colors.background, RoundedCornerShape(14.dp)),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                IconButton({ offset++ }, enabled = selected > 0) {
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "前一天")
                }
                val date = LocalDate.parse(active.dateKey)
                StatText("${date.monthValue}月${date.dayOfMonth}日", 14, Modifier.weight(.9f, false))
                StatText("${metric.label} ${metric.display(metric.value(active))} ${metric.unit}", 15,
                    Modifier.weight(1.25f, false), bold = true, color = colors.primary)
                IconButton({ offset-- }, enabled = selected < days.lastIndex) {
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "后一天")
                }
            }
        }
    }
    StatCard {
        if (wide) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                controls(Modifier.weight(.85f))
                graph(Modifier.weight(1f))
            }
        } else {
            controls(Modifier.fillMaxHeight(.34f))
            graph(Modifier.weight(1f))
        }
    }
}


@Composable
private fun RoundedProgressTrack(
    progress: Float,
    heightDp: Int,
    modifier: Modifier = Modifier,
) {
    val corner = RoundedCornerShape((heightDp / 2f).dp)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(heightDp.dp)
            .clip(corner)
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        if (progress > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(progress.coerceIn(0f, 1f))
                    .fillMaxHeight()
                    .clip(corner)
                    .background(MaterialTheme.colorScheme.primary),
            )
        }
    }
}

@Composable
private fun StudyBarChart(
    modifier: Modifier,
    days: List<DailyStat>,
    metric: ChartMetric,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    val values = days.map(metric.value)
    val maxVal = maxOf(values.maxOrNull() ?: 0, 1)
    val primary = MaterialTheme.colorScheme.primary
    val muted = MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
    val zeroMuted = MaterialTheme.colorScheme.surfaceVariant
    val baseLine = MaterialTheme.colorScheme.outlineVariant

    fun selectAtX(x: Float, width: Int) {
        if (days.isNotEmpty() && width > 0) {
            val idx = ((x / width) * days.size).toInt().coerceIn(0, days.lastIndex)
            onSelect(idx)
        }
    }

    Column(modifier.padding(vertical = 8.dp)) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .pointerInput(days.size) {
                    detectTapGestures { offset -> selectAtX(offset.x, size.width) }
                }
                .pointerInput(days.size) {
                    detectHorizontalDragGestures { change, _ ->
                        selectAtX(change.position.x, size.width)
                    }
                },
        ) {
            val count = days.size
            val slotW = size.width / count
            val barW = (slotW * 0.56f).coerceIn(4.dp.toPx(), 24.dp.toPx())
            val chartH = (size.height - 6.dp.toPx()).coerceAtLeast(1f)

            repeat(5) { i ->
                val y = chartH * i / 4
                drawLine(baseLine, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
            }
            if (count == 30) {
                val points = values.mapIndexed { i, value ->
                    Offset((i + .5f) * slotW, chartH - (chartH - 6.dp.toPx()) * value / maxVal)
                }
                points.zipWithNext { a, b -> drawLine(primary, a, b, 2.dp.toPx(), cap = StrokeCap.Round) }
                drawCircle(primary, 5.dp.toPx(), points[selectedIndex])
                return@Canvas
            }
            values.forEachIndexed { idx, value ->
                val ratio = value.toFloat() / maxVal.toFloat()
                val h = if (value > 0) {
                    (chartH * ratio).coerceAtLeast(5.dp.toPx())
                } else {
                    3.dp.toPx()
                }
                val left = idx * slotW + (slotW - barW) / 2f
                val top = chartH - h
                val barColor = when {
                    idx == selectedIndex -> primary
                    value > 0 -> muted
                    else -> zeroMuted
                }
                drawRoundRect(
                    color = barColor,
                    topLeft = Offset(left, top),
                    size = Size(barW, h),
                    cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val sparse = maxWidth < 280.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            val indices = when {
                days.size == 7 && sparse -> listOf(0, 2, 4, 6)
                days.size == 7 -> days.indices.toList()
                sparse -> listOf(0, 10, 19, 29)
                else -> listOf(0, 6, 12, 17, 23, 29)
            }
            val width = maxWidth / indices.size
            indices.forEach { i ->
                val date = LocalDate.parse(days[i].dateKey)
                val center = maxWidth * ((i + .5f) / days.size)
                val x = (center - width / 2).coerceIn(0.dp, maxWidth - width)
                val alignment = when {
                    indices.size < days.size && i == 0 -> Alignment.CenterStart
                    indices.size < days.size && i == days.lastIndex -> Alignment.CenterEnd
                    else -> Alignment.Center
                }
                Box(Modifier.offset(x = x).width(width), contentAlignment = alignment) {
                    StatText(if (i == days.lastIndex) "今天" else "${date.monthValue}/${date.dayOfMonth}",
                        12, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DictPickerSheet(
    container: AppContainer,
    activeDictKey: String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var dicts by remember { mutableStateOf<List<DictMeta>>(emptyList()) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var isImporting by remember { mutableStateOf(false) }
    var isSwitching by remember { mutableStateOf(false) }
    var renamingBook by remember { mutableStateOf<DictMeta?>(null) }
    var deletingBook by remember { mutableStateOf<DictMeta?>(null) }

    LaunchedEffect(refreshTick) {
        dicts = withContext(Dispatchers.IO) {
            container.wordRepository.getAllDicts()
        }
    }

    val importDictLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null || isImporting) return@rememberLauncherForActivityResult
        isImporting = true
        scope.launch {
            try {
                val outcome = withContext(NonCancellable + Dispatchers.IO) {
                    runCatching {
                        context.requireDocumentAccess(uri)
                        val fileName = queryDisplayName(context, uri).take(256)
                        val raw = context.contentResolver.openInputStream(uri)
                            ?.use { readImportText(it, backup = false) }
                            ?: error("无法读取词书文件")
                        val dictKey = WordRepository.CUSTOM_BOOK_PREFIX + System.currentTimeMillis()
                        val trimmed = raw.removePrefix("\uFEFF").trimStart()
                        val isJson = fileName.endsWith(".json", ignoreCase = true) ||
                            trimmed.startsWith("[") ||
                            trimmed.startsWith("{")
                        val words = if (isJson) {
                            DictImporterExporter.parseWordBookJson(raw, dictKey)
                        } else {
                            DictImporterExporter.parseWordBookCsv(raw, dictKey)
                        }
                        if (words.isEmpty()) error("未解析到有效词条")
                        val bookName = stripBookFileExtension(fileName).ifBlank { "导入词书" }
                        container.importBook(CustomBookBundle(dictKey, bookName, words))
                        bookName to words.size
                    }
                }
                outcome.onSuccess { (name, count) ->
                    refreshTick++
                    Toast.makeText(context, "已导入「$name」（$count 词）", Toast.LENGTH_SHORT).show()
                }.onFailure { err ->
                    val message = (err as? BackupCapacityException)?.message ?: "导入失败，请检查文件权限、词书格式和大小。"
                    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                }
            } finally {
                isImporting = false
            }
        }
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
                .padding(bottom = 12.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "选择词书",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "完成",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .bounceClickable(onClick = onDismiss)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
            HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    // 数据返回前就预留列表高度，避免关闭动画时面板停在空列表的位置。
                    // 横屏下先给标题和导入入口留出空间，剩余区域供词书滚动。
                    .weight(1f, fill = false)
                    .height(380.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                dicts.forEach { meta ->
                    val selected = meta.key == activeDictKey
                    DictPickerRow(
                        meta = meta,
                        selected = selected,
                        onSelect = {
                            if (meta.key == activeDictKey) {
                                onDismiss()
                                return@DictPickerRow
                            }
                            if (isSwitching) return@DictPickerRow
                            isSwitching = true
                            scope.launch {
                                try {
                                    withContext(NonCancellable) {
                                        container.coordinator.switchDict(meta.key)
                                    }
                                    onDismiss()
                                } finally {
                                    isSwitching = false
                                }
                            }
                        },
                        onRename = if (meta.isCustom) {
                            { renamingBook = meta }
                        } else {
                            null
                        },
                        onDelete = if (meta.isCustom) {
                            { deletingBook = meta }
                        } else {
                            null
                        },
                    )
                }
            }

            HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .bounceClickable(enabled = !isImporting, pressedScale = 0.98f) {
                        importDictLauncher.launch(
                            arrayOf(
                                "application/json",
                                "text/csv",
                                "text/tab-separated-values",
                                "text/plain",
                                "*/*",
                            ),
                        )
                    }
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = if (isImporting) "正在导入词书..." else "导入本地词书（JSON / CSV）",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }

    renamingBook?.let { target ->
        RenameCustomDictDialog(
            initialName = target.name,
            onDismiss = { renamingBook = null },
            onConfirm = { newName ->
                renamingBook = null
                scope.launch {
                    withContext(NonCancellable + Dispatchers.IO) {
                        container.wordRepository.renameCustomBook(target.key, newName)
                        if (target.key == activeDictKey) {
                            container.coordinator.refreshAfterExternalDataChange()
                        }
                    }
                    refreshTick++
                }
            },
        )
    }

    deletingBook?.let { target ->
        AlertDialog(
            onDismissRequest = { deletingBook = null },
            containerColor = MaterialTheme.colorScheme.surface,
            title = {
                Text(
                    text = "删除「${target.name}」？",
                    fontWeight = FontWeight.SemiBold,
                )
            },
            text = {
                Text(
                    text = "将删除该本地导入词书（${target.totalCount} 词），已学记录将保留。",
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        deletingBook = null
                        scope.launch {
                            withContext(NonCancellable + Dispatchers.IO) {
                                container.wordRepository.deleteCustomBook(target.key)
                                if (target.key == activeDictKey) {
                                    container.coordinator.refreshAfterExternalDataChange()
                                }
                            }
                            refreshTick++
                        }
                    },
                ) {
                    Text(
                        text = "删除",
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingBook = null }) {
                    Text("取消", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
        )
    }
}

@Composable
private fun DictPickerRow(
    meta: DictMeta,
    selected: Boolean,
    onSelect: () -> Unit,
    onRename: (() -> Unit)?,
    onDelete: (() -> Unit)?,
) {
    val progress = if (meta.totalCount > 0) {
        (meta.learnedCount.toFloat() / meta.totalCount.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val rowBg = if (selected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
    } else {
        Color.Transparent
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(rowBg)
            .bounceClickable(pressedScale = 0.985f, onClick = onSelect)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = meta.name,
                fontSize = 15.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                RoundedProgressTrack(
                    progress = progress,
                    heightDp = 4,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "${meta.learnedCount} / ${meta.totalCount}",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (onRename != null) {
            Spacer(modifier = Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .bounceClickable(pressedScale = 0.88f, onClick = onRename),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Edit,
                    contentDescription = "重命名词书",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        if (onDelete != null) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .bounceClickable(pressedScale = 0.88f, onClick = onDelete),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = "删除词书",
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        if (selected) {
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = "当前在学",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun RenameCustomDictDialog(
    initialName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by remember { mutableStateOf(initialName) }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    fun submit() {
        val trimmed = name.trim()
        if (trimmed.isNotEmpty()) {
            onConfirm(trimmed)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text("重命名词书", fontWeight = FontWeight.SemiBold) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                placeholder = { Text("输入词书名称", fontSize = 14.sp) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester),
            )
        },
        confirmButton = {
            TextButton(
                onClick = ::submit,
                enabled = name.trim().isNotEmpty(),
            ) {
                Text("保存", fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
    )
}

private fun queryDisplayName(context: Context, uri: Uri): String {
    val cursor = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
    }.getOrNull()
    cursor?.use {
        if (it.moveToFirst()) {
            val idx = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0) {
                val found = it.getString(idx)
                if (!found.isNullOrBlank()) return found
            }
        }
    }
    return uri.lastPathSegment?.substringAfterLast('/').orEmpty()
}

private fun stripBookFileExtension(fileName: String): String {
    val trimmed = fileName.trim()
    val dot = trimmed.lastIndexOf('.')
    return if (dot > 0) trimmed.substring(0, dot).trim() else trimmed
}
