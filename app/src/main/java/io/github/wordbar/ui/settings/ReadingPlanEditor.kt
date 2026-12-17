package io.github.wordbar.ui.settings

import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.zIndex
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.wordbar.model.ReadingKind
import io.github.wordbar.model.ReadingPlan
import io.github.wordbar.model.ReadingPlan.Companion.GAP_STEP_MS
import io.github.wordbar.model.ReadingPlan.Companion.clampGapMs
import io.github.wordbar.model.ReadingPlans
import io.github.wordbar.model.standardGapMs
import io.github.wordbar.ui.components.MenuChevron
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.util.UUID
import kotlin.math.roundToInt

internal val readingPlanDraftSaver = Saver<ReadingPlan?, String>(
    save = { plan -> plan?.let { Json.encodeToString(ReadingPlan.serializer(), it) } },
    restore = { Json.decodeFromString(ReadingPlan.serializer(), it).clampedGaps() },
)

@Composable
internal fun ReadingPlanSection(
    plans: ReadingPlans,
    onChange: suspend ((ReadingPlans) -> ReadingPlans) -> Unit,
    onPreview: suspend (ReadingPlan) -> Unit,
    previewStep: Int? = null,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var editing by rememberSaveable(stateSaver = readingPlanDraftSaver) { mutableStateOf<ReadingPlan?>(null) }
    var deleting by remember { mutableStateOf<ReadingPlan?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun update(transform: (ReadingPlans) -> ReadingPlans) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                onChange(transform)
                deleting = null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Toast.makeText(context, "方案更新失败，请重试", Toast.LENGTH_SHORT).show()
            } finally {
                busy = false
            }
        }
    }

    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "选择方案", Modifier.weight(1f).semantics { heading() },
                fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface,
            )
            TextButton(onClick = {
                editing = ReadingPlan(UUID.randomUUID().toString(), "新方案", listOf(ReadingKind.ENGLISH))
            }, enabled = !busy) {
                Icon(Icons.Rounded.Add, null, Modifier.size(20.dp))
                Text("新建")
            }
        }
        Column(Modifier.selectableGroup()) {
            plans.all.forEachIndexed { index, plan ->
                if (index == 0 || plans.all[index - 1].builtIn != plan.builtIn) {
                    Text(
                        if (plan.builtIn) "内置模板" else "自定义方案",
                        Modifier.padding(vertical = 8.dp).semantics { heading() },
                        fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                key(plan.id) {
                    PlanChoice(
                        plan = plan, selected = plan.id == plans.active.id, enabled = !busy,
                        onSelect = { update { it.select(plan.id) } },
                        onEdit = { editing = plan },
                        onCopy = {
                            editing = plan.copy(id = UUID.randomUUID().toString(), name = "${plan.name} 副本")
                        },
                        onDelete = { deleting = plan },
                    )
                }
            }
        }
        PreviewButton(
            plan = plans.active, step = previewStep, onPreview = onPreview,
            enabled = !busy && editing == null && deleting == null,
        )
    }

    deleting?.let { plan ->
        AlertDialog(
            onDismissRequest = { if (!busy) deleting = null },
            title = { Text("删除「${plan.name}」？") },
            text = {
                Text(if (plan.id == plans.active.id) "删除后将切换到「完整跟读」。" else "删除后无法恢复。")
            },
            confirmButton = {
                TextButton(onClick = { update { it.delete(plan.id) } }, enabled = !busy) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { deleting = null }, enabled = !busy) { Text("取消") } },
        )
    }

    editing?.let { original ->
        val creating = plans.all.none { it.id == original.id }
        PlanEditor(
            original = original, creating = creating,
            previewStep = previewStep, onPreview = onPreview,
            onSave = { plan -> onChange { it.save(plan, activate = creating) } },
            onClose = { editing = null },
        )
    }
}

