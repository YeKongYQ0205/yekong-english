package io.github.wordbar.data

import io.github.wordbar.model.BarButtons
import io.github.wordbar.model.DailyStat
import io.github.wordbar.model.DisplaySettings
import io.github.wordbar.model.StatsCalculator
import io.github.wordbar.model.StudySessionMode
import io.github.wordbar.model.ThemeMode
import io.github.wordbar.model.ThemePreset
import io.github.wordbar.model.WordProgress
import io.github.wordbar.model.WordbookIds
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

// 用实际导入和备份往返验证数据，防止格式升级时静默丢失可选字段。
class DictImporterExporterTest {

    @Test fun markedSensesSurviveImportAndBackup() {
        val words = DictImporterExporter.parseWordBookJson("""
            [{"word":"access","trans":[{"tran":"通道；使用权","focus":["使用权"]}]}]
        """, "custom_test")
        val backup = DictImporterExporter.exportFullBackupJson(
            emptyList(), emptyList(), customBooks = listOf(CustomBookBundle("custom_test", "测试", words)),
        )
        assertEquals(listOf("使用权"), words.single().trans.single().focus)
        val restored = DictImporterExporter.parseFullBackupJson(backup)
        assertEquals(words.single().trans, restored.customBooks.single().words.single().trans)
    }

    @Test
    fun v3DefaultsAndNormalizationMatchExistingBackups() {
        val data = DictImporterExporter.parseFullBackupJson("""
            {"version":3,
             "progress":[{"wordLower":" AbC ","learnedDate":" ","seenCount":-2},{"wordLower":""}],
             "dailyStats":[{"dateKey":" 2026-01-01 ","shownCount":-1},{"dateKey":" "}],
             "wordbooks":[{"id":"notes","name":"Notes","entries":[
                 {"wordLower":" ABC ","addedMillis":4},{"wordLower":"abc"}]}]}
        """.trimIndent())
        assertEquals(listOf(WordProgress("abc")), data.progress)
        assertEquals(listOf(DailyStat("2026-01-01")), data.dailyStats)
        assertEquals(listOf(WordbookBackupEntry("abc", 4L)), data.wordbooks.single().entries)
        assertFalse(data.wordbooks.single().isDefault)
    }

    @Test
    fun parsesWordBookJsonAndDeduplicatesIgnoringCase() {
        val raw = """
            [
              {
                "word": "Abruptly",
                "us": "ə'brʌptli",
                "uk": "ə'brʌptlɪ",
                "trans": [{"pos": "adv", "tran": "突然地"}],
                "sentences": [{"en": "He stopped <b>abruptly</b>.", "cn": "他突然停下。"}],
                "exam": [{"en": "Quit <em>abruptly</em>.", "src": "2017.6 阅读"}]
              },
              {
                "word": "abruptly",
                "trans": [{"pos": "adv", "tran": "重复应忽略"}]
              },
              {
                "word": "vivid",
                "trans": [{"pos": "adj", "tran": "生动的"}]
              }
            ]
        """.trimIndent()

        val words = DictImporterExporter.parseWordBookJson(raw, dictKey = "custom_test")
        assertEquals(2, words.size)
        assertEquals("Abruptly", words[0].word)
        assertEquals("abruptly", words[0].wordLower)
        assertEquals("He stopped abruptly.", words[0].sentences.first().en)
        assertEquals("Quit abruptly.", words[0].exams.first().en)
        assertEquals("vivid", words[1].word)
    }

    @Test
    fun parsesCsvWithHeaderQuotedCommasAndThreeColumns() {
        val csv = """
            word,phonetic,meaning
            abandon,əˈbændən,"v. 放弃, 遗弃"
            concise,kənˈsaɪs,adj. 简明的
            # 解析词书时应跳过这一行
            badlinewithoutcomma
            resilient,,adj. 有韧性的
        """.trimIndent()

        val words = DictImporterExporter.parseWordBookCsv(csv, dictKey = "custom_csv")
        assertEquals(3, words.size)
        assertEquals("abandon", words[0].word)
        assertEquals("əˈbændən", words[0].usPhonetic)
        assertEquals("v. 放弃, 遗弃", words[0].trans.first().tran)
        assertEquals("resilient", words[2].word)
        assertEquals("", words[2].usPhonetic)
        assertEquals("adj. 有韧性的", words[2].trans.first().tran)
    }

