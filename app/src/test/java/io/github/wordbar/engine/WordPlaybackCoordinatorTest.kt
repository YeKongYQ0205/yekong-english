package io.github.wordbar.engine

import io.github.wordbar.data.DictPool
import io.github.wordbar.data.RestoreMode
import io.github.wordbar.data.WordRepository
import io.github.wordbar.data.prefs.SettingsRepository
import io.github.wordbar.model.Accent
import io.github.wordbar.model.ActiveBookProgress
import io.github.wordbar.model.DailyStat
import io.github.wordbar.model.DictMeta
import io.github.wordbar.model.DisplaySettings
import io.github.wordbar.model.PlayOrder
import io.github.wordbar.model.ReadingMode
import io.github.wordbar.model.ReadingPlans
import io.github.wordbar.model.StatsCalculator
import io.github.wordbar.model.StatsSummary
import io.github.wordbar.model.StudySessionMode
import io.github.wordbar.model.TransItem
import io.github.wordbar.model.WordEntry
import io.github.wordbar.model.WordChange
import io.github.wordbar.model.WordProgress
import io.github.wordbar.widget.rotateIdleBookWidget
import io.github.wordbar.overlay.PlaybackEnvironment
import io.github.wordbar.overlay.PlaybackOutput
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import kotlin.random.Random

// 覆盖异步切词、服务重试和临时列表切换，重点检查旧会话不能覆盖新会话。
class WordPlaybackCoordinatorTest {
    @Test fun sessionMuteAllowsTimedProgressInManualModeAndBlocksPointReading() = runTest {
        val fixture = createFixture(DisplaySettings(playOrder = PlayOrder.SEQ,
            displayMode = io.github.wordbar.model.DisplayMode.MANUAL))
        val player = fixture.coordinator
        player.ensureInitialized()
        player.setOverlayRunning(true)
        player.setPaused(false)
        fixture.speech.muted.value = true
        player.speakCurrent()
        player.speakText("sample")
        assertTrue(fixture.speech.spokenWords.isEmpty())
        val before = player.snapshot.value.revision
        player.nextWord(expectedRevision = before)
        assertTrue(player.snapshot.value.revision != before)
        fixture.speech.muted.value = false
        val after = player.snapshot.value.revision
        player.nextWord(expectedRevision = after)
        assertEquals(after, player.snapshot.value.revision)
    }

    @Test fun failedServiceStartRestoresBookAndDoesNotOverrideARetry() = runTest {
        val fixture = createFixture()
        val player = fixture.coordinator
        player.ensureInitialized()
        val book = player.snapshot.value.currentWord
        val words = listOf(fixture.repo.getWordById(4L)!!)

        player.preparePlaylist("生词本", words)
        player.setOverlayRunning(false) // 模拟服务尚未报告运行状态就被拒绝启动
        player.restoreBookAfterPlaylistStops()
        assertNull(player.snapshot.value.playlistTitle)
        assertEquals(book, player.snapshot.value.currentWord)

        player.preparePlaylist("生词本", words)
        player.setOverlayRunning(false)
        player.preparePlaylist("近日已学", words)
        player.restoreBookAfterPlaylistStops()
        assertEquals("近日已学", player.snapshot.value.playlistTitle)
    }

    @Test fun playlistUsesSuppliedOrderAndWrapsInBothDirections() = runTest {
        val fixture = createFixture()
        val player = fixture.coordinator
        val ids = listOf(4L, 1L, 7L)
        val words = ids.map { fixture.repo.getWordById(it)!! }

        assertTrue(player.preparePlaylist("收藏", words))
        assertEquals("收藏", player.snapshot.value.playlistTitle)
        assertEquals(ids, player.playlistIds())
        assertEquals(1, player.snapshot.value.queueIndex)
        assertEquals(3, player.snapshot.value.queueTotal)
        assertEquals(7L, player.prevWord()?.id)
        assertEquals(4L, player.nextWord()?.id)
        player.seekPlaylist(1L)
        assertEquals(1L, player.snapshot.value.currentWord?.id)
        assertEquals(2, player.snapshot.value.queueIndex)
        player.seekPlaylist(6L)
        assertFalse(player.preparePlaylist("空列表", emptyList()))
        assertEquals(1L, player.snapshot.value.currentWord?.id)
    }

    @Test fun reopeningTheSamePlaylistPreservesItsReadingRevisionAndCurrentWord() = runTest {
        val fixture = createFixture()
        val player = fixture.coordinator
        val words = listOf(4L, 1L, 7L).map { fixture.repo.getWordById(it)!! }
        assertTrue(player.preparePlaylist("收藏", words))
        player.setOverlayRunning(true)
        player.seekPlaylist(7L)
        val revision = player.snapshot.value.revision
        val stops = fixture.speech.stopCalls

        assertTrue(player.preparePlaylist("收藏", words.map { it.copy() }))
        assertEquals(revision, player.snapshot.value.revision)
        assertEquals(stops, fixture.speech.stopCalls)

        player.setOverlayRunning(false)
        player.restoreBookAfterPlaylistStops()
        assertNull(player.snapshot.value.playlistTitle)
        assertTrue(player.preparePlaylist("收藏", words))
        assertEquals(7L, player.snapshot.value.currentWord?.id)
        assertEquals(3, player.snapshot.value.queueIndex)

        assertTrue(player.preparePlaylist("收藏", listOf(words[1], words[0], words[2])))
        assertEquals(1L, player.snapshot.value.currentWord?.id)
        assertTrue(player.preparePlaylist("收藏", words.take(2)))
        assertEquals(4L, player.snapshot.value.currentWord?.id)
    }

    @Test fun pendingPlaylistCleanupPreservesAnExplicitRapidRestart() = runTest {
        val fixture = createFixture()
        val player = fixture.coordinator
        val words = listOf(4L, 1L).map { fixture.repo.getWordById(it)!! }
        assertTrue(player.preparePlaylist("收藏", words))
        player.setOverlayRunning(true)
        player.seekPlaylist(1L)
        player.setOverlayRunning(false)
        assertTrue(player.preparePlaylist("收藏", words))
        player.restoreBookAfterPlaylistStops()
        player.ensureInitialized()
        player.setOverlayRunning(true)
        assertEquals("收藏", player.snapshot.value.playlistTitle)
        assertEquals(1L, player.snapshot.value.currentWord?.id)
    }

    @Test fun preparingAServiceWithoutSelectingAPlaylistRestoresTheSuspendedBook() = runTest {
        val fixture = createFixture()
        val player = fixture.coordinator
        player.ensureInitialized()
        player.nextWord(recordStudyProgress = false)
        assertTrue(player.preparePlaylist("收藏", listOf(fixture.repo.getWordById(4L)!!)))
        player.setOverlayRunning(true)
        player.setOverlayRunning(false)

        player.ensureInitialized()
        player.setOverlayRunning(true)
        assertNull(player.snapshot.value.playlistTitle)
        assertEquals(2L, player.snapshot.value.currentWord?.id)
    }

    @Test fun cancellingPreviousAfterSpeechStopsStillPublishesTheNewWord() = runTest {
        val fixture = createFixture()
        val player = fixture.coordinator
        assertTrue(player.preparePlaylist("收藏", listOf(4L, 1L).map { fixture.repo.getWordById(it)!! }))
        player.setOverlayRunning(true)
        player.seekPlaylist(1L)
        val revision = player.snapshot.value.revision
        fixture.repo.beforeReadingFavorite = { yield() }
        val previous = async(start = CoroutineStart.LAZY) { player.prevWord() }
        fixture.speech.onStop = { previous.cancel() }
        previous.start()
        previous.join()
        assertTrue(previous.isCancelled)
        assertEquals(4L, player.snapshot.value.currentWord?.id)
        assertTrue(player.snapshot.value.revision > revision)
    }

    @Test fun backgroundWidgetGuardChecksForARetainedPlaylistBeforeMovingTheCursor() = runTest {
        val fixture = createFixture()
        val player = fixture.coordinator
        assertTrue(player.preparePlaylist("收藏", listOf(4L, 1L).map { fixture.repo.getWordById(it)!! }))
        val retained = player.snapshot.value
        player.nextWord(recordStudyProgress = false, allowAutoSpeak = false,
            canAutoAdvance = { player.snapshot.value.playlistTitle == null })
        assertEquals(retained, player.snapshot.value)
    }