@Composable
private fun PlanChoice(
    plan: ReadingPlan,
    selected: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
    onEdit: () -> Unit,
    onCopy: () -> Unit,
    onDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(if (selected) colors.primaryContainer else Color.Transparent),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect)
                .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = selected, onClick = null)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(plan.name, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = colors.onSurface)
                Text(
                    plan.summary, fontSize = 14.sp, lineHeight = 20.sp,
                    color = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
                )
            }
        }
        Box {
            IconButton(onClick = { menu = true }, enabled = enabled) {
                Icon(Icons.Rounded.MoreVert, "${plan.name}的更多操作")
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text(if (plan.builtIn) "编辑间隔" else "编辑方案") },
                    onClick = { menu = false; onEdit() },
                )
                DropdownMenuItem(text = { Text("复制为新方案") }, onClick = { menu = false; onCopy() })
                if (!plan.builtIn) {
                    DropdownMenuItem(
                        text = { Text("删除方案", color = colors.error) },
                        onClick = { menu = false; onDelete() },
                    )
                }
            }
        }
    }
}

@Composable
private fun PreviewButton(
    plan: ReadingPlan,
    enabled: Boolean,
    step: Int?,
    onPreview: suspend (ReadingPlan) -> Unit,
) {
    val context = LocalContext.current
    var playing by remember(plan, enabled) { mutableStateOf(false) }
    if (playing) {
        val owner = LocalLifecycleOwner.current
        LaunchedEffect(plan, owner) {
            val playback = coroutineContext.job
            val observer = LifecycleEventObserver { _, event ->
                // 页面停止时帧时钟可能暂停，直接取消任务，无需等待界面重组。
                if (event == Lifecycle.Event.ON_STOP) playback.cancel()
            }
            owner.lifecycle.addObserver(observer)
            try {
                onPreview(plan)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Toast.makeText(context, "无法试听，请检查语音引擎和语音包", Toast.LENGTH_LONG).show()
            } finally {
                owner.lifecycle.removeObserver(observer)
                playing = false
            }
        }
    }
    TextButton(onClick = { playing = !playing }, enabled = enabled) {
        Icon(if (playing) Icons.Rounded.Stop else Icons.Rounded.PlayArrow, null, Modifier.size(20.dp))
        Spacer(Modifier.width(4.dp))
        Text(when {
            !playing -> sampleWords.first().let { "试听方案　${it.word} · ${it.trans.first().tran}" }
            step != null -> "停止试听  ${step + 1}/${plan.steps.size}"
            else -> "停止试听"
        })
    }
}

