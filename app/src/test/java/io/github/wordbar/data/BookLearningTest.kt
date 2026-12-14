package io.github.wordbar.data

import io.github.wordbar.model.*
import io.github.wordbar.overlay.OverlayGeometry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

// 同一拼写的分书进度彼此独立，旧版记录只能关联一次。
class BookLearningTest {
    private val repo = RoomWordRepository(InMemoryCatalogDao(), InMemoryUserDao())
    private val first = "2026-12-10"
    private val second = "2026-12-11"

    @Test fun overlappingSpellingIsIndependentEvenWhenAnotherPoolWasReadLast() = runTest {
        repo.saveCustomBook("custom_other", "Other", repo.getWordsForDict("CET4"))
        repo.loadDictPool("custom_other")
        repo.markWordLearned("INSPECT", first, 1, "CET4")
        assertTrue(repo.loadDictPool("custom_other").progressById.isEmpty())
        assertEquals(listOf(1, 0), repo.getAllDicts().map { it.learnedCount })
        repo.markWordLearned("inspect", second, 2, "custom_other")
        repo.markWordLearned("inspect", second, 3, "custom_other")
        repo.recordWordReviewed("inspect", second, 4, "custom_other")
        repo.addStudySeconds(22, first, "CET4")
        repo.addStudySeconds(44, second, "custom_other")
        assertEquals(listOf(1, 1), repo.getAllDicts().map { it.learnedCount })
        assertEquals(1, repo.getAllProgress().size)
        assertEquals(first, repo.getProgress("inspect")?.learnedDate)
        assertEquals(0L, repo.loadDictPool("CET4").progressById.values.single().lastReviewedMillis)
        assertEquals(4L, repo.loadDictPool("custom_other").progressById.values.single().lastReviewedMillis)
        assertEquals(DailyStat(first, 1, 0, 22, 1), repo.observeDays("CET4").first().single())
        assertEquals(DailyStat(second, 1, 1, 44, 2), repo.observeDays("custom_other").first().single())
        assertEquals(DailyStat(second, 0, 1, 44, 2), repo.observeDays(null).first().last())
        val snapshot = repo.exportBookLearning()
        val raw = DictImporterExporter.exportFullBackupJson(repo.getAllProgress(), repo.getAllDailyStats(),
            customBooks = repo.getAllCustomBookBundles(), learning = snapshot)
        repo.resetAllLearningData()
        assertEquals(BookLearning(), repo.exportBookLearning())
        val backup = DictImporterExporter.parseBackupForRestore(raw)
        repo.restoreLearningData(backup, RestoreMode.OVERWRITE)
        repo.restoreLearningData(backup, RestoreMode.MERGE_LATEST)
        assertEquals(snapshot, repo.exportBookLearning())
        assertEquals(0, repo.pendingAssignment().first())
    }

    @Test fun olderRecordsOnlyGoToOneChosenBookAndCanBeSkipped() = runTest {
        val legacy = DictImporterExporter.parseBackupForRestore("""
            {"version":3,"progress":[{"wordLower":"Inspect","learnedDate":"2026-12-10","seenCount":8},
              {"wordLower":"other","learnedDate":"2026-12-10"}],"dailyStats":[{"dateKey":"2026-12-10",
              "learnedCount":2,"studySeconds":90}],"wordbooks":[]}
        """)
        repo.restoreLearningData(legacy, RestoreMode.OVERWRITE)
        assertEquals(2, repo.pendingAssignment().first())
        repo.assignLegacy(null)
        assertEquals(0, repo.getActiveBookProgress("CET4").learnedCount)
        assertEquals(0, repo.pendingAssignment().first())
        repo.restoreLearningData(legacy)
        repo.assignLegacy("CET4")
        repo.assignLegacy("CET4")
        assertEquals(1, repo.getActiveBookProgress("CET4").learnedCount)
        assertEquals(DailyStat(first, 1, 0, 0, 1), repo.observeDays("CET4").first().single())
        assertEquals(90, repo.getAllDailyStats().single().studySeconds)
        assertEquals(2, repo.getAllProgress().size)
    }

    @Test fun mergingLegacyAgainNeverOffersTheSameRecordForASecondBook() = runTest {
        val old = FullBackupData(listOf(WordProgress("inspect", first, 1)), listOf(DailyStat(first, 1)))
        repo.restoreLearningData(old)
        repo.assignLegacy("CET4")
        val scoped = repo.exportBookLearning()
        repo.restoreLearningData(old)
        assertEquals(0, repo.pendingAssignment().first())
        repo.restoreLearningData(old, RestoreMode.OVERWRITE)
        repo.restoreLearningData(old.copy(learning = scoped))
        assertEquals(0, repo.pendingAssignment().first())
    }

