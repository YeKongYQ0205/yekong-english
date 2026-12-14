package io.github.wordbar.overlay.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.wordbar.R
import io.github.wordbar.model.DisplaySettings
import io.github.wordbar.overlay.DockSide
import io.github.wordbar.overlay.OverlayGeometry
import io.github.wordbar.ui.theme.ThemePalette
import kotlin.math.abs

// 贴边后保留沿屏幕边缘拖动和轻点恢复两个入口，横向位置由停靠侧决定。
@Composable
fun EdgeDockPill(
    side: DockSide,
    settings: DisplaySettings,
    onTapRestore: () -> Unit,
    onDragStart: () -> Pair<Int, Int>,
    onReadRawTouch: (() -> Pair<Float, Float>)? = null,
    onDragToY: (Int) -> Unit,
    onDragEnd: () -> Unit,
) {
    val context = LocalContext.current
    val hostView = LocalView.current
    val viewConfig = LocalViewConfiguration.current
    val palette = remember(settings.themePreset) { ThemePalette.resolve(settings.themePreset, context) }
    val latestRestore by rememberUpdatedState(onTapRestore)
    val latestStart by rememberUpdatedState(onDragStart)
    val latestReadRaw by rememberUpdatedState(onReadRawTouch)
    val latestDragToY by rememberUpdatedState(onDragToY)
    val latestEnd by rememberUpdatedState(onDragEnd)

    val shape = if (side == DockSide.LEFT) {
        RoundedCornerShape(topEnd = 16.dp, bottomEnd = 16.dp)
    } else {
        RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp)
    }

    Box(
        modifier = Modifier
            .width(28.dp)
            .height(48.dp)
            .shadow(4.dp, shape, clip = false)
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    listOf(
                        palette.start.copy(alpha = (settings.barOpacity * 0.85f).coerceIn(0.45f, 0.9f)),
                        palette.end.copy(alpha = (settings.barOpacity * 0.85f).coerceIn(0.45f, 0.9f)),
                    ),
                ),
            )
            .pointerInput(Unit) {
                val slop = viewConfig.touchSlop
                val loc = IntArray(2)
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val readRawY: (Float) -> Float = { localY ->
                        val reader = latestReadRaw
                        if (reader != null) {
                            reader().second
                        } else {
                            hostView.getLocationOnScreen(loc)
                            loc[1] + localY
                        }
                    }
                    val downRawY = readRawY(down.position.y)
                    val (startX, startY) = latestStart()
                    var moved = false
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        val curRawY = readRawY(change.position.y)
                        val rawDy = curRawY - downRawY
                        if (!change.pressed) {
                            change.consume()
                            if (moved) latestEnd() else latestRestore()
                            break
                        }
                        if (!moved && abs(rawDy) > slop) {
                            moved = true
                        }
                        if (moved) {
                            change.consume()
                            val (_, ty) = OverlayGeometry.computeDragPosition(
                                startX, startY, 0f, downRawY, 0f, curRawY,
                            )
                            latestDragToY(ty)
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_stat_wordbar),
            contentDescription = stringResource(R.string.restore_overlay),
            tint = Color.White,
        )
    }
}