@Composable
private fun PlanEditor(
    original: ReadingPlan,
    creating: Boolean,
    previewStep: Int?,
    onPreview: suspend (ReadingPlan) -> Unit,
    onSave: suspend (ReadingPlan) -> Unit,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var edited by rememberSaveable(original.id, stateSaver = readingPlanDraftSaver) { mutableStateOf<ReadingPlan?>(null) }
    val draft = edited ?: original
    val changes = draft.changesSince(original)
    var asking by rememberSaveable { mutableStateOf(false) }
    var gap by rememberSaveable { mutableStateOf<Int?>(null) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val canSave = !saving && draft.name.isNotBlank()

    // 退出编辑前检查草稿与已保存方案的差异，避免误丢尚未保存的调整。
    fun back() {
        if (saving) return
        if (changes.isEmpty()) onClose() else asking = true
    }

    fun save() {
        if (!canSave) return
        asking = false
        failed = false
        saving = true
        scope.launch {
            try {
                onSave(draft)
                onClose()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed = true
            } finally {
                saving = false
            }
        }
    }

    Dialog(
        onDismissRequest = ::back,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val view = LocalView.current
        val lightSurface = MaterialTheme.colorScheme.surface.luminance() > 0.5f
        SideEffect {
            val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
            window.setWindowAnimations(0)
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = lightSurface
                isAppearanceLightNavigationBars = lightSurface
            }
        }
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(
                    Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = ::back, enabled = !saving) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回")
                    }
                    Text(
                        if (creating) "新建方案" else "编辑方案",
                        Modifier.weight(1f), fontSize = 19.sp, fontWeight = FontWeight.SemiBold,
                    )
                    TextButton(onClick = ::save, enabled = canSave) {
                        Text(if (saving) "保存中…" else "保存")
                    }
                }
                HorizontalDivider()
                if (failed) {
                    Text(
                        "保存失败，草稿已保留。请再次点保存重试。",
                        Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error,
                    )
                }
                Column(
                    Modifier.widthIn(max = 640.dp).fillMaxWidth().weight(1f)
                        .verticalScroll(rememberScrollState()).padding(20.dp),
                ) {
                    if (draft.builtIn) {
                        Text(draft.name, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                        Hint("内置方案顺序固定，复制后可编排。")
                    } else {
                        OutlinedTextField(
                            value = draft.name,
                            onValueChange = { edited = draft.copy(name = it) },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !saving,
                            label = { Text("方案名称") },
                            singleLine = true,
                            isError = draft.name.isBlank(),
                        )
                        if (draft.name.isBlank()) Text("请输入方案名称", color = MaterialTheme.colorScheme.error)
                        Hint("第一步固定读英文。点步骤名称可替换，拖动右侧手柄或点按它调整顺序。")
                    }
                    Spacer(Modifier.height(24.dp))
                    Text(
                        "朗读步骤　${draft.steps.size} / ${ReadingPlan.MAX_STEPS}",
                        fontWeight = FontWeight.SemiBold, fontSize = 16.sp,
                    )
                    Spacer(Modifier.height(12.dp))
                    Timeline(
                        plan = draft, playing = previewStep,
                        onEdit = { if (!saving) edited = it },
                        onGap = { if (!saving) gap = it },
                    )
                    if (draft.gapsMs.isNotEmpty()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (draft.gapsMs.size > 1) {
                                TextButton(onClick = { gap = ALL_GAPS }, enabled = !saving) { Text("统一调整间隔") }
                            }
                            TextButton(
                                onClick = { edited = draft.resetGaps() },
                                enabled = !saving && draft != draft.resetGaps(),
                            ) { Text("恢复全部标准间隔") }
                        }
                    }
                    if (changes.isNotEmpty()) Hint(changes)
                }
                HorizontalDivider()
                PreviewButton(
                    plan = draft, step = previewStep, onPreview = onPreview,
                    enabled = canSave && !asking && gap == null,
                )
            }
        }
    }

    gap?.let { index ->
        GapPanel(draft, index, onDismiss = { gap = null }) { plan ->
            edited = plan
            gap = null
        }
    }
    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text("保存修改？") },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(draft.name.ifBlank { original.name }, fontWeight = FontWeight.SemiBold)
                    Text(changes)
                }
            },
            confirmButton = {
                TextButton(onClick = ::save, enabled = canSave) { Text("保存修改") }
            },
            dismissButton = {
                TextButton(onClick = onClose) { Text("放弃修改", color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = { asking = false }) { Text("继续编辑") }
            },
        )
    }
}

@Composable
private fun Hint(text: String) {
    Text(
        text, Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontSize = 14.sp, lineHeight = 21.sp,
    )
}

