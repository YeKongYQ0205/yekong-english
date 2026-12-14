package io.github.wordbar.data

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.wordbar.data.catalog.CatalogDatabase
import io.github.wordbar.data.user.RestoreReceipt
import io.github.wordbar.data.user.UserDatabase
import io.github.wordbar.model.WordProgress
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

// 用真实 Room 事务验证恢复中断后的数据和回滚标记，内存替身无法模拟提交边界。
@RunWith(AndroidJUnit4::class)
class RestoreTransactionTest {
    @Test fun rollbackFileSwitchesOnlyWhenRoomCommits() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, UserDatabase::class.java).build()
        val directory = File(context.cacheDir, java.util.UUID.randomUUID().toString())
        check(directory.mkdir())
        val dao = db.restoreDao()
        val store = RollbackStore(directory) { dao.rollbackSlot() }
        try {
            store.replace("original") { name -> db.withTransaction { dao.selectRollbackSlot(name) } }
            val failure = runCatching {
                store.replace("next") { name ->
                    db.withTransaction {
                        dao.selectRollbackSlot(name)
                        error("abort")
                    }
                }
            }
            assertEquals("abort", failure.exceptionOrNull()?.message)
            assertEquals("original", store.read())
            store.replace("next") { name -> db.withTransaction { dao.selectRollbackSlot(name) } }
            dao.record(RestoreReceipt("later settings merge"))
            assertEquals("next", store.read())
        } finally {
            db.close()
            store.clear()
            directory.delete()
        }
    }

    @Test fun encryptedLargeDictionaryFitsAndroidHeap() {
        val password = "wordbar-测试口令".toCharArray()
        fun export(): ByteArray {
            val csv = buildString { repeat(50_000) { appendLine("term$it,常用释义") } }
            val words = DictImporterExporter.parseWordBookCsv(csv, "custom_a")
            val json = DictImporterExporter.exportFullBackupJson(emptyList(), emptyList(),
                customBooks = listOf(CustomBookBundle("custom_a", "常用", words)))
            return BackupCipher.encrypt(json, password)
        }
        val data = DictImporterExporter.parseBackupForRestore(BackupCipher.decrypt(export(), password))
        assertEquals(50_000, data.customBooks.single().words.size)
    }

    @Test fun upgradeKeepsGlobalRecordsAndStagesOnlyLearnedWordsUntilChoice() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-" + java.util.UUID.randomUUID() + ".db"
        val catalog = Room.inMemoryDatabaseBuilder(context, CatalogDatabase::class.java).build()
        try {
            // 用相同的全局表重建旧版数据库，验证从第 3 版升级时保留原记录。
            val seed = Room.databaseBuilder(context, UserDatabase::class.java, name).build()
            try {
                val sql = seed.openHelper.writableDatabase
                sql.execSQL("DROP TABLE book_progress")
                sql.execSQL("DROP TABLE legacy_assignments")
                sql.execSQL("DROP TABLE book_daily")
                sql.execSQL("INSERT INTO word_progress VALUES ('harbor', '2026-12-01', 1, 25, 4)")
                sql.execSQL("INSERT INTO word_progress VALUES ('old', NULL, 0, 20, 1)")
                sql.execSQL("INSERT INTO daily_stats VALUES ('2026-12-01', 1, 3, 90, 4)")
                sql.version = 3
            } finally { seed.close() }
            val db = Room.databaseBuilder(context, UserDatabase::class.java, name)
                .addMigrations(UserDatabase.MIGRATION_3_4, UserDatabase.MIGRATION_4_5).build()
            try {
                    val repo = RoomWordRepository(catalog.catalogDao(), db.userDao(), runInUserTransaction = { block ->
                        db.withTransaction { block() }
                    })
                    assertEquals(1, repo.pendingAssignment().first())
                    assertEquals(2, repo.getAllProgress().size)
                    for (key in listOf("custom_one", "custom_two")) {
                        repo.saveCustomBook(key, key, DictImporterExporter.parseWordBookCsv("harbor,港口", key))
                        assertEquals(0, repo.getActiveBookProgress(key).learnedCount)
                    }
                    repo.assignLegacy("custom_one")
                    assertEquals("harbor", db.userDao().legacyAssignments().single().wordLower)
                    assertEquals(1, repo.getActiveBookProgress("custom_one").learnedCount)
                    assertEquals(0, repo.getActiveBookProgress("custom_two").learnedCount)
                    assertEquals(0, repo.pendingAssignment().first())
                    assertEquals(90, repo.getAllDailyStats().single().studySeconds)
                    assertEquals(0, repo.observeDays("custom_one").first().single().studySeconds)
                    repo.markWordLearned("harbor", "2026-12-02", 2, "custom_two")
                    assertEquals(0, repo.getTodayDailyStat("2026-12-02")?.learnedCount)
                    assertEquals(1, repo.observeDays("custom_two").first().single().learnedCount)
                } finally { db.close() }
        } finally {
            catalog.close()
            context.deleteDatabase(name)
        }
    }

    @Test fun lateFailureRollsBackAllTablesAndCommitMarker() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val catalog = Room.inMemoryDatabaseBuilder(context, CatalogDatabase::class.java).build()
        val db = Room.inMemoryDatabaseBuilder(context, UserDatabase::class.java).build()
        try {
            val repo = RoomWordRepository(catalog.catalogDao(), db.userDao(), runInUserTransaction = { change ->
                db.withTransaction { change() }
            })
            repo.markWordLearned("old")
            repo.toggleDefaultFavorite("old")
            val words = DictImporterExporter.parseWordBookCsv("new,新", "custom_new")
            val data = FullBackupData(
                progress = listOf(WordProgress("new", "2026-12-12")), dailyStats = emptyList(),
                customBooks = listOf(CustomBookBundle("custom_new", "新词书", words)),
            )
            val failure = runCatching {
                repo.restoreLearningData(data, RestoreMode.OVERWRITE) {
                    db.restoreDao().record(RestoreReceipt("attempt"))
                    error("写入设置失败")
                }
            }
            assertEquals("写入设置失败", failure.exceptionOrNull()?.message)
            assertNull(db.restoreDao().committedToken())
            assertEquals("old", repo.getAllProgress().single().wordLower)
            assertEquals(1, repo.getAllDailyStats().single().learnedCount)
            assertTrue(repo.isWordInDefaultVocab("old"))
            assertTrue(repo.getAllCustomBookBundles().isEmpty())

            repo.restoreLearningData(data, RestoreMode.OVERWRITE) {
                db.restoreDao().record(RestoreReceipt("committed"))
            }
            repo.restoreLearningData(data, RestoreMode.MERGE_LATEST) {
                repo.checkBackupCapacity(io.github.wordbar.model.DisplaySettings())
            }
            assertEquals("committed", db.restoreDao().committedToken())
            assertEquals("new", repo.getAllProgress().single().wordLower)
            assertEquals("new", repo.getAllCustomBookBundles().single().words.single().wordLower)
            assertFalse(repo.isWordInDefaultVocab("old"))
        } finally {
            db.close()
            catalog.close()
        }
    }

    @Test fun protectedBackupRoundTripsWithAndroidCryptoProvider() {
        val password = "Android-测试-123".toCharArray()
        val json = DictImporterExporter.exportBackupJson(emptyList(), emptyList())
        val file = BackupCipher.encrypt(json, password)
        assertEquals(json, BackupCipher.decrypt(file, password))
    }
}
