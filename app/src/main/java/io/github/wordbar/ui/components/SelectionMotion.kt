package io.github.wordbar.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** 两个图形共用一个进度和读屏名称。连点时从当前填充位置反向，缩放不影响点击区域。 */
@Composable
internal fun SelectionIcon(
    selected: Boolean,
    inactiveIcon: ImageVector,
    activeIcon: ImageVector,
    description: String?,
    modifier: Modifier,
    tint: Color = LocalContentColor.current,
    activeTint: Color = tint,
    inactiveScale: Float = 1f,
) {
    val fill by animateFloatAsState(if (selected) 1f else 0f, tween(260), label = "icon_fill")
    val semantics = if (description == null) Modifier else Modifier.semantics { contentDescription = description }
    Box(modifier.then(semantics).graphicsLayer {
        val pop = .4f * fill * (1f - fill)
        scaleX = inactiveScale + (1f - inactiveScale) * fill + pop
        scaleY = scaleX
    }) {
        Icon(inactiveIcon, null, Modifier.fillMaxSize().graphicsLayer { alpha = 1f - fill }, tint)
        Icon(activeIcon, null, Modifier.fillMaxSize().graphicsLayer { alpha = fill }, activeTint)
    }
}

@Composable
internal fun MenuChevron(
    expanded: Boolean,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    description: String? = null,
) {
    val angle by animateFloatAsState(
        if (expanded) 180f else 0f, spring(dampingRatio = .85f, stiffness = 700f), label = "menu_arrow",
    )
    Icon(Icons.Rounded.KeyboardArrowDown, description, modifier.graphicsLayer { rotationZ = angle }, tint)
}

/** 等宽选项共用一个滑块。只移动绘制层，文字、点击区域和选中语义始终在原位。 */
@Composable
internal fun Modifier.slidingIndicator(
    index: Int,
    count: Int,
    color: Color,
    spacing: Dp = 0.dp,
): Modifier {
    // 切词动画的选项分成多行，未命中的行没有滑块。
    if (index !in 0 until count) return this
    return movingIndicator(index.toFloat(), count, spacing) { x, cell, stretch ->
        val width = cell + stretch
        drawRoundRect(color, Offset(x - width / 2f, 0f), Size(width, size.height), CornerRadius(11.dp.toPx()))
    }
}

/** 胶囊、下划线和分段控件共用移动轨迹。拖动时直接跟手，松开后两端依次归位。 */
@Composable
internal fun Modifier.movingIndicator(
    target: Float,
    count: Int,
    spacing: Dp = 0.dp,
    dragging: Boolean = false,
    draw: DrawScope.(centerX: Float, cell: Float, stretch: Float) -> Unit,
): Modifier {
    val leading = remember { Animatable(target, visibilityThreshold = .001f) }
    val trailing = remember { Animatable(target, visibilityThreshold = .001f) }
    LaunchedEffect(target, dragging) {
        if (dragging) {
            // 越靠近两格之间越舒展。同步两端位置，快速松手也从指尖处开始吸附。
            val spread = abs(target - target.roundToInt()) * .14f
            leading.snapTo(target + spread)
            trailing.snapTo(target - spread)
        } else if (leading.value != target || trailing.value != target) {
            launch { leading.animateTo(target, spring(dampingRatio = .86f, stiffness = 650f)) }
            trailing.animateTo(target, spring(dampingRatio = .90f, stiffness = 410f))
        }
    }
    return drawBehind {
        val gap = spacing.roundToPx()
        val step = (size.width + gap) / count
        val cell = step - gap
        if (cell <= 0f) return@drawBehind
        // 前后沿略有时差，跨多格时限制拉伸量，避免覆盖整排。
        val position = ((leading.value + trailing.value) / 2f).coerceIn(0f, count - 1f)
        val center = cell / 2f + position * step
        val x = if (layoutDirection == LayoutDirection.Rtl) size.width - center else center
        val stretch = (abs(leading.value - trailing.value) * step).coerceAtMost(20.dp.toPx())
        draw(x, cell, stretch)
    }
}

// 退出中的控件仍在绘制，先撤掉读屏入口并在子控件收到触摸前拦截事件。
internal fun Modifier.disableDuringExit(): Modifier = clearAndSetSemantics {}.pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
    }
}

// 保留页只测量、不放置，既能复用排版，也不会被绘制、点击或读屏访问。
private val hiddenPage = Modifier.clearAndSetSemantics {}.layout { measurable, constraints ->
    val child = measurable.measure(constraints)
    layout(child.width, child.height) {}
}

private val tabFade = tween<Float>(220, easing = CubicBezierEasing(.42f, 0f, .58f, 1f))

// 由下往上叠放不透明页面。按累计权重换算透明度，连切时调整图层顺序也不会闪出中间页。
private fun List<State<Float>>.layerAlpha(index: Int): Float {
    if (index == 0) return 1f
    var total = 0f
    for (i in 0..index) total += this[i].value.coerceAtLeast(0f)
    return if (total > 0f) this[index].value.coerceAtLeast(0f) / total else 0f
}

/** 转场结束后只保留当前页和预备页。只有当前页可以点击或被读屏访问。 */
@Composable
internal fun <T : Any> TabPages(
    selected: T,
    modifier: Modifier = Modifier,
    retained: T? = null,
    content: @Composable (T) -> Unit,
) {
    val pages = rememberSaveableStateHolder()
    val transition = updateTransition(selected, label = "tabs")
    val visible = remember { mutableStateListOf(selected) }
    if (transition.currentState == selected && visible.size > 1) visible.removeAll { it != selected }
    if (visible.lastOrNull() != selected) {
        visible.remove(selected)
        visible.add(selected)
    }
    val weights = visible.map { page ->
        key(page) {
            transition.animateFloat({ tabFade }, label = "tab_weight") { if (it == page) 1f else 0f }
        }
    }
    Box(modifier.clipToBounds(), propagateMinConstraints = true) {
        val tabs = if (retained != null && retained !in visible) visible + retained else visible
        tabs.forEachIndexed { index, page ->
            key(page) {
                val layer = if (index == weights.size) hiddenPage else {
                    // 占满整个命中区域，点击新页空白处也不会穿透到旧页。
                    val input = if (page == selected) Modifier.pointerInput(Unit) {} else Modifier.clearAndSetSemantics {}
                    input.graphicsLayer { alpha = weights.layerAlpha(index) }
                        .background(MaterialTheme.colorScheme.background)
                }
                Box(layer, propagateMinConstraints = true) {
                    pages.SaveableStateProvider(page) { content(page) }
                }
            }
        }
    }
}