@Composable
private fun Timeline(
    plan: ReadingPlan,
    playing: Int?,
    onEdit: (ReadingPlan) -> Unit,
    onGap: (Int) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val centers = remember(plan.steps.size) { MutableList(plan.steps.size) { 0f } }
    var dragging by remember(plan) { mutableStateOf<Int?>(null) }
    var offset by remember(plan) { mutableFloatStateOf(0f) }
    val target = dragging?.let { dropTarget(centers, it, offset) }
    Column {
        plan.steps.forEachIndexed { index, kind ->
            val movable = !plan.builtIn && index > 0
            val active = playing == index || target == index || dragging == index
            Row(
                Modifier.fillMaxWidth()
                    .onGloballyPositioned {
                        if (dragging == null) centers[index] = it.positionInParent().y + it.size.height / 2f
                    }
                    .zIndex(if (dragging == index) 1f else 0f)
                    .graphicsLayer { translationY = if (dragging == index) offset else 0f }
                    .background(
                        if (active) colors.primaryContainer else colors.surfaceContainerHigh,
                        RoundedCornerShape(14.dp),
                    ).heightIn(min = 52.dp).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.sizeIn(minWidth = 32.dp, minHeight = 32.dp)
                        .background(if (active) colors.onPrimaryContainer else colors.surface, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "${index + 1}", color = if (active) colors.primaryContainer else colors.onSurface,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Box(Modifier.weight(1f)) {
                    if (movable) {
                        KindMenu(kind.label, adding = false) { onEdit(plan.replace(index, it)) }
                    } else {
                        Text(kind.label, Modifier.padding(start = 12.dp), fontSize = 16.sp)
                    }
                }
                if (playing == index) Icon(Icons.Rounded.PlayArrow, "正在朗读第 ${index + 1} 步")
                if (movable) {
                    IconButton(onClick = { onEdit(plan.remove(index)) }) {
                        Icon(Icons.Rounded.DeleteOutline, "删除第 ${index + 1} 步")
                    }
                    if (plan.steps.size > 2) {
                        var menu by remember { mutableStateOf(false) }
                        Box {
                            IconButton(
                                onClick = { menu = true },
                                modifier = Modifier.pointerInput(plan, index) {
                                    detectVerticalDragGestures(
                                        onDragStart = { offset = 0f; dragging = index },
                                        onDragCancel = { dragging = null },
                                        onDragEnd = {
                                            val to = dropTarget(centers, index, offset)
                                            dragging = null
                                            if (index != to) onEdit(plan.move(index, to))
                                        },
                                    ) { change, amount ->
                                        change.consume()
                                        offset = (offset + amount).coerceIn(
                                            centers[1] - centers[index], centers.last() - centers[index],
                                        )
                                    }
                                },
                            ) {
                                Icon(Icons.Rounded.DragHandle, "移动第 ${index + 1} 步")
                            }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(
                                    text = { Text("上移") }, enabled = index > 1,
                                    onClick = { menu = false; onEdit(plan.move(index, index - 1)) },
                                )
                                DropdownMenuItem(
                                    text = { Text("下移") }, enabled = index < plan.steps.lastIndex,
                                    onClick = { menu = false; onEdit(plan.move(index, index + 1)) },
                                )
                            }
                        }
                    }
                }
            }
            plan.gapsMs.getOrNull(index)?.let { gap ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .clickable(role = Role.Button, onClickLabel = "调整第 ${index + 1} 个间隔") { onGap(index) }
                        .heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.width(48.dp), contentAlignment = Alignment.Center) {
                        Spacer(Modifier.width(2.dp).height(48.dp).background(colors.outline))
                    }
                    Text("间隔 ${seconds(gap)}", color = colors.onPrimaryContainer, fontSize = 14.sp)
                    Icon(Icons.Rounded.ArrowDropDown, null, tint = colors.onPrimaryContainer)
                }
            }
        }
        if (!plan.builtIn) {
            KindMenu(
                "添加步骤", adding = true, enabled = plan.steps.size < ReadingPlan.MAX_STEPS,
            ) { onEdit(plan.add(it)) }
        }
    }
}

@Composable
private fun KindMenu(
    label: String,
    adding: Boolean,
    enabled: Boolean = true,
    onChoose: (ReadingKind) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { expanded = true }, enabled = enabled) {
            if (adding) Icon(Icons.Rounded.Add, null, Modifier.size(20.dp))
            Text(label, fontSize = 16.sp)
            if (!adding) MenuChevron(expanded)
        }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            ReadingKind.entries.forEach { kind ->
                DropdownMenuItem(
                    text = { Text(kind.label) },
                    onClick = { expanded = false; onChoose(kind) },
                )
            }
        }
    }
}

