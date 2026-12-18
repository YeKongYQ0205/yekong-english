package io.github.wordbar.data

import io.github.wordbar.data.user.WordProgressEntity
import io.github.wordbar.model.DailyStat
import io.github.wordbar.model.WordProgress
import io.github.wordbar.model.WordbookIds
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// 同时检查返回值和词库访问次数，避免轻量统计意外加载整本书的释义。
class RoomWordRepositoryTest {

    @Test
    fun startingAnotherSessionReusesOnlyTheReadOnlyBookOrder() = runTest {
        val catalog = InMemoryCatalogDao()
        val repo = RoomWordRepository(catalog, InMemoryUserDao())
        val pool = repo.loadDictPool("CET4")
        pool.orderedIds.reverse()
        repo.markWordLearned("inspect", dictKey = "CET4")
        val next = repo.loadDictPool("CET4")
        assertEquals(listOf(1L, 2L), next.orderedIds.toList())
        assertTrue(next.progressById[1L]?.isLearned == true)
        assertEquals(1, catalog.orderReads)

        val custom = "custom_swap"
        val words = repo.getWordsForDict("CET4")
        repo.saveCustomBook(custom, "One", words)
        assertEquals(2, repo.loadDictPool(custom).orderedIds.size)
        repo.saveCustomBook(custom, "Two", words.takeLast(1))
        val only = repo.loadDictPool(custom).orderedIds.single()
        assertEquals("vivid", repo.getWordById(only)?.wordLower)
    }

    @Test
    fun commonPrefixSkipsFullSearchAndStillPutsImportedExactMatchFirst() = runTest {
        val template = InMemoryCatalogDao.defaultWords().first()
        val words = listOf("prevent", "prefix", "prevent", "prepare", "present").mapIndexed { i, text ->
            template.copy(id = i + 1L, word = text, wordLower = text, seqIndex = i)
        }
        val catalog = InMemoryCatalogDao(words = words)
        val repo = RoomWordRepository(catalog, InMemoryUserDao())
        val exact = repo.getWordById(1)!!.copy(word = "Pre", wordLower = "pre")
        repo.saveCustomBook("custom_pre", "Pre", listOf(exact))

        assertEquals(listOf("Pre", "prevent", "prefix"), repo.searchWords(" PRE ", limit = 3).map { it.word })
        assertEquals(0, catalog.fullSearches)
        assertEquals(listOf("prevent", "prefix", "prepare"), repo.searchWords("pre", "CET4", 3).map { it.word })
        assertEquals(listOf("Pre"), repo.searchWords("pre", "custom_pre", 3).map { it.word })
    }

    @Test
    fun enoughSpellingMatchesDoNotScanDefinitionsForLongerQueries() = runTest {
        val template = InMemoryCatalogDao.defaultWords().first()
        val words = listOf("network", "housework", "worker", "work").mapIndexed { index, key ->
            template.copy(id = index + 1L, seqIndex = index, word = key, wordLower = key)
        }
        val catalog = InMemoryCatalogDao(words = words)
        val repo = RoomWordRepository(catalog, InMemoryUserDao())
        assertEquals(listOf("work", "worker", "network"), repo.searchWords("WORK", "CET4", 3).map { it.word })
        assertEquals(0, catalog.fullSearches)
    }

    @Test
    fun sparsePrefixesFallBackToSubstringsAndRealMeanings() = runTest {
        val base = InMemoryCatalogDao.defaultWords().first()
        val words = listOf("other", "inspect", "special", "special", "spectacular").mapIndexed { index, key ->
            base.copy(id = index + 1L, seqIndex = index, word = key, wordLower = key,
                transJson = if (index == 0) """[{"tran":"SPEC"}]""" else "[]")
        }
        val catalog = InMemoryCatalogDao(words = words)
        val repo = RoomWordRepository(catalog, InMemoryUserDao())
        assertEquals(emptyList<String>(), repo.searchWords("spec", limit = 0).map { it.word })
        assertEquals(0, catalog.fullSearches)
        val result = repo.searchWords("Spec", limit = 4)
        assertEquals(listOf("special", "spectacular", "inspect", "other"), result.map { it.word })
        assertEquals(3L, result.first().id)
    }

