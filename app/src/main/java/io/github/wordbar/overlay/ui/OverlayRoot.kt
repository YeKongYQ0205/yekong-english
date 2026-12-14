package io.github.wordbar.overlay.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import io.github.wordbar.model.Accent
import io.github.wordbar.engine.ReadingProgress
import io.github.wordbar.model.DisplaySettings
import io.github.wordbar.model.PlaybackSnapshot
import io.github.wordbar.overlay.DockSide
import io.github.wordbar.overlay.OverlayDisplayMode

@Composable
fun OverlayRoot(
    panelOnly: Boolean,
    snapshot: PlaybackSnapshot,
    progress: ReadingProgress,
    settings: DisplaySettings,
    mode: OverlayDisplayMode,
    dockSide: DockSide,
    onBarMeasured: (Int) -> Unit,
    onClose: () -> Unit,
    onHide: () -> Unit,
    revealed: Boolean,
    onReveal: () -> Unit,
    isScreenInteractive: Boolean,
    onTapBar: () -> Unit,
    onLongPressBar: () -> Unit,
    onChange: ((DisplaySettings) -> DisplaySettings) -> Unit,
    onSwipeNext: () -> Unit,
    onSwipePrev: () -> Unit,
    onDragStart: () -> Pair<Int, Int>,
    onReadRawTouch: () -> Pair<Float, Float>,
    onDragTo: (Int, Int) -> Unit,
    onDragEnd: () -> Unit,
    onTapRestoreFromDock: () -> Unit,
    onPrev: () -> Unit,
    onTogglePause: () -> Unit,
    onNext: () -> Unit,
    onSpeak: (Accent?) -> Unit,
    onSpeakText: (String) -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenSettings: () -> Unit,
    muted: Boolean,
    onToggleMute: () -> Unit,
    onToastConsumed: () -> Unit,
) {
    // 停靠按钮只渲染在主窗口，独立的面板窗口此时不应再拦截触摸。
    if (mode == OverlayDisplayMode.EDGE_DOCKED) {
        if (panelOnly) return
        EdgeDockPill(
            side = dockSide,
            settings = settings,
            onTapRestore = onTapRestoreFromDock,
            onDragStart = onDragStart,
            onReadRawTouch = onReadRawTouch,
            onDragToY = { ty -> onDragTo(0, ty) },
            onDragEnd = onDragEnd,
        )
        return
    }

    val isExpanded = mode == OverlayDisplayMode.EXPANDED
    val isQuickMenu = mode == OverlayDisplayMode.QUICK_MENU

    if (panelOnly) {
        if (isExpanded) {
            WordDetailCard(
                snapshot = snapshot,
                settings = settings,
                onSpeak = onSpeak,
                onSpeakText = onSpeakText,
                onPrev = onPrev,
                onNext = onNext,
                onToggleFavorite = onToggleFavorite,
                onOpenSettings = onOpenSettings,
            )
        } else if (isQuickMenu) {
            QuickPanel(
                settings = settings,
                update = onChange,
                muted = muted,
                onToggleMute = onToggleMute,
                onSettings = onOpenSettings,
                onClose = onClose,
                onHide = onHide,
            )
        }
        return
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        FloatingBarContent(
            muted = muted,
            snapshot = snapshot,
            settings = settings,
            isExpanded = isExpanded || isQuickMenu,
            isScreenInteractive = isScreenInteractive,
            progress = progress,
            onTapBar = onTapBar,
            revealed = revealed,
            onReveal = onReveal,
            onLongPressBar = onLongPressBar,
            onSwipeNext = onSwipeNext,
            onSwipePrev = onSwipePrev,
            onDragStart = onDragStart,
            onReadRawTouch = onReadRawTouch,
            onDragTo = onDragTo,
            onDragEnd = onDragEnd,
            modifier = Modifier.onSizeChanged { onBarMeasured(it.height) },
            onTogglePause = onTogglePause,
            onSpeak = { onSpeak(null) },
            onToggleFavorite = onToggleFavorite,
            onToastConsumed = onToastConsumed,
        )

    }
}
