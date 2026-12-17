package io.github.wordbar.model

import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.format.DateTimeFormatter

data class DateWordCount(
    val dateKey: String,
    val count: Int,
)

data class ActiveBookProgress(
    val dictKey: String,
    val dictName: String,
    val totalCount: Int,
    val learnedCount: Int,
) {
    val unlearnedCount: Int
        get() = (totalCount - learnedCount).coerceAtLeast(0)
}

@Serializable
data class WordProgress(
    val wordLower: String,
    val learnedDate: String? = null,
    val learnedMillis: Long = 0L,
    val lastReviewedMillis: Long = 0L,
    val seenCount: Int = 0,
) {
    val isLearned: Boolean
        get() = !learnedDate.isNullOrBlank()
}

@Serializable
data class DailyStat(
    val dateKey: String, // 本地日期，格式为年-月-日
    val learnedCount: Int = 0,
    val reviewedCount: Int = 0,
    val studySeconds: Int = 0,
    val shownCount: Int = 0,
)

data class StatsSummary(
    val days: List<DailyStat>,
    val streakDays: Int,
    val todayLearned: Int = 0,
    val todayReviewed: Int = 0,
    val todayStudySeconds: Int = 0,
    val totalStudySeconds: Int = 0,
    val totalLearnedWords: Int = 0,
)

object StatsCalculator {
    private val formatter: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE

    fun formatDate(date: LocalDate): String = date.format(formatter)

    fun buildSummary(
        dailyStats: List<DailyStat>,
        progressList: List<WordProgress>,
        today: LocalDate = LocalDate.now(),
        rangeDays: Int = 7,
    ): StatsSummary = buildSummary(dailyStats, progressList.count { it.isLearned }, today, rangeDays)

    internal fun buildSummary(
        dailyStats: List<DailyStat>,
        totalLearnedWords: Int,
        today: LocalDate,
        rangeDays: Int,
    ): StatsSummary {
        val safeRange = rangeDays.coerceIn(1, 365)
        val byDate = dailyStats.associateBy { it.dateKey }

        val days = (safeRange - 1 downTo 0).map { offset ->
            val key = formatDate(today.minusDays(offset.toLong()))
            byDate[key] ?: DailyStat(dateKey = key)
        }

        // 从今天向前统计连续学习天数，今天还未学习时允许从昨天起算。
        var streak = 0
        for (offset in 0L until 3650L) {
            val key = formatDate(today.minusDays(offset))
            val stat = byDate[key]
            val active = stat?.activeDay == true
            if (active) {
                streak++
            } else if (offset > 0L) {
                break
            }
        }

        val todayStat = byDate[formatDate(today)] ?: DailyStat(formatDate(today))
        val totalStudySeconds = dailyStats.sumOf { it.studySeconds.toLong() }.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

        return StatsSummary(
            days = days,
            streakDays = streak,
            todayLearned = todayStat.learnedCount,
            todayReviewed = todayStat.reviewedCount,
            todayStudySeconds = todayStat.studySeconds,
            totalStudySeconds = totalStudySeconds,
            totalLearnedWords = totalLearnedWords,
        )
    }
}

internal val DailyStat.activeDay: Boolean
    get() = learnedCount > 0 || reviewedCount > 0 || shownCount > 0 || studySeconds > 0

// 按最近七天的学习速度向上取整。缺少足够历史或近期没有新增时不显示预测。
internal fun remainingStudyDays(book: ActiveBookProgress, history: List<DailyStat>, today: LocalDate): Int? {
    val start = today.minusDays(6).toString()
    if (book.unlearnedCount == 0 || history.none { it.dateKey <= start && it.learnedCount > 0 }) return null
    val week = start..today.toString()
    val learned = history.sumOf { if (it.dateKey in week) it.learnedCount.toLong() else 0L }
    return if (learned <= 0) null else ((book.unlearnedCount * 7L + learned - 1) / learned).toInt()
}

internal fun longestStudyStreak(history: List<DailyStat>): Int {
    var previous: LocalDate? = null
    var current = 0
    var longest = 0
    for (day in history.filter { it.activeDay }.sortedBy { it.dateKey }) {
        val date = runCatching { LocalDate.parse(day.dateKey) }.getOrNull() ?: continue
        current = if (previous?.plusDays(1) == date) current + 1 else 1
        longest = maxOf(current, longest)
        previous = date
    }
    return longest
}
