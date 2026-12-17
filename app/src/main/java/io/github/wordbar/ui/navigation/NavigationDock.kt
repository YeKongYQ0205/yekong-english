package io.github.wordbar.ui.navigation

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitDragOrCancellation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.wordbar.ui.components.SelectionIcon
import io.github.wordbar.ui.components.movingIndicator
import kotlin.math.roundToInt

/** 横拖只预览目标。松手确定页面，取消手势或滑出导航栏则回到原选项。 */
@Composable
internal fun NavigationDock(selectedTab: MainTab, onSelectTab: (MainTab) -> Unit) {
    val tabs = MainTab.entries
    val haptics = LocalHapticFeedback.current
    val direction = LocalLayoutDirection.current
    val select by rememberUpdatedState(onSelectTab)
    val sources = remember { tabs.map { MutableInteractionSource() } }
    val pressed = sources.map { it.collectIsPressedAsState().value }.indexOf(true)
    var drag by remember(direction) { mutableStateOf<Float?>(null) }
    val target = drag ?: (if (pressed >= 0) pressed else selectedTab.ordinal).toFloat()
    val lift by animateFloatAsState(
        if (drag != null || pressed >= 0) 1f else 0f,
        spring(dampingRatio = .72f, stiffness = 900f), label = "dock_lift",
    )
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().height(56.dp).selectableGroup()
            .pointerInput(haptics, direction) {
                fun positionInBar(point: Offset): Float? {
                    val (x, y) = point
                    val slop = viewConfiguration.touchSlop
                    if (y !in -slop..(size.height + slop)) return null
                    val start = if (direction == LayoutDirection.Rtl) size.width - x else x
                    return (start * tabs.size / size.width - .5f).coerceIn(0f, tabs.lastIndex.toFloat())
                }
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // 横向越过阈值才接管点击，此后也要跟踪手指直上直下移出导航栏的情况。
                    var change = awaitHorizontalTouchSlopOrCancellation(down.id) { event, _ ->
                        event.consume()
                    } ?: return@awaitEachGesture
                    try {
                        while (change.pressed) {
                            val position = positionInBar(change.position)
                            if (position != null && drag?.roundToInt() != position.roundToInt()) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            drag = position
                            change.consume()
                            change = awaitDragOrCancellation(change.id) ?: return@awaitEachGesture
                        }
                        positionInBar(change.position)?.let { select(tabs[it.roundToInt()]) }
                    } finally {
                        drag = null
                    }
                }
            }
            .movingIndicator(target, tabs.size, dragging = drag != null) { x, cell, stretch ->
                val width = (64.dp.toPx() + lift * 8.dp.toPx() + stretch).coerceAtMost(cell)
                val height = 36.dp.toPx() + lift * 5.dp.toPx() - stretch * .18f
                drawRoundRect(
                    colors.primaryContainer, Offset(x - width / 2, (size.height - height) / 2),
                    Size(width, height), CornerRadius(height / 2),
                )
            },
    ) {
        tabs.forEach { tab ->
            Box(
                Modifier.weight(1f).fillMaxHeight()
                    .selectable(
                        selected = tab == selectedTab, role = Role.Tab,
                        interactionSource = sources[tab.ordinal], indication = null,
                    ) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSelectTab(tab)
                    }
                    .semantics { contentDescription = tab.label },
                contentAlignment = Alignment.Center,
            ) {
                SelectionIcon(
                    selected = tab.ordinal == target.roundToInt(),
                    inactiveIcon = tab.outline, activeIcon = tab.icon, description = null,
                    modifier = Modifier.size(25.dp), inactiveScale = .92f,
                    tint = colors.onSurfaceVariant, activeTint = colors.onPrimaryContainer,
                )
            }
        }
    }
}
