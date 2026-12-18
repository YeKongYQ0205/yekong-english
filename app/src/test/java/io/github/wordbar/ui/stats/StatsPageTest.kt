package io.github.wordbar.ui.stats

import io.github.wordbar.data.BookLearning
import io.github.wordbar.data.InMemoryCatalogDao
import io.github.wordbar.data.InMemoryUserDao
import io.github.wordbar.data.RestoreMode
import io.github.wordbar.data.RoomWordRepository
import io.github.wordbar.model.DailyStat
import io.github.wordbar.model.StatsCalculator
import io.github.wordbar.model.WordProgress
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

// 旧备份中的汇总和可查词条可能不齐全，日历要区分缺失详情与当天没有学习。
class StatsPageTest {
    @Test
    fun openingCalendarDetailsDoesNotRebuildThePlaybackQueue() = runTest {
        val catalog = InMemoryCatalogDao()
        val repo = RoomWordRepository(catalog, InMemoryUserDao())
        val date = "2026-12-02"
        repo.markWordLearned("vivid", date, 20, "CET4")
        repo.markWordLearned("missing", date, 30, "CET4")
        assertEquals(listOf("vivid"), repo.newWordsOn(date, "CET4").map { it.wordLower })
        assertEquals(emptyList<String>(), repo.newWordsOn("2026-12-01", "CET4").map { it.wordLower })
        assertEquals(0, catalog.orderReads)
    }

    @Test
    fun dayDetailsKeepFirstBookOccurrenceAndBreakTiesInBookOrder() = runTest {
        val repo = RoomWordRepository(InMemoryCatalogDao(), InMemoryUserDao())
        val date = "2026-12-02"
        val book = "custom_day"
        val (inspect, vivid) = repo.getWordsForDict("CET4")
        val extra = inspect.copy(word = "later", wordLower = "later")
        repo.saveCustomBook(book, "Day", listOf(vivid, inspect, vivid.copy(word = "VIVID"), extra))
        repo.markWordLearned("inspect", date, 10, book)
        repo.markWordLearned("vivid", date, 10, book)
        repo.markWordLearned("later", date, 20, book)
        val words = repo.newWordsOn(date, book)
        assertEquals(listOf("later", "vivid", "inspect"), words.map { it.word })
        assertEquals(listOf(book), words.map { it.dictKey }.distinct())
    }

    @Test fun longHistoryKeepsTheFullStreakAndUsesOnlySevenDaysForRecentLearning() {
        val today = LocalDate.of(2026, 12, 16)
        val days = (0L until 1095L).map { DailyStat(today.minusDays(it).toString(), learnedCount = 3) }
        val stats = StatsHistory(days, today)
        assertEquals(1095, stats.summary.streakDays)
        assertEquals(60, stats.summary.days.size)
        assertEquals(21, stats.recentLearned)
        assertEquals(today.toString(), stats.summary.days.last().dateKey)
        val nextDay = StatsHistory(days, today.plusDays(1))
        assertEquals(18, nextDay.recentLearned)
        assertEquals(0, nextDay.summary.todayLearned)
        assertEquals(1095, nextDay.summary.streakDays)
    }

    @Test fun largeCountsKeepPositiveTrendTotals() {
        val days = listOf(DailyStat("2026-12-13", reviewedCount = Int.MAX_VALUE), DailyStat("2026-12-14", reviewedCount = 1))
        val trend = trendValues(days, 2, ChartMetric.REVIEWED)
        assertEquals(Int.MAX_VALUE, trend.total)
        assertEquals(1073741824.0, trend.average, 0.0)
    }

    @Test
    fun restoredDatedWordsRemainInspectableWithoutDailySummariesInBothScopes() = runTest {
        val repo = RoomWordRepository(InMemoryCatalogDao(), InMemoryUserDao())
        val day = "2026-12-01"
        val entries = listOf(WordProgress("inspect", day, 1L), WordProgress("vivid", day, 2L))
        repo.restoreLearningData(entries, emptyList(), RestoreMode.OVERWRITE,
            learning = BookLearning(progress = mapOf("CET4" to entries.takeLast(1))))
        assertEquals(2, repo.observeDays(null).first().singleOrNull()?.learnedCount)
        assertEquals(1, repo.observeDays("CET4").first().singleOrNull()?.learnedCount)
        val global = repo.dayWords(repo.getTodayDailyStat(day) ?: DailyStat(day), null)
        assertEquals(2, global.count)
        assertEquals(listOf("vivid", "inspect"), global.entries.map { it.wordLower })
        val book = repo.dayWords(repo.getTodayDailyStat(day, "CET4") ?: DailyStat(day), "CET4")
        assertEquals(1, book.count)
        assertEquals(listOf("vivid"), book.entries.map { it.wordLower })
    }

    @Test
    fun emptyDayAndMissingHistoricalWordsHaveDifferentCounts() = runTest {
        val repo = RoomWordRepository(InMemoryCatalogDao(), InMemoryUserDao())
        val day = DailyStat("2026-12-01")
        assertEquals(0, repo.dayWords(day, null).count)
        val missing = repo.dayWords(day.copy(learnedCount = 3), null)
        assertEquals(3, missing.count)
        assertEquals(0, missing.entries.size)
    }

    @Test
    fun calendarUsesFirstLearnedDateAndDefinitionWithinTheSelectedBook() = runTest {
        val repo = RoomWordRepository(InMemoryCatalogDao(), InMemoryUserDao())
        val first = "2026-11-30"
        val second = "2026-12-01"
        val custom = "custom_today"
        repo.saveCustomBook(custom, "Today", repo.getWordsForDict("CET4"))
        repo.markWordLearned("inspect", first, dictKey = "CET4")
        repo.markWordLearned("inspect", second, dictKey = custom)
        repo.markWordLearned("vivid", second, dictKey = "CET4")
        repo.recordWordReviewed("inspect", second, dictKey = "CET4")

        assertEquals(listOf("vivid"), repo.newWordsOn(second, null).map { it.wordLower })
        assertEquals(listOf("vivid"), repo.newWordsOn(second, "CET4").map { it.wordLower })
        assertEquals(emptyList<String>(), repo.newWordsOn(first, custom).map { it.wordLower })
        val entry = repo.newWordsOn(second, custom).single()
        assertEquals("inspect", entry.wordLower)
        assertEquals(custom, entry.dictKey)
    }

    @Test
    fun trendIncludesTodayAndComparesOnlyThePrecedingEqualLengthWindow() {
        val history = listOf(
            DailyStat("2026-12-01", learnedCount = 7),
            DailyStat("2026-11-25", learnedCount = 14),
            DailyStat("2026-11-24", learnedCount = 3),
            DailyStat("2026-11-17", learnedCount = 8),
            DailyStat("2026-11-01", learnedCount = 2),
        )
        val days = StatsCalculator.buildSummary(history, 34, LocalDate.parse("2026-12-01"), 60).days
        val week = trendValues(days, 7, ChartMetric.LEARNED)
        assertEquals(21, week.total)
        assertEquals(18, week.delta)
        assertEquals(3.0, week.average, 0.001)
        val month = trendValues(days, 30, ChartMetric.LEARNED)
        assertEquals(32, month.total)
        assertEquals(30, month.delta)
    }

    @Test
    fun dailyGoalRejectsInvalidInputAndAllowsDisabling() {
        assertNull(parseDailyGoal(""))
        assertNull(parseDailyGoal("-2"))
        assertNull(parseDailyGoal("1000"))
        assertEquals(0, parseDailyGoal("0"))
        assertEquals(999, parseDailyGoal("999"))
    }
}
