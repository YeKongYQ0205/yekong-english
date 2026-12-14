package io.github.wordbar.model

import io.github.wordbar.model.ReadingKind.CHINESE
import io.github.wordbar.model.ReadingKind.ENGLISH
import io.github.wordbar.model.ReadingKind.SPELL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

// 重复朗读步骤看起来相同，重排后只有原来的相邻组合才保留自定义间隔。
class ReadingPlanTest {
    @Test
    fun allNineStandardGapsDependOnDirection() {
        val kinds = listOf(ENGLISH, CHINESE, SPELL)
        assertEquals(
            listOf(listOf(500, 1000, 500), listOf(800, 800, 800), listOf(500, 1000, 500)),
            kinds.map { from -> kinds.map { to -> standardGapMs(from, to) } },
        )
    }

    @Test
    fun templatesLockTheirStepsButKeepIndependentGaps() {
        val plans = ReadingPlans()
        val (full, pair, repeat) = plans.all
        assertEquals(full, plans.active)
        assertEquals(listOf(ENGLISH, SPELL, ENGLISH, CHINESE), full.steps)
        assertEquals(listOf(500, 500, 1000), full.gapsMs)
        assertEquals(listOf(ENGLISH, CHINESE), pair.steps)
        assertEquals(listOf(ENGLISH, CHINESE, ENGLISH, CHINESE), repeat.steps)
        for (plan in plans.all) {
            assertTrue(plan.builtIn)
            assertEquals(plan, plan.add(SPELL).remove(1).replace(1, ENGLISH).move(1, 2))
            assertEquals(plans, plans.delete(plan.id))
        }
        val edited = plans.save(repeat.withGap(0, 300))
        assertEquals(listOf(300, 800, 1000), edited.active.gapsMs)
        assertEquals(listOf(1000), edited.select(pair.id).active.gapsMs)
        assertEquals(repeat, edited.active.resetGaps())
        assertEquals(full, plans.save(repeat.withGap(2, 100), activate = false).active)
    }

    @Test
    fun firstWordIsFixedAndAtMostFiveExtraStepsCanBeAdded() {
        val word = ReadingPlan("mine", "单词", listOf(ENGLISH))
        assertTrue(word.gapsMs.isEmpty())
        assertEquals(word, word.remove(0).replace(0, CHINESE))
        val six = (1..5).fold(word) { plan, _ -> plan.add(SPELL) }
        assertEquals(6, six.steps.size)
        assertEquals(5, six.gapsMs.size)
        assertEquals(six, six.move(0, 1).move(1, 0).add(CHINESE))
        assertEquals(ReadingPlans(), ReadingPlans().save(six).delete(six.id))
    }

    @Test
    fun editingRepeatedStepsKeepsOnlyOriginalNeighborPairs() {
        val plan = ReadingPlan(
            "custom", "重复", listOf(ENGLISH, SPELL, SPELL, ENGLISH, CHINESE),
            listOf(100, 200, 300, 400),
        )
        assertEquals(listOf(500, 300, 400), plan.remove(1).gapsMs)
        assertEquals(listOf(100, 500, 400), plan.remove(2).gapsMs)
        assertEquals(listOf(100, 1000, 800, 400), plan.replace(2, CHINESE).gapsMs)
        assertEquals(plan, plan.replace(2, SPELL))
        val moved = plan.move(1, 4)
        assertEquals(listOf(ENGLISH, SPELL, ENGLISH, CHINESE, SPELL), moved.steps)
        assertEquals(listOf(500, 300, 400, 800), moved.gapsMs)
        assertEquals(listOf(0, 1000, 300, 400), plan.withGap(0, -100).withGap(1, 10100).gapsMs)
        assertEquals(listOf(100, 300, 300, 400), plan.withGap(1, 250).gapsMs)
    }

    @Test
    fun savingANewPlanRejectsGapsAboveOneSecond() {
        val plan = ReadingPlan("custom", "重复", listOf(ENGLISH, SPELL), listOf(1100))
        assertThrows(IllegalArgumentException::class.java) { ReadingPlans().save(plan) }
    }
}
