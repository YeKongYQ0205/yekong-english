package io.github.wordbar.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// 覆盖刘海、宽悬浮条和连续拖动，验证屏幕坐标不会随窗口移动重复累加。
class OverlayGestureMathTest {

    @Test
    fun smallMovementClassifiesAsTap() {
        val outcome = OverlayGeometry.classifyPointerRelease(
            dxPx = 5f,
            dyPx = -4f,
            durationMs = 110L,
            touchSlopPx = 16f,
            swipeThresholdPx = 120f,
            wasDragging = false,
        )
        assertEquals(GestureOutcome.TAP, outcome)
    }

    @Test
    fun fastHorizontalSwipesClassifyAsNextAndPrev() {
        val next = OverlayGeometry.classifyPointerRelease(
            dxPx = -150f,
            dyPx = 18f,
            durationMs = 160L,
            touchSlopPx = 16f,
            swipeThresholdPx = 120f,
            wasDragging = false,
        )
        assertEquals(GestureOutcome.SWIPE_NEXT, next)

        val prev = OverlayGeometry.classifyPointerRelease(
            dxPx = 160f,
            dyPx = -12f,
            durationMs = 140L,
            touchSlopPx = 16f,
            swipeThresholdPx = 120f,
            wasDragging = false,
        )
        assertEquals(GestureOutcome.SWIPE_PREV, prev)
    }

    @Test
    fun verticalMovementOrDragHandleEntersDragMode() {
        assertTrue(
            OverlayGeometry.shouldEnterDrag(
                dxPx = 6f,
                dyPx = 30f,
                elapsedMs = 80L,
                touchSlopPx = 16f,
                startedOnHandle = false,
            ),
        )
        assertTrue(
            OverlayGeometry.shouldEnterDrag(
                dxPx = 25f,
                dyPx = 2f,
                elapsedMs = 50L,
                touchSlopPx = 16f,
                startedOnHandle = true,
            ),
        )
        assertFalse(
            OverlayGeometry.shouldEnterDrag(
                dxPx = 60f,
                dyPx = 5f,
                elapsedMs = 90L,
                touchSlopPx = 16f,
                startedOnHandle = false,
            ),
        )
    }

    @Test
    fun edgeDockDetectsLeftRightAndCenterCorrectly() {
        assertEquals(
            DockSide.LEFT,
            OverlayGeometry.detectEdgeDock(windowX = 10, windowWidth = 800, screenWidth = 1080, edgeThresholdPx = 48),
        )
        assertEquals(
            DockSide.RIGHT,
            OverlayGeometry.detectEdgeDock(windowX = 260, windowWidth = 800, screenWidth = 1080, edgeThresholdPx = 48),
        )
        assertNull(
            OverlayGeometry.detectEdgeDock(windowX = 140, windowWidth = 800, screenWidth = 1080, edgeThresholdPx = 48),
        )
    }

    @Test
    fun clampBoundsKeepsOverlayInsideSafeArea() {
        val (x1, y1) = OverlayGeometry.clampBounds(
            x = -200,
            y = -50,
            windowWidth = 800,
            windowHeight = 120,
            safeLeft = 0,
            safeTop = 96,
            safeRight = 1080,
            safeBottom = 2280,
        )
        assertEquals(0, x1)
        assertEquals(96, y1)

        val (x2, y2) = OverlayGeometry.clampBounds(
            x = 900,
            y = 2500,
            windowWidth = 800,
            windowHeight = 120,
            safeLeft = 0,
            safeTop = 96,
            safeRight = 1080,
            safeBottom = 2280,
        )
        assertEquals(280, x2)
        assertEquals(2160, y2)
    }

    @Test
    fun shortScreenExpandsIntoLargerSpaceEvenWhenNeitherSideFitsFullCard() {
        val space = OverlayGeometry.panelSpace(100, 96, 40, 640)
        assertFalse(space.above)
        assertEquals(444, space.heightPx)
    }

    @Test
    fun cardExpandsUpwardWhenBarNearBottom() {
        val space = OverlayGeometry.panelSpace(1700, 120, 80, 2280)
        assertTrue(space.above)
        assertEquals(1620, space.heightPx)
    }

    @Test
    fun unmeasuredPanelKeepsItsSideThroughMidlineJitterButSwitchesNearEdges() {
        var panel = OverlayGeometry.panelSpace(440, 100, 0, 1000)
        for ((top, expectedAbove) in listOf(
            455 to false, 449 to false, 460 to true, 445 to true, 900 to true, 0 to false,
        )) {
            panel = OverlayGeometry.panelSpace(top, 100, 0, 1000, panel.above, requiredHeight = 0, margin = 12)
            assertEquals("bar top = $top", expectedAbove, panel.above)
        }
    }

    @Test
    fun sharedWindowAnchorsTheBarBeforeAndAfterThePanelIsMeasured() {
        val below = OverlayGeometry.panelSpace(120, 156, 60, 2090)
        assertEquals(120, below.windowOffsetY(120, 156, 2100))
        val above = OverlayGeometry.panelSpace(1582, 156, 60, 2090)
        val bottomOffset = above.windowOffsetY(1582, 156, 2100)
        assertEquals(362, bottomOffset)
        for (panelHeight in listOf(0, 300, 1009, 1522)) {
            val top = 2100 - bottomOffset - (156 + panelHeight)
            assertEquals(1582, top + panelHeight)
            assertTrue(top >= 60)
        }
    }

