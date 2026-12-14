package io.github.wordbar.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.wordbar.data.user.BookDailyRow
import io.github.wordbar.data.user.BookProgressRow
import io.github.wordbar.data.user.DailyStatEntity
import io.github.wordbar.data.user.UserDatabase
import io.github.wordbar.data.user.WordProgressEntity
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

    @After fun close() = db.close()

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
