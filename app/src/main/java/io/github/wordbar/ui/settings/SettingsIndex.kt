package io.github.wordbar.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wordbar.BuildConfig
import io.github.wordbar.model.Accent
import io.github.wordbar.model.DisplayMode
import io.github.wordbar.model.DisplaySettings
import io.github.wordbar.model.PlayOrder
import io.github.wordbar.model.ThemeMode
import io.github.wordbar.overlay.*
import io.github.wordbar.overlay.ui.StayControlRow
import io.github.wordbar.ui.components.BounceSurface
import io.github.wordbar.ui.profile.ProfileAvatar
import io.github.wordbar.ui.profile.ProfilePhoto

private enum class Choice(val title: String) {
    MODE("切词方式"), REVEAL("中文释义"), THEME("主题模式"), DISPLAY("界面显示")
}

private val themes = listOf(ThemeMode.SYSTEM to "跟随系统", ThemeMode.LIGHT to "浅色", ThemeMode.DARK to "深色")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsIndex(
    settings: DisplaySettings,
    muted: Boolean,
    onUnmute: () -> Unit,
    overlayGranted: Boolean,
    onShowOverlay: (Boolean) -> Unit,
    update: ((DisplaySettings) -> DisplaySettings) -> Unit,
    open: (SettingsPage) -> Unit,
    profilePhoto: ProfilePhoto,
    profile: () -> Unit,
    pinWidget: (() -> Unit)?,
    about: () -> Unit,
) {
    var sheet by rememberSaveable { mutableStateOf<Choice?>(null) }
    // 摘要按当前会话显示临时静音后的效果，保存时仍使用用户的原始设置。
    val effective = settings.forSession(muted)
    val stay = effective.activeStay
    val mode = effective.displayMode.label
    val theme = themes.first { it.first == settings.themeMode }.second
    val accent = if (settings.accent == Accent.US) "美音" else "英音"
    ProfileCard(profilePhoto, settings.userNickname, profile)
    SettingsGroupCard("学习与播放", compact = true) {
        if (muted) {
            IndexRow("静音刷词", "解除静音", onUnmute)
        } else {
            MinimalSwitchRow("自动朗读", settings.autoSpeak) { enabled -> update { it.copy(autoSpeak = enabled) } }
        }
        SettingsDivider()
        IndexRow("朗读方案", settings.plans.active.name) { open(SettingsPage.PLANS) }
        SettingsDivider()
        IndexRow("切词方式", if (stay == null) mode else "$mode · ${stay.duration}") { sheet = Choice.MODE }
        SettingsDivider()
        IndexRow("中文释义", settings.reveal.label) { sheet = Choice.REVEAL }
        SettingsDivider()
        IndexRow("发音设置", "$accent · ${settings.speechRate}×") { open(SettingsPage.SPEECH) }
        SettingsDivider()
        IndexRow("学习偏好", if (settings.playOrder == PlayOrder.RAND) "随机乱序" else "词书顺序") {
            open(SettingsPage.PLAYBACK)
        }
    }
    SettingsGroupCard("外观与显示", compact = true) {
        IndexRow("主题模式", theme) { sheet = Choice.THEME }
        SettingsDivider()
        IndexRow("界面显示", "音标与进度条") { sheet = Choice.DISPLAY }
    }
    SettingsGroupCard("悬浮条", compact = true) {
        MinimalSwitchRow("后台显示悬浮条", !settings.backgroundListening && overlayGranted,
            onCheckedChange = onShowOverlay)
        SettingsDivider()
        IndexRow("外观与样式", "${settings.fontSizeSp} sp") { open(SettingsPage.APPEARANCE) }
        SettingsDivider()
        IndexRow("动画与手势", settings.animation.label) { open(SettingsPage.MOTION) }
    }
    SettingsGroupCard("系统与数据", compact = true) {
        if (pinWidget != null) {
            IndexRow("添加桌面小组件", action = pinWidget)
            SettingsDivider()
        }
        IndexRow("后台运行与权限") { open(SettingsPage.SYSTEM) }
        SettingsDivider()
        IndexRow("备份与恢复") { open(SettingsPage.DATA) }
        SettingsDivider()
        IndexRow("关于应用", BuildConfig.VERSION_NAME, about)
    }

    sheet?.let { choice ->
        ModalBottomSheet(onDismissRequest = { sheet = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp).padding(bottom = 24.dp)) {
                Text(choice.title, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(12.dp))
                when (choice) {
                    Choice.MODE -> {
                        if (muted) {
                            Text("静音期间按时换词，解除静音后恢复原切词方式。")
                        } else {
                            Column(Modifier.selectableGroup()) {
                                DisplayMode.entries.forEach { value ->
                                    val hint = when (value) {
                                        DisplayMode.FOLLOW -> if (settings.autoSpeak) "读完后停留，再切换下一词" else "关闭自动朗读时，按每词停留时间切换"
                                        DisplayMode.FLASH -> "停留时间结束且朗读完成后切换"
                                        DisplayMode.MANUAL -> "自行切换上一词或下一词"
                                    }
                                    ChoiceRow(value.label, hint, settings.displayMode == value) {
                                        update { it.copy(displayMode = value) }
                                    }
                                }
                            }
                        }
                        if (stay != null) {
                            SettingsDivider()
                            StayControlRow(settings, update, muted)
                        }
                        TextButton({ sheet = null }, Modifier.align(Alignment.End)) { Text("完成") }
                    }
                    Choice.REVEAL -> Column(Modifier.selectableGroup()) {
                        MeaningReveal.entries.forEach { value ->
                            val hint = when (value) {
                                MeaningReveal.IMMEDIATE -> "切换单词时直接显示释义"
                                MeaningReveal.DELAYED -> when {
                                    effective.autoSpeak -> "读到中文或读完时显示，也可轻点提前查看"
                                    effective.displayMode == DisplayMode.MANUAL -> "手动切词且无声时，轻点查看释义"
                                    else -> "停留时间过半时显示，也可轻点提前查看"
                                }
                                MeaningReveal.TAP -> "轻点空白处查看，跳过中文朗读"
                            }
                            ChoiceRow(value.label, hint, settings.reveal == value) {
                                update { it.withReveal(value) }
                                sheet = null
                            }
                        }
                    }
                    Choice.THEME -> Column(Modifier.selectableGroup()) {
                        themes.forEach { (value, label) ->
                            ChoiceRow(label, null, settings.themeMode == value) {
                                update { it.copy(themeMode = value) }
                                sheet = null
                            }
                        }
                    }
                    Choice.DISPLAY -> {
                        MinimalSwitchRow("显示音标", !settings.hidePron) { show -> update { it.copy(hidePron = !show) } }
                        MinimalSwitchRow("显示进度条", settings.showProgress) { show -> update { it.copy(showProgress = show) } }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileCard(photo: ProfilePhoto, nickname: String, onClick: () -> Unit) {
    BounceSurface(onClick = onClick, shape = RoundedCornerShape(20.dp), pressedScale = 0.98f) {
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            ProfileAvatar(photo, nickname, Modifier.size(52.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(nickname, fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("编辑个人资料", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun IndexRow(title: String, value: String? = null, action: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = action).heightIn(min = 50.dp)
        .padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), fontSize = 16.sp, fontWeight = FontWeight.Medium)
        if (value != null) {
            Text(value, Modifier.weight(1f), textAlign = TextAlign.End, maxLines = 1,
                overflow = TextOverflow.Ellipsis, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.padding(start = 4.dp).size(18.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ChoiceRow(label: String, hint: String?, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onClick)
        .heightIn(min = 52.dp).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick = null)
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(label, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            if (hint != null) Text(hint, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
