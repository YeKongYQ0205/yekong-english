package io.github.wordbar.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.wordbar.WordBarApplication
import io.github.wordbar.data.user.BookDailyRow
import io.github.wordbar.data.user.BookProgressRow
import io.github.wordbar.data.user.DailyStatEntity
import io.github.wordbar.data.user.UserDatabase
import io.github.wordbar.data.user.WordProgressEntity
import io.github.wordbar.model.TransItem
import io.github.wordbar.model.WordbookHeader
import io.github.wordbar.model.WordbookIds
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

// 使用真实的 Room 插入和查询，避免内存 DAO 的 Map 键掩盖数据库主键错误。
@RunWith(AndroidJUnit4::class)
class BookRecordTest {
    private val db = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext<Context>(), UserDatabase::class.java,
    ).build()
    private val dao = db.userDao()
    private val catalog by lazy {
        ApplicationProvider.getApplicationContext<WordBarApplication>().container.catalogDatabase.catalogDao()
    }
    private val repo by lazy { RoomWordRepository(catalog, dao) }

    @After fun close() = db.close()

    @Test fun wordbookHeaderAndCountReflectRenamesAndRemoval() = runBlocking {
        val default = repo.observeWordbookHeader(WordbookIds.DEFAULT_VOCAB).first()
        assertEquals(WordbookHeader(WordbookIds.DEFAULT_VOCAB_NAME, true), default)
        val book = repo.createWordbook("Draft")
        assertEquals(2, repo.observeWordbookCount().first())
        repo.renameWordbook(book.id, "Practice")
        assertEquals(WordbookHeader("Practice", false), repo.observeWordbookHeader(book.id).first())
        repo.deleteWordbook(book.id)
        assertNull(repo.observeWordbookHeader(book.id).first())
        assertEquals(1, repo.observeWordbookCount().first())
    }

    @Test fun dayLookupPreservesBookOrderAcrossBatchesAndIgnoresOtherBooks() = runBlocking {
        val words = catalog.getWordIdsForDict("TOEFL").take(1001)
        val day = "2026-12-12"
        val progress = words.map { WordProgressEntity(it.wordLower, day, learnedMillis = 10) }
        dao.upsertProgressBatch(progress)
        dao.saveBookProgress(progress.reversed().map { BookProgressRow("TOEFL", it) })
        dao.saveBookProgress(listOf(
            BookProgressRow("CET4", progress.first().copy(learnedDate = null)),
            BookProgressRow("", progress.first()),
        ))
        val books = repo.getAllDicts()
        assertEquals(1001, books.single { it.key == "TOEFL" }.learnedCount)
        assertEquals(0, books.single { it.key == "CET4" }.learnedCount)
        assertEquals(words.map { it.wordLower }.toSet(), repo.observeBookLearnedLowers("TOEFL").first())
        assertEquals(emptySet<String>(), repo.observeBookLearnedLowers("CET4").first())
        assertEquals(words.map { it.id }, repo.getBookLearnedWordsOn("TOEFL", day).map { it.id })
        assertEquals(1001, repo.observeLearnedWordCount().first())
        assertEquals(1001, repo.getLearnedDateCounts().single().count)
        assertEquals(1001, repo.observeRecentLearnedCount(setOf(day)).first())
        assertEquals(0, repo.observeRecentLearnedCount(setOf("2026-12-13")).first())
    }

    @Test fun indexedSearchKeepsBookPriorityAndTreatsWildcardCharactersLiterally() = runBlocking {
        val expected = catalog.searchWords(null, "pre", "pre", 150)
            .filter { it.wordLower.startsWith("pre") }.distinctBy { it.wordLower }.take(50)
        assertEquals(50, expected.size)
        assertEquals(expected.map { it.id }, repo.searchWords(" PRE ").map { it.id })

        val book = "custom_search"
        val base = repo.getWordsForDict("CET4", limit = 1).single()
        val spellings = listOf("zebra", "zest", "zero", "ze", "z_%", "z*", "z?", "z[", "z\\")
        repo.saveCustomBook(book, "Search", spellings.map {
            base.copy(word = it, wordLower = it, trans = emptyList())
        })
        assertEquals(listOf("ze", "zebra"), repo.searchWords("ZE", book, 2).map { it.word })
        for (symbol in listOf("_", "%", "*", "?", "[", "\\")) {
            assertEquals(spellings.filter { symbol in it }, repo.searchWords(symbol, book).map { it.word })
        }
    }

    @Test fun duplicateSpellingsUseTheMatchingMeaningForSearchAndFirstOccurrenceForDayDetails() = runBlocking {
        val book = "custom_duplicates"
        val base = repo.getWordsForDict("CET4", limit = 1).single()
        fun word(text: String, meaning: String) = base.copy(
            word = text, wordLower = text.lowercase(), trans = listOf(TransItem(tran = meaning)),
        )
        repo.saveCustomBook(book, "Duplicates", listOf(
            word("bank", "河岸"), word("other", "ax1000"), word("BANK", "银行，ACCOUNT a_100%"),
        ))
        for (query in listOf("银行", "Account", "a_100%")) {
            assertEquals(listOf("BANK"), repo.searchWords(query, book).map { it.word })
        }
        assertEquals(listOf("bank"), repo.searchWords("bank", book).map { it.word })
        val day = "2026-12-12"
        repo.markWordLearned("bank", day, 10, book)
        assertEquals(2, repo.getAllDicts().single { it.key == book }.learnedCount)
        assertEquals(listOf("bank"), repo.getBookLearnedWordsOn(book, day).map { it.word })
    }

    @Test fun reLearningAWordReplacesOnlyThatBooksProgress() = runBlocking {
        val first = WordProgressEntity("harbor", "2026-12-01", 10, 20, 2)
        val other = first.copy(learnedDate = null, seenCount = 1)
        val updated = first.copy(lastReviewedMillis = 30, seenCount = 3)
        dao.upsertProgress(first)
        dao.saveBookProgress(listOf(
            BookProgressRow("cet4", first), BookProgressRow("cet6", other),
            BookProgressRow("cet4", first.copy(wordLower = "port")), BookProgressRow("", first),
        ))
        dao.saveBookProgress(listOf(BookProgressRow("cet4", updated)))

        assertEquals(4, dao.allBookProgress().size)
        assertEquals(updated, dao.bookWord("cet4", "harbor")?.progress)
        assertEquals(other, dao.bookWord("cet6", "harbor")?.progress)
        assertEquals(first, dao.getProgress("harbor"))
        dao.clearPending()
        assertNull(dao.bookWord("", "harbor"))
        assertEquals(3, dao.allBookProgress().size)
    }

    @Test fun updatingOneDayKeepsOtherBooksDatesAndGlobalTotals() = runBlocking {
        val first = DailyStatEntity("2026-12-01", 2, 3, 60, 5)
        val other = first.copy(studySeconds = 90)
        val next = first.copy(dateKey = "2026-12-02")
        val updated = first.copy(studySeconds = 120)
        dao.upsertDailyStat(first)
        dao.saveBookDays(listOf(
            BookDailyRow("cet4", first), BookDailyRow("cet6", other), BookDailyRow("cet4", next),
        ))
        dao.saveBookDays(listOf(BookDailyRow("cet4", updated)))

        assertEquals(3, dao.allBookDays().size)
        assertEquals(updated, dao.bookDay("cet4", first.dateKey)?.day)
        assertEquals(other, dao.bookDay("cet6", first.dateKey)?.day)
        assertEquals(next, dao.bookDay("cet4", next.dateKey)?.day)
        assertEquals(first, dao.getDailyStat(first.dateKey))
    }
}
