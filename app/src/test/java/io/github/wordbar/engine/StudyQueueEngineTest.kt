package io.github.wordbar.engine

import io.github.wordbar.model.PlayOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

// 删除和插入可能移动游标，检查逻辑上的下一词及首尾循环顺序。
class StudyQueueEngineTest {

    @Test
    fun seekKeepsFirstMatchAfterRemovalInsertionAndRebuild() {
        val engine = StudyQueueEngine(Random(17))
        engine.rebuild(longArrayOf(1, 4, 9, 16), PlayOrder.SEQ)
        engine.removeAllAndAdvance(1)
        assertTrue(engine.seekTo(9))
        assertFalse(engine.seekTo(8))
        assertEquals(9L, engine.currentId())
        engine.focusWord(99)
        assertTrue(engine.seekTo(99))
        assertEquals(2 to 4, engine.position())
        assertEquals(4L, engine.prevId())
        assertEquals(99L, engine.nextId().first)
        assertFalse(engine.removeAllAndAdvance(99))
        assertEquals(9L, engine.currentId())
        assertEquals(2 to 3, engine.position())
        engine.rebuild(longArrayOf(3, 3, 3, 1), PlayOrder.SEQ)
        engine.nextId()
        assertTrue(engine.seekTo(3))
        assertEquals(1 to 4, engine.position())
        engine.rebuild(LongArray(100) { it.toLong() }, PlayOrder.RAND)
        repeat(100) {
            assertTrue(engine.seekTo(it.toLong()))
            assertEquals(it.toLong(), engine.currentId())
        }
    }

    @Test
    fun removingDuplicatesAcrossCursorKeepsLogicalSuccessorAndWrap() {
        val queue = StudyQueueEngine()
        queue.rebuild(longArrayOf(1, 2, 1, 3, 4, 1), PlayOrder.SEQ)
        queue.nextId()
        queue.nextId()
        assertFalse(queue.removeAllAndAdvance(1))
        assertEquals(3L, queue.currentId())
        assertEquals(2 to 3, queue.position())
        assertFalse(queue.removeAllAndAdvance(2))
        assertEquals(4L, queue.currentId())
        assertTrue(queue.removeAllAndAdvance(99))
        assertEquals(3L, queue.currentId())
        assertEquals(1 to 2, queue.position())
    }

    @Test
    fun emptyPoolSafelyReturnsNullAndHandlesNavigationAndRemovalWithoutCrashing() {
        val engine = StudyQueueEngine(Random(42))
        engine.rebuild(orderedIds = LongArray(0), order = PlayOrder.SEQ)

        assertEquals(0, engine.size())
        assertNull(engine.currentId())
        assertEquals(Pair<Long?, Boolean>(null, false), engine.nextId())
        assertNull(engine.prevId())
        assertFalse(engine.seekTo(1L))
        assertEquals(Pair(0, 0), engine.position())

        assertTrue(engine.removeAllAndAdvance(1L))
        assertEquals(0, engine.size())
        assertNull(engine.currentId())
        assertEquals(Pair(0, 0), engine.position())
    }

    @Test
    fun sequentialModePreservesOrderAndWrapsBothDirections() {
        val engine = StudyQueueEngine(Random(42))
        engine.rebuild(orderedIds = longArrayOf(10L, 20L, 30L), order = PlayOrder.SEQ)

        assertEquals(3, engine.size())
        assertEquals(10L, engine.currentId())
        assertEquals(Pair(1, 3), engine.position())

        assertEquals(Pair(20L, false), engine.nextId())
        assertEquals(Pair(2, 3), engine.position())

        assertEquals(Pair(30L, false), engine.nextId())
        assertEquals(Pair(3, 3), engine.position())

        assertEquals(Pair(10L, true), engine.nextId()) // 回到队首时返回循环标记
        assertEquals(Pair(1, 3), engine.position())

        assertEquals(30L, engine.prevId()) // 从队首回退到队尾
        assertEquals(Pair(3, 3), engine.position())

        assertEquals(20L, engine.prevId())
        assertEquals(Pair(2, 3), engine.position())
    }

    @Test
    fun randomModeShufflesDeterministicSeedWithoutLosingOrDuplicatingIds() {
        val ids = LongArray(20) { (it + 1).toLong() }
        val engine1 = StudyQueueEngine(Random(12345))
        engine1.rebuild(ids, PlayOrder.RAND)

        val visited = mutableListOf(engine1.currentId()!!)
        repeat(19) {
            val (next, wrapped) = engine1.nextId()
            assertFalse(wrapped)
            visited.add(next!!)
        }
        assertEquals(20, visited.size)
        assertEquals(ids.toSet(), visited.toSet())
        assertNotEquals(ids.toList(), visited)

        val (wrappedId, wrapped) = engine1.nextId()
        assertTrue(wrapped)
        assertEquals(visited.first(), wrappedId)

        // 相同随机种子应产生相同的打乱顺序。
        val engine2 = StudyQueueEngine(Random(12345))
        engine2.rebuild(ids, PlayOrder.RAND)
        val visited2 = mutableListOf(engine2.currentId()!!)
        repeat(19) {
            visited2.add(engine2.nextId().first!!)
        }
        assertEquals(visited, visited2)
    }