    @Test
    fun aFewBatchesOfLearnedWordsDoNotLoadTheWholeDictionary() = runTest {
        val catalog = InMemoryCatalogDao()
        val user = InMemoryUserDao()
        val repo = RoomWordRepository(catalog, user)
        val words = (1..1000).map { "missing$it" } + "inspect"
        user.upsertProgressBatch(words.map { WordProgressEntity(it, "2026-12-10") })
        assertEquals(1, repo.observeLearnedWordCount().first())
        assertEquals(0, catalog.fullVocabularyReads)
    }

    @Test
    fun largeLearnedListsReuseCatalogMembershipButRefreshImportedWords() = runTest {
        val template = InMemoryCatalogDao.defaultWords().first()
        val catalog = InMemoryCatalogDao(words = (1..2500).map { template.copy(id = it.toLong(), wordLower = "word$it") })
        val user = InMemoryUserDao()
        val repo = RoomWordRepository(catalog, user)
        val custom = repo.getWordById(1)!!.copy(word = "extra", wordLower = "extra")
        repo.saveCustomBook("custom_extra", "Extra", listOf(custom))
        val date = "2026-12-10"
        user.upsertProgressBatch((1..2500).map { WordProgressEntity("word$it", date) } +
            listOf(WordProgressEntity("extra", date), WordProgressEntity("missing", date)))
        assertEquals(2501, repo.observeLearnedWordCount().first())
        val firstReads = catalog.membershipQueries
        repo.deleteCustomBook("custom_extra")
        assertEquals(2500, repo.getLearnedDateCounts().single().count)
        assertEquals(firstReads, catalog.membershipQueries)
        assertEquals(1, catalog.fullVocabularyReads)
    }

    @Test
    fun pickerOnlyReadsSpellingsForBooksWithLearnedWords() = runTest {
        val catalog = InMemoryCatalogDao()
        val user = InMemoryUserDao()
        val repo = RoomWordRepository(catalog, user)
        val word = repo.getWordById(1)!!
        repo.saveCustomBook("custom_double", "Double", listOf(word, word))
        repo.recordWordReviewed("inspect", dictKey = "CET4")
        assertEquals(listOf(0, 0), repo.getAllDicts().map { it.learnedCount })
        assertEquals(0, catalog.wordLowersQueries + user.customLowersQueries)

        repo.markWordLearned("inspect", dictKey = "custom_double")
        assertEquals(listOf(0, 2), repo.getAllDicts().map { it.learnedCount })
        assertEquals(0, catalog.wordLowersQueries)
    }

    @Test
    fun exportUsesOneSnapshotOfWordbookEntriesIncludingMissingWords() = runTest {
        val user = InMemoryUserDao()
        val repo = RoomWordRepository(InMemoryCatalogDao(), user)
        repo.toggleDefaultFavorite("inspect", 1)
        repo.toggleDefaultFavorite("orphan", 2)
        val (books, entries) = repo.getAllWordbookExportData()
        assertEquals(1, books.single().wordCount)
        assertEquals(listOf("orphan" to 2L, "inspect" to 1L), entries[WordbookIds.DEFAULT_VOCAB])
        assertEquals(1, user.wordbookEntryReads)
    }