    @Test fun widgetRefreshRotatesAnIdleBookAndPreservesAStoppedPlaylist() = runTest {
        val fixture = createFixture()
        val player = fixture.coordinator
        player.ensureInitialized()
        assertTrue(player.rotateIdleBookWidget())
        assertEquals(2L, player.snapshot.value.currentWord?.id)
        assertNull(fixture.repo.getProgress("alpha"))
        assertTrue(fixture.speech.spokenWords.isEmpty())

        val words = listOf(4L, 1L).map { fixture.repo.getWordById(it)!! }
        assertTrue(player.preparePlaylist("收藏", words))
        player.setOverlayRunning(true)
        player.seekPlaylist(1L)
        player.setOverlayRunning(false)
        player.restoreBookAfterPlaylistStops()
        assertTrue(player.rotateIdleBookWidget())
        assertEquals(3L, player.snapshot.value.currentWord?.id)
        assertTrue(player.preparePlaylist("收藏", words))
        assertEquals(1L, player.snapshot.value.currentWord?.id)
    }

    @Test fun playlistPreservesTheBookCursorWhenReturningToStudy() = runTest {
        val fixture = createFixture()
        val player = fixture.coordinator
        assertEquals(SessionStartResult.STARTED, player.prepareSession(StudySessionMode.LEARN))
        assertEquals(2L, player.nextWord()?.id)

        val ids = listOf(4L, 1L, 7L)
        assertTrue(player.preparePlaylist("最近学习", ids.map { fixture.repo.getWordById(it)!! }))
        player.seekPlaylist(7L)
        player.prevWord()
        player.nextWord()
        assertEquals("CET4", player.settings.value.dictKey)
        assertEquals(2L, fixture.settings.savedCursorId)
        assertEquals(2L, fixture.settings.bookCursor(player.settings.value))

        assertEquals(SessionStartResult.STARTED, player.prepareSession(StudySessionMode.LEARN))
        assertNull(player.snapshot.value.playlistTitle)
        assertEquals(listOf(2L, 3L), player.playlistIds())
        assertEquals(2L, player.snapshot.value.currentWord?.id)
        assertEquals(3L, player.nextWord()?.id)
        assertTrue(fixture.repo.getProgress("beta")!!.isLearned)
    }

    @Test fun seekingWithinAStudyBookMovesItsCursorWithoutLearningSkippedWords() = runTest {
        val fixture = createFixture()
        val player = fixture.coordinator
        assertEquals(SessionStartResult.STARTED, player.prepareSession(StudySessionMode.LEARN))
        assertEquals(listOf(1L, 2L, 3L), player.playlistIds())
        player.seekPlaylist(3L)
        assertEquals(3L, fixture.settings.bookCursor(player.settings.value))
        assertEquals(3, player.snapshot.value.queueIndex)
        assertNull(fixture.repo.getProgress("alpha"))
        assertNull(fixture.repo.getProgress("beta"))
        assertEquals(SessionStartResult.STARTED, player.prepareSession(StudySessionMode.LEARN))
        assertEquals("gamma", player.snapshot.value.currentWord?.word)
    }

    @Test fun returningFromPlaylistRestoresAWordSavedBeforePerBookCursors() = runTest {
        val fixture = createFixture(DisplaySettings(playOrder = PlayOrder.SEQ, lastWordId = 3L))
        val player = fixture.coordinator
        assertNull(fixture.settings.bookCursor(player.settings.value))
        assertTrue(player.preparePlaylist("收藏", listOf(fixture.repo.getWordById(7L)!!)))
        player.setOverlayRunning(true)
        player.setOverlayRunning(false)
        player.restoreBookAfterPlaylistStops()
        assertEquals(SessionStartResult.STARTED, player.prepareSession(StudySessionMode.LEARN))
        assertEquals(3L, player.snapshot.value.currentWord?.id)
    }

    @Test fun changingPlaylistOrderKeepsTheWordAndItsReadingRevision() = runTest {
        val fixture = createFixture()
        val player = fixture.coordinator
        val ids = listOf(7L, 2L, 6L, 3L, 5L, 4L, 1L)
        assertTrue(player.preparePlaylist("单词", ids.map { fixture.repo.getWordById(it)!! }))
        player.seekPlaylist(6L)
        val revision = player.snapshot.value.revision

        player.updateSettings { it.copy(playOrder = PlayOrder.RAND) }
        val shuffled = player.playlistIds()
        assertEquals(ids.toSet(), shuffled.toSet())
        assertFalse(ids == shuffled)
        assertEquals(6L, player.snapshot.value.currentWord?.id)
        assertEquals(revision, player.snapshot.value.revision)
        assertEquals(shuffled.indexOf(6L) + 1, player.snapshot.value.queueIndex)

        player.updateSettings { it.copy(playOrder = PlayOrder.SEQ) }
        assertEquals(ids, player.playlistIds())
        assertEquals(3, player.snapshot.value.queueIndex)
    }

    @Test fun playlistReviewsOnlyFullyHeardGloballyLearnedWords() = runTest {
        val repo = io.github.wordbar.data.RoomWordRepository(io.github.wordbar.data.InMemoryCatalogDao(),
            io.github.wordbar.data.InMemoryUserDao())
        repo.saveCustomBook("custom_other", "Other", repo.getWordsForDict("CET4"))
        repo.markWordLearned("inspect", dictKey = "custom_other")
        val player = DefaultWordPlaybackCoordinator(repo,
            FakeSettingsRepository(DisplaySettings(dictKey = "CET4", playOrder = PlayOrder.SEQ, backgroundListening = false)),
            StudyQueueEngine(Random(1)), FakeSpeechEngine())
        val date = StatsCalculator.formatDate(LocalDate.now())

        assertTrue(player.preparePlaylist("所有单词", repo.getWordsForDict("CET4")))
        player.setOverlayRunning(true)
        val skippedRevision = player.snapshot.value.revision
        assertEquals("vivid", player.nextWord()?.word)
        player.heard(skippedRevision)
        player.heard(player.snapshot.value.revision)
        assertEquals("inspect", player.nextWord()?.word)
        assertNull(repo.getProgress("vivid"))
        assertEquals(0, repo.getTodayDailyStat(date)?.reviewedCount)

        player.heard(player.snapshot.value.revision, manualEnd = true)
        assertTrue(player.snapshot.value.isPaused)
        assertEquals("vivid", player.nextWord()?.word)
        assertFalse(player.snapshot.value.isPaused)
        assertEquals(1, repo.getTodayDailyStat(date)?.learnedCount)
        assertEquals(1, repo.getTodayDailyStat(date)?.reviewedCount)
        assertEquals(1, player.snapshot.value.todayReviewed)
        assertNull(repo.getTodayDailyStat(date, "CET4"))
        assertEquals(0, repo.getTodayDailyStat(date, "custom_other")?.reviewedCount)

        player.addStudySeconds(15, date, dictKey = null)
        player.addStudySeconds(5, date)
        assertEquals(20, repo.getTodayDailyStat(date)?.studySeconds)
        assertNull(repo.getTodayDailyStat(date, "CET4"))
        assertEquals(SessionStartResult.STARTED, player.prepareSession(StudySessionMode.LEARN))
        player.addStudySeconds(3, date)
        assertEquals(23, repo.getTodayDailyStat(date)?.studySeconds)
        assertEquals(3, repo.getTodayDailyStat(date, "CET4")?.studySeconds)
    }

    @Test fun manualNextCreditsOnlyTheCompletedRevisionAndPlaysTheNext() = runTest {
        val f = createFixture(DisplaySettings(playOrder = PlayOrder.SEQ, backgroundListening = true,
            displayMode = io.github.wordbar.model.DisplayMode.MANUAL))
        val player = f.coordinator
        player.ensureInitialized()
        player.setOverlayRunning(true)
        val first = player.snapshot.value.revision
        player.heard(first, manualEnd = true)
        assertTrue(player.snapshot.value.isPaused)
        player.nextWord()
        assertTrue(f.repo.getProgress("alpha")!!.isLearned)
        assertFalse(player.snapshot.value.isPaused)
        player.heard(first)
        player.nextWord()
        assertNull(f.repo.getProgress("beta"))
        assertEquals(1, player.snapshot.value.todayLearned)
    }

    @Test fun skippingUnheardBackgroundWordsNeverMarksProgress() = runTest {
        val f = createFixture(DisplaySettings(playOrder = PlayOrder.SEQ, backgroundListening = true))
        val player = f.coordinator
        player.ensureInitialized()
        player.setOverlayRunning(true)
        player.nextWord()
        player.nextWord()
        assertEquals(0, player.snapshot.value.todayLearned)
        assertNull(f.repo.getProgress("alpha"))
        assertNull(f.repo.getProgress("beta"))
    }