    @Test
    fun exportsAndRestoresAndroidBackupLosslessly() {
        val progress = listOf(
            WordProgress(
                wordLower = "absorb",
                learnedDate = "2026-12-09",
                learnedMillis = 1700000001000L,
                lastReviewedMillis = 1700000501000L,
                seenCount = 4,
            ),
            WordProgress(
                wordLower = "adapt",
                learnedDate = null,
                learnedMillis = 0L,
                lastReviewedMillis = 1700000002000L,
                seenCount = 2,
            ),
        )
        val daily = listOf(
            DailyStat("2026-12-09", shownCount = 30, learnedCount = 8, reviewedCount = 5, studySeconds = 420),
            DailyStat("2026-12-10", shownCount = 15, learnedCount = 3, reviewedCount = 2, studySeconds = 180),
        )

        val exported = DictImporterExporter.exportBackupJson(progress, daily)
        val rootObj = Json.parseToJsonElement(exported).jsonObject
        assertEquals(4, rootObj["version"]?.jsonPrimitive?.intOrNull)

        val (restoredProgress, restoredDaily) = DictImporterExporter.parseBackupJson(exported)
        assertEquals(progress, restoredProgress)
        assertEquals(daily, restoredDaily)
    }

    @Test
    fun importsLegacyV2BackupWithKnownDateFavoritesAndMarkedCount() {
        val knownTs = 1700000001000L
        val expectedKnownDate = StatsCalculator.formatDate(
            Instant.ofEpochMilli(knownTs).atZone(ZoneId.systemDefault()).toLocalDate(),
        )
        val todayKey = StatsCalculator.formatDate(LocalDate.now())

        val legacyV2Json = """
            {
              "version": 2,
              "exportedAtMillis": 1700000099000,
              "progress": [
                {
                  "wordLower": "Absorb",
                  "mastery": "KNOWN",
                  "isFavorite": true,
                  "seenCount": 4,
                  "unknownStreak": 0,
                  "lastUpdatedMillis": $knownTs
                },
                {
                  "wordLower": "zero_ts",
                  "mastery": "KNOWN",
                  "isFavorite": false,
                  "seenCount": 1,
                  "unknownStreak": 0,
                  "lastUpdatedMillis": 0
                },
                {
                  "wordLower": "adapt",
                  "mastery": "UNKNOWN",
                  "isFavorite": false,
                  "seenCount": 2,
                  "unknownStreak": 2,
                  "lastUpdatedMillis": 1700000002000
                },
                {
                  "wordLower": "fav_only",
                  "mastery": "NEW",
                  "isFavorite": true,
                  "seenCount": 1,
                  "unknownStreak": 0,
                  "lastUpdatedMillis": 1700000003000
                }
              ],
              "dailyStats": [
                { "dateKey": "2026-12-09", "shownCount": 30, "markedCount": 8 }
              ],
              "settings": {
                "dictKey": "CET6",
                "themePreset": "PURPLE",
                "barButtonsMask": 34
              }
            }
        """.trimIndent()

        val restored = DictImporterExporter.parseFullBackupJson(legacyV2Json)
        assertTrue(restored.isLegacyWordbookFormat)

        val byWord = restored.progress.associateBy { it.wordLower }
        assertEquals(expectedKnownDate, byWord["absorb"]?.learnedDate)
        assertEquals(knownTs, byWord["absorb"]?.learnedMillis)
        assertEquals(4, byWord["absorb"]?.seenCount)

        assertEquals(todayKey, byWord["zero_ts"]?.learnedDate)
        assertEquals(0L, byWord["zero_ts"]?.learnedMillis)

        assertNull(byWord["adapt"]?.learnedDate)
        assertEquals(2, byWord["adapt"]?.seenCount)

        // 只有收藏记录的单词不能被记为已学。
        assertNull(byWord["fav_only"]?.learnedDate)
        assertFalse(restored.progress.any { it.wordLower == "fav_only" && it.isLearned })

        assertEquals(1, restored.wordbooks.size)
        val defaultBook = restored.wordbooks.single()
        assertEquals(WordbookIds.DEFAULT_VOCAB, defaultBook.id)
        assertEquals(WordbookIds.DEFAULT_VOCAB_NAME, defaultBook.name)
        assertTrue(defaultBook.isDefault)
        assertEquals(
            mapOf("absorb" to knownTs, "fav_only" to 1700000003000L),
            defaultBook.entries.associate { it.wordLower to it.addedMillis },
        )

        assertEquals(1, restored.dailyStats.size)
        assertEquals(30, restored.dailyStats[0].shownCount)
        assertEquals(8, restored.dailyStats[0].learnedCount)
        assertEquals(0, restored.dailyStats[0].reviewedCount)
        assertEquals(0, restored.dailyStats[0].studySeconds)

        assertEquals("CET6", restored.settings?.dictKey)
        assertEquals(ThemePreset.PURPLE, restored.settings?.themePreset)
        assertEquals(ThemeMode.SYSTEM, restored.settings?.themeMode)
        assertEquals(StudySessionMode.LEARN, restored.settings?.sessionMode)

        // 未含设置和自定义词书的旧版备份也能导入。
        val legacyV1Json = """
            {
              "version": 1,
              "exportedAtMillis": 1700000000000,
              "progress": [
                { "wordLower": "vivid", "mastery": "KNOWN", "isFavorite": false, "seenCount": 1, "lastUpdatedMillis": $knownTs },
                { "wordLower": "serene", "mastery": "NEW", "isFavorite": true, "seenCount": 1, "lastUpdatedMillis": 1700000004000 }
              ],
              "dailyStats": [
                { "dateKey": "2026-12-08", "shownCount": 10, "markedCount": 2 }
              ]
            }
        """.trimIndent()
        val v1Restored = DictImporterExporter.parseFullBackupJson(legacyV1Json)
        assertTrue(v1Restored.isLegacyWordbookFormat)
        assertEquals(expectedKnownDate, v1Restored.progress.single().learnedDate)
        assertEquals(listOf(WordbookBackupEntry("serene", 1700000004000L)), v1Restored.wordbooks.single().entries)
        assertEquals(2, v1Restored.dailyStats.single().learnedCount)
    }

