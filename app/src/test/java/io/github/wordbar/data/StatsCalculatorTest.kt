package io.github.wordbar.data

import io.github.wordbar.model.ActiveBookProgress
import io.github.wordbar.model.DailyStat
import io.github.wordbar.model.DictMeta
import io.github.wordbar.model.StatsCalculator
import io.github.wordbar.model.WordProgress
import io.github.wordbar.ui.stats.formatMinutes
import io.github.wordbar.ui.stats.formatMinutesCount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

// 按自然日推算连续学习天数，跨年和今天尚未学习都可能影响边界。
class StatsCalculatorTest {

    @Test fun totalStudyTimeDoesNotWrapWhenSummingLargeRestoredDays() {
        val days = listOf(DailyStat("2026-12-13", studySeconds = Int.MAX_VALUE), DailyStat("2026-12-14", studySeconds = 60))
        assertEquals(Int.MAX_VALUE, StatsCalculator.buildSummary(days, emptyList()).totalStudySeconds)
    }

    @Test
    fun emptyInputsProduceZeroStatsAndPaddedSevenDays() {
        val today = LocalDate.of(2026, 3, 10)
        val summary = StatsCalculator.buildSummary(
            dailyStats = emptyList(),
            progressList = emptyList(),
            today = today,
            rangeDays = 7,
        )
        assertEquals(0, summary.streakDays)
        assertEquals(0, summary.todayLearned)
        assertEquals(0, summary.todayReviewed)
        assertEquals(0, summary.todayStudySeconds)
        assertEquals(0, summary.totalStudySeconds)
        assertEquals(0, summary.totalLearnedWords)
        assertEquals(7, summary.days.size)
        assertEquals("2026-03-04", summary.days.first().dateKey)
        assertEquals("2026-03-10", summary.days.last().dateKey)
        assertTrue(summary.days.all { it.learnedCount == 0 && it.reviewedCount == 0 && it.studySeconds == 0 })
    }

    @Test
    fun streakCountsAcrossYearBoundaryAndKeepsAliveWhenTodayUnstudied() {
        val today = LocalDate.of(2026, 1, 2)
        val stats = listOf(
            DailyStat(dateKey = "2025-12-30", shownCount = 5),
            DailyStat(dateKey = "2025-12-31", learnedCount = 2),
            DailyStat(dateKey = "2026-01-01", learnedCount = 3, reviewedCount = 4, shownCount = 12),
            // 刻意跳过 2026-01-02，验证连续学习天数仍为三天。
        )
        val summary = StatsCalculator.buildSummary(
            dailyStats = stats,
            progressList = emptyList(),
            today = today,
            rangeDays = 7,
        )
        assertEquals(3, summary.streakDays)
        assertEquals(0, summary.todayLearned)
        assertEquals(0, summary.todayReviewed)
    }

    @Test
    fun streakStopsAtGapDay() {
        val today = LocalDate.of(2026, 5, 10)
        val stats = listOf(
            DailyStat(dateKey = "2026-05-07", learnedCount = 1, shownCount = 10),
            // 2026-05-08 没有学习记录。
            DailyStat(dateKey = "2026-05-09", reviewedCount = 5, shownCount = 8),
            DailyStat(dateKey = "2026-05-10", learnedCount = 2, reviewedCount = 3, shownCount = 4),
        )
        val summary = StatsCalculator.buildSummary(stats, emptyList(), today, 30)
        assertEquals(2, summary.streakDays)
        assertEquals(2, summary.todayLearned)
        assertEquals(3, summary.todayReviewed)
        assertEquals(30, summary.days.size)
        assertEquals("2026-04-11", summary.days.first().dateKey)
    }