    @Test fun audibleBookStudyRequiresHearingEvenWhenFloatingBarIsDisabled() = runTest {
        val fixture = createFixture(DisplaySettings(playOrder = PlayOrder.SEQ, backgroundListening = false))
        val player = fixture.coordinator
        player.ensureInitialized()
        player.setOverlayRunning(true)
        player.nextWord()
        assertNull(fixture.repo.getProgress("alpha"))
        player.heard(player.snapshot.value.revision)
        player.nextWord()
        assertTrue(fixture.repo.getProgress("beta")!!.isLearned)
    }

    @Test fun silentLockScreenTimerMovesWithoutLearningEvenAfterPartialSpeech() = runTest {
        val fixture = createFixture(DisplaySettings(playOrder = PlayOrder.SEQ))
        val player = fixture.coordinator
        player.ensureInitialized()
        player.setOverlayRunning(true)
        player.heard(player.snapshot.value.revision)
        val output = PlaybackEnvironment(false, false, true, false)
            .output(barAvailable = false, speechEnabled = true, zeroVolume = true)
        player.nextWord(
            recordStudyProgress = output.creditAllowed,
            requireHeard = output != PlaybackOutput.VISIBLE,
            expectedRevision = player.snapshot.value.revision,
            canAutoAdvance = { output != PlaybackOutput.PAUSE },
        )
        assertEquals("beta", player.snapshot.value.currentWord?.word)
        assertNull(fixture.repo.getProgress("alpha"))
        assertEquals(0, player.snapshot.value.todayLearned)
    }

    @Test fun completedVisualTimerCreditsBookEvenWhenMediaVolumeSuppressedSpeech() = runTest {
        val fixture = createFixture(DisplaySettings(playOrder = PlayOrder.SEQ, autoSpeak = true))
        val player = fixture.coordinator
        player.ensureInitialized()
        player.setOverlayRunning(true)
        val revision = player.snapshot.value.revision
        player.nextWord(expectedRevision = revision, canAutoAdvance = { true })
        assertTrue(fixture.repo.getProgress("alpha")?.isLearned == true)
    }

    @Test fun silentBookStudyCreditsManualNextWithEitherFloatingBarPreference() = runTest {
        for (showFloatingBar in listOf(false, true)) {
            val fixture = createFixture(DisplaySettings(playOrder = PlayOrder.SEQ, autoSpeak = false,
                backgroundListening = showFloatingBar))
            val player = fixture.coordinator
            player.ensureInitialized()
            player.setOverlayRunning(true)
            player.nextWord()
            assertTrue(fixture.repo.getProgress("alpha")!!.isLearned)
        }
    }

    @Test fun mediaNextRejectsUnheardSilentBookWords() = runTest {
        val quietSettings = DisplaySettings(playOrder = PlayOrder.SEQ, autoSpeak = false)
        for (settings in listOf(quietSettings, quietSettings.copy(backgroundListening = true))) {
            val fixture = createFixture(settings)
            val player = fixture.coordinator
            player.ensureInitialized()
            player.setOverlayRunning(true)
            player.setPaused(true)

            assertEquals(2L, player.nextWord(allowAutoSpeak = false, requireHeard = true)?.id)
            assertNull(fixture.repo.getProgress("alpha"))
            assertEquals(0, player.snapshot.value.todayLearned)
            assertTrue(player.snapshot.value.isPaused)
        }
    }

    @Test fun mediaNextCreditsAlreadyHeardBookWordsWhilePaused() = runTest {
        val fixture = createFixture()
        val player = fixture.coordinator
        player.ensureInitialized()
        player.setOverlayRunning(true)
        player.heard(player.snapshot.value.revision)
        player.setPaused(true)

        assertEquals(2L, player.nextWord(allowAutoSpeak = false, requireHeard = true)?.id)
        assertTrue(fixture.repo.getProgress("alpha")!!.isLearned)
    }

    @Test fun stoppingServiceDuringNavigationDoesNotStartStandaloneSpeech() = runTest {
        val f = createFixture()
        val player = f.coordinator
        player.ensureInitialized()
        player.setOverlayRunning(true)
        f.speech.onStop = { player.setOverlayRunning(false) }
        player.nextWord()
        assertTrue(f.speech.spokenWords.isEmpty())
        player.setOverlayRunning(true)
        player.prevWord()
        assertTrue(f.speech.spokenWords.isEmpty())
    }

    @Test fun returningToReviewRestoresThePositionInThatBook() = runTest {
        val f = createFixture()
        f.repo.markWordLearned("alpha")
        f.repo.markWordLearned("beta")
        f.coordinator.ensureInitialized()
        f.coordinator.prepareSession(StudySessionMode.REVIEW)
        f.coordinator.nextWord()
        assertEquals("beta", f.coordinator.snapshot.value.currentWord?.word)
        f.coordinator.switchDict("GRE")
        f.coordinator.switchDict("CET4")
        f.coordinator.prepareSession(StudySessionMode.REVIEW)
        assertEquals("beta", f.coordinator.snapshot.value.currentWord?.word)
    }

    @Test fun publishedTodayCountersBelongToTheSelectedBook() = runTest {
        val repo = io.github.wordbar.data.RoomWordRepository(io.github.wordbar.data.InMemoryCatalogDao(),
            io.github.wordbar.data.InMemoryUserDao())
        repo.saveCustomBook("custom_two", "Two", repo.getWordsForDict("CET4"))
        val player = DefaultWordPlaybackCoordinator(repo, FakeSettingsRepository(DisplaySettings(dictKey = "CET4")),
            StudyQueueEngine(Random(1)), FakeSpeechEngine())
        player.ensureInitialized()
        player.nextWord()
        assertEquals(1, player.snapshot.value.todayLearned)
        player.switchDict("custom_two")
        assertEquals(0, player.snapshot.value.todayLearned)
        assertEquals(0, player.snapshot.value.todayReviewed)
        player.switchDict("CET4")
        assertEquals(1, player.snapshot.value.todayLearned)
    }

    @Test fun previousDoesNotWaitForRestoreAndMoveTheRestoredCursor() = runTest {
        val c = createFixture().coordinator
        c.ensureInitialized()
        c.setOverlayRunning(true)
        val current = c.snapshot.value
        c.withRestoreLock {
            assertEquals(current.currentWord, kotlinx.coroutines.withTimeoutOrNull(1000L) { c.prevWord() })
        }
        assertEquals(current.currentWord, c.snapshot.value.currentWord)
    }

    @Test fun restoreBlocksBackgroundNavigationAndReleasesAfterFailure() = runTest {
        val c = createFixture().coordinator
        c.ensureInitialized()
        val word = c.snapshot.value.currentWord
        val result = runCatching {
            c.withRestoreLock {
                assertTrue(c.restoring.value)
                c.nextWord(recordStudyProgress = false)
                error("disk")
            }
        }
        assertEquals("disk", result.exceptionOrNull()?.message)
        assertFalse(c.restoring.value)
        assertEquals(word, c.snapshot.value.currentWord)
    }

    @Test
    fun navigationInvalidatesSpeechBeforeStopCanWakeAnInterruptedChineseStep() = runTest {
        val fixture = createFixture()
        val player = fixture.coordinator
        player.ensureInitialized()
        player.setOverlayRunning(true)
        val interrupted = mutableListOf<String>()
        fixture.speech.onStop = {
            val stillDisplayed = player.snapshot.value
            interrupted += stillDisplayed.currentWord!!.word
            assertFalse(player.isCurrentReading(stillDisplayed.revision))
        }
        val first = player.snapshot.value.revision
        assertTrue(player.isCurrentReading(first))
        player.nextWord()
        val second = player.snapshot.value.revision
        assertFalse(player.isCurrentReading(first))
        assertTrue(player.isCurrentReading(second))
        player.prevWord()
        assertEquals(listOf("alpha", "beta"), interrupted)
        assertFalse(player.isCurrentReading(second))
        assertTrue(player.isCurrentReading(player.snapshot.value.revision))
        fixture.speech.onStop = {}
        player.updateSettings { it.copy(autoSpeak = false) }
        assertFalse(player.isCurrentReading(player.snapshot.value.revision))
    }

    @Test
    fun autoAdvanceRechecksPlanAfterWaitingForSettingsUpdate() = runTest {
        val fixture = createFixture()
        val player = fixture.coordinator
        player.ensureInitialized()
        player.setOverlayRunning(true)
        val before = player.snapshot.value
        val plans = player.settings.value.plans
        lateinit var pending: Deferred<WordEntry?>
        player.updateSettings { settings ->
            // 更新持锁且新方案尚未发布时，让计时任务排队等待。
            pending = async(start = CoroutineStart.UNDISPATCHED) {
                player.nextWord(expectedRevision = before.revision, canAutoAdvance = {
                    player.settings.value.plans == plans
                })
            }
            settings.copy(plans = ReadingPlans.fromLegacy(ReadingMode.WORD))
        }
        assertEquals(before.currentWord, pending.await())
        assertEquals(before, player.snapshot.value)
        assertNull(fixture.repo.getProgress("alpha"))
    }

