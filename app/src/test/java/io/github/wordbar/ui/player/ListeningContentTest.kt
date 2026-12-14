package io.github.wordbar.ui.player

import io.github.wordbar.engine.ReadingProgress
import io.github.wordbar.model.Accent
import io.github.wordbar.model.DisplaySettings
import io.github.wordbar.model.ExamItem
import io.github.wordbar.model.PlaybackSnapshot
import io.github.wordbar.model.SentenceItem
import io.github.wordbar.model.StudySessionMode
import io.github.wordbar.model.TransItem
import io.github.wordbar.model.WordEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// 分别断言可见内容和揭晓条件，隐藏时不能通过强调区间提前推断答案。
class ListeningContentTest {
    @Test fun shrinkingNewWordQueueShowsRemainingCountInsteadOfResettingToOne() {
        val book = PlaybackSnapshot(queueIndex = 1, queueTotal = 22)
        assertEquals("剩余 22 词", book.positionLabel)
        assertEquals("1 / 22", book.copy(sessionMode = StudySessionMode.REVIEW).positionLabel)
        assertEquals("3 / 22", book.copy(playlistTitle = "收藏", queueIndex = 3).positionLabel)
    }

    private val word = WordEntry(
        5L, "CET4", "fall", "fall", "fɑl", "fɔːl",
        trans = listOf(TransItem("n", " "), TransItem("v.", "落下"), TransItem("n", "秋天")),
        sentences = listOf(SentenceItem("", "忽略"), SentenceItem("Leaves fall.", "树叶飘落。")),
        exams = listOf(ExamItem("Snow will fall.")),
    )

    @Test fun showsAllDistinctNonBlankDefinitionsInDictionaryOrder() {
        val entry = word.copy(trans = word.trans + listOf(
            TransItem("n.", "秋天"), TransItem("", "瀑布"), TransItem("v", "下跌"),
        ))
        val text = entry.listeningContent(DisplaySettings(accent = Accent.UK))
        assertEquals("fɔːl", text.phonetic)
        assertEquals("v. 落下\nn. 秋天\n瀑布\nv. 下跌", text.meaning)
        assertFalse(text.canReveal)
    }

    @Test fun examplesAloneDoNotCreateARevealPrompt() {
        val text = word.copy(trans = emptyList())
            .listeningContent(DisplaySettings(hidePron = true, hideTrans = true))
        assertNull(text.phonetic)
        assertNull(text.meaning)
        assertFalse(text.canReveal)
    }

    @Test fun highlightsExactSensesFromDuplicateLinesOnlyAfterReveal() {
        val entry = word.copy(trans = listOf(
            TransItem("n", "落差"),
            TransItem("v.", "落下； 下跌 ; 下降"),
            TransItem("v", "落下； 下跌 ; 下降", listOf("跌", "下跌", "下降", "错误")),
        ))
        val settings = DisplaySettings(delayMeaning = true)
        assertTrue(entry.listeningContent(settings).focusRanges.isEmpty())
        val visible = entry.listeningContent(settings, ReadingProgress(revealed = true))
        assertEquals("n. 落差\nv. 落下； 下跌 ; 下降", visible.meaning)
        assertEquals(listOf("下跌", "下降"), visible.focusRanges.map { visible.meaning!!.substring(it) })
    }

    @Test fun invalidMarksHighlightTwoFallbackSenses() {
        val entry = word.copy(trans = listOf(TransItem("", " 落下；下跌；下降 ", listOf("落", "错误"))))
        val visible = entry.listeningContent(DisplaySettings())
        assertEquals(listOf("落下", "下跌"), visible.focusRanges.map { visible.meaning!!.substring(it) })
    }

    @Test fun optionalExplanationStaysVisibleButOutsideSpokenFocus() {
        val entry = word.copy(trans = listOf(TransItem("n", "金属；钙（化学元素，符号 Ca）", listOf("钙"))))
        val visible = entry.listeningContent(DisplaySettings())
        assertEquals("n. 金属；钙（化学元素，符号 Ca）", visible.meaning)
        assertEquals("钙", visible.meaning!!.substring(visible.focusRanges.single()))
    }

    @Test fun repeatedGlossWithUsageNoteHighlightsEachMarkedMeaningOnce() {
        val entry = word.copy(trans = listOf(
            TransItem("v", "吸收；理解；吸收（液体、气体等）", listOf("吸收", "理解")),
        ))
        val visible = entry.listeningContent(DisplaySettings())
        assertEquals("v. 吸收；理解；吸收（液体、气体等）", visible.meaning)
        assertEquals(listOf("吸收", "理解"), visible.focusRanges.map { visible.meaning!!.substring(it) })
    }

    @Test fun duplicateInlinePartOfSpeechDoesNotHideStructuredFocus() {
        val entry = word.copy(trans = listOf(
            TransItem("", "n. 通道；使用权"),
            TransItem("n", "通道；使用权", listOf("通道")),
        ))
        val visible = entry.listeningContent(DisplaySettings())
        assertEquals("n. 通道；使用权", visible.meaning)
        assertEquals("通道", visible.meaning!!.substring(visible.focusRanges.single()))
    }

    @Test fun delayedMeaningHidesAllDefinitionsUntilSpeechRevealsThem() {
        val settings = DisplaySettings(delayMeaning = true)
        val text = word.listeningContent(settings)
        assertNull(text.meaning)
        assertTrue(text.canReveal)
        val visible = word.listeningContent(settings, ReadingProgress(revealed = true))
        assertEquals("v. 落下\nn. 秋天", visible.meaning)
        assertFalse(visible.canReveal)
    }

    @Test fun tapModeIgnoresSpeechRevealAndOnlyPeeksOnRequest() {
        val settings = DisplaySettings(hideTrans = true)
        val text = word.listeningContent(settings, ReadingProgress(revealed = true))
        assertTrue(text.canReveal)
        assertNull(text.meaning)
        assertEquals("v. 落下\nn. 秋天", word.listeningContent(settings, peeked = true).meaning)
    }

    @Test fun temporaryMaskWorksEvenWhenNormallyVisible() {
        val text = word.listeningContent(DisplaySettings(), hidden = true)
        assertTrue(text.canReveal)
        assertNull(text.meaning)
    }

    @Test fun detailDismissalOnlyRestoresTheSamePreviouslyPlayingWord() {
        val playing = PlaybackSnapshot(revision = 6, currentWord = word, isOverlayRunning = true)
        val paused = playing.copy(isPaused = true)
        assertTrue(playing.shouldResumeAfterDetail(paused))
        assertFalse(paused.shouldResumeAfterDetail(paused))
        assertFalse(playing.shouldResumeAfterDetail(paused.copy(isOverlayRunning = false)))
        assertFalse(playing.shouldResumeAfterDetail(paused.copy(revision = 7)))
    }
}
