package io.github.wordbar.ui

import io.github.wordbar.model.DateWordCount
import io.github.wordbar.model.TransItem
import io.github.wordbar.model.WordEntry
import io.github.wordbar.ui.library.buildLearnedDateSections
import io.github.wordbar.ui.library.formatFriendlyDate
import io.github.wordbar.ui.library.groupDateCountsByYear
import io.github.wordbar.ui.library.recentThreeDateKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

// 固定今天的日期，确保跨年和无效日期的结果与实际运行时间无关。
class LibraryDateFormatterTest {

    private fun sampleWord(id: Long, word: String): WordEntry = WordEntry(
        id = id,
        dictKey = "cet4",
        word = word,
        wordLower = word.lowercase(),
        usPhonetic = "test",
        ukPhonetic = "test",
        trans = listOf(TransItem(pos = "n", tran = "释义 $word")),
        sentences = emptyList(),
        exams = emptyList(),
    )

    @Test
    fun formatFriendlyDateHandlesTodayYesterdayDayBeforeAndSameYear() {
        val today = LocalDate.of(2026, 12, 9)

        assertEquals("今天", formatFriendlyDate("2026-12-09", today))
        assertEquals("昨天", formatFriendlyDate("2026-12-08", today))
        assertEquals("前天", formatFriendlyDate("2026-12-07", today))
        assertEquals("12月6日", formatFriendlyDate("2026-12-06", today))
        assertEquals("8月5日", formatFriendlyDate("2026-08-05", today))
        assertEquals("1月1日", formatFriendlyDate("2026-01-01", today))
    }

    @Test
    fun formatFriendlyDateHandlesCrossYearAndNewYearBoundary() {
        val newYearDay = LocalDate.of(2026, 1, 1)

        assertEquals("今天", formatFriendlyDate("2026-01-01", newYearDay))
        assertEquals("昨天", formatFriendlyDate("2025-12-31", newYearDay))
        assertEquals("前天", formatFriendlyDate("2025-12-30", newYearDay))
        assertEquals("2025年12月29日", formatFriendlyDate("2025-12-29", newYearDay))
        assertEquals(
            "12月29日",
            formatFriendlyDate("2025-12-29", newYearDay, includeYearIfDifferent = false),
        )

        val leapToday = LocalDate.of(2024, 3, 1)
        assertEquals("昨天", formatFriendlyDate("2024-02-29", leapToday))
        assertEquals("2024年2月29日", formatFriendlyDate("2024-02-29", LocalDate.of(2026, 3, 1)))
    }

    @Test
    fun formatFriendlyDateFallsBackSafelyForMalformedInput() {
        val today = LocalDate.of(2026, 12, 9)

        assertEquals("invalid-date", formatFriendlyDate("invalid-date", today))
        assertEquals("", formatFriendlyDate("", today))
    }

    @Test
    fun recentThreeDateKeysCrossesYearBoundaryCorrectly() {
        assertEquals(
            listOf("2026-01-01", "2025-12-31", "2025-12-30"),
            recentThreeDateKeys(LocalDate.of(2026, 1, 1)),
        )
    }

    @Test
    fun groupDateCountsByYearGroupsAndSortsDescending() {
        val input = listOf(
            DateWordCount("2025-11-03", 5),
            DateWordCount("2026-08-20", 1),
            DateWordCount("2026-12-09", 4),
            DateWordCount("2025-12-28", 12),
            DateWordCount("2026-10-01", 0),
        )

        val groups = groupDateCountsByYear(input)

        assertEquals(listOf("2026年", "2025年"), groups.map { it.yearLabel })
        assertEquals(
            listOf("2026-12-09", "2026-08-20"),
            groups[0].dates.map { it.dateKey },
        )
        assertEquals(
            listOf("2025-12-28", "2025-11-03"),
            groups[1].dates.map { it.dateKey },
        )
        assertTrue(groupDateCountsByYear(emptyList()).isEmpty())
    }

    @Test
    fun buildLearnedDateSectionsGroupsWordsByDescendingDateWithFriendlyHeaders() {
        val today = LocalDate.of(2026, 12, 9)
        val pairs = listOf(
            "2026-12-02" to sampleWord(3L, "liability"),
            "2026-12-09" to sampleWord(1L, "limitation"),
            "2026-12-02" to sampleWord(4L, "legacy"),
            "2025-12-28" to sampleWord(5L, "dilemma"),
            "2026-12-08" to sampleWord(2L, "elaborate"),
        )

        val sections = buildLearnedDateSections(pairs, today)

        assertEquals(
            listOf(
                "今天  1词",
                "昨天  1词",
                "12月2日  2词",
                "2025年12月28日  1词",
            ),
            sections.map { it.headerTitle },
        )
        assertEquals(listOf("limitation"), sections[0].words.map { it.word })
        assertEquals(listOf("elaborate"), sections[1].words.map { it.word })
        assertEquals(listOf("liability", "legacy"), sections[2].words.map { it.word })
        assertEquals(listOf("dilemma"), sections[3].words.map { it.word })
        assertTrue(buildLearnedDateSections(emptyList(), today).isEmpty())
    }
}