    @Test
    fun restoringMutedSettingsInvalidatesReadingBeforeStopResumesSpeech() = runTest {
        val fixture = createFixture()
        val player = fixture.coordinator
        player.ensureInitialized()
        player.setOverlayRunning(true)
        val revision = player.snapshot.value.revision
        fixture.settings.update { it.copy(autoSpeak = false) }
        fixture.speech.onStop = {
            assertFalse(player.settings.value.autoSpeak)
            assertFalse(player.isCurrentReading(revision))
        }
        player.refreshAfterExternalDataChange()
        assertEquals(1, fixture.speech.stopCalls)
    }

    @Test
    fun switchingToManualRejectsPendingAutomaticNavigation() = runTest {
        val fixture = createFixture()
        val player = fixture.coordinator
        player.ensureInitialized()
        player.setOverlayRunning(true)
        val before = player.snapshot.value
        player.updateSettings { it.copy(displayMode = io.github.wordbar.model.DisplayMode.MANUAL) }
        player.nextWord(expectedRevision = before.revision)
        assertEquals(before, player.snapshot.value)
    }

    @Test
    fun overlayPauseLetsCycleCancellationInterruptSpeechWithoutSignallingEngineFailure() = runTest {
        val fixture = createFixture()
        fixture.coordinator.ensureInitialized()
        fixture.coordinator.setOverlayRunning(true)
        fixture.coordinator.setPaused(true)
        assertTrue(fixture.coordinator.snapshot.value.isPaused)
        assertEquals(0, fixture.speech.stopCalls)
    }
    @Test
    fun overlayOwnsSpeechAndStaleTimerCannotSkipNewWord() = runTest {
        val fixture = createFixture(DisplaySettings(autoSpeak = true, playOrder = PlayOrder.SEQ))
        val player = fixture.coordinator
        player.ensureInitialized()
        player.setOverlayRunning(true)
        val before = player.snapshot.value.revision
        player.heard(before)
        player.nextWord()
        assertTrue(fixture.speech.spokenWords.isEmpty())
        assertEquals(WordChange.NEXT, player.snapshot.value.change)
        player.nextWord(expectedRevision = before)
        assertEquals("beta", player.snapshot.value.currentWord?.word)
        assertEquals(1, player.snapshot.value.todayLearned)
        player.prevWord()
        assertEquals(WordChange.PREVIOUS, player.snapshot.value.change)
        player.nextWord(expectedRevision = player.snapshot.value.revision)
        assertEquals(WordChange.AUTO, player.snapshot.value.change)
    }

    @Test
    fun pausedOverlayRejectsPendingAdvanceAndSingleWordReviewRenewsCycle() = runTest {
        val fixture = createFixture()
        fixture.repo.markWordLearned("alpha", dateKey = "2026-12-01")
        val player = fixture.coordinator
        player.prepareSession(StudySessionMode.REVIEW)
        player.setOverlayRunning(true)
        val before = player.snapshot.value.revision
        player.setPaused(true)
        player.nextWord(expectedRevision = before)
        assertEquals(before, player.snapshot.value.revision)
        player.setPaused(false)
        player.nextWord(expectedRevision = before)
        assertTrue(player.snapshot.value.revision > before)
        assertEquals("alpha", player.snapshot.value.currentWord?.word)
    }


    @Test
    fun prepareSessionLearnLoadsOnlyUnlearnedAndReturnsEmptyUnlearnedWhenCompleted() = runTest {
        val fixture = createFixture()
        fixture.repo.markWordLearned("alpha", dateKey = "2026-12-01")
        fixture.coordinator.ensureInitialized()

        val result = fixture.coordinator.prepareSession(StudySessionMode.LEARN)
        assertEquals(SessionStartResult.STARTED, result)
        val snap = fixture.coordinator.snapshot.value
        assertEquals(StudySessionMode.LEARN, snap.sessionMode)
        assertEquals(2, snap.queueTotal)
        assertEquals(1, snap.activeBookLearnedCount)
        assertEquals(2, snap.activeBookUnlearnedCount)
        assertEquals(3, snap.activeBookTotalCount)
        assertEquals("beta", snap.currentWord?.word)

        fixture.coordinator.nextWord(recordStudyProgress = false)
        assertEquals("gamma", fixture.coordinator.snapshot.value.currentWord?.word)
        fixture.coordinator.nextWord(recordStudyProgress = false)
        assertEquals("beta", fixture.coordinator.snapshot.value.currentWord?.word)

        // 先在仓库中学完剩余单词，再请求开始新词学习。
        fixture.repo.markWordLearned("beta", dateKey = "2026-12-01")
        fixture.repo.markWordLearned("gamma", dateKey = "2026-12-01")
        val emptyResult = fixture.coordinator.prepareSession(StudySessionMode.LEARN)
        assertEquals(SessionStartResult.EMPTY_UNLEARNED, emptyResult)
    }

    @Test
    fun prepareSessionReviewLoadsOnlyLearnedAndReturnsEmptyLearnedWhenZeroLearned() = runTest {
        val fixture = createFixture()
        fixture.coordinator.ensureInitialized()

        val emptyReview = fixture.coordinator.prepareSession(StudySessionMode.REVIEW)
        assertEquals(SessionStartResult.EMPTY_LEARNED, emptyReview)
        assertEquals(StudySessionMode.LEARN, fixture.coordinator.snapshot.value.sessionMode)
        assertEquals("alpha", fixture.coordinator.snapshot.value.currentWord?.word)

        fixture.repo.markWordLearned("alpha", dateKey = "2026-12-01")
        fixture.repo.markWordLearned("gamma", dateKey = "2026-12-02")

        val started = fixture.coordinator.prepareSession(StudySessionMode.REVIEW)
        assertEquals(SessionStartResult.STARTED, started)
        val snap = fixture.coordinator.snapshot.value
        assertEquals(StudySessionMode.REVIEW, snap.sessionMode)
        assertEquals(2, snap.queueTotal)
        assertEquals("alpha", snap.currentWord?.word)

        fixture.coordinator.nextWord(recordStudyProgress = false)
        assertEquals("gamma", fixture.coordinator.snapshot.value.currentWord?.word)
        fixture.coordinator.nextWord(recordStudyProgress = false)
        assertEquals("alpha", fixture.coordinator.snapshot.value.currentWord?.word)
    }

    @Test
    fun learnModeNextWordMarksLearnedRemovesFromQueueAndUpdatesCounts() = runTest {
        val fixture = createFixture(
            initialSettings = DisplaySettings(
                dictKey = "CET4",
                playOrder = PlayOrder.SEQ,
                sessionMode = StudySessionMode.LEARN,
                autoSpeak = true,
                hidePron = false,
            ),
        )
        fixture.coordinator.ensureInitialized()
        val today = StatsCalculator.formatDate(LocalDate.now())

        val next = fixture.coordinator.nextWord(recordStudyProgress = true)
        assertEquals("beta", next?.word)

        val alphaProgress = fixture.repo.getProgress("alpha")
        assertNotNull(alphaProgress)
        assertEquals(today, alphaProgress?.learnedDate)
        assertTrue(alphaProgress?.isLearned == true)

        val snap = fixture.coordinator.snapshot.value
        assertEquals("beta", snap.currentWord?.word)
        assertEquals(2, snap.queueTotal)
        assertEquals(1, snap.activeBookLearnedCount)
        assertEquals(2, snap.activeBookUnlearnedCount)
        assertEquals(1, snap.todayLearned)
        assertEquals(listOf("beta"), fixture.speech.spokenWords)

        // 关闭学习记录时不能把 beta 记为已学。
        fixture.coordinator.nextWord(recordStudyProgress = false)
        assertNull(fixture.repo.getProgress("beta"))
        assertEquals(1, fixture.coordinator.snapshot.value.todayLearned)
        assertEquals(2, fixture.coordinator.snapshot.value.queueTotal)
    }

