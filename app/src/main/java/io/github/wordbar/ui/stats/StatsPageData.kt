package io.github.wordbar.ui.stats

import io.github.wordbar.data.WordRepository
import io.github.wordbar.model.DailyStat
import io.github.wordbar.model.StatsCalculator
import io.github.wordbar.model.WordEntry
import java.time.LocalDate
import kotlinx.coroutines.flow.map

/** 原始记录和汇总同时到达，切换范围时不会混用两本书或两天的数据。 */
internal data class StatsHistory(val days: List<DailyStat>, val today: LocalDate) {
    val summary = StatsCalculator.buildSummary(days, totalLearnedWords = 0, today = today, rangeDays = 60)
    val recentLearned = summary.days.takeLast(7).sumOf { it.learnedCount.toLong() }
        .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
}

internal fun WordRepository.observeStatsHistory(dictKey: String?, today: LocalDate) =
    observeDays(dictKey).map { StatsHistory(it, today) }

internal data class DayWords(val count: Int, val entries: List<WordEntry>)

internal suspend fun WordRepository.dayWords(stat: DailyStat, dictKey: String?): DayWords {
    val entries = newWordsOn(stat.dateKey, dictKey)
    return DayWords(maxOf(stat.learnedCount, entries.size), entries)
}

internal suspend fun WordRepository.newWordsOn(date: String, dictKey: String?): List<WordEntry> =
    if (dictKey == null) getLearnedWordsByDates(setOf(date)).map { it.second }
    else getBookLearnedWordsOn(dictKey, date)

internal data class TrendValues(val total: Int, val delta: Int, val average: Double)

internal fun trendValues(history: List<DailyStat>, range: Int, metric: ChartMetric): TrendValues {
    fun List<DailyStat>.total() = sumOf { metric.value(it).toLong() }
    fun Long.display() = metric.display(coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
    val current = history.takeLast(range).total()
    // 对比窗口紧邻当前区间且天数相同，避免今天同时计入两个区间。
    val previous = history.dropLast(range).takeLast(range).total()
    val average = current.toDouble() / range / if (metric == ChartMetric.TIME) 60 else 1
    return TrendValues(current.display(), current.display() - previous.display(), average)
}

internal fun parseDailyGoal(value: String): Int? = value.toIntOrNull()?.takeIf { it in 0..999 }
