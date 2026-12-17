package io.github.wordbar.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale

/** 让两根暂停竖条合成播放三角。按钮始终只有一个可访问名称，连点可以中途反向。 */
@Composable
internal fun PlayPauseIcon(
    paused: Boolean,
    description: String,
    modifier: Modifier,
    tint: Color = LocalContentColor.current,
) {
    val progress by animateFloatAsState(if (paused) 1f else 0f, tween(220), label = "play_pause")
    val path = remember { Path() }
    val rounded = remember { Stroke(width = 2f, join = StrokeJoin.Round) }
    Canvas(modifier, contentDescription = description) {
        // 使用 24 × 24 坐标，两段末端在同一条斜边上相接。
        val t = progress
        val join = 2.4f * t
        path.apply {
            reset()
            moveTo(7f + t, 6f)
            lineTo(9f + 3f * t, 6f + join)
            lineTo(9f + 3f * t, 18f - join)
            lineTo(7f + t, 18f)
            close()
            moveTo(15f - 3f * t, 6f + join)
            lineTo(17f + t, 6f + 6f * t)
            lineTo(17f + t, 18f - 6f * t)
            lineTo(15f - 3f * t, 18f - join)
            close()
        }
        scale(size.minDimension / 24f, pivot = Offset.Zero) {
            drawPath(path, tint)
            drawPath(path, tint, style = rounded)
        }
    }
}