    @Test
    fun learnModeFinishingLastUnlearnedWordAutoSwitchesToReviewWithToast() = runTest {
        val fixture = createFixture(
            initialSettings = DisplaySettings(
                dictKey = "CET4",
                playOrder = PlayOrder.SEQ,
                sessionMode = StudySessionMode.LEARN,
            ),
        )
        fixture.coordinator.ensureInitialized()

        fixture.coordinator.nextWord(recordStudyProgress = true) // 学完 alpha，切到 beta
        fixture.coordinator.nextWord(recordStudyProgress = true) // 学完 beta，切到 gamma
        assertEquals(1, fixture.coordinator.snapshot.value.queueTotal)
        assertEquals("gamma", fixture.coordinator.snapshot.value.currentWord?.word)

        val switchedWord = fixture.coordinator.nextWord(recordStudyProgress = true) // 学完 gamma，新词队列耗尽
        assertNotNull(switchedWord)

        val snap = fixture.coordinator.snapshot.value
        assertEquals(StudySessionMode.REVIEW, snap.sessionMode)
        assertEquals(StudySessionMode.REVIEW, fixture.settings.getCurrent().sessionMode)
        assertEquals(3, snap.queueTotal)
        assertEquals("本词书已学完，切换回顾", snap.toastMessage)
        assertEquals(3, snap.activeBookLearnedCount)
        assertEquals(0, snap.activeBookUnlearnedCount)
        assertEquals(3, snap.todayLearned)
    }

    @Test
    fun prevWordUsesSessionBackStackWithoutUnlearningAndForwardRedoDoesNotDoubleCount() = runTest {
        val fixture = createFixture(
            initialSettings = DisplaySettings(
                dictKey = "CET4",
                playOrder = PlayOrder.SEQ,
                sessionMode = StudySessionMode.LEARN,
            ),
        )
        fixture.coordinator.ensureInitialized()
        assertEquals("alpha", fixture.coordinator.snapshot.value.currentWord?.word)

        fixture.coordinator.nextWord(recordStudyProgress = true) // 学完 alpha，切到 beta
        fixture.coordinator.nextWord(recordStudyProgress = true) // 学完 beta，切到 gamma
        assertEquals("gamma", fixture.coordinator.snapshot.value.currentWord?.word)
        assertEquals(2, fixture.coordinator.snapshot.value.todayLearned)
        assertEquals(2, fixture.coordinator.snapshot.value.activeBookLearnedCount)

        // 回退两次查看刚学过的词，保留已学状态。
        val back1 = fixture.coordinator.prevWord()
        assertEquals("beta", back1?.word)
        assertTrue(fixture.repo.getProgress("beta")?.isLearned == true)
        assertEquals(2, fixture.coordinator.snapshot.value.todayLearned)
        assertEquals(2, fixture.coordinator.snapshot.value.activeBookLearnedCount)

        val back2 = fixture.coordinator.prevWord()
        assertEquals("alpha", back2?.word)
        assertTrue(fixture.repo.getProgress("alpha")?.isLearned == true)
        assertEquals(2, fixture.coordinator.snapshot.value.todayLearned)

        // 回看历史单词时切换收藏应更新当前状态，同时保留进度。
        assertTrue(fixture.coordinator.toggleFavorite("alpha"))
        assertTrue(fixture.coordinator.snapshot.value.isCurrentFavorite)
        assertEquals(2, fixture.coordinator.snapshot.value.todayLearned)
        assertEquals(2, fixture.coordinator.snapshot.value.activeBookLearnedCount)

        // 沿前进历史走两步，今日新增数和已学总数都不应重复累计。
        val fwd1 = fixture.coordinator.nextWord(recordStudyProgress = true)
        assertEquals("beta", fwd1?.word)
        assertFalse(fixture.coordinator.snapshot.value.isCurrentFavorite)
        assertEquals(2, fixture.coordinator.snapshot.value.todayLearned)
        assertEquals(2, fixture.coordinator.snapshot.value.activeBookLearnedCount)

        val fwd2 = fixture.coordinator.nextWord(recordStudyProgress = true)
        assertEquals("gamma", fwd2?.word)
        assertNull(fixture.repo.getProgress("gamma"))
        assertEquals(2, fixture.coordinator.snapshot.value.todayLearned)
        assertEquals(2, fixture.coordinator.snapshot.value.activeBookLearnedCount)

        // 前进历史已空，再前进才会学完 gamma 并从学习切换到回顾。
        fixture.coordinator.nextWord(recordStudyProgress = true)
        assertEquals(StudySessionMode.REVIEW, fixture.coordinator.snapshot.value.sessionMode)
        assertEquals(3, fixture.coordinator.snapshot.value.todayLearned)
        assertEquals(3, fixture.coordinator.snapshot.value.activeBookLearnedCount)
        assertEquals("本词书已学完，切换回顾", fixture.coordinator.snapshot.value.toastMessage)
    }

    @Test
    fun learnExhaustionWaitsUntilForwardRedoStackIsDrained() = runTest {
        val fixture = createFixture(
            initialSettings = DisplaySettings(
                dictKey = "CET4",
                playOrder = PlayOrder.SEQ,
                sessionMode = StudySessionMode.LEARN,
            ),
        )
        fixture.coordinator.ensureInitialized()

        fixture.coordinator.nextWord(recordStudyProgress = true) // 学完 alpha，切到 beta
        fixture.coordinator.nextWord(recordStudyProgress = true) // 学完 beta，切到最后一个新词 gamma
        assertEquals("gamma", fixture.coordinator.snapshot.value.currentWord?.word)

        // 回退到 beta 后，前进历史应保留 gamma。
        fixture.coordinator.prevWord()
        assertEquals("beta", fixture.coordinator.snapshot.value.currentWord?.word)
        assertEquals(StudySessionMode.LEARN, fixture.coordinator.snapshot.value.sessionMode)

        // 再次前进应回到 gamma，此时新词学习尚未结束。
        val redo = fixture.coordinator.nextWord(recordStudyProgress = true)
        assertEquals("gamma", redo?.word)
        assertEquals(StudySessionMode.LEARN, fixture.coordinator.snapshot.value.sessionMode)
        assertNull(fixture.repo.getProgress("gamma"))

        // 继续前进才学完 gamma，并在队列耗尽后切换到回顾。
        fixture.coordinator.nextWord(recordStudyProgress = true)
        assertEquals(StudySessionMode.REVIEW, fixture.coordinator.snapshot.value.sessionMode)
        assertEquals(3, fixture.coordinator.snapshot.value.todayLearned)
    }

    @Test
    fun reviewModeNextWordIncrementsTodayReviewedWithoutChangingOriginalLearnedDate() = runTest {
        val fixture = createFixture()
        fixture.repo.markWordLearned("alpha", dateKey = "2026-01-15", nowMillis = 1000L)
        fixture.repo.markWordLearned("beta", dateKey = "2026-01-16", nowMillis = 2000L)
        fixture.coordinator.ensureInitialized()

        assertEquals(SessionStartResult.STARTED, fixture.coordinator.prepareSession(StudySessionMode.REVIEW))
        assertEquals("alpha", fixture.coordinator.snapshot.value.currentWord?.word)

        val next = fixture.coordinator.nextWord(recordStudyProgress = true)
        assertEquals("beta", next?.word)

        val snap = fixture.coordinator.snapshot.value
        assertEquals(1, snap.todayReviewed)
        assertEquals(0, snap.todayLearned)
        val alphaProg = fixture.repo.getProgress("alpha")!!
        assertEquals("2026-01-15", alphaProg.learnedDate)
        assertEquals(1000L, alphaProg.learnedMillis)
        assertEquals(2, alphaProg.seenCount)
        assertTrue(alphaProg.lastReviewedMillis > 0L)
    }

    @Test
    fun prevWordWhenBackStackIsEmptyWrapsQueueBackwardWithoutMarkingLearned() = runTest {
        val fixture = createFixture(
            initialSettings = DisplaySettings(
                dictKey = "CET4",
                playOrder = PlayOrder.SEQ,
                sessionMode = StudySessionMode.LEARN,
            ),
        )
        fixture.coordinator.ensureInitialized()
        assertEquals("alpha", fixture.coordinator.snapshot.value.currentWord?.word)

        val wrappedBack = fixture.coordinator.prevWord()
        assertEquals("gamma", wrappedBack?.word)
        assertEquals("gamma", fixture.coordinator.snapshot.value.currentWord?.word)
        assertNull(fixture.repo.getProgress("gamma"))
        assertEquals(0, fixture.coordinator.snapshot.value.todayLearned)
        assertEquals(0, fixture.coordinator.snapshot.value.activeBookLearnedCount)
    }