private const val ALL_GAPS = -1

@Composable
private fun GapPanel(
    plan: ReadingPlan,
    index: Int,
    onDismiss: () -> Unit,
    onConfirm: (ReadingPlan) -> Unit,
) {
    val batch = index == ALL_GAPS
    val standards = plan.steps.zipWithNext(::standardGapMs)
    val marks = if (batch) standards.distinct().sorted() else listOf(standards[index])
    var savedMs by rememberSaveable { mutableIntStateOf(plan.gapsMs[index.coerceAtLeast(0)]) }
    val ms = clampGapMs(savedMs)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(if (batch) "统一调整间隔" else "${plan.steps[index].label} → ${plan.steps[index + 1].label}")
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (batch) {
                    Text("将 ${plan.gapsMs.size} 个间隔设为同一时长，之后仍可单独调整。")
                }
                Row(
                    Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    IconButton(onClick = { savedMs = ms - GAP_STEP_MS }, enabled = ms > 0) {
                        Icon(Icons.Rounded.Remove, "减少 0.1 秒")
                    }
                    Text(seconds(ms), fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    IconButton(onClick = { savedMs = ms + GAP_STEP_MS }, enabled = ms < ReadingPlan.MAX_GAP_MS) {
                        Icon(Icons.Rounded.Add, "增加 0.1 秒")
                    }
                }
                GapSlider(ms, marks) { savedMs = it }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((preset, label) in listOf(0 to "0", 300 to "0.3", 500 to "0.5", 1000 to "1.0")) {
                        TextButton(
                            onClick = { savedMs = preset },
                            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                                .semantics { contentDescription = seconds(preset) },
                            contentPadding = PaddingValues(horizontal = 4.dp),
                        ) { Text(label) }
                    }
                }
                if (marks.size == 1) {
                    TextButton(onClick = { savedMs = marks.first() }) {
                        Text("标准 ${seconds(marks.first())}")
                    }
                } else {
                    Hint("各段标准　${marks.joinToString("、", transform = ::seconds)}")
                }
                Hint("范围 0～1 秒，每次调整 0.1 秒。")
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onConfirm(if (batch) plan.copy(gapsMs = plan.gapsMs.map { ms }) else plan.withGap(index, ms))
            }) { Text("确定") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GapSlider(ms: Int, marks: List<Int>, onChange: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Slider(
        value = ms.toFloat(),
        valueRange = 0f..ReadingPlan.MAX_GAP_MS.toFloat(),
        steps = ReadingPlan.MAX_GAP_MS / GAP_STEP_MS - 1,
        onValueChange = { onChange((it / GAP_STEP_MS).roundToInt() * GAP_STEP_MS) },
        modifier = Modifier.fillMaxWidth().semantics {
            contentDescription = "间隔时长"
            stateDescription = seconds(ms)
        },
        interactionSource = remember { MutableInteractionSource() },
        thumb = { Spacer(Modifier.size(20.dp).background(colors.primary, CircleShape)) },
        track = {
            // 此处滑轨宽度等于滑块中心在两个端点之间的可移动距离。
            Canvas(Modifier.fillMaxWidth().height(44.dp)) {
                val rtl = layoutDirection == LayoutDirection.Rtl
                fun x(value: Int) = size.width * if (rtl) 1f - gapFraction(value) else gapFraction(value)
                val start = Offset(x(0), center.y)
                drawLine(colors.outline, start, Offset(x(ReadingPlan.MAX_GAP_MS), center.y), 6.dp.toPx(), StrokeCap.Round)
                drawLine(colors.primary, start, Offset(x(ms), center.y), 6.dp.toPx(), StrokeCap.Round)
                marks.forEach { standard ->
                    val px = x(standard)
                    drawLine(colors.onSurface, Offset(px, 0f), Offset(px, size.height), 2.dp.toPx())
                }
            }
        },
    )
}