    @Test
    fun v2MetricsAggregateLearnedReviewedStudySecondsAndStreakAcross7And30Days() {
        val today = LocalDate.of(2026, 5, 10)
        val stats = listOf(
            DailyStat(dateKey = "2026-04-01", learnedCount = 10, reviewedCount = 2, studySeconds = 180),
            DailyStat(dateKey = "2026-05-08", learnedCount = 5, reviewedCount = 0, studySeconds = 90),
            DailyStat(dateKey = "2026-05-09", learnedCount = 0, reviewedCount = 8, studySeconds = 120),
            DailyStat(dateKey = "2026-05-10", learnedCount = 7, reviewedCount = 3, studySeconds = 210),
        )

        val sevenDay = StatsCalculator.buildSummary(stats, emptyList(), today, rangeDays = 7)
        assertEquals(7, sevenDay.days.size)
        assertEquals("2026-05-04", sevenDay.days.first().dateKey)
        assertEquals(0, sevenDay.days.first().learnedCount)
        assertEquals(0, sevenDay.days.first().reviewedCount)
        assertEquals(0, sevenDay.days.first().studySeconds)
        assertEquals("2026-05-10", sevenDay.days.last().dateKey)
        assertEquals(3, sevenDay.streakDays)
        assertEquals(7, sevenDay.todayLearned)
        assertEquals(3, sevenDay.todayReviewed)
        assertEquals(210, sevenDay.todayStudySeconds)
        assertEquals(600, sevenDay.totalStudySeconds)

        val thirtyDay = StatsCalculator.buildSummary(stats, emptyList(), today, rangeDays = 30)
        assertEquals(30, thirtyDay.days.size)
        assertEquals("2026-04-11", thirtyDay.days.first().dateKey)
        assertEquals("2026-05-10", thirtyDay.days.last().dateKey)
        assertEquals(3, thirtyDay.streakDays)
        assertEquals(600, thirtyDay.totalStudySeconds)
    }

    @Test
    fun streakCountsYesterdayV2ActivityWhenTodayHasNone() {
        val today = LocalDate.of(2026, 3, 2)
        val stats = listOf(
            DailyStat(dateKey = "2026-02-28", learnedCount = 4, studySeconds = 60),
            DailyStat(dateKey = "2026-03-01", reviewedCount = 6, studySeconds = 45),
        )
        val summary = StatsCalculator.buildSummary(stats, emptyList(), today, rangeDays = 7)
        assertEquals(2, summary.streakDays)
        assertEquals(0, summary.todayLearned)
        assertEquals(0, summary.todayReviewed)
        assertEquals(0, summary.todayStudySeconds)
        assertEquals(105, summary.totalStudySeconds)
    }

    @Test
    fun totalLearnedWordsCountsOnlyEntriesWithLearnedDate() {
        val progress = listOf(
            WordProgress(wordLower = "alpha", learnedDate = "2026-05-10", learnedMillis = 1000L, seenCount = 1),
            WordProgress(wordLower = "beta", learnedDate = "2026-05-09", learnedMillis = 900L, lastReviewedMillis = 1500L, seenCount = 2),
            WordProgress(wordLower = "gamma", learnedDate = null, lastReviewedMillis = 1200L, seenCount = 3),
            WordProgress(wordLower = "delta", learnedDate = "", seenCount = 1),
            WordProgress(wordLower = "epsilon", learnedDate = "   ", seenCount = 1),
        )
        assertTrue(progress[0].isLearned)
        assertTrue(progress[1].isLearned)
        assertFalse(progress[2].isLearned)
        assertFalse(progress[3].isLearned)
        assertFalse(progress[4].isLearned)

        val summary = StatsCalculator.buildSummary(
            dailyStats = emptyList(),
            progressList = progress,
            today = LocalDate.of(2026, 5, 10),
            rangeDays = 7,
        )
        assertEquals(2, summary.totalLearnedWords)
    }

    @Test
    fun activeBookProgressComputesClampedUnlearnedCount() {
        val active = ActiveBookProgress(
            dictKey = "CET4",
            dictName = "大学英语四级",
            totalCount = 100,
            learnedCount = 35,
        )
        assertEquals(65, active.unlearnedCount)

        val overflow = active.copy(learnedCount = 120)
        assertEquals(0, overflow.unlearnedCount)
    }

    @Test
    fun dictMetaComputesClampedUnlearnedCount() {
        val meta = DictMeta(
            key = "CET6",
            name = "大学英语六级",
            totalCount = 2500,
            learnedCount = 1129,
        )
        assertEquals(1371, meta.unlearnedCount)

        val completed = meta.copy(learnedCount = 2500)
        assertEquals(0, completed.unlearnedCount)

        val overflow = meta.copy(learnedCount = 2600)
        assertEquals(0, overflow.unlearnedCount)
    }

    @Test
    fun formatMinutesRoundsPositiveDurationsAndClampsNonPositiveToZero() {
        assertEquals(0, formatMinutesCount(-10))
        assertEquals("0 分钟", formatMinutes(-10))
        assertEquals(0, formatMinutesCount(0))
        assertEquals("0 分钟", formatMinutes(0))
        assertEquals(1, formatMinutesCount(1))
        assertEquals("1 分钟", formatMinutes(29))
        assertEquals("1 分钟", formatMinutes(30))
        assertEquals("1 分钟", formatMinutes(89))
        assertEquals("2 分钟", formatMinutes(90))
        assertEquals("1492 分钟", formatMinutes(1492 * 60))
    }
}
