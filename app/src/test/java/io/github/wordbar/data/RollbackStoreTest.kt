package io.github.wordbar.data

import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

// 重新打开存储模拟进程退出，只有成功提交的事务才能改变可恢复的副本。
class RollbackStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private var committed: String? = null
    private fun reopen() = RollbackStore(folder.root) { committed }

    @Test fun openingDuringFailedRestoreStillReturnsPreviousBackup() = runTest {
        File(folder.root, "before-overwrite.json").writeText("A")
        val failure = runCatching {
            reopen().replace("B") {
                assertEquals("A", reopen().read())
                error("transaction failed")
            }
        }.exceptionOrNull()
        assertEquals("transaction failed", failure?.message)
        assertEquals("A", reopen().read())
        reopen().replace("C") { committed = it }
        assertEquals("C", reopen().read())
    }

    @Test fun commitSurvivesFailureAfterTransactionAndClearRemovesBothCopies() = runTest {
        assertFalse(reopen().exists())
        reopen().replace("A") { committed = it }
        val failure = runCatching {
            reopen().replace("B") {
                assertEquals("A", reopen().read())
                committed = it
                assertEquals("B", reopen().read())
                error("after commit")
            }
        }.exceptionOrNull()
        assertEquals("after commit", failure?.message)
        assertEquals("B", reopen().read())
        reopen().clear()
        assertFalse(reopen().exists())
        assertTrue(folder.root.listFiles()!!.isEmpty())
    }
}