    @Test fun reviewingAndListeningAfterRestoringLargeCountsNeverWrapsToNegative() = runTest {
        val repo = RoomWordRepository(InMemoryCatalogDao(), InMemoryUserDao())
        val day = "2026-12-14"
        repo.restoreLearningData(
            listOf(WordProgress("inspect", day, seenCount = Int.MAX_VALUE)),
            listOf(DailyStat(day, reviewedCount = Int.MAX_VALUE, studySeconds = Int.MAX_VALUE - 1, shownCount = Int.MAX_VALUE)),
            RestoreMode.OVERWRITE,
        )
        repo.recordWordReviewed("inspect", dateKey = day)
        repo.addStudySeconds(5, day)
        assertEquals(Int.MAX_VALUE, repo.getProgress("inspect")?.seenCount)
        val stats = repo.getTodayDailyStat(day)!!
        assertEquals(Int.MAX_VALUE, stats.reviewedCount)
        assertEquals(Int.MAX_VALUE, stats.shownCount)
        assertEquals(Int.MAX_VALUE, stats.studySeconds)
    }

    @Test
    fun countingLearnedWordsChecksMembershipWithoutLoadingDefinitions() = runTest {
        val catalog = InMemoryCatalogDao()
        val user = InMemoryUserDao()
        val repo = RoomWordRepository(catalog, user)
        val custom = repo.getWordById(1)!!.copy(word = "sea", wordLower = "sea")
        repo.saveCustomBook("custom_sea", "Sea", listOf(custom))
        listOf("sea", "inspect", "missing").forEach { repo.markWordLearned(it) }
        assertEquals(2, repo.getStatsSummary().totalLearnedWords)
        assertEquals(2, repo.getLearnedDateCounts().sumOf { it.count })
        assertEquals(0, catalog.batchWordReads + user.batchWordReads)
        assertEquals(0, user.progressScans)
    }

    @Test
    fun progressUpdatesWithoutRereadingHistoryAndSurvivesBookChanges() = runTest {
        val user = InMemoryUserDao()
        val repo = RoomWordRepository(InMemoryCatalogDao(), user)
        val words = repo.getWordsForDict("CET4")
        repo.saveCustomBook("custom_test", "Test", words)
        suspend fun active() = repo.getActiveBookProgress("custom_test")
        assertEquals(0, active().learnedCount)
        val scans = user.progressScans
        repo.markWordLearned(" INSPECT ", dictKey = "custom_test")
        repo.markWordLearned("inspect", dictKey = "custom_test")
        repo.markWordLearned("elsewhere")
        repo.recordWordReviewed("vivid")
        assertEquals(1, active().learnedCount)
        assertEquals(scans, user.progressScans)
        repo.renameCustomBook("custom_test", "Renamed")
        assertEquals("Renamed", active().dictName)
        repo.saveCustomBook("custom_test", "Replacement", words.takeLast(1))
        assertEquals(0, active().learnedCount)
        repo.restoreLearningData(listOf(WordProgress("vivid", "2026-01-01")), emptyList(), RestoreMode.OVERWRITE)
        assertEquals(0, active().learnedCount)
        repo.assignLegacy("custom_test")
        assertEquals(1, active().learnedCount)
        repo.resetAllLearningData()
        assertEquals(0, active().learnedCount)
        repo.deleteCustomBook("custom_test")
        assertEquals("CET4", active().dictKey)
    }

    @Test
    fun getAllDictsCachesReadOnlyCatalogWordLowersAcrossCalls() = runTest {
        val catalogDao = InMemoryCatalogDao()
        val userDao = InMemoryUserDao()
        val repo = RoomWordRepository(catalogDao, userDao)

        repo.markWordLearned("inspect", dateKey = "2026-12-10", nowMillis = 1000L, dictKey = "CET4")

        val first = repo.getAllDicts()
        assertEquals(1, first.size)
        assertEquals(1, first[0].learnedCount)
        assertEquals(1, first[0].unlearnedCount)
        assertEquals(1, catalogDao.wordLowersQueries)

        val second = repo.getAllDicts()
        assertEquals(1, second.size)
        assertEquals("Catalog lowers must be cached instead of re-querying SQLite", 1, catalogDao.wordLowersQueries)
    }