    @Test
    fun switchDictAndResetAllProgressAutoFallbackBetweenLearnAndReview() = runTest {
        val fixture = createFixture(
            initialSettings = DisplaySettings(
                dictKey = "CET4",
                playOrder = PlayOrder.SEQ,
                sessionMode = StudySessionMode.LEARN,
            ),
        )
        // 六级已全部学完，GRE 尚无已学词。
        fixture.repo.markWordLearned("delta", dateKey = "2026-12-01")
        fixture.repo.markWordLearned("epsilon", dateKey = "2026-12-01")
        fixture.coordinator.ensureInitialized()

        // 切换到全部学完的词书时，从学习切换到回顾。
        fixture.coordinator.switchDict("CET6")
        assertEquals("CET6", fixture.coordinator.snapshot.value.dictKey)
        assertEquals(StudySessionMode.REVIEW, fixture.coordinator.snapshot.value.sessionMode)
        assertEquals(StudySessionMode.REVIEW, fixture.settings.getCurrent().sessionMode)
        assertEquals("delta", fixture.coordinator.snapshot.value.currentWord?.word)
        assertEquals(2, fixture.coordinator.snapshot.value.queueTotal)

        // 切换到尚无已学词的词书时，从回顾切换到学习。
        fixture.coordinator.switchDict("GRE")
        assertEquals("GRE", fixture.coordinator.snapshot.value.dictKey)
        assertEquals(StudySessionMode.LEARN, fixture.coordinator.snapshot.value.sessionMode)
        assertEquals(StudySessionMode.LEARN, fixture.settings.getCurrent().sessionMode)
        assertEquals("zeta", fixture.coordinator.snapshot.value.currentWord?.word)
        assertEquals(2, fixture.coordinator.snapshot.value.queueTotal)

        // 重置全部进度后，从回顾切换到学习。
        fixture.coordinator.switchDict("CET6")
        assertEquals(StudySessionMode.REVIEW, fixture.coordinator.snapshot.value.sessionMode)
        fixture.coordinator.resetAllProgress()
        val afterReset = fixture.coordinator.snapshot.value
        assertEquals(StudySessionMode.LEARN, afterReset.sessionMode)
        assertEquals(StudySessionMode.LEARN, fixture.settings.getCurrent().sessionMode)
        assertEquals("delta", afterReset.currentWord?.word)
        assertEquals(2, afterReset.queueTotal)
        assertEquals(0, afterReset.activeBookLearnedCount)
        assertEquals(0, afterReset.todayLearned)
        assertTrue(fixture.repo.getAllProgress().isEmpty())
    }

    @Test
    fun toggleFavoriteUpdatesDefaultVocabWithoutModifyingLearnedCounts() = runTest {
        val fixture = createFixture()
        fixture.coordinator.ensureInitialized()
        fixture.coordinator.setOverlayRunning(true)
        assertEquals("alpha", fixture.coordinator.snapshot.value.currentWord?.word)
        assertFalse(fixture.coordinator.snapshot.value.isCurrentFavorite)

        val favOn = fixture.coordinator.toggleFavorite("alpha")
        assertTrue(favOn)
        assertTrue(fixture.coordinator.snapshot.value.isCurrentFavorite)
        assertTrue(fixture.repo.isWordInDefaultVocab("alpha"))
        assertNull(fixture.coordinator.snapshot.value.toastMessage)
        assertEquals(0, fixture.coordinator.snapshot.value.activeBookLearnedCount)
        assertEquals(0, fixture.coordinator.snapshot.value.todayLearned)
        assertNull(fixture.repo.getProgress("alpha"))

        val favOff = fixture.coordinator.toggleFavorite("alpha")
        assertFalse(favOff)
        assertFalse(fixture.coordinator.snapshot.value.isCurrentFavorite)
        assertFalse(fixture.repo.isWordInDefaultVocab("alpha"))
        assertNull(fixture.coordinator.snapshot.value.toastMessage)
        assertEquals(0, fixture.coordinator.snapshot.value.activeBookLearnedCount)
        assertEquals(0, fixture.coordinator.snapshot.value.todayLearned)
    }

    @Test
    fun toastMessageSuppressedWhenOverlayStoppedAndClearedOnOverlayStart() = runTest {
        val fixture = createFixture()
        fixture.coordinator.ensureInitialized()
        assertFalse(fixture.coordinator.snapshot.value.isOverlayRunning)

        // 悬浮窗未运行时仍需更新收藏，但不应留下提示消息。
        assertTrue(fixture.coordinator.toggleFavorite("alpha"))
        assertTrue(fixture.coordinator.snapshot.value.isCurrentFavorite)
        assertNull(fixture.coordinator.snapshot.value.toastMessage)

        assertFalse(fixture.coordinator.toggleFavorite("alpha"))
        assertFalse(fixture.coordinator.snapshot.value.isCurrentFavorite)
        assertNull(fixture.coordinator.snapshot.value.toastMessage)

        // 没有已学词时，准备回顾不应留下提示消息。
        assertEquals(SessionStartResult.EMPTY_LEARNED, fixture.coordinator.prepareSession(StudySessionMode.REVIEW))
        assertNull(fixture.coordinator.snapshot.value.toastMessage)

        // 没有未学词时，准备学习不应留下提示消息。
        fixture.repo.markWordLearned("alpha", dateKey = "2026-12-10")
        fixture.repo.markWordLearned("beta", dateKey = "2026-12-10")
        fixture.repo.markWordLearned("gamma", dateKey = "2026-12-10")
        assertEquals(SessionStartResult.EMPTY_UNLEARNED, fixture.coordinator.prepareSession(StudySessionMode.LEARN))
        assertNull(fixture.coordinator.snapshot.value.toastMessage)

        // 悬浮窗开始运行时应清除先前跳词等操作留下的提示。
        val gamma = fixture.repo.getWordById(3L)!!
        fixture.coordinator.jumpToWord(gamma)
        assertEquals("已定位到 gamma", fixture.coordinator.snapshot.value.toastMessage)

        fixture.coordinator.setOverlayRunning(true)
        assertTrue(fixture.coordinator.snapshot.value.isOverlayRunning)
        assertNull(fixture.coordinator.snapshot.value.toastMessage)

        // 收藏状态通过星标反馈，悬浮窗重启后也不应重复提示。
        assertTrue(fixture.coordinator.toggleFavorite("gamma"))
        assertNull(fixture.coordinator.snapshot.value.toastMessage)
        fixture.coordinator.jumpToWord(gamma)
        assertEquals("已定位到 gamma", fixture.coordinator.snapshot.value.toastMessage)
        fixture.coordinator.setOverlayRunning(false)
        assertFalse(fixture.coordinator.snapshot.value.isOverlayRunning)
        assertNull(fixture.coordinator.snapshot.value.toastMessage)
    }

    @Test
    fun addStudySecondsPersistsPositiveDeltasAndIgnoresNonPositive() = runTest {
        val fixture = createFixture()
        fixture.coordinator.ensureInitialized()

        fixture.coordinator.addStudySeconds(0)
        fixture.coordinator.addStudySeconds(-15)
        assertEquals(0, fixture.repo.getTodayDailyStat()?.studySeconds ?: 0)

        fixture.coordinator.addStudySeconds(30)
        assertEquals(30, fixture.repo.getTodayDailyStat()?.studySeconds)

        fixture.coordinator.addStudySeconds(15)
        assertEquals(45, fixture.repo.getTodayDailyStat()?.studySeconds)
    }

    @Test
    fun preparingFirstSessionLoadsTheBookOnlyOnce() = runTest {
        val fixture = createFixture()
        fixture.repo.markWordLearned("beta")
        assertEquals(SessionStartResult.STARTED, fixture.coordinator.prepareSession(StudySessionMode.REVIEW))
        assertEquals("beta", fixture.coordinator.snapshot.value.currentWord?.word)
        assertEquals(1, fixture.repo.poolReads)
    }

    @Test
    fun advanceOnlyLoadsTheNewCatalogWord() = runTest {
        val fixture = createFixture()
        fixture.coordinator.ensureInitialized()
        fixture.repo.wordReads.clear()
        assertEquals("beta", fixture.coordinator.nextWord()?.word)
        assertEquals(listOf(2L), fixture.repo.wordReads)
        assertTrue(fixture.repo.getProgress("alpha")!!.isLearned)
    }

    @Test
    fun nextWordUsesLightweightTodayDailyStatInsteadOfFullStatsSummary() = runTest {
        val fixture = createFixture()
        fixture.coordinator.ensureInitialized()
        fixture.repo.fullStatsCalls = 0
        fixture.coordinator.nextWord(recordStudyProgress = true)
        assertEquals(
            "nextWord must use lightweight getTodayDailyStat instead of full getStatsSummary",
            0,
            fixture.repo.fullStatsCalls,
        )
    }

