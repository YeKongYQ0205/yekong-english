package io.github.wordbar.ui.settings

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.runtime.saveable.rememberSaveable
import io.github.wordbar.ui.profile.ProfileEditor
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.wordbar.BuildConfig
import io.github.wordbar.R
import io.github.wordbar.di.AppContainer
import io.github.wordbar.engine.TtsAvailability
import io.github.wordbar.model.Accent
import io.github.wordbar.model.DisplaySettings
import io.github.wordbar.model.PlayOrder
import io.github.wordbar.model.PlaybackSnapshot
import io.github.wordbar.model.ReadingKind
import io.github.wordbar.model.WordAnimation
import io.github.wordbar.overlay.reveal
import io.github.wordbar.model.ThemePreset
import io.github.wordbar.overlay.ui.FloatingBarContent
import io.github.wordbar.system.PermissionHelper
import io.github.wordbar.ui.components.bounceClickable
import io.github.wordbar.ui.theme.ThemePalette
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

private val GrantedGreen = Color(0xFF22A06B)


enum class SettingsPage(val title: String) {
    INDEX("设置"),
    APPEARANCE("外观与样式"),
    PLAYBACK("学习偏好"),
    PLANS("朗读方案"),
    MOTION("动画与手势"),
    SPEECH("发音设置"),
    SYSTEM("后台运行与权限"),
    DATA("备份与恢复"),
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    container: AppContainer,
    page: SettingsPage,
    onOpenPage: (SettingsPage) -> Unit,
    onBack: () -> Unit,
    onPinWidgetClick: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    val settings by container.coordinator.settings.collectAsState()
    val snapshot by container.coordinator.snapshot.collectAsState()
    val muted by container.speechEngine.muted.collectAsState()
    val ttsState by container.speechEngine.availability.collectAsState()