    @Test
    fun importsProgressAndDailyStatsFromLegacyConfigJson() {
        val knownTs = 1700000000000L
        val expectedKnownDate = StatsCalculator.formatDate(
            Instant.ofEpochMilli(knownTs).atZone(ZoneId.systemDefault()).toLocalDate(),
        )
        val todayKey = StatsCalculator.formatDate(LocalDate.now())

        val legacyConfig = """
            {
              "settings": { "dict": "CET4" },
              "progress": {
                "absorb": { "s": "known", "n": 3, "t": $knownTs },
                "zero_known": { "s": "known", "n": 1, "t": 0 },
                "abruptly": { "s": "unknown", "n": 2, "t": 1700000001000 },
                "access": { "s": "fav", "n": 1, "t": 1700000002000 }
              },
              "stats": {
                "byDay": {
                  "2026-12-08": { "shown": 42, "marked": 9 }
                },
                "shownTotal": 42,
                "markedTotal": 9
              }
            }
        """.trimIndent()

        val restored = DictImporterExporter.parseFullBackupJson(legacyConfig)
        assertTrue(restored.isLegacyWordbookFormat)

        val byWord = restored.progress.associateBy { it.wordLower }
        assertEquals(expectedKnownDate, byWord["absorb"]?.learnedDate)
        assertEquals(knownTs, byWord["absorb"]?.learnedMillis)
        assertEquals(3, byWord["absorb"]?.seenCount)

        assertEquals(todayKey, byWord["zero_known"]?.learnedDate)
        assertNull(byWord["abruptly"]?.learnedDate)
        assertEquals(2, byWord["abruptly"]?.seenCount)

        // 旧格式的收藏标记只写入默认生词本，不设置首次学习日期。
        assertNull(byWord["access"]?.learnedDate)
        assertFalse(restored.progress.any { it.wordLower == "access" && it.isLearned })
        val defaultBook = restored.wordbooks.single()
        assertEquals(WordbookIds.DEFAULT_VOCAB, defaultBook.id)
        assertEquals(listOf(WordbookBackupEntry("access", 1700000002000L)), defaultBook.entries)

        assertEquals(1, restored.dailyStats.size)
        assertEquals("2026-12-08", restored.dailyStats[0].dateKey)
        assertEquals(42, restored.dailyStats[0].shownCount)
        assertEquals(9, restored.dailyStats[0].learnedCount)
        assertEquals(0, restored.dailyStats[0].reviewedCount)
        assertEquals(0, restored.dailyStats[0].studySeconds)
    }

    @Test
    fun parsesTsvWithCommasInTranslationAndOptionalExampleColumn() {
        val tsv = listOf(
            "word\tphonetic\tmeaning\texample",
            "abandon\t/əˈbændən/\tv. 放弃, 遗弃\tHe abandoned the plan.",
            "hello\tinterj. 你好, 喂",
        ).joinToString("\n")

        val words = DictImporterExporter.parseWordBookCsv(tsv, dictKey = "custom_tsv")
        assertEquals(2, words.size)
        assertEquals("abandon", words[0].word)
        assertEquals("əˈbændən", words[0].usPhonetic)
        assertEquals("v. 放弃, 遗弃", words[0].trans.first().tran)
        assertEquals(1, words[0].sentences.size)
        assertEquals("He abandoned the plan.", words[0].sentences.first().en)

        assertEquals("hello", words[1].word)
        assertEquals("", words[1].usPhonetic)
        assertEquals("interj. 你好, 喂", words[1].trans.first().tran)
    }

