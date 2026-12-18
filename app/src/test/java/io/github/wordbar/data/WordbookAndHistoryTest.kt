package io.github.wordbar.data

import io.github.wordbar.data.catalog.CatalogWordEntity
import io.github.wordbar.data.catalog.DictBookEntity
import io.github.wordbar.model.DateWordCount
import io.github.wordbar.model.StatsSummary
import io.github.wordbar.model.TransItem
import io.github.wordbar.model.WordEntry
import io.github.wordbar.model.WordProgress
import io.github.wordbar.model.WordbookHeader
import io.github.wordbar.model.WordbookIds
import io.github.wordbar.model.WordbookMeta
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// 收藏关系与是否已学独立，清空进度不能删除用户建的词本。
class WordbookAndHistoryTest {

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun wordbookTitleTracksRenamesWithoutCountingAnyEntries() = runTest {
        val catalog = InMemoryCatalogDao()
        val repo = RoomWordRepository(catalog, InMemoryUserDao())
        repo.toggleDefaultFavorite("inspect")
        val book = repo.createWordbook("Practice")
        var header: WordbookHeader? = null
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            repo.observeWordbookHeader(book.id).collect { header = it }
        }
        assertEquals(WordbookHeader("Practice", false), header)
        repo.renameWordbook(book.id, "Review")
        assertEquals(WordbookHeader("Review", false), header)
        repo.deleteWordbook(book.id)
        assertNull(header)
        assertEquals(0, catalog.membershipQueries)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun countingWordbooksDoesNotLoadTheirContents() = runTest {
        val catalog = InMemoryCatalogDao()
        val repo = RoomWordRepository(catalog, InMemoryUserDao())
        var count = 0
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            repo.observeWordbookCount().collect { count = it }
        }
        assertEquals(1, count)
        repo.toggleDefaultFavorite("inspect")
        val book = repo.createWordbook("Practice")
        repo.addWordToWordbook(book.id, "vivid")
        assertEquals(2, count)
        repo.deleteWordbook(book.id)
        assertEquals(1, count)
        assertEquals(0, catalog.membershipQueries)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun addingToAnotherWordbookDoesNotReloadTheOpenBooksDefinitions() = runTest {
        val catalog = InMemoryCatalogDao()
        val repo = RoomWordRepository(catalog, InMemoryUserDao())
        val other = repo.createWordbook("Other")
        repo.toggleDefaultFavorite("inspect")
        var words = emptyList<WordEntry>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            repo.observeWordsInWordbook(WordbookIds.DEFAULT_VOCAB).collect { words = it }
        }
        assertEquals("inspect", words.single().wordLower)
        val reads = catalog.batchWordReads
        repo.addWordToWordbook(other.id, "vivid")
        assertEquals(reads, catalog.batchWordReads)
        repo.toggleDefaultFavorite("vivid")
        assertEquals(setOf("inspect", "vivid"), words.map { it.wordLower }.toSet())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun activeListFilterTracksSpellingsEvenWhenTheCountStaysTheSame() = runTest {
        val repo = RoomWordRepository(InMemoryCatalogDao(), InMemoryUserDao())
        val date = "2026-12-11"
        var learned = emptySet<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            repo.observeBookLearnedLowers("CET4").collect { learned = it }
        }
        repo.markWordLearned("inspect", date, 1, "CET6")
        repo.recordWordReviewed("vivid", date, 2, "CET4")
        assertTrue(learned.isEmpty())
        repo.markWordLearned("inspect", date, 3, "CET4")
        assertEquals(setOf("inspect"), learned)
        val replacement = listOf(WordProgress("vivid", date, 4))
        repo.restoreLearningData(replacement, emptyList(), RestoreMode.OVERWRITE,
            learning = BookLearning(progress = mapOf("CET4" to replacement)))
        assertEquals(setOf("vivid"), learned)
        repo.resetAllLearningData()
        assertTrue(learned.isEmpty())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun reviewsDoNotRepeatDictionaryLookupsForUnchangedLearnedLists() = runTest {
        val catalog = InMemoryCatalogDao()
        val repo = RoomWordRepository(catalog, InMemoryUserDao())
        val date = "2026-12-11"
        repo.markWordLearned("inspect", date)
        var all = 0
        var recent = 0
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            repo.observeLearnedWordCount().collect { all = it }
        }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            repo.observeRecentLearnedCount(setOf(date)).collect { recent = it }
        }
        assertEquals(1 to 1, all to recent)
        val initialQueries = catalog.membershipQueries
        repo.recordLearnedWordReviewed("inspect", date)
        repo.recordWordReviewed("vivid", date)
        assertEquals(initialQueries, catalog.membershipQueries)
        repo.markWordLearned("vivid", "2026-12-10")
        assertEquals(2 to 1, all to recent)
        assertEquals(initialQueries + 1, catalog.membershipQueries)
    }

    @Test
    fun largeDateSelectionsKeepTheGlobalOrderAndExcludeMissingSpellings() = runTest {
        val repo = RoomWordRepository(InMemoryCatalogDao(), InMemoryUserDao())
        val dates = (0L..1000L).map { java.time.LocalDate.of(2023, 1, 1).plusDays(it).toString() }.toSet()
        repo.markWordLearned("inspect", dates.first(), 500)
        repo.markWordLearned("vivid", dates.last(), 100)
        repo.markWordLearned("missing", "2023-01-02", 500)

        assertEquals(0, repo.observeRecentLearnedCount(emptySet()).first())
        assertEquals(2, repo.observeRecentLearnedCount(dates).first())
        assertEquals(listOf("vivid", "inspect"), repo.getLearnedWordsByDates(dates).map { it.second.wordLower })
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun studyTimerRefreshesSummaryWithoutRecheckingTheDictionary() = runTest {
        val catalog = InMemoryCatalogDao()
        val repo = RoomWordRepository(catalog, InMemoryUserDao())
        repo.markWordLearned("inspect")
        var latest: StatsSummary? = null
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            repo.observeStatsSummary().collect { latest = it }
        }
        assertEquals(1, latest?.totalLearnedWords)
        val initialQueries = catalog.membershipQueries
        repo.addStudySeconds(3)
        repo.addStudySeconds(5)
        assertEquals(8, latest?.totalStudySeconds)
        assertEquals(initialQueries, catalog.membershipQueries)
        repo.markWordLearned("vivid")
        assertEquals(2, latest?.totalLearnedWords)
        repo.resetAllLearningData()
        assertEquals(0, latest?.totalLearnedWords)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun activeBookObserverTracksLearningRestoreAndResetAcrossBookSwitches() = runTest {
        val repo = RoomWordRepository(InMemoryCatalogDao(), InMemoryUserDao())
        val counts = mutableListOf<Int>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            repo.observeActiveBookProgress("CET4").collect { counts.add(it.learnedCount) }
        }
        assertEquals(0, counts.last())
        repo.saveCustomBook("custom_other", "Other", repo.getWordsForDict("CET4").take(1))
        repo.loadDictPool("custom_other")
        repo.markWordLearned("inspect", dictKey = "custom_other")
        assertEquals(0, counts.last())
        repo.markWordLearned("inspect", dictKey = "CET4")
        assertEquals(1, counts.last())
        repo.restoreLearningData(listOf(WordProgress("vivid", "2026-12-01")), emptyList(), RestoreMode.MERGE_LATEST)
        assertEquals(1, counts.last())
        repo.assignLegacy("CET4")
        assertEquals(2, counts.last())
        repo.resetAllLearningData()
        assertEquals(0, counts.last())
    }

    @Test
    fun toggleDefaultFavoriteDoesNotSetLearnedDateOrIncrementLearnedStats() = runTest {
        val repo = RoomWordRepository(InMemoryCatalogDao(), InMemoryUserDao())

        val added = repo.toggleDefaultFavorite("inspect", nowMillis = 1000L)
        assertTrue(added)
        assertTrue(repo.isWordInDefaultVocab("inspect"))
        assertNull(repo.getProgress("inspect"))
        assertTrue(repo.getAllProgress().isEmpty())
        assertTrue(repo.getAllDailyStats().isEmpty())
        assertTrue(repo.getLearnedDateCounts().isEmpty())
        assertTrue(repo.getLearnedWordsByDates(setOf("2026-12-11")).isEmpty())
        assertEquals(listOf("inspect"), repo.getWordsInWordbook(WordbookIds.DEFAULT_VOCAB).map { it.wordLower })

        val removed = repo.toggleDefaultFavorite("inspect", nowMillis = 2000L)
        assertFalse(removed)
        assertFalse(repo.isWordInDefaultVocab("inspect"))
        assertTrue(repo.getWordsInWordbook(WordbookIds.DEFAULT_VOCAB).isEmpty())
        assertTrue(repo.getAllDailyStats().isEmpty())
    }

    @Test
    fun markWordLearnedIsIdempotentAndReviewPreservesLearnedDate() = runTest {
        val repo = RoomWordRepository(InMemoryCatalogDao(), InMemoryUserDao())

        val first = repo.markWordLearned("inspect", dateKey = "2026-12-10", nowMillis = 1000L)
        assertEquals("2026-12-10", first.learnedDate)
        assertEquals(1000L, first.learnedMillis)
        assertEquals(1, first.seenCount)

        val day1AfterFirst = repo.getAllDailyStats().associateBy { it.dateKey }["2026-12-10"]
        assertEquals(1, day1AfterFirst?.learnedCount)
        assertEquals(1, day1AfterFirst?.shownCount)
        assertEquals(0, day1AfterFirst?.reviewedCount)

        // 跨日再次标记已学，原学习日期和时间戳保持不变，新增数不得重复累计。
        val second = repo.markWordLearned("inspect", dateKey = "2026-12-11", nowMillis = 5000L)
        assertEquals("2026-12-10", second.learnedDate)
        assertEquals(1000L, second.learnedMillis)
        assertEquals(1, second.seenCount)

        val statsAfterRepeat = repo.getAllDailyStats().associateBy { it.dateKey }
        assertEquals(1, statsAfterRepeat["2026-12-10"]?.learnedCount)
        assertNull(statsAfterRepeat["2026-12-11"])

        // 跨日回顾只更新回顾时间、查看次数和回顾计数，保留原学习日期。
        val reviewed = repo.recordWordReviewed("inspect", dateKey = "2026-12-11", nowMillis = 9000L)
        assertEquals("2026-12-10", reviewed.learnedDate)
        assertEquals(1000L, reviewed.learnedMillis)
        assertEquals(9000L, reviewed.lastReviewedMillis)
        assertEquals(2, reviewed.seenCount)

        val statsAfterReview = repo.getAllDailyStats().associateBy { it.dateKey }
        assertEquals(1, statsAfterReview["2026-12-10"]?.learnedCount)
        assertEquals(0, statsAfterReview["2026-12-11"]?.learnedCount)
        assertEquals(1, statsAfterReview["2026-12-11"]?.reviewedCount)
        assertEquals(1, statsAfterReview["2026-12-11"]?.shownCount)

        // 回顾尚未学过的词时，首次学习日期仍为空。
        val unlearnedReview = repo.recordWordReviewed("vivid", dateKey = "2026-12-11", nowMillis = 9500L)
        assertNull(unlearnedReview.learnedDate)
        assertEquals(0L, unlearnedReview.learnedMillis)
        assertEquals(9500L, unlearnedReview.lastReviewedMillis)
        assertEquals(1, unlearnedReview.seenCount)
    }

    @Test
    fun defaultWordbookProtectedAndCustomWordbookCrudAndCascadeWork() = runTest {
        val repo = RoomWordRepository(InMemoryCatalogDao(), InMemoryUserDao())

        val initialBooks = repo.getAllWordbooks()
        assertEquals(1, initialBooks.size)
        assertEquals(WordbookIds.DEFAULT_VOCAB, initialBooks[0].id)
        assertEquals(WordbookIds.DEFAULT_VOCAB_NAME, initialBooks[0].name)
        assertTrue(initialBooks[0].isDefault)

        assertTrue(runCatching { repo.deleteWordbook(WordbookIds.DEFAULT_VOCAB) }.isFailure)
        assertTrue(runCatching { repo.renameWordbook(WordbookIds.DEFAULT_VOCAB, "重命名") }.isFailure)
        assertTrue(runCatching { repo.createWordbook("   ") }.isFailure)
        assertTrue(runCatching { repo.createWordbook(WordbookIds.DEFAULT_VOCAB_NAME) }.isFailure)

        val bookA = repo.createWordbook("高频错词", nowMillis = 100L)
        val bookB = repo.createWordbook("听力词汇", nowMillis = 200L)
        assertTrue(runCatching { repo.createWordbook("  高频错词 ") }.isFailure)
        assertTrue(runCatching { repo.renameWordbook(bookA.id, "") }.isFailure)
        assertTrue(runCatching { repo.renameWordbook(bookA.id, "听力词汇") }.isFailure)

        repo.renameWordbook(bookA.id, "核心高难词")
        val afterRename = repo.observeWordbooks().first()
        assertEquals(listOf(WordbookIds.DEFAULT_VOCAB, bookA.id, bookB.id), afterRename.map { it.id })
        assertEquals(listOf("生词本", "核心高难词", "听力词汇"), afterRename.map { it.name })

        repo.setWordbooksForWord("inspect", setOf(WordbookIds.DEFAULT_VOCAB, bookA.id, bookB.id), nowMillis = 300L)
        repo.addWordToWordbook(bookA.id, "vivid", nowMillis = 400L)
        assertEquals(setOf(WordbookIds.DEFAULT_VOCAB, bookA.id, bookB.id), repo.getWordbookIdsForWord("inspect"))
        assertEquals(setOf("inspect", "vivid"), repo.getWordsInWordbook(bookA.id).map { it.wordLower }.toSet())

        // 删除单词本 A 时只清理它的成员，默认生词本和单词本 B 保持不变。
        repo.deleteWordbook(bookA.id)
        assertEquals(listOf(WordbookIds.DEFAULT_VOCAB, bookB.id), repo.getAllWordbooks().map { it.id })
        assertEquals(setOf(WordbookIds.DEFAULT_VOCAB, bookB.id), repo.getWordbookIdsForWord("inspect"))
        assertTrue(repo.isWordInDefaultVocab("inspect"))
        assertEquals(listOf("inspect"), repo.getWordsInWordbook(bookB.id).map { it.wordLower })
    }

    @Test
    fun resetAllLearningDataClearsProgressStatsHistoryAndPreservesWordbooksAndCustomBooks() = runTest {
        val repo = RoomWordRepository(InMemoryCatalogDao(), InMemoryUserDao())
        val inspect = repo.getWordByLower("inspect")!!

        repo.markWordLearned("inspect", dateKey = "2026-12-10", nowMillis = 1000L)
        repo.addStudySeconds(180, dateKey = "2026-12-10")
        repo.recordSearchHistory(inspect, nowMillis = 2000L)
        repo.toggleDefaultFavorite("vivid", nowMillis = 3000L)
        val customWb = repo.createWordbook("考研阅读", nowMillis = 4000L)
        repo.addWordToWordbook(customWb.id, "inspect", nowMillis = 4500L)
        repo.saveCustomBook(
            dictKey = "custom_mine",
            name = "我的词库",
            words = listOf(
                WordEntry(
                    id = 0L,
                    dictKey = "custom_mine",
                    word = "serene",
                    wordLower = "serene",
                    usPhonetic = "",
                    ukPhonetic = "",
                    trans = listOf(TransItem("adj", "平静的")),
                    sentences = emptyList(),
                    exams = emptyList(),
                ),
            ),
        )

        repo.resetAllLearningData()

        assertTrue(repo.getAllProgress().isEmpty())
        assertTrue(repo.getAllDailyStats().isEmpty())
        assertTrue(repo.observeSearchHistory().first().isEmpty())

        assertEquals(listOf(WordbookIds.DEFAULT_VOCAB, customWb.id), repo.getAllWordbooks().map { it.id })
        assertTrue(repo.isWordInDefaultVocab("vivid"))
        assertEquals(listOf("inspect"), repo.getWordsInWordbook(customWb.id).map { it.wordLower })
        assertTrue(repo.getAllDicts().any { it.key == "custom_mine" })
    }

    @Test
    fun searchHistoryOrdersMostRecentDeduplicatesCapsAt50AndClears() = runTest {
        val words = (1..55).map { idx ->
            CatalogWordEntity(
                id = idx.toLong(),
                dictKey = "CET4",
                seqIndex = idx,
                word = "Word$idx",
                wordLower = "word$idx",
                usPhonetic = "",
                ukPhonetic = "",
                transJson = """[{"pos":"n","tran":"释义$idx"}]""",
            )
        }
        val repo = RoomWordRepository(
            InMemoryCatalogDao(
                books = listOf(DictBookEntity("CET4", "大学英语四级", 55, 0)),
                words = words,
            ),
            InMemoryUserDao(),
        )

        for (i in 1..55) {
            val entry = repo.getWordByLower("word$i")!!
            repo.recordSearchHistory(entry, nowMillis = i * 1000L)
        }

        val capped = repo.observeSearchHistory().first()
        assertEquals(50, capped.size)
        assertEquals("word55", capped.first().first.wordLower)
        assertEquals("word6", capped.last().first.wordLower)
        assertFalse(capped.any { it.first.wordLower == "word1" })

        // 再次搜索同一词时将记录移到顶部，不新增重复记录。
        val repeat = repo.getWordByLower("word10")!!
        repo.recordSearchHistory(repeat, nowMillis = 99_000L)
        val promoted = repo.observeSearchHistory().first()
        assertEquals(50, promoted.size)
        assertEquals("word10", promoted.first().first.wordLower)
        assertEquals(1, promoted.count { it.first.wordLower == "word10" })
        assertNotNull(promoted.first().second)

        repo.clearSearchHistory()
        assertTrue(repo.observeSearchHistory().first().isEmpty())
    }

    @Test
    fun getActiveBookWordsAlphabeticalSortsBuiltInAndCustomBooksCaseInsensitively() = runTest {
        val catalogWords = listOf(
            CatalogWordEntity(1L, "CET4", 0, "Zebra", "zebra", "", "", """[{"pos":"n","tran":"斑马"}]"""),
            CatalogWordEntity(2L, "CET4", 1, "alpha", "alpha", "", "", """[{"pos":"n","tran":"阿尔法"}]"""),
            CatalogWordEntity(3L, "CET4", 2, "Beta", "beta", "", "", """[{"pos":"n","tran":"贝塔"}]"""),
            CatalogWordEntity(4L, "CET4", 3, "aardvark", "aardvark", "", "", """[{"pos":"n","tran":"土豚"}]"""),
        )
        val repo = RoomWordRepository(
            InMemoryCatalogDao(listOf(DictBookEntity("CET4", "四级", 4, 0)), catalogWords),
            InMemoryUserDao(),
        )

        val builtInAlpha = repo.getActiveBookWordsAlphabetical("CET4")
        assertEquals(listOf("aardvark", "alpha", "beta", "zebra"), builtInAlpha.map { it.wordLower })

        repo.saveCustomBook(
            dictKey = "custom_alpha",
            name = "自定义",
            words = listOf(
                WordEntry(0L, "custom_alpha", "Delta", "delta", "", "", listOf(TransItem("n", "德尔塔")), emptyList(), emptyList()),
                WordEntry(0L, "custom_alpha", "apple", "apple", "", "", listOf(TransItem("n", "苹果")), emptyList(), emptyList()),
                WordEntry(0L, "custom_alpha", "Charlie", "charlie", "", "", listOf(TransItem("n", "查理")), emptyList(), emptyList()),
            ),
        )
        val customAlpha = repo.getActiveBookWordsAlphabetical("custom_alpha")
        assertEquals(listOf("apple", "charlie", "delta"), customAlpha.map { it.wordLower })
    }

    @Test
    fun learnedDateCountsAndWordsFilterOrphanedCustomWordsConsistently() = runTest {
        val repo = RoomWordRepository(InMemoryCatalogDao(), InMemoryUserDao())
        repo.saveCustomBook(
            dictKey = "custom_temp",
            name = "临时词库",
            words = listOf(
                WordEntry(0L, "custom_temp", "zephyr", "zephyr", "", "", listOf(TransItem("n", "微风")), emptyList(), emptyList()),
                WordEntry(0L, "custom_temp", "quasar", "quasar", "", "", listOf(TransItem("n", "类星体")), emptyList(), emptyList()),
            ),
        )

        repo.markWordLearned("inspect", dateKey = "2026-12-10", nowMillis = 1000L)
        repo.markWordLearned("zephyr", dateKey = "2026-12-10", nowMillis = 2000L)
        repo.markWordLearned("quasar", dateKey = "2026-12-09", nowMillis = 3000L)

        assertEquals(
            listOf(DateWordCount("2026-12-10", 2), DateWordCount("2026-12-09", 1)),
            repo.getLearnedDateCounts(),
        )
        assertEquals(3, repo.observeLearnedWordCount().first())
        assertEquals(listOf("zephyr", "inspect", "quasar"), repo.getLearnedWordsByDates().map { it.second.wordLower })
        assertTrue(repo.getLearnedWordsByDates(emptySet()).isEmpty())

        repo.deleteCustomBook("custom_temp")

        val countsAfterDelete = repo.getLearnedDateCounts()
        val wordsAfterDelete = repo.getLearnedWordsByDates(setOf("2026-12-10", "2026-12-09"))
        assertEquals(listOf(DateWordCount("2026-12-10", 1)), countsAfterDelete)
        assertEquals(wordsAfterDelete, repo.getLearnedWordsByDates())
        assertEquals(1, wordsAfterDelete.size)
        assertEquals("2026-12-10", wordsAfterDelete[0].first)
        assertEquals("inspect", wordsAfterDelete[0].second.wordLower)
        assertEquals(1, repo.observeLearnedWordCount().first())
        assertEquals(1, repo.observeRecentLearnedCount(setOf("2026-12-10", "2026-12-09")).first())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun deletingCustomBookImmediatelyUpdatesStatsSummaryAndWordbookCounts() = runTest {
        val repo = RoomWordRepository(InMemoryCatalogDao(), InMemoryUserDao())
        repo.saveCustomBook(
            dictKey = "custom_unique",
            name = "自定义独有词书",
            words = listOf(
                WordEntry(0L, "custom_unique", "zephyr", "zephyr", "", "", listOf(TransItem("n", "微风")), emptyList(), emptyList()),
            ),
        )

        repo.markWordLearned("inspect", dateKey = "2026-12-10", nowMillis = 1000L)
        repo.markWordLearned("zephyr", dateKey = "2026-12-10", nowMillis = 2000L)

        val customWb = repo.createWordbook("专项词本", nowMillis = 100L)
        repo.addWordToWordbook(WordbookIds.DEFAULT_VOCAB, "inspect", nowMillis = 200L)
        repo.addWordToWordbook(WordbookIds.DEFAULT_VOCAB, "zephyr", nowMillis = 300L)
        repo.addWordToWordbook(customWb.id, "zephyr", nowMillis = 400L)

        var latestSummary: StatsSummary? = null
        var latestWordbooks: List<WordbookMeta> = emptyList()
        val statsJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            repo.observeStatsSummary(rangeDays = 7).collect { latestSummary = it }
        }
        val wordbooksJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            repo.observeWordbooks().collect { latestWordbooks = it }
        }

        // 删除前，预装词和导入词都计入可查询的已学数与单词本数量。
        assertEquals(2, repo.getStatsSummary(rangeDays = 7).totalLearnedWords)
        assertEquals(2, repo.observeStatsSummary(rangeDays = 7).first().totalLearnedWords)
        assertEquals(2, latestSummary?.totalLearnedWords)

        val booksBefore = repo.getAllWordbooks().associateBy { it.id }
        val observedBooksBefore = repo.observeWordbooks().first().associateBy { it.id }
        assertEquals(2, booksBefore[WordbookIds.DEFAULT_VOCAB]?.wordCount)
        assertEquals(1, booksBefore[customWb.id]?.wordCount)
        assertEquals(2, observedBooksBefore[WordbookIds.DEFAULT_VOCAB]?.wordCount)
        assertEquals(1, observedBooksBefore[customWb.id]?.wordCount)
        assertEquals(2, latestWordbooks.associateBy { it.id }[WordbookIds.DEFAULT_VOCAB]?.wordCount)
        assertEquals(1, latestWordbooks.associateBy { it.id }[customWb.id]?.wordCount)

        // 删除自定义词书后，无法再查到的 zephyr 应立即从已学列表统计和单词本计数中消失。
        repo.deleteCustomBook("custom_unique")

        assertEquals(1, repo.getStatsSummary(rangeDays = 7).totalLearnedWords)
        assertEquals(1, repo.observeStatsSummary(rangeDays = 7).first().totalLearnedWords)
        assertEquals(1, latestSummary?.totalLearnedWords)

        val booksAfter = repo.getAllWordbooks().associateBy { it.id }
        val observedBooksAfter = repo.observeWordbooks().first().associateBy { it.id }
        val liveBooksAfter = latestWordbooks.associateBy { it.id }

        val defaultWordsAfter = repo.getWordsInWordbook(WordbookIds.DEFAULT_VOCAB)
        val customWordsAfter = repo.getWordsInWordbook(customWb.id)
        assertEquals(listOf("inspect"), defaultWordsAfter.map { it.wordLower })
        assertTrue(customWordsAfter.isEmpty())

        assertEquals(defaultWordsAfter.size, booksAfter[WordbookIds.DEFAULT_VOCAB]?.wordCount)
        assertEquals(customWordsAfter.size, booksAfter[customWb.id]?.wordCount)
        assertEquals(defaultWordsAfter.size, observedBooksAfter[WordbookIds.DEFAULT_VOCAB]?.wordCount)
        assertEquals(customWordsAfter.size, observedBooksAfter[customWb.id]?.wordCount)
        assertEquals(defaultWordsAfter.size, liveBooksAfter[WordbookIds.DEFAULT_VOCAB]?.wordCount)
        assertEquals(customWordsAfter.size, liveBooksAfter[customWb.id]?.wordCount)

        statsJob.cancel()
        wordbooksJob.cancel()
    }

    @Test
    fun addStudySecondsAccumulatesPerDateAndIgnoresNonPositive() = runTest {
        val repo = RoomWordRepository(InMemoryCatalogDao(), InMemoryUserDao())

        repo.addStudySeconds(0, dateKey = "2026-12-10")
        repo.addStudySeconds(-25, dateKey = "2026-12-10")
        assertTrue(repo.getAllDailyStats().isEmpty())

        repo.addStudySeconds(45, dateKey = "2026-12-10")
        repo.addStudySeconds(75, dateKey = "2026-12-10")
        repo.addStudySeconds(30, dateKey = "2026-12-11")

        val byDate = repo.getAllDailyStats().associateBy { it.dateKey }
        assertEquals(120, byDate["2026-12-10"]?.studySeconds)
        assertEquals(30, byDate["2026-12-11"]?.studySeconds)
    }

    @Test
    fun activeBookProgressAndWordbookExportRestoreWorkCleanly() = runTest {
        val repo = RoomWordRepository(InMemoryCatalogDao(), InMemoryUserDao())
        repo.markWordLearned("inspect", dateKey = "2026-12-10", nowMillis = 1000L, dictKey = "CET4")

        val active = repo.getActiveBookProgress("CET4")
        assertEquals("CET4", active.dictKey)
        assertEquals(2, active.totalCount)
        assertEquals(1, active.learnedCount)
        assertEquals(1, active.unlearnedCount)
        assertEquals(active, repo.observeActiveBookProgress("CET4").first())

        val customWb = repo.createWordbook("专项词本", nowMillis = 100L)
        repo.addWordToWordbook(customWb.id, "vivid", nowMillis = 200L)
        val (exportedBooks, exportedEntries) = repo.getAllWordbookExportData()
        assertEquals(2, exportedBooks.size)
        assertEquals(listOf("vivid" to 200L), exportedEntries[customWb.id])

        // 恢复旧版收藏时写入默认生词本，保留已有自建单词本。
        repo.restoreLearningData(
            backup = FullBackupData(
                progress = emptyList(),
                dailyStats = emptyList(),
                wordbooks = listOf(
                    WordbookBackupItem(
                        id = WordbookIds.DEFAULT_VOCAB,
                        name = WordbookIds.DEFAULT_VOCAB_NAME,
                        isDefault = true,
                        entries = listOf(WordbookBackupEntry("inspect", addedMillis = 300L)),
                    ),
                ),
                isLegacyWordbookFormat = true,
            ),
            mode = RestoreMode.OVERWRITE,
        )
        assertTrue(repo.isWordInDefaultVocab("inspect"))
        assertTrue(repo.getAllWordbooks().any { it.id == customWb.id })
        assertEquals(listOf("vivid"), repo.getWordsInWordbook(customWb.id).map { it.wordLower })
    }
}