    @Test fun undatedLegacyBackupCannotBeClaimedAgainOnAnotherDay() = runTest {
        val backup = DictImporterExporter.parseBackupForRestore("""{"progress":{"inspect":{"s":"known"}}}""")
        val record = backup.progress.single()
        assertEquals(0L, record.learnedMillis)
        repo.restoreLearningData(backup.copy(progress = listOf(record.copy(learnedDate = first))))
        repo.assignLegacy("CET4")
        repo.restoreLearningData(backup.copy(progress = listOf(record.copy(learnedDate = second))))
        assertEquals(0, repo.pendingAssignment().first())
        assertEquals(first, repo.getProgress("inspect")?.learnedDate)
    }

    @Test fun assignedLegacyStaysAssignedAfterEarlierDateAndBackupRoundTrip() = runTest {
        repo.saveCustomBook("custom_other", "Other", repo.getWordsForDict("CET4"))
        val old = FullBackupData(listOf(WordProgress("inspect", second, 2)), emptyList())
        repo.restoreLearningData(old)
        repo.assignLegacy("CET4")
        val earlier = listOf(WordProgress("inspect", first, 1))
        repo.restoreLearningData(FullBackupData(earlier, emptyList(),
            learning = BookLearning(progress = mapOf("CET4" to earlier))))
        val backup = DictImporterExporter.exportFullBackupJson(
            repo.getAllProgress(), repo.getAllDailyStats(), learning = repo.exportBookLearning(),
        )
        repo.resetAllLearningData()
        repo.restoreLearningData(DictImporterExporter.parseBackupForRestore(backup), RestoreMode.OVERWRITE)
        repo.restoreLearningData(old)
        assertEquals(0, repo.pendingAssignment().first())
        repo.assignLegacy("custom_other")
        assertEquals(0, repo.getActiveBookProgress("custom_other").learnedCount)
        assertEquals(first, repo.getProgress("inspect")?.learnedDate)
        repo.restoreLearningData(old, RestoreMode.OVERWRITE)
        assertEquals(1, repo.pendingAssignment().first())
    }

    @Test fun mergedDailyNewWordsFollowFirstDatesButKeepUnattributedTotals() = runTest {
        repo.markWordLearned("inspect", first, 1, "CET4")
        val rows = listOf(WordProgress("inspect", second, 2), WordProgress("vivid", first, 3))
        val days = listOf(DailyStat(first, 1), DailyStat(second, 1))
        val backup = FullBackupData(rows, days, learning = BookLearning(mapOf("CET4" to rows), mapOf("CET4" to days)))
        repeat(2) { repo.restoreLearningData(backup) }
        for (key in listOf(null, "CET4")) {
            val merged = repo.observeDays(key).first().associateBy { it.dateKey }
            assertEquals(2, merged[first]?.learnedCount)
            assertEquals(0, merged[second]?.learnedCount)
        }
        repo.restoreLearningData(FullBackupData(emptyList(), listOf(DailyStat(first, 10))))
        assertEquals(10, repo.getTodayDailyStat(first)?.learnedCount)
    }

    @Test fun truncatedScopedBackupCannotOverwriteLocalBooks() {
        val truncated = """{"version":4,"progress":[{"wordLower":"inspect","learnedDate":"$first"}],
            "dailyStats":[],"wordbooks":[],"learning":{}}"""
        assertTrue(runCatching { DictImporterExporter.parseBackupForRestore(truncated) }.isFailure)
    }

    @Test fun sparseHistoryPredictionAndReviewOnlyDays() {
        val today = LocalDate.parse(second)
        val book = ActiveBookProgress("CET4", "book", 4500, 1656)
        val history = listOf(DailyStat(first, reviewedCount = 1), DailyStat(second, learnedCount = 200))
        assertEquals(2, longestStudyStreak(history))
        assertNull(remainingStudyDays(book, history, today))
        assertEquals(78, remainingStudyDays(book, history + DailyStat("2026-12-05", 56), today))
        assertNull(remainingStudyDays(book, listOf(DailyStat("2026-01-01", 400)), today))
    }

    @Test fun panelKeepsItsSideUntilItRunsOutOfRoom() {
        assertFalse(OverlayGeometry.panelSpace(510, 50, 0, 1000, false, 410, 12).above)
        assertTrue(OverlayGeometry.panelSpace(700, 50, 0, 1000, false, 410, 12).above)
        assertTrue(OverlayGeometry.panelSpace(465, 50, 0, 1000, true, 400, 12).above)
    }
}