    @Test
    fun toggleDefaultFavoriteUpdatesDefaultVocabWithoutMutatingProgressOrDailyStats() = runTest {
        val repo = RoomWordRepository(InMemoryCatalogDao(), InMemoryUserDao())

        val favOn = repo.toggleDefaultFavorite("inspect", nowMillis = 1000L)
        assertTrue(favOn)
        assertTrue(repo.isWordInDefaultVocab("inspect"))
        assertNull(repo.getProgress("inspect"))
        assertTrue(repo.getAllDailyStats().isEmpty())

        val favOff = repo.toggleDefaultFavorite("inspect", nowMillis = 2000L)
        assertFalse(favOff)
        assertFalse(repo.isWordInDefaultVocab("inspect"))
        assertTrue(repo.getAllDailyStats().isEmpty())
    }

    @Test
    fun searchWordsFiltersOutJsonKeyFalsePositives() = runTest {
        val repo = RoomWordRepository(InMemoryCatalogDao(), InMemoryUserDao())

        val posHits = repo.searchWords("pos")
        assertTrue("Searching JSON key 'pos' must not return words whose trans_json only has {\"pos\":...}", posHits.isEmpty())

        val substrHits = repo.searchWords("spect")
        assertEquals(listOf("inspect"), substrHits.map { it.wordLower })

        val cnHits = repo.searchWords("生")
        assertEquals(listOf("vivid"), cnHits.map { it.wordLower })
    }

    @Test
    fun repositoryClampsNegativeMillisAndGuardsBlankDateKeys() = runTest {
        val repo = RoomWordRepository(InMemoryCatalogDao(), InMemoryUserDao())

        val learned = repo.markWordLearned("inspect", dateKey = "   ", nowMillis = -500L)
        assertEquals(0L, learned.learnedMillis)
        assertFalse(learned.learnedDate.isNullOrBlank())

        val reviewed = repo.recordWordReviewed("inspect", dateKey = "", nowMillis = -120L)
        assertEquals(0L, reviewed.lastReviewedMillis)
        assertEquals(0L, reviewed.learnedMillis)

        val beforeStats = repo.getAllDailyStats()
        repo.addStudySeconds(60, dateKey = "   ")
        assertEquals(beforeStats, repo.getAllDailyStats())
        assertNull(repo.getTodayDailyStat("   "))

        repo.restoreLearningData(
            progress = listOf(
                WordProgress(
                    wordLower = "vivid",
                    learnedDate = "2026-12-10",
                    learnedMillis = -999L,
                    lastReviewedMillis = -50L,
                    seenCount = -3,
                ),
            ),
            dailyStats = listOf(
                DailyStat(dateKey = "   ", learnedCount = 10),
                DailyStat(dateKey = "2026-12-10", learnedCount = 2, reviewedCount = 1, studySeconds = 60, shownCount = 3),
            ),
            mode = RestoreMode.OVERWRITE,
        )
        val restored = repo.getProgress("vivid")
        assertNotNull(restored)
        assertEquals(0L, restored?.learnedMillis)
        assertEquals(0L, restored?.lastReviewedMillis)
        assertEquals(0, restored?.seenCount)
        assertEquals(listOf("2026-12-10"), repo.getAllDailyStats().map { it.dateKey })
    }