    @Test
    fun sharedWindowConstrainedToShortScreenStaysInsideBothInsets() {
        val below = OverlayGeometry.panelSpace(40, 100, 40, 590)
        assertEquals(40, below.windowOffsetY(40, 100, 640))
        assertEquals(450, below.heightPx)
        val above = OverlayGeometry.panelSpace(490, 100, 40, 590)
        assertEquals(50, above.windowOffsetY(490, 100, 640))
        assertEquals(450, above.heightPx)
    }

    @Test
    fun fittingPanelReusesItsMeasureSpecUntilSpaceOrContentRequiresResizing() {
        assertEquals(800, OverlayGeometry.panelMeasureLimit(640, 800, 500, contentChanged = false))
        assertEquals(800, OverlayGeometry.panelMeasureLimit(980, 800, 500, contentChanged = false))
        assertEquals(490, OverlayGeometry.panelMeasureLimit(490, 800, 500, contentChanged = false))
        assertEquals(600, OverlayGeometry.panelMeasureLimit(600, 490, 490, contentChanged = false))
        assertEquals(640, OverlayGeometry.panelMeasureLimit(640, 800, 500, contentChanged = true))
    }

    @Test
    fun continuousDragKeepsMeasuredPanelOnItsSideUntilItNoLongerFits() {
        var panel = OverlayGeometry.panelSpace(120, 100, 40, 1040)
        for ((fingerY, expected) in listOf(
            530f to OverlayGeometry.PanelSpace(false, 450),
            680f to OverlayGeometry.PanelSpace(false, 300),
            681f to OverlayGeometry.PanelSpace(true, 601),
            1200f to OverlayGeometry.PanelSpace(true, 900),
            380f to OverlayGeometry.PanelSpace(true, 300),
            379f to OverlayGeometry.PanelSpace(false, 601),
        )) {
            val (x, y) = OverlayGeometry.computeDragPosition(20, 120, 80f, 160f, 80f, fingerY)
            val (_, top) = OverlayGeometry.clampBounds(x, y, 800, 100, 0, 40, 1000, 1040)
            panel = OverlayGeometry.panelSpace(top, 100, 40, 1040, panel.above, requiredHeight = 300, margin = 12)
            assertEquals("finger y = $fingerY", expected, panel)
        }
    }

    @Test
    fun absoluteDragPositionTracksRawDeltaWithoutCumulativeDrift() {
        val (x1, y1) = OverlayGeometry.computeDragPosition(
            startWindowX = 100,
            startWindowY = 200,
            downRawX = 500f,
            downRawY = 240f,
            currentRawX = 560f,
            currentRawY = 310f,
        )
        assertEquals(160, x1)
        assertEquals(270, y1)

        // 重复传入同一屏幕坐标，窗口位置应保持不变。
        val (x2, y2) = OverlayGeometry.computeDragPosition(
            startWindowX = 100,
            startWindowY = 200,
            downRawX = 500f,
            downRawY = 240f,
            currentRawX = 560f,
            currentRawY = 310f,
        )
        assertEquals(160, x2)
        assertEquals(270, y2)
    }

    @Test
    fun safeBarWidthAndDockXRespectLandscapeCutoutInsets() {
        // 横屏宽 2400 像素，扣除左侧 120 像素缺口和右侧 80 像素导航栏，安全宽度为 2200 像素。
        val barWidth = OverlayGeometry.computeSafeBarWidth(
            safeWidth = 2200,
            widthFraction = 0.98f,
            minWidthPx = 480,
        )
        assertTrue("Bar width ($barWidth) must fit within safeWidth 2200", barWidth <= 2200)
        assertEquals(2156, barWidth)

        assertEquals(
            120,
            OverlayGeometry.computeDockX(DockSide.LEFT, safeLeft = 120, safeRight = 2320, pillWidth = 56),
        )
        assertEquals(
            2264,
            OverlayGeometry.computeDockX(DockSide.RIGHT, safeLeft = 120, safeRight = 2320, pillWidth = 56),
        )
    }

    @Test
    fun wideBarVerticalDragDoesNotAccidentallyEdgeDock() {
        // 屏宽 1080 像素时，占宽 98% 的悬浮条宽约 1058 像素，两侧各余约 11 像素。
        // 手指靠近屏幕中央上下拖动时，不应触发贴边。
        assertNull(
            OverlayGeometry.detectEdgeDockByPointer(
                rawPointerX = 540f,
                rawTargetX = 11,
                safeLeft = 0,
                safeRight = 1080,
                windowWidth = 1058,
                pointerEdgeThresholdPx = 60,
                overshootThresholdPx = 100,
            ),
        )
        // 将手指拖到左边缘时应停靠在左侧。
        assertEquals(
            DockSide.LEFT,
            OverlayGeometry.detectEdgeDockByPointer(
                rawPointerX = 30f,
                rawTargetX = 0,
                safeLeft = 0,
                safeRight = 1080,
                windowWidth = 1058,
                pointerEdgeThresholdPx = 60,
                overshootThresholdPx = 100,
            ),
        )
        // 拖出右边缘时应停靠在右侧。
        assertEquals(
            DockSide.RIGHT,
            OverlayGeometry.detectEdgeDockByPointer(
                rawPointerX = 920f,
                rawTargetX = 140,
                safeLeft = 0,
                safeRight = 1080,
                windowWidth = 1058,
                pointerEdgeThresholdPx = 60,
                overshootThresholdPx = 100,
            ),
        )
    }

    @Test
    fun lockPositionPreventsEnteringDragMode() {
        assertFalse(
            OverlayGeometry.shouldEnterDrag(
                dxPx = 5f,
                dyPx = 80f,
                elapsedMs = 150L,
                touchSlopPx = 16f,
                startedOnHandle = true,
                lockPosition = true,
            ),
        )
    }
}
