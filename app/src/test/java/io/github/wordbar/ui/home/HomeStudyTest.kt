package io.github.wordbar.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// 下拉达到阈值后仍可滑回取消，释放时只能触发一次搜索。
class HomeStudyTest {
    @Test fun progressUsesTheWholeBookAndHandlesAnEmptyQueue() {
        assertEquals(0f, bookCompletion(learned = 0, remaining = 0), 0f)
        assertEquals(.25f, bookCompletion(learned = 200, remaining = 600), 0f)
        assertEquals(1f, bookCompletion(learned = 200, remaining = 0), 0f)
    }

    @Test fun draggingBackBelowThresholdCancelsSearch() {
        val pull = SearchPull(threshold = 100f)
        pull.move(120f)
        assertTrue(pull.ready)
        pull.move(75f)
        assertFalse(pull.ready)
        assertEquals(.75f, pull.fraction, 0f)
        assertFalse(pull.release())
        assertEquals(0f, pull.fraction, 0f)
    }

    @Test fun releaseTriggersOnceAndResetsTheIndicator() {
        val pull = SearchPull(threshold = 100f)
        pull.move(-20f)
        assertEquals(0f, pull.fraction, 0f)
        pull.move(230f)
        assertEquals(1f, pull.fraction, 0f)
        assertTrue(pull.release())
        assertFalse(pull.release())
    }
}
