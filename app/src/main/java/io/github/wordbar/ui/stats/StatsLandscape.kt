package io.github.wordbar.ui.stats

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale

/** 山景使用 220 × 230 的设计坐标，统一缩放到画布尺寸。 */
@Composable
internal fun MountainScene(modifier: Modifier, sky: Color, dark: Boolean) {
    Canvas(modifier) {
        drawCircle(Color(0xFFFFCC72), minOf(size.width, size.height) * .11f,
            Offset(size.width * 159f / 220f, size.height * 55f / 230f))
        scale(size.width / 220f, size.height / 230f, Offset.Zero) {
            fun shape(color: Long, trace: Path.() -> Unit) {
                drawPath(Path().apply(trace), Color(color))
            }
            shape(0xFF90BCF5) {
                moveTo(0f, 132f)
                lineTo(89f, 58f)
                lineTo(135f, 93f)
                lineTo(192f, 63f)
                lineTo(220f, 81f)
                lineTo(220f, 230f)
                lineTo(0f, 230f)
            }
            shape(0xFFEAF6FF) {
                moveTo(28f, 119f)
                lineTo(90f, 58f)
                lineTo(112f, 80f)
                lineTo(92f, 72f)
                lineTo(84f, 82f)
                lineTo(77f, 78f)
            }
            shape(0xFF5890DF) {
                moveTo(0f, 158f)
                lineTo(82f, 93f)
                lineTo(115f, 105f)
                lineTo(167f, 76f)
                lineTo(220f, 102f)
                lineTo(220f, 230f)
                lineTo(0f, 230f)
            }
            shape(0xFF2061BC) {
                moveTo(0f, 138f)
                quadraticTo(47f, 93f, 98f, 119f)
                quadraticTo(149f, 145f, 220f, 110f)
                lineTo(220f, 230f)
                lineTo(0f, 230f)
            }
            val trail = Path().apply {
                moveTo(62f, 114f)
                quadraticTo(126f, 79f, 85f, 65f)
                quadraticTo(44f, 51f, 108f, 36f)
            }
            drawPath(trail, if (dark) Color.White else Color(0xFF3777BD),
                style = Stroke(1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 5f))))
            shape(if (dark) 0xFFDBEFFF else 0xFF1963CB) {
                moveTo(105f, 34f)
                lineTo(131f, 21f)
                lineTo(121f, 45f)
                lineTo(116f, 36f)
            }
            shape(0xFF73AAF2) {
                moveTo(116f, 36f)
                lineTo(131f, 21f)
                lineTo(120f, 39f)
            }
            shape(0xFFD7EBFF) {
                moveTo(136f, 93f)
                quadraticTo(170f, 87f, 136f, 97f)
                quadraticTo(102f, 107f, 133f, 109f)
                quadraticTo(160f, 113f, 132f, 119f)
                lineTo(115f, 123f)
                lineTo(131f, 127f)
                quadraticTo(181f, 111f, 143f, 106f)
                quadraticTo(120f, 105f, 148f, 97f)
                quadraticTo(176f, 89f, 136f, 93f)
            }
        }
        drawRect(Brush.horizontalGradient(listOf(sky, sky.copy(alpha = 0f)), endX = size.width * .2f))
    }
}
