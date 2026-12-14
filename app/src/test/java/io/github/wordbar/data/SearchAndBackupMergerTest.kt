package io.github.wordbar.data

import io.github.wordbar.model.DailyStat
import io.github.wordbar.model.TransItem
import io.github.wordbar.model.WordEntry
import io.github.wordbar.model.WordProgress
import io.github.wordbar.model.WordbookIds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// 覆盖搜索通配符与 JSON 键误匹配，并检查多次合并同一备份不会叠加计数。
class SearchAndBackupMergerTest {

    @Test
    fun escapeLikeEscapesSqlWildcardsAndBackslash() {
        assertEquals("""a\%b\_c\\d""", SearchQueryHelper.escapeLike("""a%b_c\d"""))
    }

    @Test
    fun matchesWordRejectsJsonFieldKeysAndMatchesEnglishSubstrings() {
        val word = WordEntry(
            id = 1L,
            dictKey = "CET4",
            word = "inspect",
            wordLower = "inspect",
            usPhonetic = "ɪnˈspekt",
            ukPhonetic = "",
            trans = listOf(TransItem(pos = "v", tran = "检查，视察")),
            sentences = emptyList(),
            exams = emptyList(),
        )
        assertFalse("JSON key 'pos' must not match unrelated words", SearchQueryHelper.matchesWord(word, "pos"))
        assertFalse("JSON key 'tran' must not match unrelated words", SearchQueryHelper.matchesWord(word, "tran"))
        assertTrue("English substring must match", SearchQueryHelper.matchesWord(word, "spect"))
        assertTrue("Chinese meaning must match", SearchQueryHelper.matchesWord(word, "视察"))
    }

    @Test
    fun mergeProgressPreservesEarlierLearnedDateAndTakesMaxReviewCounters() {
        val local = listOf(
            WordProgress(
                wordLower = " Alpha ",
                learnedDate = "2026-12-08",
                learnedMillis = 2000L,
                lastReviewedMillis = 3000L,
                seenCount = 3,
            ),
            WordProgress(
                wordLower = "beta",
                learnedDate = "2026-12-10",
                learnedMillis = 5000L,
                lastReviewedMillis = 6000L,
                seenCount = 2,
            ),
            WordProgress(
                wordLower = "delta",
                learnedDate = null,
                learnedMillis = 0L,
                lastReviewedMillis = 1200L,
                seenCount = 1,
            ),
            WordProgress(
                wordLower = "same_day",
                learnedDate = "2026-12-09",
                learnedMillis = 4000L,
                lastReviewedMillis = 4500L,
                seenCount = 1,
            ),
        )
        val incoming = listOf(
            WordProgress(
                wordLower = "alpha",
                learnedDate = "2026-12-11",
                learnedMillis = 9000L,
                lastReviewedMillis = 10_000L,
                seenCount = 5,
            ),
            WordProgress(
                wordLower = "BETA",
                learnedDate = "2026-12-07",
                learnedMillis = 0L,
                lastReviewedMillis = 1000L,
                seenCount = 4,
            ),
            WordProgress(
                wordLower = "delta",
                learnedDate = "2026-12-09",
                learnedMillis = 2500L,
                lastReviewedMillis = 0L,
                seenCount = 2,
            ),
            WordProgress(
                wordLower = "same_day",
                learnedDate = "2026-12-09",
                learnedMillis = 1500L,
                lastReviewedMillis = 2000L,
                seenCount = 3,
            ),
            WordProgress(
                wordLower = "gamma",
                learnedDate = "2026-12-11",
                learnedMillis = 1500L,
                lastReviewedMillis = 0L,
                seenCount = 1,
            ),
        )

        val merged = BackupMerger.mergeProgress(local, incoming).associateBy { it.wordLower }
        assertEquals("2026-12-08", merged["alpha"]?.learnedDate)
        assertEquals(2000L, merged["alpha"]?.learnedMillis)
        assertEquals(10_000L, merged["alpha"]?.lastReviewedMillis)
        assertEquals(5, merged["alpha"]?.seenCount)

        assertEquals("2026-12-07", merged["beta"]?.learnedDate)
        assertEquals(0L, merged["beta"]?.learnedMillis)
        assertEquals(6000L, merged["beta"]?.lastReviewedMillis)
        assertEquals(4, merged["beta"]?.seenCount)

        assertEquals("2026-12-09", merged["delta"]?.learnedDate)
        assertEquals(2500L, merged["delta"]?.learnedMillis)
        assertEquals(1200L, merged["delta"]?.lastReviewedMillis)
        assertEquals(2, merged["delta"]?.seenCount)

        assertEquals("2026-12-09", merged["same_day"]?.learnedDate)
        assertEquals(1500L, merged["same_day"]?.learnedMillis)
        assertEquals(4500L, merged["same_day"]?.lastReviewedMillis)
        assertEquals(3, merged["same_day"]?.seenCount)

        assertEquals("2026-12-11", merged["gamma"]?.learnedDate)
    }