    @Test
    fun exportsAndRestoresFullBackupV4WithWordbooksSettingsAndCustomBooks() {
        val progress = listOf(
            WordProgress(
                wordLower = "absorb",
                learnedDate = "2026-12-10",
                learnedMillis = 1700000001000L,
                lastReviewedMillis = 1700000500000L,
                seenCount = 4,
            ),
        )
        val daily = listOf(
            DailyStat(
                dateKey = "2026-12-10",
                shownCount = 20,
                learnedCount = 5,
                reviewedCount = 3,
                studySeconds = 640,
            ),
        )
        val settings = DisplaySettings(
            dictKey = "GRE",
            speechRate = 1.15f,
            hideTrans = true,
            lockPosition = true,
            themeMode = ThemeMode.DARK,
            themePreset = ThemePreset.GREEN,
            sessionMode = StudySessionMode.REVIEW,
            userNickname = "单词小筑",
            barButtons = BarButtons(showSpeak = true, showNext = true),
        )
        val customBooks = listOf(
            CustomBookBundle(
                dictKey = "custom_demo",
                name = "我的外部词库",
                words = DictImporterExporter.parseWordBookCsv("hello\t/həˈləʊ/\t你好, 喂", "custom_demo"),
            ),
        )
        val wordbooks = listOf(
            WordbookBackupItem(
                id = WordbookIds.DEFAULT_VOCAB,
                name = WordbookIds.DEFAULT_VOCAB_NAME,
                isDefault = true,
                createdMillis = 0L,
                entries = listOf(WordbookBackupEntry("absorb", 100L), WordbookBackupEntry("vivid", 200L)),
            ),
            WordbookBackupItem(
                id = "wb_core",
                name = "高频错词",
                isDefault = false,
                createdMillis = 500L,
                entries = listOf(WordbookBackupEntry("hello", 600L)),
            ),
        )

        val raw = DictImporterExporter.exportFullBackupJson(
            progress = progress,
            dailyStats = daily,
            settings = settings,
            customBooks = customBooks,
            wordbooks = wordbooks,
        )
        val root = Json.parseToJsonElement(raw).jsonObject
        assertEquals(4, root["version"]?.jsonPrimitive?.intOrNull)

        val restored = DictImporterExporter.parseFullBackupJson(raw)
        assertFalse(restored.isLegacyWordbookFormat)
        assertEquals(progress, restored.progress)
        assertEquals(daily, restored.dailyStats)
        assertEquals("GRE", restored.settings?.dictKey)
        assertEquals(1.15f, restored.settings?.speechRate ?: 0f, 0.001f)
        assertTrue(restored.settings?.hideTrans == true)
        assertTrue(restored.settings?.lockPosition == true)
        assertEquals(ThemeMode.DARK, restored.settings?.themeMode)
        assertEquals(ThemePreset.GREEN, restored.settings?.themePreset)
        assertEquals(StudySessionMode.REVIEW, restored.settings?.sessionMode)
        assertEquals("单词小筑", restored.settings?.userNickname)
        assertTrue(restored.settings?.barButtons?.showSpeak == true)
        assertTrue(restored.settings?.barButtons?.showNext == true)
        assertEquals(wordbooks, restored.wordbooks)
        assertEquals(1, restored.customBooks.size)
        assertEquals("我的外部词库", restored.customBooks.first().name)
        assertEquals("hello", restored.customBooks.first().words.first().word)
    }

    @Test
    fun exportsWordsToCsvAndReimportsCleanly() {
        val words = DictImporterExporter.parseWordBookCsv(
            "abandon\t/əˈbændən/\tv. 放弃, 遗弃\tHe abandoned it.",
            "custom_src",
        )
        val csv = DictImporterExporter.exportWordsToCsv(words)
        val reparsed = DictImporterExporter.parseWordBookCsv(csv, "custom_dst")
        assertEquals(1, reparsed.size)
        assertEquals("abandon", reparsed[0].word)
        assertEquals("əˈbændən", reparsed[0].usPhonetic)
        assertEquals("v. 放弃, 遗弃", reparsed[0].trans.first().tran)
        assertEquals("He abandoned it.", reparsed[0].sentences.first().en)
    }
}