    var permStatus by remember { mutableStateOf(PermissionHelper.inspect(context)) }
    var showSpeechHelp by remember { mutableStateOf(false) }
    var preview by remember { mutableLongStateOf(0L) }
    var showAbout by remember { mutableStateOf(false) }
    var requestedBar by rememberSaveable { mutableStateOf(false) }
    var showProfile by rememberSaveable { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner, page) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                if (page == SettingsPage.SPEECH) container.speechEngine.recheckAvailability()
                permStatus = PermissionHelper.inspect(context)
                if (requestedBar) {
                    requestedBar = false
                    if (permStatus.overlayGranted) {
                        scope.launch { container.coordinator.updateSettings { it.copy(backgroundListening = false) } }
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun update(transform: (DisplaySettings) -> DisplaySettings) {
        scope.launch { container.coordinator.updateSettings(transform) }
    }

    // 厂商系统可能缺少对应设置页，跳转失败时保留当前页面供用户继续操作。
    fun launchSystemIntent(intent: Intent) {
        runCatching { context.startActivity(intent) }
            .onFailure {
                requestedBar = false
                Toast.makeText(context, "无法打开系统设置", Toast.LENGTH_SHORT).show()
            }
    }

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
            // 设置页顶部提供返回入口。
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .heightIn(min = 56.dp),
            ) {
                Text(
                    text = page.title,
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 56.dp),
                    fontSize = 25.sp, lineHeight = 32.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                if (page == SettingsPage.APPEARANCE) {
                    TextButton({ preview++ }, Modifier.align(Alignment.CenterEnd)) { Text("换个词") }
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .size(48.dp)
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
            }

            if (page == SettingsPage.APPEARANCE) {
                Box(Modifier.padding(horizontal = 18.dp, vertical = 8.dp)) {
                    PreviewBar(settings, preview) { preview++ }
                }
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                when (page) {
                    SettingsPage.INDEX -> SettingsIndex(
                        settings = settings,
                        muted = muted,
                        onUnmute = { container.speechEngine.setMuted(false) },
                        overlayGranted = permStatus.overlayGranted,
                        onShowOverlay = { show ->
                            if (show && !PermissionHelper.inspect(context).overlayGranted) {
                                requestedBar = true
                                launchSystemIntent(PermissionHelper.overlaySettingsIntent(context))
                            } else {
                                update { it.copy(backgroundListening = !show) }
                            }
                        },
                        update = ::update,
                        open = onOpenPage,
                        profile = { showProfile = true },
                        pinWidget = onPinWidgetClick,
                        about = { showAbout = true },
                    )
                    SettingsPage.APPEARANCE -> {
                        SettingsGroupCard(title = "悬浮条配色") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                ThemePreset.entries.forEach { preset ->
                                    val pal = ThemePalette.resolve(preset, context)
                                    val selected = settings.themePreset == preset
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(10.dp))
                                            .bounceClickable(pressedScale = 0.92f) {
                                                update { it.copy(themePreset = preset) }
                                            }
                                            .padding(horizontal = 2.dp, vertical = 2.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(32.dp)
                                                .clip(CircleShape)
                                                .background(Brush.linearGradient(listOf(pal.start, pal.end)))
                                                .then(
                                                    if (selected) {
                                                        Modifier.border(
                                                            2.5.dp,
                                                            MaterialTheme.colorScheme.onSurface,
                                                            CircleShape,
                                                        )
                                                    } else {
                                                        Modifier
                                                    },
                                                ),
                                        )
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(
                                            text = pal.label,
                                            fontSize = 10.sp,
                                            color = if (selected) {
                                                MaterialTheme.colorScheme.onSurface
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        )
                                    }
                                }
                            }

                        }

                        SettingsGroupCard(title = "悬浮条外观") {
                            SliderRow(
                                label = "长释义滚动速度",
                                value = settings.scrollSpeedDp.toFloat(),
                                range = 20f..140f,
                                formatValue = { "${it.roundToInt()} dp/s" },
                                onChange = { v -> update { it.copy(scrollSpeedDp = v.roundToInt()) } },
                            )
                            SliderRow(
                                label = "字号",
                                value = settings.fontSizeSp.toFloat(),
                                range = 12f..22f,
                                formatValue = { "${it.roundToInt()} sp" },
                                onChange = { v -> update { it.copy(fontSizeSp = v.roundToInt()) } },
                            )
                            SliderRow(
                                label = "不透明度",
                                value = settings.barOpacity,
                                range = 0.50f..1.00f,
                                formatValue = { "${(it * 100).roundToInt()}%" },
                                onChange = { v -> update { it.copy(barOpacity = v) } },
                            )
                            SliderRow(
                                label = "宽度",
                                value = settings.barWidthFraction,
                                range = 0.60f..0.98f,
                                formatValue = { "${(it * 100).roundToInt()}%" },
                                onChange = { v -> update { it.copy(barWidthFraction = v) } },
                            )
                        }
                    }
                    SettingsPage.PLAYBACK -> {
                        SettingsGroupCard(title = "学习顺序") {
                            SegmentedRow(
                                options = listOf(
                                    PlayOrder.RAND to "随机乱序",
                                    PlayOrder.SEQ to "词书顺序",
                                ),
                                selected = settings.playOrder,
                                onSelect = { order -> update { it.copy(playOrder = order) } },
                            )
                        }
                    }
                    SettingsPage.MOTION -> {
                        SettingsGroupCard("切词动画") {
                            PreviewBar(settings, preview) { preview++ }
                            TextButton({ preview++ }, Modifier.fillMaxWidth()) { Text("预览下一词") }
                            WordAnimation.entries.chunked(2).forEach { pair ->
                                SegmentedRow(
                                    options = pair.map { it to it.label },
                                    selected = settings.animation,
                                    onSelect = { value ->
                                        scope.launch {
                                            container.coordinator.updateSettings { it.copy(animation = value) }
                                            preview++
                                        }
                                    },
                                )
                            }
                            if (settings.animation == WordAnimation.DEFAULT) {
                                SettingsHint("自动切词淡入淡出，手动翻词跟随滑动方向。")
                            }
                            if (settings.animation != WordAnimation.NONE) {
                                SliderRow("动画时长", settings.animationMs.toFloat(), 100f..500f,
                                    { "${it.roundToInt()} 毫秒" }, { v ->
                                        scope.launch {
                                            container.coordinator.updateSettings { it.copy(animationMs = v.roundToInt()) }
                                            preview++
                                        }
                                    }, steps = 7)
                            }
                        }
                        SettingsGroupCard(title = "位置与手势") {
                            MinimalSwitchRow("锁定位置", settings.lockPosition) { locked -> update { it.copy(lockPosition = locked) } }
                            SettingsDivider()
                            MinimalSwitchRow(
                                title = "横屏自动收边",
                                checked = settings.autoDockLandscape,
                                onCheckedChange = { on -> update { it.copy(autoDockLandscape = on) } },
                            )
                            SettingsDivider()
                            SettingsHint("左右滑动切词，轻点单词查看详情。若遮住了释义，第一次轻点会先揭晓。")
                            SettingsHint("长按打开快捷菜单。按住词条可连同详情或菜单一起拖动，面板内可以滚动。")
                        }
                    }
                    SettingsPage.PLANS -> {
                        var previewStep by remember { mutableStateOf<Int?>(null) }
                        ReadingPlanSection(
                            plans = settings.plans,
                            onChange = { change ->
                                container.coordinator.updateSettings { it.copy(plans = change(it.plans)) }
                            },
                            onPreview = { draft ->
                                if (container.speechEngine.muted.value) {
                                    Toast.makeText(context, "已静音，解除静音后可试听", Toast.LENGTH_SHORT).show()
                                } else try {
                                    container.preview.play(container.coordinator.settings.value, draft) { previewStep = it }
                                } finally {
                                    previewStep = null
                                }
                            },
                            previewStep = previewStep,
                        )
                        if (settings.hideTrans && ReadingKind.CHINESE in settings.plans.active.steps) {
                            SettingsHint("已开启点击揭晓，学习时跳过中文朗读。试听会播放完整方案。")
                        }
                    }
                    SettingsPage.SPEECH -> {
                        if (ReadingKind.SPELL in settings.plans.active.steps) {
                            SettingsGroupCard("字母拼读") {
                                SliderRow(
                                    label = "字母拼读速度",
                                    value = settings.spellingRate,
                                    range = 0.60f..1.40f,
                                    formatValue = { String.format(Locale.US, "%.2fx", it) },
                                    onChange = { v -> update { it.copy(spellingRate = (v * 20f).roundToInt() / 20f) } },
                                )
                                MinimalSwitchRow(
                                    title = "高亮正在拼读的字母",
                                    checked = settings.highlightLetter,
                                    onCheckedChange = { on -> update { it.copy(highlightLetter = on) } },
                                )
                            }
                        }
                        SettingsGroupCard(title = "英文语音") {
                            val speechLabel = when (ttsState) {
                                TtsAvailability.READY -> "英文语音已就绪"
                                TtsAvailability.INITIALIZING -> "正在检测语音服务…"
                                TtsAvailability.MISSING_ENGLISH_VOICE -> "请在语音服务中下载英文语音包"
                                TtsAvailability.UNAVAILABLE -> "请安装或启用支持英文的语音服务"
                            }
                            Text(
                                text = speechLabel,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (ttsState == TtsAvailability.READY) {
                                    CompactActionPill(
                                        label = "试听英文",
                                        icon = Icons.AutoMirrored.Rounded.VolumeUp,
                                        onClick = {
                                            container.coordinator.speakText(snapshot.currentWord?.word ?: "resilient")
                                        },
                                    )
                                } else if (ttsState != TtsAvailability.INITIALIZING) {
                                    CompactActionPill(label = "重新检测", onClick = container.speechEngine::recheckAvailability)
                                }
                                val install = ttsState == TtsAvailability.MISSING_ENGLISH_VOICE
                                CompactActionPill(
                                    label = if (install) "安装英文语音" else "系统语音设置",
                                    onClick = { showSpeechHelp = !PermissionHelper.openSpeechSettings(context, install) },
                                )
                            }
                            if (showSpeechHelp || ttsState == TtsAvailability.UNAVAILABLE ||
                                ttsState == TtsAvailability.MISSING_ENGLISH_VOICE
                            ) {
                                SettingsHint("在系统设置中搜索「文字转语音」，选择语音引擎并下载英语数据。若没有可选引擎，请先从应用商店安装。")
                            }
                        }
                        SettingsGroupCard(title = "朗读偏好") {
                            SegmentedRow(
                                options = listOf(
                                    Accent.US to "美音",
                                    Accent.UK to "英音",
                                ),
                                selected = settings.accent,
                                onSelect = { acc -> update { it.copy(accent = acc) } },
                            )

                            SliderRow(
                                label = "语速",
                                value = settings.speechRate,
                                range = 0.60f..1.40f,
                                formatValue = { String.format(Locale.US, "%.2fx", it) },
                                onChange = { v -> update { it.copy(speechRate = (v * 20f).roundToInt() / 20f) } },
                            )

                            MinimalSwitchRow(
                                title = "单击朗读",
                                checked = settings.tapToSpeak,
                                onCheckedChange = { on -> update { it.copy(tapToSpeak = on) } },
                            )
                            MinimalSwitchRow(
                                title = "压低背景音",
                                checked = settings.duckAudio,
                                onCheckedChange = { on -> update { it.copy(duckAudio = on) } },
                            )
                        }
                    }
                    SettingsPage.SYSTEM -> {
                        SettingsGroupCard(title = "系统权限") {
                            PermissionStatusRow(
                                title = "悬浮窗权限",
                                granted = permStatus.overlayGranted,
                                grantedLabel = "已开启",
                                pendingLabel = "去开启",
                                onClick = { launchSystemIntent(PermissionHelper.overlaySettingsIntent(context)) },
                            )
                            PermissionStatusRow(
                                title = "通知权限",
                                granted = permStatus.notificationGranted,
                                grantedLabel = "已开启",
                                pendingLabel = "去开启",
                                onClick = { launchSystemIntent(PermissionHelper.notificationSettingsIntent(context)) },
                            )
                            PermissionStatusRow(
                                title = "电池优化",
                                granted = permStatus.batteryOptimizationIgnored,
                                grantedLabel = "不受限制",
                                pendingLabel = "去设置",
                                onClick = { launchSystemIntent(PermissionHelper.batteryOptimizationSettingsIntent()) },
                            )

                            SettingsHint("如果悬浮条经常消失，可在系统设置中允许应用在后台运行。")
                            SettingsDivider()
                            MinimalSwitchRow(
                                title = "开机恢复提醒",
                                checked = settings.bootReminder,
                                onCheckedChange = { on -> update { it.copy(bootReminder = on) } },
                            )
                        }
                    }
                    SettingsPage.DATA -> {
                        SettingsGroupCard {
                            BackupActions(container)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }

    if (showAbout) {
        AlertDialog(
            onDismissRequest = { showAbout = false },
            title = { Text(stringResource(R.string.app_name)) },
            text = { Text("版本 ${BuildConfig.VERSION_NAME}\n\n词书进度各自独立。学习记录保存在本机，换机前请在「备份与恢复」中导出备份。") },
            confirmButton = { TextButton({ showAbout = false }) { Text("知道了") } },
        )
    }
    if (showProfile) {
        ProfileEditor(container, settings.userNickname) { showProfile = false }
    }
}

@Composable
private fun SettingsHint(text: String) {
    Text(
        text = text,
        fontSize = 14.sp,
        lineHeight = 21.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
internal fun SettingsGroupCard(
    title: String? = null,
    compact: Boolean = false,
    content: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (title != null) Text(
            text = title,
            fontSize = if (compact) 16.sp else 19.sp, lineHeight = 24.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(start = 2.dp, bottom = 4.dp),
        )
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = if (compact) 6.dp else 16.dp),
                verticalArrangement = Arrangement.spacedBy(if (compact) 0.dp else 12.dp),
            ) {
                content()
            }
        }
    }
}

