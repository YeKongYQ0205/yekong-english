package io.github.wordbar.data

import io.github.wordbar.model.WordProgress
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

// 检查导入词书与学习数据共享同一个恢复事务，避免只更新一部分表。
class RestoreIntegrityTest {
    @Test fun oneTransactionIncludesCustomBooks() = runTest {
        var count = 0
        val repo = RoomWordRepository(InMemoryCatalogDao(), InMemoryUserDao(), runInUserTransaction = {
            count++
            it()
        })
        val book = CustomBookBundle("custom_a", "A", repo.getWordsForDict("CET4"))
        val data = FullBackupData(listOf(WordProgress("inspect", "2026-12-12")), emptyList(), customBooks = listOf(book))
        repo.restoreLearningData(data, RestoreMode.OVERWRITE)
        assertEquals(1, count)
        assertEquals("custom_a", repo.getAllCustomBookBundles().single().dictKey)
    }
}
