package io.github.wordbar.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import kotlin.math.roundToInt

enum class OverlayDisplayMode {
    BAR,
    QUICK_MENU,
    EXPANDED,
    EDGE_DOCKED,
}

data class SafeAreaBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val screenWidth: Int,
    val screenHeight: Int,
) {
    val safeWidth: Int get() = (right - left).coerceAtLeast(1)
}

class OverlayWindowController(
    context: Context,
    private val onOutsideTouchWhenExpanded: () -> Unit,
) {
    private val appContext = context.applicationContext
    private val windowManager = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val density: Float get() = appContext.resources.displayMetrics.density

    private var lifecycleOwner: OverlayLifecycleOwner? = null
    private var rootContainer: OverlayContainer? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    var isAttached: Boolean = false
        private set

    var currentMode: OverlayDisplayMode = OverlayDisplayMode.BAR
        private set

    var dockSide: DockSide = DockSide.RIGHT
        private set

    private var dragBounds: SafeAreaBounds? = null

    private var savedBarX: Int = 0
    private var savedBarY: Int = (48 * appContext.resources.displayMetrics.density).roundToInt()
    private var currentWidthFraction: Float = 0.86f
    private var lastMeasuredBarHeight: Int = dpToPx(64)
    private var lastUnclampedDragTargetX: Int = 0

    fun attach(
        initialXFraction: Float,
        initialYPx: Int,
        widthFraction: Float,
        content: @Composable (Boolean) -> Unit,
    ) {
        if (isAttached) return
        currentWidthFraction = widthFraction.coerceIn(0.60f, 0.98f)
        val safe = computeSafeArea()
        val barWidth = computeBarWidthPx(safe, currentWidthFraction)
        val barHeightEstimate = lastMeasuredBarHeight
        val desiredX = safe.left + ((safe.safeWidth - barWidth) * initialXFraction.coerceIn(0f, 1f)).roundToInt()
        val (clampedX, clampedY) = OverlayGeometry.clampBounds(
            x = desiredX,
            y = initialYPx,
            windowWidth = barWidth,
            windowHeight = barHeightEstimate,
            safeLeft = safe.left,
            safeTop = safe.top,
            safeRight = safe.right,
            safeBottom = safe.bottom,
        )
        savedBarX = clampedX
        savedBarY = clampedY
        lastUnclampedDragTargetX = clampedX
        currentMode = OverlayDisplayMode.BAR

        val owner = OverlayLifecycleOwner()
        val container = OverlayContainer(appContext, content, onOutsideTouchWhenExpanded)
        owner.attachToView(container)
        owner.onCreate()

        val params = createBaseParams(
            width = barWidth,
            x = savedBarX,
            y = savedBarY,
        )

        try {
            windowManager.addView(container, params)
        } catch (error: RuntimeException) {
            owner.onDestroy()
            throw error
        }
        lifecycleOwner = owner
        rootContainer = container
        layoutParams = params
        isAttached = true
    }

    fun detach() {
        if (!isAttached) return
        dragBounds = null
        // addView 会在首次布局前注册根视图。快速返回应用时，
        // 即便 isAttachedToWindow 仍为假，也需要移除已注册的窗口。
        rootContainer?.let { container ->
            try {
                windowManager.removeViewImmediate(container)
            } catch (removed: IllegalArgumentException) {
                android.util.Log.w("WordBar", "Floating bar was already removed", removed)
            }
        }
        lifecycleOwner?.onDestroy()
        lifecycleOwner = null
        rootContainer = null
        layoutParams = null
        isAttached = false
    }

    fun setVisible(visible: Boolean) {
        rootContainer?.visibility = if (visible) View.VISIBLE else View.GONE
    }

    fun isVisible(): Boolean = isAttached && rootContainer?.visibility == View.VISIBLE

    // 拖动起点与后续触点都使用屏幕坐标，避免窗口移动后叠加局部坐标偏移。
    fun beginGesture(): Pair<Int, Int> {
        dragBounds = null
        val params = layoutParams ?: return Pair(savedBarX, savedBarY)
        return Pair(params.x, savedBarY)
    }

    fun currentRawTouch(): Pair<Float, Float> {
        val c = rootContainer ?: return Pair(0f, 0f)
        return Pair(c.lastRawX, c.lastRawY)
    }

    fun updateWidthFraction(widthFraction: Float) {
        val clampedFrac = widthFraction.coerceIn(0.60f, 0.98f)
        if (clampedFrac == currentWidthFraction) return
        currentWidthFraction = clampedFrac
        if (!isAttached || currentMode == OverlayDisplayMode.EDGE_DOCKED) return
        setMode(currentMode)
    }

    fun onBarMeasured(height: Int) {
        if (height <= 0 || height == lastMeasuredBarHeight) return
        lastMeasuredBarHeight = height
        if (isAttached && currentMode != OverlayDisplayMode.EDGE_DOCKED) {
            setMode(currentMode)
        }
    }

    fun setMode(mode: OverlayDisplayMode, side: DockSide = dockSide) {
        if (!isAttached) return
        val safe = computeSafeArea()
        dragBounds = safe
        val docked = mode == OverlayDisplayMode.EDGE_DOCKED
        val width = if (docked) dpToPx(28) else computeBarWidthPx(safe, currentWidthFraction)
        val height = if (docked) dpToPx(48) else lastMeasuredBarHeight
        val (x, y) = OverlayGeometry.clampBounds(
            savedBarX, savedBarY, width, height, safe.left, safe.top, safe.right, safe.bottom,
        )
        savedBarY = y
        if (!docked) savedBarX = x
        dockSide = side
        currentMode = mode
        val windowX = if (docked) OverlayGeometry.computeDockX(side, safe.left, safe.right, width) else x
        positionWindow(safe, windowX, width)
    }

    // 将窗口锚定在悬浮条外缘，面板高度改变时，
    // 悬浮条仍停留在长按的手指下方。
    private fun positionWindow(safe: SafeAreaBounds, x: Int, width: Int) {
        val container = rootContainer ?: return
        val params = layoutParams ?: return
        val expanded = currentMode == OverlayDisplayMode.EXPANDED || currentMode == OverlayDisplayMode.QUICK_MENU
        val space = if (expanded) OverlayGeometry.panelSpace(
            savedBarY, lastMeasuredBarHeight, safe.top, safe.bottom,
            previousAbove = container.panelSpace?.above,
            requiredHeight = container.panelHeight,
            margin = dpToPx(12),
        ) else null
        container.setPanelBounds(space, dpToPx(8))
        val gravity = Gravity.START or (if (space?.above == true) Gravity.BOTTOM else Gravity.TOP)
        val y = space?.windowOffsetY(savedBarY, lastMeasuredBarHeight, safe.screenHeight) ?: savedBarY
        val flags = baseFlags(watchOutside = expanded)
        if (params.width == width && params.x == x && params.y == y &&
            params.gravity == gravity && params.flags == flags
        ) return
        params.width = width
        params.x = x
        params.gravity = gravity
        params.y = y
        params.flags = flags
        applyParams()
    }

    /** 根据屏幕触点计算绝对目标位置，避免窗口移动时反复叠加局部坐标偏差。 */
    fun dragTo(targetX: Int, targetY: Int) {
        if (!isAttached) return
        val params = layoutParams ?: return
        // 读取窗口尺寸可能跨进程通信，只在新手势开始或配置变化时刷新。
        val safe = dragBounds ?: computeSafeArea().also { dragBounds = it }
        lastUnclampedDragTargetX = targetX
        if (currentMode == OverlayDisplayMode.EDGE_DOCKED) {
            val pillHeight = dpToPx(48)
            val (_, ny) = OverlayGeometry.clampBounds(
                x = params.x,
                y = targetY,
                windowWidth = params.width,
                windowHeight = pillHeight,
                safeLeft = safe.left,
                safeTop = safe.top,
                safeRight = safe.right,
                safeBottom = safe.bottom,
            )
            if (params.y != ny) {
                params.y = ny
                savedBarY = ny
                applyParams()
            }
            return
        }

        val (nx, ny) = OverlayGeometry.clampBounds(
            x = targetX,
            y = targetY,
            windowWidth = params.width,
            windowHeight = lastMeasuredBarHeight,
            safeLeft = safe.left,
            safeTop = safe.top,
            safeRight = safe.right,
            safeBottom = safe.bottom,
        )
        if (params.x != nx || savedBarY != ny) {
            savedBarX = nx
            savedBarY = ny
            positionWindow(safe, nx, params.width)
        }
    }

    /** 拖动结束时返回横向位置比例、纵向像素位置和停靠侧，未停靠时侧别为空。 */
    fun finishDrag(): Triple<Float, Int, DockSide?> {
        val params = layoutParams ?: return Triple(0.5f, savedBarY, null)
        val safe = dragBounds ?: computeSafeArea()
        dragBounds = null
        if (currentMode == OverlayDisplayMode.EDGE_DOCKED) {
            return Triple(currentXFraction(safe), savedBarY, dockSide)
        }
        if (currentMode != OverlayDisplayMode.BAR) return Triple(currentXFraction(safe), savedBarY, null)
        val rawX = rootContainer?.lastRawX ?: (params.x + params.width / 2f)
        val detected = OverlayGeometry.detectEdgeDockByPointer(
            rawPointerX = rawX,
            rawTargetX = lastUnclampedDragTargetX,
            safeLeft = safe.left,
            safeRight = safe.right,
            windowWidth = params.width,
            pointerEdgeThresholdPx = dpToPx(20),
            overshootThresholdPx = dpToPx(36),
        )
        if (detected != null) {
            val barWidth = computeBarWidthPx(safe, currentWidthFraction)
            savedBarX = safe.left + ((safe.safeWidth - barWidth) / 2).coerceAtLeast(0)
            setMode(OverlayDisplayMode.EDGE_DOCKED, detected)
            return Triple(0.5f, savedBarY, detected)
        }
        return Triple(currentXFraction(safe), savedBarY, null)
    }

    fun reclampForDisplayChange() {
        if (!isAttached) return
        setMode(currentMode, dockSide)
    }

    private fun currentXFraction(safe: SafeAreaBounds): Float {
        val barWidth = computeBarWidthPx(safe, currentWidthFraction)
        val span = (safe.safeWidth - barWidth).coerceAtLeast(1)
        return ((savedBarX - safe.left).toFloat() / span.toFloat()).coerceIn(0f, 1f)
    }

    private fun computeBarWidthPx(safe: SafeAreaBounds, fraction: Float): Int {
        return OverlayGeometry.computeSafeBarWidth(
            safeWidth = safe.safeWidth,
            widthFraction = fraction,
            minWidthPx = dpToPx(240),
        )
    }

    private fun computeSafeArea(): SafeAreaBounds {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = windowManager.currentWindowMetrics
            val bounds = metrics.bounds
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
            )
            return SafeAreaBounds(
                left = insets.left,
                top = insets.top + dpToPx(4),
                right = (bounds.width() - insets.right).coerceAtLeast(insets.left + 1),
                bottom = (bounds.height() - insets.bottom - dpToPx(4)).coerceAtLeast(insets.top + dpToPx(60)),
                screenWidth = bounds.width(),
                screenHeight = bounds.height(),
            )
        } else {
            @Suppress("DEPRECATION")
            val dm = android.util.DisplayMetrics().also { windowManager.defaultDisplay.getRealMetrics(it) }
            val statusBar = dpToPx(28)
            val navBar = dpToPx(48)
            return SafeAreaBounds(
                left = 0,
                top = statusBar,
                right = dm.widthPixels,
                bottom = (dm.heightPixels - navBar).coerceAtLeast(statusBar + dpToPx(120)),
                screenWidth = dm.widthPixels,
                screenHeight = dm.heightPixels,
            )
        }
    }

    private fun createBaseParams(
        width: Int,
        x: Int,
        y: Int,
    ): WindowManager.LayoutParams {
        return WindowManager.LayoutParams(
            width,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            baseFlags(watchOutside = false),
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = x
            this.y = y
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                setCanPlayMoveAnimation(false)
            }
            // 安全区域已在屏幕坐标系中扣除系统栏与屏幕缺口。
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) setFitInsetsTypes(0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    private fun baseFlags(watchOutside: Boolean): Int {
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        if (watchOutside) {
            flags = flags or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        }
        return flags
    }

    private fun applyParams() {
        val container = rootContainer ?: return
        val params = layoutParams ?: return
        if (container.isAttachedToWindow) {
            runCatching { windowManager.updateViewLayout(container, params) }
        }
    }

    private fun dpToPx(dp: Int): Int = (dp * density).roundToInt()

    private class OverlayContainer(
        context: Context,
        private val content: @Composable (Boolean) -> Unit,
        private val onOutsideTouch: () -> Unit,
    ) : FrameLayout(context) {
        // 长按期间悬浮条始终接收本次触摸。翻转时只改变布局，
        // 保留面板内的滚动位置和控件状态。
        private val bar = addContent(panelOnly = false)
        private var panel: ComposeView? = null
        private var gap = 0
        private var panelLimit = 0
        var panelSpace: OverlayGeometry.PanelSpace? = null
            private set
        val panelHeight: Int get() = if (panel == null) 0 else (height - bar.height).coerceAtLeast(0)

        private fun addContent(panelOnly: Boolean): ComposeView {
            val view = ComposeView(context).apply {
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
                setContent { content(panelOnly) }
            }
            addView(view, LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            return view
        }

        fun setPanelBounds(space: OverlayGeometry.PanelSpace?, gap: Int) {
            val previous = panelSpace
            panelSpace = space
            val oldGap = this.gap
            this.gap = gap
            if (space == null) {
                panel?.let { removeView(it) }
                panel = null
                panelLimit = 0
            } else if (panel == null) {
                panel = addContent(panelOnly = true)
            } else if (previous == null || previous.above != space.above || gap != oldGap ||
                (previous.heightPx != space.heightPx && (panelHeight > space.heightPx || panelHeight >= previous.heightPx))
            ) {
                requestLayout()
            }
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            bar.measure(widthMeasureSpec, heightMeasureSpec)
            var total = bar.measuredHeight
            val child = panel
            val space = panelSpace
            if (child != null && space != null) {
                val remaining = (MeasureSpec.getSize(heightMeasureSpec) - total).coerceAtLeast(0)
                val available = minOf(space.heightPx, remaining)
                // 即使只更新窗口位置，窗口管理器也可能请求重新布局。
                // 测量约束未变时复用面板尺寸，减少拖动期间的重复测量。
                panelLimit = OverlayGeometry.panelMeasureLimit(
                    available = (available - gap).coerceAtLeast(0),
                    previousLimit = panelLimit,
                    measuredHeight = child.measuredHeight,
                    contentChanged = child.isLayoutRequested || child.measuredWidth != bar.measuredWidth,
                )
                child.measure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(panelLimit, MeasureSpec.AT_MOST))
                total += minOf(available, child.measuredHeight + gap)
            }
            setMeasuredDimension(bar.measuredWidth, total)
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            val above = panelSpace?.above == true
            val barTop = if (above) height - bar.measuredHeight else 0
            bar.layout(0, barTop, width, barTop + bar.measuredHeight)
            panel?.let { child ->
                val panelTop = if (above) 0 else height - child.measuredHeight
                child.layout(0, panelTop, width, panelTop + child.measuredHeight)
            }
        }

        @Volatile
        var lastRawX: Float = 0f
            private set

        @Volatile
        var lastRawY: Float = 0f
            private set

        override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
            if (ev.actionMasked != MotionEvent.ACTION_OUTSIDE) {
                lastRawX = ev.rawX
                lastRawY = ev.rawY
            }
            return super.dispatchTouchEvent(ev)
        }

        override fun performClick(): Boolean = super.performClick()

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.action == MotionEvent.ACTION_OUTSIDE && panel != null) {
                performClick()
                onOutsideTouch()
                return true
            }
            return super.onTouchEvent(event)
        }
    }
}