@Composable
internal fun SettingsDivider() {
    HorizontalDivider(
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
    )
}

@Composable
private fun <T> SegmentedRow(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .selectableGroup()
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEach { (value, label) ->
            val isSelected = value == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(11.dp))
                    .background(
                        if (isSelected) MaterialTheme.colorScheme.surface else Color.Transparent,
                    )
                    .selectable(selected = isSelected, role = Role.RadioButton, onClick = { onSelect(value) })
                    .heightIn(min = 48.dp)
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    textAlign = TextAlign.Center,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        }
    }
}

@Composable
private fun CompactActionPill(
    label: String,
    icon: ImageVector? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.primaryContainer)
            .bounceClickable(pressedScale = 0.94f, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(15.dp),
            )
        }
        Text(
            text = label,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
internal fun MinimalSwitchRow(
    title: String,
    checked: Boolean,
    subtitle: String? = null,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp, top = 4.dp, bottom = 4.dp)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
            if (subtitle != null) SettingsHint(subtitle)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun SliderRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    formatValue: (Float) -> String,
    onChange: (Float) -> Unit,
    steps: Int = 0,
) {
    var localValue by remember(value) { mutableFloatStateOf(value.coerceIn(range.start, range.endInclusive)) }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = formatValue(localValue),
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Slider(
            value = localValue,
            onValueChange = { localValue = it },
            onValueChangeFinished = { onChange(localValue) },
            valueRange = range,
            steps = steps,
        )
    }
}

