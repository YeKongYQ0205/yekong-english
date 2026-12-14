package io.github.wordbar.data

import io.github.wordbar.model.WordProgress
import io.github.wordbar.model.DisplaySettings
import io.github.wordbar.model.TransItem
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

// 短词条先触及行数上限，长释义先触及字节上限，两种情况都要验证导入后可备份。
class BackupCapacityTest {
    private fun book(size: Int, key: String = "custom_a"): CustomBookBundle {
        val csv = buildString {
            appendLine("word,meaning")
            repeat(size) { appendLine("term$it,释义") }
        }
        return CustomBookBundle(key, key, DictImporterExporter.parseWordBookCsv(csv, key))
    }

    @Test fun shortCsvBooksThroughFiftyThousandSurviveExportAndRestore() {
        for (size in listOf(40_000, 42_000, 50_000)) {
            val raw = DictImporterExporter.exportFullBackupJson(emptyList(), emptyList(),
                customBooks = listOf(book(size)))
            val words = DictImporterExporter.parseBackupForRestore(raw).customBooks.single().words
            assertEquals(size, words.size)
            assertEquals("term${size - 1}", words.last().word)
            assertEquals("释义", words.last().trans.single().tran)
        }
    }

    @Test fun localSnapshotCanProtectSingleBooksImportedBeforeTheRowLimit() {
        val first = book(50_000)
        val old = first.copy(words = first.words + first.words.first().copy(word = "extra", wordLower = "extra"))
        val raw = DictImporterExporter.exportFullBackupJson(emptyList(), emptyList(),
            customBooks = listOf(old), localSnapshot = true)
        assertEquals(50_001, DictImporterExporter.parseLocalSnapshot(raw).customBooks.single().words.size)
        assertThrows(IllegalArgumentException::class.java) { DictImporterExporter.parseBackupForRestore(raw) }
    }

    @Test fun rejectBookKeyThatCannotBeUsedForScopedProgress() {
        val key = "custom_" + "x".repeat(506)
        val raw = DictImporterExporter.exportFullBackupJson(emptyList(), emptyList(),
            customBooks = listOf(book(1))).replace("custom_a", key)
        assertThrows(IllegalArgumentException::class.java) { DictImporterExporter.parseBackupForRestore(raw) }
    }

    @Test fun overBudgetImportIsDetectedBeforeSavingAnotherBook() = runTest {
        val repo = RoomWordRepository(InMemoryCatalogDao(), InMemoryUserDao())
        val row = book(1).words.single()
        val longMeaning = "词".repeat(3_000)
        val rows = List(650) { i ->
            row.copy(word = "word$i", wordLower = "word$i",
                trans = listOf(TransItem(tran = longMeaning)))
        }
        val settings = DisplaySettings()
        repo.importCustomBook(settings, CustomBookBundle("custom_a", "A", rows))
        repo.importCustomBook(settings, CustomBookBundle("custom_b", "B", rows.map { it.copy(dictKey = "custom_b") }))
        val next = CustomBookBundle("custom_c", "C", rows.map { it.copy(dictKey = "custom_c") })
        val failure = runCatching { repo.importCustomBook(settings, next) }
        assertTrue(failure.exceptionOrNull() is BackupCapacityException)
        assertEquals(setOf("custom_a", "custom_b"), repo.getAllCustomBookBundles().map { it.dictKey }.toSet())
    }

    @Test fun severalBooksAndScopedProgressShareOneBoundedBackup() {
        val rows = List(30_000) { WordProgress("term$it", "2026-12-11", 1234, seenCount = 1) }
        val raw = DictImporterExporter.exportFullBackupJson(rows, emptyList(),
            customBooks = listOf(book(30_000), book(30_000, "custom_b")),
            learning = BookLearning(progress = mapOf("custom_a" to rows, "custom_b" to rows)))
        val data = DictImporterExporter.parseBackupForRestore(raw)
        assertEquals(listOf(30_000, 30_000), data.customBooks.map { it.words.size })
        assertEquals(rows, data.learning!!.progress.getValue("custom_b"))
    }
}
