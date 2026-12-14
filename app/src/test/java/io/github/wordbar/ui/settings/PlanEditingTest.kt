package io.github.wordbar.ui.settings

import io.github.wordbar.model.ReadingKind.CHINESE
import io.github.wordbar.model.ReadingKind.ENGLISH
import io.github.wordbar.model.ReadingKind.SPELL
import io.github.wordbar.model.ReadingPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// 编辑器使用实际行高定位拖动目标，固定的第一步不能成为落点。
class PlanEditingTest {
    @Test
    fun restoredLegacyDraftKeepsUnfinishedNameAndCapsOnlyLongGaps() {
        val draft = checkNotNull(readingPlanDraftSaver.restore(
            """{"id":"draft","name":"","steps":["ENGLISH","SPELL","CHINESE"],"gapsMs":[2300,300]}""",
        ))
        assertEquals(listOf(1000, 300), draft.gapsMs)
        assertEquals("", draft.name)
        assertEquals("draft", draft.id)
        assertEquals(listOf(ENGLISH, SPELL, CHINESE), draft.steps)
    }

    @Test
    fun summaryTracksTheSavedValueAndVanishesWhenReverted() {
        val saved = ReadingPlan("test", "例", listOf(ENGLISH, CHINESE), listOf(200))
        val draft = saved.withGap(0, 300)
        val summary = draft.changesSince(saved)
        assertTrue(summary.contains("0.2") && summary.contains("0.3"))
        assertTrue(draft.withGap(0, 200).changesSince(saved).isEmpty())
        assertTrue(draft.resetGaps().changesSince(saved).contains("标准"))
    }

    @Test
    fun dropTargetsUseMeasuredPositionsAndExcludeTheFirstStep() {
        val centers = listOf(25f, 125f, 260f, 420f)
        assertEquals(1, dropTarget(centers, 2, -500f))
        assertEquals(2, dropTarget(centers, 2, 70f))
        assertEquals(3, dropTarget(centers, 2, 85f))
        assertEquals(3, dropTarget(centers, 1, 360f))
    }

    @Test
    fun standardMarksUseTheFullOneSecondScale() {
        assertEquals(0f, gapFraction(0))
        assertEquals(.5f, gapFraction(500))
        assertEquals(.8f, gapFraction(800))
        assertEquals(1f, gapFraction(1000))
    }
}