@Composable
private fun PermissionStatusRow(
    title: String,
    granted: Boolean,
    grantedLabel: String,
    pendingLabel: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .bounceClickable(pressedScale = 0.985f, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = if (granted) grantedLabel else pendingLabel,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = if (granted) GrantedGreen else MaterialTheme.colorScheme.primary,
            )
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
internal fun SettingsActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    leading: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .bounceClickable(pressedScale = 0.985f, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) leading() else Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (subtitle == null) tint else MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(text = title, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = tint)
            if (subtitle != null) SettingsHint(subtitle)
        }
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun PreviewBar(settings: DisplaySettings, revision: Long, next: () -> Unit) {
    var paused by remember { mutableStateOf(false) }
    var favorite by remember(revision) { mutableStateOf(false) }
    var revealed by remember(revision, settings.reveal) { mutableStateOf(false) }
    LaunchedEffect(revision, settings.reveal, paused) {
        if (settings.delayMeaning && !paused) {
            kotlinx.coroutines.delay(1600)
            revealed = true
        }
    }
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < .5f
    val sky = if (dark) listOf(Color(0xFF182D55), Color(0xFF8E82A4)) else
        listOf(Color(0xFFABCEFA), Color(0xFFFFF2DA))
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
        .drawBehind {
            drawRect(Brush.verticalGradient(sky))
            val w = size.width
            val h = size.height
            drawCircle(Color(0xFFFFF4D7), 15.dp.toPx(), Offset(w * .77f, h * .21f))
            fun ridge(color: Color, vararg heights: Float) {
                val path = Path().apply {
                    moveTo(0f, h)
                    heights.forEachIndexed { i, y -> lineTo(w * i / heights.lastIndex, y * h) }
                    lineTo(w, h)
                    close()
                }
                drawPath(path, color)
            }
            val mountain = if (dark) Color(0xFF152A50) else Color(0xFF265991)
            ridge(mountain.copy(alpha = .25f), .46f, .23f, .40f, .31f, .50f, .32f, .47f)
            ridge(mountain.copy(alpha = .55f), .4f, .55f, .7f, .58f, .75f, .57f, .39f)
            ridge(mountain, .66f, .75f, .86f, .94f, .82f, .72f)
        }.padding(vertical = 34.dp), contentAlignment = Alignment.Center) {
        FloatingBarContent(
            snapshot = PlaybackSnapshot(revision = revision, currentWord = sampleWords[(revision % sampleWords.size).toInt()],
                isPaused = paused, isCurrentFavorite = favorite),
            settings = settings, progress = io.github.wordbar.engine.ReadingProgress(revealed = revealed),
            modifier = Modifier.fillMaxWidth(settings.barWidthFraction),
            isExpanded = false, isScreenInteractive = false,
            revealed = revealed, onReveal = { revealed = true },
            onTapBar = next, onLongPressBar = {}, onSwipeNext = next, onSwipePrev = next,
            onDragStart = { 0 to 0 }, onDragTo = { _, _ -> }, onDragEnd = {},
            onTogglePause = { paused = !paused }, onToggleFavorite = { favorite = !favorite }, onToastConsumed = {},
        )
    }
}
