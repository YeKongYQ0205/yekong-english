package io.github.wordbar.overlay

import io.github.wordbar.model.PlaybackSnapshot
import io.github.wordbar.model.TransItem
import io.github.wordbar.model.WordEntry
import org.junit.Assert.assertEquals
import org.junit.Test

// 锁屏媒体信息只呈现播放状态，隐藏单词、释义和学习记录。
class ListeningNotificationTest {
    @Test fun dockingPausesTransportButRestoringUsesThePriorPauseIntent() {
        val playing = PlaybackSnapshot(isPaused = false)
        assertEquals("已暂停", playing.listeningNotification(OverlayDisplayMode.EDGE_DOCKED).status)
        assertEquals("播放中", playing.listeningNotification(OverlayDisplayMode.BAR).status)
        assertEquals("已暂停", playing.copy(isPaused = true).listeningNotification(OverlayDisplayMode.BAR).status)
    }

    @Test fun mediaContentKeepsWordMeaningBookAndStatsPrivate() {
        val word = WordEntry(1, "book", "cat", "cat", "", "", listOf(TransItem("n", "猫")), emptyList(), emptyList())
        val snapshot = PlaybackSnapshot(
            currentWord = word,
            dictName = "我的词书",
            todayLearned = 16,
            todayReviewed = 24,
            queueIndex = 1,
            queueTotal = 3,
        )
        assertEquals(PlaybackSnapshot().listeningNotification(), snapshot.listeningNotification())
        assertEquals("随身听", snapshot.listeningNotification().title)
        assertEquals("播放中", snapshot.listeningNotification().status)
        assertEquals("已暂停", snapshot.copy(isPaused = true).listeningNotification().status)
    }
}
