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

internal suspend fun WordRepository.newWordsOn(date: String, dictKey: String?): List<WordEntry> {
    if (dictKey == null) return getLearnedWordsByDates(setOf(date)).map { it.second }
    // 同一拼写在另一本书中的首次学习日期可能晚于全局首次学习日期。
    val pool = loadDictPool(dictKey)
    if (pool.dictKey != dictKey) return emptyList()
    // 词条编号与分页释义按同一书内顺序返回。跳过未命中的页，
    // 每页只读取首个到末个命中位置之间的词条。
    val indexes = pool.orderedIds.indices.filter { pool.progressById[pool.orderedIds[it]]?.learnedDate == date }
    return indexes.groupBy { it / 128 }.values.flatMap { page ->
        getWordsForDict(dictKey, limit = page.last() - page.first() + 1, offset = page.first())
            .filter { pool.progressById[it.id]?.learnedDate == date }
    }.distinctBy { it.wordLower }
        .sortedByDescending { pool.progressById[it.id]?.learnedMillis }
}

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