    @Test
    fun concurrentNextWordCallsAreSerializedAndAdvanceCleanlyOnceEach() = runTest {
        val fixture = createFixture()
        fixture.coordinator.ensureInitialized()

        val results = listOf(
            async { fixture.coordinator.nextWord(recordStudyProgress = true) },
            async { fixture.coordinator.nextWord(recordStudyProgress = true) },
        ).awaitAll()

        assertEquals(listOf("beta", "gamma"), results.map { it?.word })
        assertEquals("gamma", fixture.coordinator.snapshot.value.currentWord?.word)
        assertEquals(2, fixture.coordinator.snapshot.value.todayLearned)
        assertEquals(2, fixture.coordinator.snapshot.value.activeBookLearnedCount)
        assertTrue(fixture.repo.getProgress("alpha")?.isLearned == true)
        assertTrue(fixture.repo.getProgress("beta")?.isLearned == true)
        assertNull(fixture.repo.getProgress("gamma"))
    }

    @Test
    fun disablingAutomaticSpeechKeepsManualWordAndSentenceAvailable() = runTest {
        val fixture = createFixture()
        val player = fixture.coordinator
        player.ensureInitialized()
        player.speakCurrent()
        player.updateSettings { it.copy(autoSpeak = false) }
        assertEquals(1, fixture.speech.stopCalls)
        val before = player.snapshot.value
        player.updateSettings { it.copy(plans = ReadingPlans.fromLegacy(ReadingMode.WORD)) }
        assertEquals(before, player.snapshot.value)
        assertFalse(player.settings.value.autoSpeak)
        player.speakText("This is a test")
        player.speakCurrent()
        player.nextWord()
        assertEquals(listOf("alpha", "This is a test", "alpha"), fixture.speech.spokenWords)
    }

    @Test
    fun hiddenPhoneticsAllowSingleWidgetPronunciationAndManualSpeechWithAutoSpeakOff() = runTest {
        val fixture = createFixture()
        val player = fixture.coordinator
        player.ensureInitialized()
        player.updateSettings { it.copy(hidePron = true) }
        player.nextWord()
        assertEquals(listOf("beta"), fixture.speech.spokenWords)
        player.updateSettings { it.copy(autoSpeak = false) }
        player.nextWord()
        player.speakCurrent()
        player.speakText("A sentence")
        assertEquals(listOf("beta", "gamma", "A sentence"), fixture.speech.spokenWords)
    }

    @Test
    fun hiddenPronunciationLabelAllowsAudioWhileBackgroundRefreshStaysSilent() = runTest {
        val hiddenPron = createFixture(
            initialSettings = DisplaySettings(dictKey = "CET4", playOrder = PlayOrder.SEQ, autoSpeak = true, hidePron = true),
        )
        hiddenPron.coordinator.ensureInitialized()
        hiddenPron.coordinator.nextWord(recordStudyProgress = true)
        hiddenPron.coordinator.speakCurrent()
        assertEquals(listOf("beta", "beta"), hiddenPron.speech.spokenWords)

        val silentAdvance = createFixture(
            initialSettings = DisplaySettings(dictKey = "CET4", playOrder = PlayOrder.SEQ, autoSpeak = true, hidePron = false),
        )
        silentAdvance.coordinator.ensureInitialized()
        silentAdvance.coordinator.nextWord(recordStudyProgress = false, allowAutoSpeak = false)
        assertEquals("beta", silentAdvance.coordinator.snapshot.value.currentWord?.word)
        assertTrue(silentAdvance.speech.spokenWords.isEmpty())

        val missingVoice = createFixture(ttsAvailability = TtsAvailability.MISSING_ENGLISH_VOICE)
        missingVoice.coordinator.ensureInitialized()
        missingVoice.coordinator.speakCurrent()
        assertTrue(missingVoice.speech.spokenWords.isEmpty())
        assertTrue(missingVoice.coordinator.snapshot.value.toastMessage?.contains("语音") == true)
    }

    @Test
    fun persistLastWordIdDoesNotTriggerFullSettingsUpdate() = runTest {
        val fixture = createFixture()
        fixture.coordinator.ensureInitialized()
        fixture.settings.updateCalls = 0
        fixture.coordinator.nextWord(recordStudyProgress = true)
        assertEquals(0, fixture.settings.updateCalls)
        assertEquals(2L, fixture.settings.savedCursorId)
    }

    @Test
    fun emptyBookAndJumpToWordClearForwardRedoSafely() = runTest {
        val fixture = createFixture()
        fixture.coordinator.ensureInitialized()
        fixture.coordinator.nextWord(recordStudyProgress = true) // 学完 alpha，切到 beta
        fixture.coordinator.prevWord() // 回退到 alpha，前进历史中保留 beta

        val gamma = fixture.repo.getWordById(3L)!!
        fixture.coordinator.jumpToWord(gamma)
        assertEquals("gamma", fixture.coordinator.snapshot.value.currentWord?.word)
        assertEquals("已定位到 gamma", fixture.coordinator.snapshot.value.toastMessage)

        // 主动跳词已清空前进历史，再前进应学完 gamma 并正常切换到 beta。
        fixture.coordinator.nextWord(recordStudyProgress = true)
        assertTrue(fixture.repo.getProgress("gamma")?.isLearned == true)
        assertEquals("beta", fixture.coordinator.snapshot.value.currentWord?.word)

        // 切换到空词书时应返回安全的空状态。
        fixture.coordinator.switchDict("EMPTY")
        val emptySnap = fixture.coordinator.snapshot.value
        assertNull(emptySnap.currentWord)
        assertEquals(0, emptySnap.queueTotal)
        assertEquals(0, emptySnap.activeBookTotalCount)
        assertNull(fixture.coordinator.nextWord(recordStudyProgress = true))
        assertNull(fixture.coordinator.prevWord())
        assertEquals(SessionStartResult.EMPTY_UNLEARNED, fixture.coordinator.prepareSession(StudySessionMode.LEARN))
        assertEquals(SessionStartResult.EMPTY_LEARNED, fixture.coordinator.prepareSession(StudySessionMode.REVIEW))
    }

    private data class Fixture(
        val repo: FakeWordRepository,
        val settings: FakeSettingsRepository,
        val speech: FakeSpeechEngine,
        val widgetSync: FakeWidgetSync,
        val coordinator: DefaultWordPlaybackCoordinator,
    )

    private fun createFixture(
        initialSettings: DisplaySettings = DisplaySettings(
            dictKey = "CET4",
            playOrder = PlayOrder.SEQ,
            sessionMode = StudySessionMode.LEARN,
        ),
        ttsAvailability: TtsAvailability = TtsAvailability.READY,
    ): Fixture {
        val words = listOf(
            WordEntry(1L, "CET4", "alpha", "alpha", "ˈælfə", "ˈælfə", listOf(TransItem("n", "阿尔法")), emptyList(), emptyList()),
            WordEntry(2L, "CET4", "beta", "beta", "ˈbeɪtə", "ˈbiːtə", listOf(TransItem("n", "贝塔")), emptyList(), emptyList()),
            WordEntry(3L, "CET4", "gamma", "gamma", "ˈɡæmə", "ˈɡæmə", listOf(TransItem("n", "伽马")), emptyList(), emptyList()),
            WordEntry(4L, "CET6", "delta", "delta", "ˈdeltə", "ˈdeltə", listOf(TransItem("n", "德尔塔")), emptyList(), emptyList()),
            WordEntry(5L, "CET6", "epsilon", "epsilon", "ˈepsɪlɒn", "ˈepsɪlɒn", listOf(TransItem("n", "艾普西隆")), emptyList(), emptyList()),
            WordEntry(6L, "GRE", "zeta", "zeta", "ˈzeɪtə", "ˈziːtə", listOf(TransItem("n", "泽塔")), emptyList(), emptyList()),
            WordEntry(7L, "GRE", "eta", "eta", "ˈeɪtə", "ˈiːtə", listOf(TransItem("n", "伊塔")), emptyList(), emptyList()),
        )
        val bookNames = mapOf(
            "CET4" to "大学英语四级",
            "CET6" to "大学英语六级",
            "GRE" to "GRE词汇",
            "EMPTY" to "空词书",
        )
        val repo = FakeWordRepository(words, bookNames)
        val settings = FakeSettingsRepository(initialSettings)
        val speech = FakeSpeechEngine(ttsAvailability)
        val widgetSync = FakeWidgetSync()
        val coordinator = DefaultWordPlaybackCoordinator(
            repository = repo,
            settingsRepository = settings,
            queueEngine = StudyQueueEngine(Random(42)),
            speechEngine = speech,
            widgetSyncBridge = widgetSync,
        )
        return Fixture(repo, settings, speech, widgetSync, coordinator)
    }

