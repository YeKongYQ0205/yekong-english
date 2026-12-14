package io.github.wordbar.ui.profile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// 重点覆盖缩小图片后旧平移量超出边界的情况。
class AvatarCropTest {
    @Test fun zoomingOutClampsPanBeforeTheNextDrag() {
        val previous = boundedPan(600, 80, 10f)
        val newPan = boundedPan(600, 400, previous / 5f)
        assertEquals(.25f, newPan)
        assertEquals(20, cropSquare(600, 400, 1f, newPan - .05f, 0f).x)
    }

    @Test fun centeredCropUsesShortSideAndZoomKeepsCenter() {
        assertEquals(CropSquare(100, 0, 400), cropSquare(600, 400, 1f, 0f, 0f))
        assertEquals(CropSquare(100, 200, 200), cropSquare(400, 600, 2f, 0f, 0f))
    }

    @Test fun dragMovesImageAndNeverExposesAnEmptyEdge() {
        assertEquals(CropSquare(0, 0, 200), cropSquare(600, 400, 2f, 2f, 1f))
        assertEquals(CropSquare(400, 200, 200), cropSquare(600, 400, 2f, -2f, -1f))
        for (width in listOf(1, 71, 512)) for (height in listOf(1, 113, 512)) {
            val box = cropSquare(width, height, 3f, 5f, -5f)
            assertTrue(box.size > 0 && box.x >= 0 && box.y >= 0)
            assertTrue(box.x + box.size <= width && box.y + box.size <= height)
        }
    }
}