    @Test
    fun restoreLearningDataSupportsMergeAndOverwriteModes() = runTest {
        val repo = RoomWordRepository(InMemoryCatalogDao(), InMemoryUserDao())
        repo.markWordLearned("inspect", dateKey = "2026-12-10", nowMillis = 5000L)
        repo.addStudySeconds(90, dateKey = "2026-12-10")

        // 合并保留 inspect 的原进度，加入 vivid 和生词本记录，每日各项统计取较大值。
        repo.restoreLearningData(
            backup = FullBackupData(
                progress = listOf(
                    WordProgress(wordLower = "inspect", learnedDate = null, lastReviewedMillis = 1000L, seenCount = 1),
                    WordProgress(
                        wordLower = "vivid",
                        learnedDate = "2026-12-09",
                        learnedMillis = 2000L,
                        seenCount = 2,
                    ),
                ),
                dailyStats = listOf(
                    DailyStat(
                        dateKey = "2026-12-10",
                        learnedCount = 9,
                        reviewedCount = 4,
                        studySeconds = 240,
                        shownCount = 15,
                    ),
                ),
                wordbooks = listOf(
                    WordbookBackupItem(
                        id = WordbookIds.DEFAULT_VOCAB,
                        name = WordbookIds.DEFAULT_VOCAB_NAME,
                        isDefault = true,
                        entries = listOf(WordbookBackupEntry("vivid", addedMillis = 2000L)),
                    ),
                ),
                isLegacyWordbookFormat = false,
            ),
            mode = RestoreMode.MERGE_LATEST,
        )
        assertEquals("2026-12-10", repo.getProgress("inspect")?.learnedDate)
        assertEquals("2026-12-09", repo.getProgress("vivid")?.learnedDate)
        assertTrue(repo.isWordInDefaultVocab("vivid"))
        val mergedDay = repo.getAllDailyStats().associateBy { it.dateKey }["2026-12-10"]
        assertEquals(15, mergedDay?.shownCount)
        assertEquals(9, mergedDay?.learnedCount)
        assertEquals(4, mergedDay?.reviewedCount)
        assertEquals(240, mergedDay?.studySeconds)

        // 覆盖时替换进度和每日统计，保留默认生词本。
        repo.restoreLearningData(
            progress = listOf(
                WordProgress(wordLower = "vivid", learnedDate = null, lastReviewedMillis = 3000L, seenCount = 1),
            ),
            dailyStats = listOf(
                DailyStat(dateKey = "2026-12-10", learnedCount = 1, reviewedCount = 2, studySeconds = 60, shownCount = 5),
            ),
            mode = RestoreMode.OVERWRITE,
        )
        assertNull(repo.getProgress("inspect"))
        assertNull(repo.getProgress("vivid")?.learnedDate)
        assertEquals(3000L, repo.getProgress("vivid")?.lastReviewedMillis)
        assertEquals(5, repo.getTodayDailyStat("2026-12-10")?.shownCount)
        assertTrue(repo.getAllWordbooks().any { it.id == WordbookIds.DEFAULT_VOCAB })
    }

