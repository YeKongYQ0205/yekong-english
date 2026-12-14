package io.github.wordbar.overlay.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wordbar.model.DisplayMode
import io.github.wordbar.model.DisplaySettings
import io.github.wordbar.overlay.MeaningReveal
import io.github.wordbar.overlay.forSession
import io.github.wordbar.overlay.activeStay
import io.github.wordbar.overlay.adjustStay
import io.github.wordbar.overlay.reveal
import io.github.wordbar.overlay.withReveal
import io.github.wordbar.ui.theme.WordBarTheme

@Composable
internal fun QuickPanel(
    settings: DisplaySettings,
    update: ((DisplaySettings) -> DisplaySettings) -> Unit,
    muted: Boolean,
    onToggleMute: () -> Unit,
    onSettings: () -> Unit,
    onHide: () -> Unit,
    onClose: () -> Unit,
) = WordBarTheme(settings.themeMode) {
    var choosing by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(16.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, colors.outlineVariant),
        color = colors.surface,
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 3.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).clickable { choosing = !choosing }
                        .heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(if (choosing) "选择朗读方案" else if (muted) "静音刷词" else settings.plans.active.name,
                        Modifier.weight(1f, fill = false), fontSize = 16.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Icon(if (choosing) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, "朗读方案")
                }
                IconButton(onSettings) { Icon(Icons.Rounded.Settings, "设置", tint = colors.onSurfaceVariant) }
            }
            if (choosing) {
                settings.plans.all.forEach { plan ->
                    val selected = plan.id == settings.plans.active.id
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                            .background(if (selected) colors.primaryContainer else colors.surfaceVariant)
                            .selectable(selected, role = Role.RadioButton) {
                                update { it.copy(plans = it.plans.select(plan.id)) }
                                choosing = false
                            }.padding(12.dp)
                    ) {
                        Text(plan.name, fontWeight = FontWeight.SemiBold)
                        Text(plan.summary, fontSize = 13.sp, color = colors.onSurfaceVariant)
                    }
                }
                TextButton({ choosing = false }, Modifier.fillMaxWidth()) { Text("返回快捷设置") }
                return@Column
            }
            if (!muted) {
                PanelChoices("切词", listOf("跟读", "定时", "手动"), settings.displayMode.ordinal) { i ->
                    update { it.copy(displayMode = DisplayMode.entries[i]) }
                }
            }
            StayControlRow(settings, update, muted)
            PanelChoices("释义", listOf("立即", "延迟", "点击"), settings.reveal.ordinal) { i ->
                update { it.withReveal(MeaningReveal.entries[i]) }
            }
            HorizontalDivider(color = colors.outlineVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PanelAction(if (settings.lockPosition) "解锁位置" else "锁定位置", settings.lockPosition) {
                    update { it.copy(lockPosition = !it.lockPosition) }
                }
                PanelAction(if (muted) "解除静音" else "静音", muted, action = onToggleMute)
            }
            HorizontalDivider(color = colors.outlineVariant)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onHide, Modifier.weight(1f)) {
                    Text("临时隐藏", fontWeight = FontWeight.Medium)
                }
                TextButton(onClose, Modifier.weight(1f)) {
                    Text("停止学习", color = colors.error)
                }
            }
        }
    }
}

@Composable
internal fun StayControlRow(settings: DisplaySettings, update: ((DisplaySettings) -> DisplaySettings) -> Unit, muted: Boolean = false) {
    val control = settings.forSession(muted).activeStay ?: return
    // 静音只在本次会话生效，调节停留时间时不能把临时播放模式一并保存。
    fun adjust(delta: Int) = update { saved ->
        val adjusted = saved.forSession(muted).adjustStay(delta)
        if (muted) saved.copy(staySec = adjusted.staySec) else adjusted
    }
    val colors = MaterialTheme.colorScheme
    val buttons: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton({ adjust(-1) }, enabled = control.units > control.range.first) {
                Icon(Icons.Rounded.Remove, if (control.afterReading) "缩短半秒" else "缩短一秒")
            }
            Text(control.duration, Modifier.widthIn(min = 52.dp), fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold, color = colors.primary,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            IconButton({ adjust(1) }, enabled = control.units < control.range.last) {
                Icon(Icons.Rounded.Add, if (control.afterReading) "延长半秒" else "延长一秒")
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < 250.dp || androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.2f) {
            Column {
                Text(if (muted) "定时切词" else control.label, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                buttons()
            }
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(if (muted) "定时切词" else control.label, Modifier.weight(1f), fontSize = 16.sp, fontWeight = FontWeight.Medium)
                buttons()
            }
        }
    }
}

@Composable
private fun PanelChoices(title: String, labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 6.dp))
        labels.forEachIndexed { i, label ->
            PanelAction(label, i == selected, isChoice = true) { onSelect(i) }
        }
    }
}

@Composable
private fun RowScope.PanelAction(label: String, selected: Boolean, isChoice: Boolean = false, action: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
            .background(if (selected) colors.primaryContainer else colors.surfaceVariant)
            .then(if (isChoice) Modifier.selectable(selected, role = Role.RadioButton, onClick = action)
                  else Modifier.clickable(role = Role.Button, onClick = action))
            .heightIn(min = 48.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (selected) colors.onPrimaryContainer else colors.onSurface,
            fontSize = 14.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
    }
}
