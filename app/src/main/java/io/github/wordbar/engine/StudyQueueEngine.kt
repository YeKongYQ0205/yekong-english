package io.github.wordbar.engine

import io.github.wordbar.model.PlayOrder
import kotlin.random.Random

class StudyQueueEngine(
    private val random: Random = Random.Default,
) {
    // 有效词条占用左闭右开区间 [start, end)，学完队首单词时只需更新起点和游标。
    private var queue = LongArray(0)
    private var start = 0
    private var end = 0
    private var idx = 0
    private var unique = true
    private var sorted = true

    fun newEmptyQueue(): StudyQueueEngine = StudyQueueEngine(random)

    fun rebuild(orderedIds: LongArray, order: PlayOrder) {
        queue = orderedIds.copyOf()
        start = 0
        end = queue.size
        idx = 0
        val increasing = (1 until end).all { queue[it - 1] < queue[it] }
        unique = increasing || queue.toHashSet().size == end
        sorted = increasing && order == PlayOrder.SEQ
        if (order == PlayOrder.RAND) queue.shuffle(random)
    }

    fun currentId(): Long? = if (idx < end) queue[idx] else null

    fun nextId(): Pair<Long?, Boolean> {
        if (size() <= 1) return currentId() to false
        val wrapped = ++idx == end
        if (wrapped) idx = start
        return currentId() to wrapped
    }

    fun prevId(): Long? {
        if (start == end) return null
        idx = if (idx == start) end - 1 else idx - 1
        return queue[idx]
    }

    fun seekTo(wordId: Long): Boolean {
        if (unique && idx < end && queue[idx] == wordId) return true
        val found = if (sorted) {
            queue.binarySearch(wordId, start, end)
        } else {
            (start until end).firstOrNull { queue[it] == wordId } ?: return false
        }
        if (found < 0) return false
        idx = found
        return true
    }

    fun focusWord(wordId: Long) {
        if (seekTo(wordId)) return
        // 复用队首已学词留下的空间，减少反复跳词时的数组搬移。
        if (start > 0 && (end == queue.size || idx - start < end - idx)) {
            queue.copyInto(queue, start - 1, start, idx)
            start--
            idx--
        } else {
            if (end == queue.size) queue = queue.copyOf(end + maxOf(1, end / 2))
            queue.copyInto(queue, idx + 1, idx, end)
            end++
        }
        queue[idx] = wordId
        sorted = false
    }

    /** 删除所有匹配项后，从原游标之后继续，即使被删的并非当前词。 */
    fun removeAllAndAdvance(wordId: Long): Boolean {
        if (unique && idx < end && queue[idx] == wordId) {
            // 只移动较短的一侧，保留其余词条的顺序，便于后续定位。
            if (idx - start <= end - idx - 1) {
                if (idx > start) queue.copyInto(queue, start + 1, start, idx)
                start++
                idx++
            } else {
                queue.copyInto(queue, idx, idx + 1, end)
                end--
            }
        } else {
            val cursor = idx
            var write = start
            for (read in start until end) {
                if (queue[read] != wordId) queue[write++] = queue[read]
                if (read == cursor) idx = write
            }
            end = write
        }
        if (idx < end) return false
        idx = start
        return true
    }

    fun position(): Pair<Int, Int> = (if (start == end) 0 else idx - start + 1) to size()

    fun activeIds(): List<Long> = List(size()) { queue[start + it] }

    fun size(): Int = end - start
}