    @Test
    fun overwriteRestoreDistinguishesLegacyPreservationFromV3Replacement() = runTest {
        val repo = RoomWordRepository(InMemoryCatalogDao(), InMemoryUserDao())
        repo.markWordLearned("inspect", dateKey = "2026-12-01", nowMillis = 1000L)
        repo.toggleDefaultFavorite("oldfav", nowMillis = 1500L)
        val existingCustom = repo.createWordbook("已有词本", nowMillis = 2000L)
        repo.addWordToWordbook(existingCustom.id, "vivid", nowMillis = 2500L)

        // 旧版覆盖恢复替换进度、每日统计和默认生词本成员，保留已有自建单词本。
        val legacyJson = """
            {
              "version": 2,
              "exportedAtMillis": 1700000005000,
              "progress": [
                { "wordLower": "vivid", "mastery": "KNOWN", "isFavorite": false, "seenCount": 2, "lastUpdatedMillis": 1700000000000 },
                { "wordLower": "inspect", "mastery": "NEW", "isFavorite": true, "seenCount": 1, "lastUpdatedMillis": 1700000001000 }
              ],
              "dailyStats": [
                { "dateKey": "2026-12-10", "shownCount": 18, "markedCount": 4 }
              ]
            }
        """.trimIndent()
        val legacyParsed = DictImporterExporter.parseFullBackupJson(legacyJson)
        assertTrue(legacyParsed.isLegacyWordbookFormat)
        repo.restoreLearningData(legacyParsed, RestoreMode.OVERWRITE)

        assertNull("Old learned word should be cleared by OVERWRITE", repo.getProgress("inspect"))
        assertEquals(2, repo.getProgress("vivid")?.seenCount)
        assertFalse("Old default_vocab entry should be replaced", repo.isWordInDefaultVocab("oldfav"))
        assertTrue("Legacy favorite should be restored into default_vocab", repo.isWordInDefaultVocab("inspect"))
        assertTrue(
            "Existing v2 custom wordbook must survive legacy OVERWRITE",
            repo.getAllWordbooks().any { it.id == existingCustom.id && it.name == "已有词本" },
        )
        assertEquals(listOf("vivid"), repo.getWordsInWordbook(existingCustom.id).map { it.wordLower })

        // 第 3 版覆盖恢复用备份中的单词本替换全部自建单词本。
        val v3Json = DictImporterExporter.exportFullBackupJson(
            progress = listOf(
                WordProgress(
                    wordLower = "inspect",
                    learnedDate = "2026-12-11",
                    learnedMillis = 9000L,
                    lastReviewedMillis = 9500L,
                    seenCount = 3,
                ),
            ),
            dailyStats = listOf(
                DailyStat(dateKey = "2026-12-11", learnedCount = 1, reviewedCount = 2, studySeconds = 120, shownCount = 5),
            ),
            wordbooks = listOf(
                WordbookBackupItem(
                    id = WordbookIds.DEFAULT_VOCAB,
                    name = WordbookIds.DEFAULT_VOCAB_NAME,
                    isDefault = true,
                    entries = listOf(WordbookBackupEntry("vivid", addedMillis = 8000L)),
                ),
                WordbookBackupItem(
                    id = "wb_v3_custom",
                    name = "V3新词本",
                    isDefault = false,
                    createdMillis = 8100L,
                    entries = listOf(WordbookBackupEntry("inspect", addedMillis = 8200L)),
                ),
            ),
            nowMillis = 10_000L,
        )
        val v3Parsed = DictImporterExporter.parseFullBackupJson(v3Json)
        assertFalse(v3Parsed.isLegacyWordbookFormat)
        repo.restoreLearningData(v3Parsed, RestoreMode.OVERWRITE)

        assertNull(repo.getProgress("vivid"))
        assertEquals("2026-12-11", repo.getProgress("inspect")?.learnedDate)
        assertFalse(repo.isWordInDefaultVocab("inspect"))
        assertTrue(repo.isWordInDefaultVocab("vivid"))
        val booksAfterV3 = repo.getAllWordbooks()
        assertFalse("Old custom wordbook must be replaced by v3 OVERWRITE", booksAfterV3.any { it.id == existingCustom.id })
        assertTrue(booksAfterV3.any { it.id == "wb_v3_custom" && it.name == "V3新词本" })
        assertEquals(listOf("inspect"), repo.getWordsInWordbook("wb_v3_custom").map { it.wordLower })

        // 导出后按最新记录合并，应保留两边的自建单词本。
        val (exportedBooks, exportedEntries) = repo.getAllWordbookExportData()
        val exportedJson = DictImporterExporter.exportFullBackupJson(
            progress = repo.getAllProgress(),
            dailyStats = repo.getAllDailyStats(),
            wordbooks = DictImporterExporter.buildWordbookBackupItems(exportedBooks, exportedEntries),
            nowMillis = 11_000L,
        )
        val otherRepo = RoomWordRepository(InMemoryCatalogDao(), InMemoryUserDao())
        otherRepo.toggleDefaultFavorite("inspect", nowMillis = 100L)
        val mergedBook = otherRepo.createWordbook("V3新词本", nowMillis = 9000L)
        otherRepo.addWordToWordbook(mergedBook.id, "vivid", nowMillis = 9100L)
        otherRepo.restoreLearningData(DictImporterExporter.parseFullBackupJson(exportedJson), RestoreMode.MERGE_LATEST)

        assertTrue(otherRepo.isWordInDefaultVocab("inspect"))
        assertTrue(otherRepo.isWordInDefaultVocab("vivid"))
        assertEquals(
            setOf("inspect", "vivid"),
            otherRepo.getWordsInWordbook(mergedBook.id).map { it.wordLower }.toSet(),
        )
    }
}
