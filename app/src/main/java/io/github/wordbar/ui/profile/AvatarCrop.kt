package io.github.wordbar.ui.profile

import kotlin.math.roundToInt

internal data class CropSquare(val x: Int, val y: Int, val size: Int)
// 平移量以裁剪框边长为单位。缩放后重新限制范围，防止边缘露出空白。
internal fun boundedPan(extent: Int, side: Int, value: Float): Float {
    val max = ((extent - side) / (2f * side)).coerceAtLeast(0f)
    return value.coerceIn(-max, max)
}

internal fun cropSquare(width: Int, height: Int, zoom: Float, panX: Float, panY: Float): CropSquare {
    val size = (minOf(width, height) / zoom.coerceIn(1f, 5f)).roundToInt().coerceAtLeast(1)
    fun start(extent: Int, pan: Float) =
        ((extent - size) / 2f - pan * size).roundToInt().coerceIn(0, extent - size)
    return CropSquare(start(width, panX), start(height, panY), size)
}
