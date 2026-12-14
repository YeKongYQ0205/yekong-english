package io.github.wordbar.data

import io.github.wordbar.model.WordProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

// 外部文件和本地回滚副本的容量限制不同，外部输入不能借用本地额度。
class ImportSafetyTest {
    @Test fun restoreBoundsFocusCountEvenWhenStringsAreEmpty() {
        val words = DictImporterExporter.parseWordBookJson(
            """[{"word":"access","trans":[{"tran":"通道；使用权","focus":["使用权"]}]}]""", "custom_book",
        )
        val raw = DictImporterExporter.exportFullBackupJson(
            emptyList(), emptyList(), customBooks = listOf(CustomBookBundle("custom_book", "测试", words)),
        )
        val invalid = raw.replace("""["使用权"]""", List(257) { "\"\"" }.joinToString(",", "[", "]"))
        assertThrows(IllegalArgumentException::class.java) { DictImporterExporter.parseBackupForRestore(invalid) }
    }

    @Test fun directV4DecodeRejectsDuplicateAndIncompleteFields() {
        val raw = DictImporterExporter.exportBackupJson(emptyList(), emptyList())
        for (invalid in listOf(
            raw.replaceFirst("{", """{"\u0070rogress":[],"""),
            raw.replaceFirst("{", """{"words":[],"""),
            raw.replace("\"pending\":[]", "\"other\":[]"),
            raw.replace("\"version\":4", "\"version\":40"),
            raw.replace("\"progress\":{}", "\"progress\":[]"),
        )) {
            assertThrows(IllegalArgumentException::class.java) {
                DictImporterExporter.parseBackupForRestore(invalid)
            }
        }
    }

    @Test fun privateSnapshotBudgetDoesNotApplyToExternalFiles() {
        val raw = DictImporterExporter.exportBackupJson(emptyList(), emptyList()) + " ".repeat(16 * 1024 * 1024)
        assertThrows(IllegalArgumentException::class.java) { DictImporterExporter.parseBackupForRestore(raw) }
        assertEquals(0, DictImporterExporter.parseLocalSnapshot(raw).progress.size)
    }

    @Test
    fun restoreRejectsPartialLegacySnapshotsAndInvalidRowsEvenWithOtherValidData() {
        for (raw in listOf(
            """{"version":3,"settings":{"muted":true}}""",
            """{"version":3,"progress":[],"dailyStats":[],"wordbooks":[]}""",
            """{"version":3,"progress":[],"dailyStats":[],"wordbooks":[],"wordbooks":[]}""",
            """{"version":3,"progress":[{"wordLower":"apple"}],"dailyStats":[],"wordbooks":[]}""",
            """{"version":3,"progress":[{"wordLower":""}],"dailyStats":[{"dateKey":"2026-02-28"}],"wordbooks":[]}""",
            """{"version":3,"progress":[],"dailyStats":[],"wordbooks":[],"customBooks":[{"dictKey":"other","name":"a"}]}""",
        )) {
            assertThrows(raw, IllegalArgumentException::class.java) {
                DictImporterExporter.parseBackupForRestore(raw)
            }
        }
    }

    @Test
    fun acceptsPreviousExportsAndMarkedEmptyBackups() {
        val previous = """{"version":3,"progress":[{"wordLower":"apple","seenCount":1}],"dailyStats":[],"wordbooks":[]}"""
        assertEquals("apple", DictImporterExporter.parseBackupForRestore(previous).progress.single().wordLower)
        val raw = DictImporterExporter.exportBackupJson(emptyList(), emptyList())
        assertEquals(0, DictImporterExporter.parseBackupForRestore(raw).progress.size)
        val pc = """{"progress":{"pear":{"s":"known"}}}"""
        assertEquals("pear", DictImporterExporter.parseBackupForRestore(pc).progress.single().wordLower)
    }

    @Test
    fun byteLimitAppliesBeforeDecodingWithSeparateBackupAndDictionaryBudgets() {
        val large = ByteArray(8 * 1024 * 1024 + 1) { 65 }
        assertThrows(IllegalArgumentException::class.java) { readImportText(large.inputStream(), backup = false) }
        assertEquals(large.size, readImportText(large.inputStream(), backup = true).length)
        assertThrows(IllegalArgumentException::class.java) {
            readImportText(ByteArray(16 * 1024 * 1024 + 1).inputStream(), backup = true)
        }
    }

    @Test
    fun rejectsOversizedWordsAndListsBeforePersistingThem() {
        assertThrows(IllegalArgumentException::class.java) {
            DictImporterExporter.parseWordBookCsv("a".repeat(513) + ",苹果", "demo")
        }
        assertThrows(IllegalArgumentException::class.java) {
            DictImporterExporter.parseWordBookJson("""[{"word":"${"a".repeat(513)}","meaning":"苹果"}]""", "demo")
        }
        assertThrows(IllegalArgumentException::class.java) {
            DictImporterExporter.parseWordBookJson("[" + "null,".repeat(50_000) + "null]", "demo")
        }
    }

    @Test
    fun unrelatedJsonAndDamagedBackupsCannotBecomeEmptyRestores() {
        for (raw in listOf(
            """{}""",
            """{"words":[{"word":"apple","meaning":"苹果"}]}""",
            """{"version":3}""",
            """{"version":2,"words":[]}""",
            """{"progress":{"a":{"s":"wrong"}}}""",
            """{"stats":{"byDay":{"oops":{"shown":1}}}}""",
            """{"version":3,"progress":[{"wordLower":" "}],"dailyStats":[]}""",
            """{"version":3,"progress":[],"dailyStats":[{"dateKey":"2026-02-30"}]}""",
            """{"version":3,"format":"other","progress":[],"dailyStats":[]}""",
        )) {
            assertThrows(raw, IllegalArgumentException::class.java) {
                DictImporterExporter.parseFullBackupJson(raw)
            }
        }
    }

    @Test
    fun missingTranslationDoesNotHideLaterValidDuplicate() {
        val json = """[{"word":"Apple"},{"word":"apple","meaning":"苹果"}]"""
        val csv = "Apple,,\napple,苹果"
        assertEquals("apple", DictImporterExporter.parseWordBookJson(json, "demo").single().word)
        assertEquals("apple", DictImporterExporter.parseWordBookCsv(csv, "demo").single().word)
    }

    @Test
    fun rejectsExcessiveNestingAndLargeFields() {
        assertThrows(IllegalArgumentException::class.java) {
            DictImporterExporter.parseWordBookJson("[".repeat(100) + "]".repeat(100), "demo")
        }
        assertThrows(IllegalArgumentException::class.java) {
            DictImporterExporter.parseWordBookCsv("apple," + "a".repeat(100_000), "demo")
        }
    }

    @Test
    fun refusesToExportInvalidBackup() {
        assertThrows(IllegalArgumentException::class.java) {
            DictImporterExporter.exportBackupJson(listOf(WordProgress(" ")), emptyList())
        }
    }
}