    @Test
    fun mergeDailyStatsTakesMaxOfAllStudyCounters() {
        val mergedDaily = BackupMerger.mergeDailyStats(
            local = listOf(
                DailyStat("2026-12-10", learnedCount = 6, reviewedCount = 12, studySeconds = 300, shownCount = 50),
            ),
            incoming = listOf(
                DailyStat("2026-12-09", learnedCount = 3, reviewedCount = 4, studySeconds = 120, shownCount = 20),
                DailyStat("2026-12-10", learnedCount = 9, reviewedCount = 8, studySeconds = 540, shownCount = 30),
            ),
        )
        assertEquals(2, mergedDaily.size)
        assertEquals("2026-12-09", mergedDaily[0].dateKey)
        assertEquals("2026-12-10", mergedDaily[1].dateKey)
        assertEquals(50, mergedDaily[1].shownCount)
        assertEquals(9, mergedDaily[1].learnedCount)
        assertEquals(12, mergedDaily[1].reviewedCount)
        assertEquals(540, mergedDaily[1].studySeconds)
    }

    @Test
    fun mergeWordbooksEnsuresDefaultVocabAndUnionsEntriesWithoutDuplicates() {
        val local = listOf(
            WordbookBackupItem(
                id = WordbookIds.DEFAULT_VOCAB,
                name = WordbookIds.DEFAULT_VOCAB_NAME,
                isDefault = true,
                entries = listOf(
                    WordbookBackupEntry("alpha", addedMillis = 100L),
                    WordbookBackupEntry("beta", addedMillis = 500L),
                ),
            ),
            WordbookBackupItem(
                id = "wb_1",
                name = "高频错词",
                isDefault = false,
                createdMillis = 1000L,
                entries = listOf(WordbookBackupEntry("gamma", addedMillis = 200L)),
            ),
            WordbookBackupItem(
                id = "wb_2",
                name = "阅读词汇",
                isDefault = false,
                createdMillis = 1100L,
                entries = listOf(WordbookBackupEntry("delta", addedMillis = 300L)),
            ),
        )
        val incoming = listOf(
            WordbookBackupItem(
                id = WordbookIds.DEFAULT_VOCAB,
                name = WordbookIds.DEFAULT_VOCAB_NAME,
                isDefault = true,
                entries = listOf(
                    WordbookBackupEntry(" ALPHA ", addedMillis = 400L),
                    WordbookBackupEntry("beta", addedMillis = 200L),
                    WordbookBackupEntry("epsilon", addedMillis = 600L),
                ),
            ),
            WordbookBackupItem(
                id = "wb_1",
                name = "高频错词",
                isDefault = false,
                createdMillis = 900L,
                entries = listOf(
                    WordbookBackupEntry("Gamma", addedMillis = 350L),
                    WordbookBackupEntry("zeta", addedMillis = 450L),
                ),
            ),
            WordbookBackupItem(
                id = "wb_remote_id",
                name = " 阅读词汇 ",
                isDefault = false,
                createdMillis = 1500L,
                entries = listOf(
                    WordbookBackupEntry("delta", addedMillis = 100L),
                    WordbookBackupEntry("eta", addedMillis = 700L),
                ),
            ),
            WordbookBackupItem(
                id = "wb_3",
                name = "听力专项",
                isDefault = false,
                createdMillis = 2000L,
                entries = listOf(WordbookBackupEntry("theta", addedMillis = 800L)),
            ),
        )

        val merged = BackupMerger.mergeWordbooks(local, incoming)
        assertEquals(4, merged.size)

        val defaultBook = merged.first { it.id == WordbookIds.DEFAULT_VOCAB }
        assertTrue(defaultBook.isDefault)
        assertEquals(
            mapOf("alpha" to 400L, "beta" to 500L, "epsilon" to 600L),
            defaultBook.entries.associate { it.wordLower to it.addedMillis },
        )

        val wb1 = merged.first { it.id == "wb_1" }
        assertEquals(
            mapOf("gamma" to 350L, "zeta" to 450L),
            wb1.entries.associate { it.wordLower to it.addedMillis },
        )

        val wb2 = merged.first { it.name == "阅读词汇" }
        assertEquals("wb_2", wb2.id)
        assertEquals(
            mapOf("delta" to 300L, "eta" to 700L),
            wb2.entries.associate { it.wordLower to it.addedMillis },
        )

        val wb3 = merged.first { it.id == "wb_3" }
        assertEquals("听力专项", wb3.name)
        assertEquals(listOf(WordbookBackupEntry("theta", 800L)), wb3.entries)

        // 即使标识两端有空格且默认标记为假，仍应归入默认生词本。
        val paddedDefault = BackupMerger.mergeWordbooks(
            local = emptyList(),
            incoming = listOf(
                WordbookBackupItem(
                    id = "  ${WordbookIds.DEFAULT_VOCAB}  ",
                    name = "ignored_custom_name",
                    isDefault = false,
                    entries = listOf(WordbookBackupEntry("iota", addedMillis = 900L)),
                ),
            ),
        )
        assertEquals(1, paddedDefault.size)
        assertEquals(WordbookIds.DEFAULT_VOCAB, paddedDefault[0].id)
        assertTrue(paddedDefault[0].isDefault)
        assertEquals(listOf(WordbookBackupEntry("iota", 900L)), paddedDefault[0].entries)

        // 两侧都没有记录时也应保留默认生词本。
        val emptyMerged = BackupMerger.mergeWordbooks(emptyList(), emptyList())
        assertEquals(1, emptyMerged.size)
        assertEquals(WordbookIds.DEFAULT_VOCAB, emptyMerged[0].id)
        assertTrue(emptyMerged[0].isDefault)
        assertNull(emptyMerged[0].entries.firstOrNull())
    }
}