    @Test
    fun removeAllAndAdvanceRemovesFirstMiddleAndLastCleanly() {
        // 删除首项后前进到第二项，无需绕回队首。
        val firstEngine = StudyQueueEngine(Random(1))
        firstEngine.rebuild(longArrayOf(10L, 20L, 30L), PlayOrder.SEQ)
        assertFalse(firstEngine.removeAllAndAdvance(10L))
        assertEquals(20L, firstEngine.currentId())
        assertEquals(2, firstEngine.size())
        assertEquals(Pair(1, 2), firstEngine.position())

        // 删除中间项后前进到第三项，无需绕回队首。
        val middleEngine = StudyQueueEngine(Random(1))
        middleEngine.rebuild(longArrayOf(10L, 20L, 30L), PlayOrder.SEQ)
        middleEngine.nextId() // 当前词条编号为 20
        assertFalse(middleEngine.removeAllAndAdvance(20L))
        assertEquals(30L, middleEngine.currentId())
        assertEquals(2, middleEngine.size())
        assertEquals(Pair(2, 2), middleEngine.position())

        // 删除末项后回到队首，返回循环标记。
        val lastEngine = StudyQueueEngine(Random(1))
        lastEngine.rebuild(longArrayOf(10L, 20L, 30L), PlayOrder.SEQ)
        assertTrue(lastEngine.seekTo(30L))
        assertTrue(lastEngine.removeAllAndAdvance(30L))
        assertEquals(10L, lastEngine.currentId())
        assertEquals(2, lastEngine.size())
        assertEquals(Pair(1, 2), lastEngine.position())

        // 同一编号出现多次时应全部移除，再定位下一词。
        val dupEngine = StudyQueueEngine(Random(1))
        dupEngine.rebuild(longArrayOf(10L, 20L, 10L, 30L), PlayOrder.SEQ)
        assertFalse(dupEngine.removeAllAndAdvance(10L))
        assertEquals(20L, dupEngine.currentId())
        assertEquals(2, dupEngine.size())
        assertEquals(Pair(30L, false), dupEngine.nextId())
    }

    @Test
    fun removeAllAndAdvanceOnSoleRemainingElementEmptiesQueueAndReturnsTrue() {
        val engine = StudyQueueEngine(Random(1))
        engine.rebuild(longArrayOf(42L), PlayOrder.SEQ)

        assertTrue(engine.removeAllAndAdvance(42L))
        assertEquals(0, engine.size())
        assertNull(engine.currentId())
        assertEquals(Pair(0, 0), engine.position())
    }

    @Test
    fun focusWordJumpsToExistingOrInsertsMissingAtCursor() {
        val engine = StudyQueueEngine(Random(1))
        engine.rebuild(longArrayOf(10L, 20L, 30L), PlayOrder.SEQ)

        // 跳到已有词时队列长度保持不变。
        engine.focusWord(30L)
        assertEquals(30L, engine.currentId())
        assertEquals(3, engine.size())
        assertEquals(Pair(3, 3), engine.position())

        // 缺失词插入当前游标位置，下标为 1。
        assertTrue(engine.seekTo(20L))
        engine.focusWord(99L)
        assertEquals(99L, engine.currentId())
        assertEquals(4, engine.size())
        assertEquals(Pair(2, 4), engine.position())
        assertEquals(Pair(20L, false), engine.nextId())
        assertEquals(99L, engine.prevId())
        assertEquals(10L, engine.prevId())

        // 在空队列中定位单词时，该词成为唯一一项。
        val emptyEngine = StudyQueueEngine(Random(1))
        emptyEngine.rebuild(LongArray(0), PlayOrder.SEQ)
        emptyEngine.focusWord(77L)
        assertEquals(77L, emptyEngine.currentId())
        assertEquals(1, emptyEngine.size())
        assertEquals(Pair(1, 1), emptyEngine.position())
    }

    @Test
    fun seekToRestoresPersistedWordIfPresent() {
        val engine = StudyQueueEngine(Random(1))
        engine.rebuild(longArrayOf(100L, 200L, 300L), PlayOrder.SEQ)

        assertTrue(engine.seekTo(200L))
        assertEquals(200L, engine.currentId())
        assertEquals(Pair(2, 3), engine.position())

        assertFalse(engine.seekTo(999L))
        assertEquals(200L, engine.currentId())
        assertEquals(Pair(2, 3), engine.position())
    }

    @Test
    fun singleItemQueueDoesNotTriggerEndlessWrapReloads() {
        val engine = StudyQueueEngine(Random(1))
        engine.rebuild(longArrayOf(42L), PlayOrder.SEQ)

        val (id, wrapped) = engine.nextId()
        assertEquals(42L, id)
        assertFalse(wrapped)
        assertEquals(42L, engine.prevId())
        assertEquals(Pair(1, 1), engine.position())
    }

    @Test
    fun rebuildResetsCursorAndDoesNotMutateCallerArray() {
        val ids = longArrayOf(1L, 2L, 3L, 4L, 5L)
        val snapshot = ids.copyOf()
        val engine = StudyQueueEngine(Random(99))
        engine.rebuild(ids, PlayOrder.RAND)
        assertArrayEquals(snapshot, ids)

        engine.nextId()
        engine.nextId()
        engine.rebuild(longArrayOf(9L, 8L), PlayOrder.SEQ)
        assertEquals(9L, engine.currentId())
        assertEquals(Pair(1, 2), engine.position())
    }
}