    private class FakeSettingsRepository(initial: DisplaySettings) : SettingsRepository {
        private val state = MutableStateFlow(initial.clamped())
        var updateCalls = 0
        private val cursors = mutableMapOf<Pair<String, StudySessionMode>, Long>()
        override fun bookCursor(settings: DisplaySettings) = cursors[settings.dictKey to settings.sessionMode]
        override fun saveBookCursor(settings: DisplaySettings, wordId: Long) {
            cursors[settings.dictKey to settings.sessionMode] = wordId
        }
        override fun clearBookCursors() = cursors.clear()
        var savedCursorId = initial.lastWordId
        override val settings: Flow<DisplaySettings> = state
        override suspend fun getCurrent(): DisplaySettings = state.value
        override suspend fun getLastWordId(): Long = savedCursorId
        override suspend fun saveLastWordId(wordId: Long) {
            savedCursorId = wordId
        }
        override suspend fun update(transform: (DisplaySettings) -> DisplaySettings): DisplaySettings {
            updateCalls++
            val next = transform(state.value).clamped()
            state.value = next
            return next
        }
    }

    private class FakeSpeechEngine(
        initialAvailability: TtsAvailability = TtsAvailability.READY,
    ) : SpeechEngine {
        override val muted = MutableStateFlow(false)
        val spokenWords = mutableListOf<String>()
        override val availability: StateFlow<TtsAvailability> = MutableStateFlow(initialAvailability)
        override fun speak(text: String, accent: Accent, duckAudio: Boolean, speechRate: Float) {
            if (availability.value == TtsAvailability.READY) {
                spokenWords.add(text)
            }
        }
        override suspend fun speakAndWait(
            text: String, accent: Accent, duckAudio: Boolean, speechRate: Float, chinese: Boolean,
        ): Boolean = error("Only the overlay drives the reading cycle")
        var stopCalls = 0
        var onStop: () -> Unit = {}
        override fun stop() {
            stopCalls++
            onStop()
        }
        override fun release() {}
    }

    private class FakeWidgetSync : WidgetSyncBridge {
        var syncCount = 0
        var urgentCount = 0
        override fun requestSync(urgent: Boolean) {
            syncCount++
            if (urgent) urgentCount++
        }
    }

    private class FakeWordRepository(
        private val words: List<WordEntry>,
        private val bookNames: Map<String, String>,
    ) : WordRepository {
        var fullStatsCalls = 0
        private val progressMap = MutableStateFlow<Map<String, WordProgress>>(emptyMap())
        private val dailyMap = MutableStateFlow<Map<String, DailyStat>>(emptyMap())
        private val defaultVocabSet = MutableStateFlow<Set<String>>(emptySet())
        var beforeReadingFavorite: suspend () -> Unit = {}

        override suspend fun getAllDicts(): List<DictMeta> =
            bookNames.map { (key, name) ->
                val bookWords = words.filter { it.dictKey == key }
                val learned = bookWords.count { progressMap.value[it.wordLower]?.isLearned == true }
                DictMeta(key, name, bookWords.size, learned)
            }

        var poolReads = 0
        override suspend fun loadDictPool(dictKey: String): DictPool {
            poolReads++
            val resolvedKey = if (bookNames.containsKey(dictKey)) dictKey else bookNames.keys.first()
            val bookWords = words.filter { it.dictKey == resolvedKey }
            val ids = bookWords.map { it.id }.toLongArray()
            val pById = bookWords.mapNotNull { w ->
                progressMap.value[w.wordLower]?.let { w.id to it }
            }.toMap()
            return DictPool(resolvedKey, bookNames[resolvedKey] ?: resolvedKey, ids, pById)
        }

        override suspend fun getActiveBookProgress(dictKey: String): ActiveBookProgress {
            val resolvedKey = if (bookNames.containsKey(dictKey)) dictKey else bookNames.keys.first()
            val bookWords = words.filter { it.dictKey == resolvedKey }
            val learned = bookWords.count { progressMap.value[it.wordLower]?.isLearned == true }
            return ActiveBookProgress(
                dictKey = resolvedKey,
                dictName = bookNames[resolvedKey] ?: resolvedKey,
                totalCount = bookWords.size,
                learnedCount = learned,
            )
        }

        val wordReads = mutableListOf<Long>()
        override suspend fun getWordById(id: Long): WordEntry? {
            wordReads.add(id)
            return words.find { it.id == id }
        }
        override suspend fun searchWords(query: String, dictKey: String?, limit: Int): List<WordEntry> =
            words.filter { it.wordLower.contains(query.lowercase()) }.take(limit)

        override suspend fun getProgress(wordLower: String): WordProgress? =
            progressMap.value[wordLower.lowercase()]

        override suspend fun getAllProgress(): List<WordProgress> =
            progressMap.value.values.toList()

        override suspend fun markWordLearned(
            wordLower: String,
            dateKey: String,
            nowMillis: Long,
            dictKey: String?,
        ): WordProgress {
            val key = wordLower.trim().lowercase()
            val existing = progressMap.value[key]
            if (existing != null && existing.isLearned) {
                return existing
            }
            val updated = WordProgress(
                wordLower = key,
                learnedDate = dateKey,
                learnedMillis = nowMillis,
                lastReviewedMillis = existing?.lastReviewedMillis ?: 0L,
                seenCount = (existing?.seenCount ?: 0) + 1,
            )
            progressMap.value = progressMap.value + (key to updated)
            val stat = dailyMap.value[dateKey] ?: DailyStat(dateKey)
            dailyMap.value = dailyMap.value + (
                dateKey to stat.copy(
                    learnedCount = stat.learnedCount + 1,
                    shownCount = stat.shownCount + 1,
                )
            )
            return updated
        }

        override suspend fun recordWordReviewed(
            wordLower: String,
            dateKey: String,
            nowMillis: Long,
            dictKey: String?,
        ): WordProgress {
            val key = wordLower.trim().lowercase()
            val existing = progressMap.value[key]
            val updated = WordProgress(
                wordLower = key,
                learnedDate = existing?.learnedDate,
                learnedMillis = existing?.learnedMillis ?: 0L,
                lastReviewedMillis = nowMillis,
                seenCount = (existing?.seenCount ?: 0) + 1,
            )
            progressMap.value = progressMap.value + (key to updated)
            val stat = dailyMap.value[dateKey] ?: DailyStat(dateKey)
            dailyMap.value = dailyMap.value + (
                dateKey to stat.copy(
                    reviewedCount = stat.reviewedCount + 1,
                    shownCount = stat.shownCount + 1,
                )
            )
            return updated
        }

        override suspend fun recordLearnedWordReviewed(wordLower: String, dateKey: String, nowMillis: Long) {
            if (getProgress(wordLower)?.isLearned == true) recordWordReviewed(wordLower, dateKey, nowMillis)
        }

        override suspend fun addStudySeconds(deltaSeconds: Int, dateKey: String, dictKey: String?) {
            if (deltaSeconds <= 0) return
            val stat = dailyMap.value[dateKey] ?: DailyStat(dateKey)
            dailyMap.value = dailyMap.value + (dateKey to stat.copy(studySeconds = stat.studySeconds + deltaSeconds))
        }

        override suspend fun isWordInDefaultVocab(wordLower: String): Boolean {
            beforeReadingFavorite()
            return wordLower.trim().lowercase() in defaultVocabSet.value
        }

        override suspend fun toggleDefaultFavorite(wordLower: String, nowMillis: Long): Boolean {
            val key = wordLower.trim().lowercase()
            val nowFav = key !in defaultVocabSet.value
            defaultVocabSet.value = if (nowFav) {
                defaultVocabSet.value + key
            } else {
                defaultVocabSet.value - key
            }
            return nowFav
        }

        override suspend fun getTodayDailyStat(dateKey: String, dictKey: String?): DailyStat? = dailyMap.value[dateKey]

        override suspend fun getStatsSummary(rangeDays: Int, today: LocalDate): StatsSummary {
            fullStatsCalls++
            return StatsCalculator.buildSummary(dailyMap.value.values.toList(), progressMap.value.values.toList(), today, rangeDays)
        }

        override fun observeStatsSummary(rangeDays: Int): Flow<StatsSummary> =
            dailyMap.map { StatsCalculator.buildSummary(it.values.toList(), progressMap.value.values.toList(), LocalDate.now(), rangeDays) }

        override suspend fun getAllDailyStats(): List<DailyStat> = dailyMap.value.values.toList()

        override suspend fun restoreLearningData(
            progress: List<WordProgress>,
            dailyStats: List<DailyStat>,
            mode: RestoreMode,
        ) {
            progressMap.value = progress.associateBy { it.wordLower }
            dailyMap.value = dailyStats.associateBy { it.dateKey }
        }

        override suspend fun resetAllLearningData() {
            progressMap.value = emptyMap()
            dailyMap.value = emptyMap()
        }

        override suspend fun saveCustomBook(dictKey: String, name: String, words: List<WordEntry>) {}
        override suspend fun deleteCustomBook(dictKey: String) {}
    }
}
