package io.github.wordbar.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private data class BounceClickHandle(
    val scale: Float,
    val clickModifier: Modifier,
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun rememberBounceClickHandle(
    enabled: Boolean,
    pressedScale: Float,
    hapticFeedback: Boolean,
    onLongClick: (() -> Unit)?,
    onClick: () -> Unit,
): BounceClickHandle {
    // 按压动画和点击处理共用交互源，取消手势时才能正确回弹。
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) pressedScale else 1f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 650f),
        label = "bounce_scale",
    )
    val haptic = LocalHapticFeedback.current
    val clickModifier = if (onLongClick != null) {
        Modifier.combinedClickable(
            interactionSource = interactionSource,
            indication = null,
            enabled = enabled,
            onLongClick = {
                if (hapticFeedback) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onLongClick()
            },
            onClick = {
                if (hapticFeedback) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
        )
    } else {
        Modifier.clickable(
            interactionSource = interactionSource,
            indication = null,
            enabled = enabled,
            onClick = {
                if (hapticFeedback) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
        )
    }
    return BounceClickHandle(scale = scale, clickModifier = clickModifier)
}

/**
 * 为点击和可选长按提供弹性缩放，可单独关闭触觉反馈。
 */
fun Modifier.bounceClickable(
    enabled: Boolean = true,
    pressedScale: Float = 0.96f,
    hapticFeedback: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
): Modifier = composed {
    val handle = rememberBounceClickHandle(
        enabled = enabled,
        pressedScale = pressedScale,
        hapticFeedback = hapticFeedback,
        onLongClick = onLongClick,
        onClick = onClick,
    )
    this
        .graphicsLayer {
            scaleX = handle.scale
            scaleY = handle.scale
        }
        .then(handle.clickModifier)
}

/**
 * 带按压回弹效果的圆角容器。
 */
@Composable
fun BounceSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    shape: Shape = RoundedCornerShape(16.dp),
    color: Color = MaterialTheme.colorScheme.surface,
    contentColor: Color = contentColorFor(color),
    border: BorderStroke? = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    pressedScale: Float = 0.96f,
    hapticFeedback: Boolean = true,
    contentAlignment: Alignment = Alignment.Center,
    content: @Composable BoxScope.() -> Unit,
) {
    val handle = rememberBounceClickHandle(
        enabled = enabled,
        pressedScale = pressedScale,
        hapticFeedback = hapticFeedback,
        onLongClick = onLongClick,
        onClick = onClick,
    )
    Surface(
        modifier = modifier
            .graphicsLayer {
                scaleX = handle.scale
                scaleY = handle.scale
            }
            .clip(shape)
            .then(handle.clickModifier),
        shape = shape,
        color = color,
        contentColor = contentColor,
        border = border,
    ) {
        Box(
            contentAlignment = contentAlignment,
            content = content,
        )
    }
}

/**
 * 收藏状态改变时播放星标回弹动画，可另外处理长按。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AnimatedStarButton(
    isStarred: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    iconSize: Dp = 22.dp,
    tintActive: Color = MaterialTheme.colorScheme.primary,
    tintInactive: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.88f else 1f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 700f),
        label = "star_press_scale",
    )

    val popScale = remember { Animatable(1f) }
    var previousStarred by remember { mutableStateOf(isStarred) }
    LaunchedEffect(isStarred) {
        if (previousStarred != isStarred) {
            previousStarred = isStarred
            popScale.snapTo(1f)
            popScale.animateTo(
                targetValue = 1.28f,
                animationSpec = spring(dampingRatio = 0.45f, stiffness = 900f),
            )
            popScale.animateTo(
                targetValue = 1f,
                animationSpec = spring(dampingRatio = 0.55f, stiffness = 500f),
            )
        }
    }

    val tint by animateColorAsState(
        targetValue = if (isStarred) tintActive else tintInactive,
        animationSpec = tween(durationMillis = 180),
        label = "star_tint",
    )
    val haptic = LocalHapticFeedback.current

    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 36.dp, minHeight = 36.dp)
            .clip(CircleShape)
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onLongClick = onLongClick?.let { handler ->
                    {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        handler()
                    }
                },
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = if (isStarred) Icons.Rounded.Star else Icons.Rounded.StarBorder,
            contentDescription = if (isStarred) "已加入生词本" else "加入生词本",
            tint = tint,
            modifier = Modifier
                .size(iconSize)
                .graphicsLayer {
                    val combinedScale = popScale.value * pressScale
                    scaleX = combinedScale
                    scaleY = combinedScale
                },
        )
    }
}

/**
 * 用直径 8 dp 的脉动圆点表示学习进行中。
 */
@Composable
fun ActivePulseDot(
    color: Color = MaterialTheme.colorScheme.primary,
    modifier: Modifier = Modifier,
) {
    val infiniteTransition = rememberInfiniteTransition(label = "active_pulse")
    val alpha by infiniteTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "active_pulse_alpha",
    )
    Box(
        modifier = modifier
            .size(8.dp)
            .graphicsLayer { this.alpha = alpha }
            .clip(CircleShape)
            .background(color),
    )
}
