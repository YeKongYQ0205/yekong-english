package io.github.wordbar.overlay

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

enum class DockSide {
    LEFT,
    RIGHT,
}

enum class GestureOutcome {
    TAP,
    SWIPE_NEXT,
    SWIPE_PREV,
    DRAG_END,
}

object OverlayGeometry {

    fun shouldEnterDrag(
        dxPx: Float,
        dyPx: Float,
        elapsedMs: Long,
        touchSlopPx: Float,
        startedOnHandle: Boolean,
        lockPosition: Boolean = false,
    ): Boolean {
        if (lockPosition) return false
        val dist = hypot(dxPx.toDouble(), dyPx.toDouble()).toFloat()
        if (dist <= touchSlopPx) return false
        if (startedOnHandle) return true
        val fastHorizontalSwipeCandidate = abs(dxPx) > abs(dyPx) * 1.8f && elapsedMs < 220L
        return !fastHorizontalSwipeCandidate
    }

    // 抬手时统一裁定点击和切词，已进入拖动的手势不能再触发切词。
    fun classifyPointerRelease(
        dxPx: Float,
        dyPx: Float,
        durationMs: Long,
        touchSlopPx: Float,
        swipeThresholdPx: Float,
        wasDragging: Boolean,
    ): GestureOutcome {
        if (wasDragging) return GestureOutcome.DRAG_END
        val dist = hypot(dxPx.toDouble(), dyPx.toDouble()).toFloat()
        if (dist <= touchSlopPx) return GestureOutcome.TAP
        if (abs(dxPx) >= swipeThresholdPx && abs(dxPx) > abs(dyPx) * 1.6f && durationMs < 450L) {
            return if (dxPx < 0f) GestureOutcome.SWIPE_NEXT else GestureOutcome.SWIPE_PREV
        }
        return GestureOutcome.DRAG_END
    }

    fun detectEdgeDock(
        windowX: Int,
        windowWidth: Int,
        screenWidth: Int,
        edgeThresholdPx: Int,
    ): DockSide? {
        if (screenWidth <= 0) return null
        if (windowX <= edgeThresholdPx) return DockSide.LEFT
        val rightGap = screenWidth - (windowX + windowWidth)
        if (rightGap <= edgeThresholdPx) return DockSide.RIGHT
        return null
    }

    /**
     * 结合触点位置和拖出边界的距离判断是否停靠。
     * 宽悬浮条几乎占满屏幕时，纵向拖动仍应避免误触贴边。
     */
    fun detectEdgeDockByPointer(
        rawPointerX: Float,
        rawTargetX: Int,
        safeLeft: Int,
        safeRight: Int,
        windowWidth: Int,
        pointerEdgeThresholdPx: Int,
        overshootThresholdPx: Int,
    ): DockSide? {
        val safeWidth = safeRight - safeLeft
        if (safeWidth <= 0) return null
        if (rawPointerX <= safeLeft + pointerEdgeThresholdPx || rawTargetX <= safeLeft - overshootThresholdPx) {
            return DockSide.LEFT
        }
        if (rawPointerX >= safeRight - pointerEdgeThresholdPx || (rawTargetX + windowWidth) >= safeRight + overshootThresholdPx) {
            return DockSide.RIGHT
        }
        return null
    }

    fun clampBounds(
        x: Int,
        y: Int,
        windowWidth: Int,
        windowHeight: Int,
        safeLeft: Int,
        safeTop: Int,
        safeRight: Int,
        safeBottom: Int,
    ): Pair<Int, Int> {
        val maxX = (safeRight - windowWidth).coerceAtLeast(safeLeft)
        val maxY = (safeBottom - windowHeight).coerceAtLeast(safeTop)
        return Pair(x.coerceIn(safeLeft, maxX), y.coerceIn(safeTop, maxY))
    }

    data class PanelSpace(val above: Boolean, val heightPx: Int) {
        fun windowOffsetY(barTop: Int, barHeight: Int, screenHeight: Int): Int =
            if (above) screenHeight - barTop - barHeight else barTop
    }

    fun panelSpace(
        barTopY: Int, barHeight: Int, safeTop: Int, safeBottom: Int,
        previousAbove: Boolean? = null, requiredHeight: Int = 0, margin: Int = 0,
    ): PanelSpace {
        val above = (barTopY - safeTop).coerceAtLeast(0)
        val below = (safeBottom - barTopY - barHeight).coerceAtLeast(0)
        if (previousAbove != null) {
            val current = if (previousAbove) above else below
            val opposite = if (previousAbove) below else above
            // 新窗口首次测量完成前也沿用切换阈值，避免在边界反复翻转。
            val fits = requiredHeight > 0 && current >= requiredHeight
            if (fits || (current > 0 && opposite <= current + margin)) return PanelSpace(previousAbove, current)
        }
        return PanelSpace(above > below, maxOf(above, below))
    }

    fun panelMeasureLimit(
        available: Int, previousLimit: Int, measuredHeight: Int, contentChanged: Boolean,
    ): Int {
        // 子视图在上次测量时达到上限，放宽约束后可能还需显示更多内容。
        val fits = measuredHeight < previousLimit && measuredHeight <= available
        return if (fits && !contentChanged) previousLimit else available
    }

    fun computeDragPosition(
        startWindowX: Int,
        startWindowY: Int,
        downRawX: Float,
        downRawY: Float,
        currentRawX: Float,
        currentRawY: Float,
    ): Pair<Int, Int> {
        val targetX = startWindowX + (currentRawX - downRawX).roundToInt()
        val targetY = startWindowY + (currentRawY - downRawY).roundToInt()
        return Pair(targetX, targetY)
    }

    fun computeSafeBarWidth(
        safeWidth: Int,
        widthFraction: Float,
        minWidthPx: Int,
    ): Int {
        val usable = safeWidth.coerceAtLeast(1)
        val clampedMin = minWidthPx.coerceAtMost(usable)
        return (usable * widthFraction.coerceIn(0.60f, 0.98f)).roundToInt().coerceIn(clampedMin, usable)
    }

    fun computeDockX(
        side: DockSide,
        safeLeft: Int,
        safeRight: Int,
        pillWidth: Int,
    ): Int {
        return when (side) {
            DockSide.LEFT -> safeLeft
            DockSide.RIGHT -> (safeRight - pillWidth).coerceAtLeast(safeLeft)
        }
    }
}
