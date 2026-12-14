package io.github.wordbar.engine

import io.github.wordbar.model.*
import io.github.wordbar.data.DictImporterExporter
import io.github.wordbar.model.ReadingKind.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

// 用虚拟时间检查每次发声和揭晓的顺序，避免设备语速影响断言。
@OptIn(ExperimentalCoroutinesApi::class)
class ReadingCycleTest {
    private val cat = WordEntry(1, "book", "cat", "cat", "", "", listOf(TransItem("n", "猫")), emptyList(), emptyList())
    private val config = DisplaySettings(autoSpeak = true)

    @Test fun readsOnlyMarkedSensesAcrossPartsOfSpeech() = runTest {
        val entry = DictImporterExporter.parseWordBookJson("""
            [{"word":"access","trans":[
                {"pos":"n","tran":"通道；使用权","focus":["使用权"]},
                {"pos":"v","tran":"获取；访问","focus":["访问"]}
            ]}]
        """, "custom_demo").single()
        val heard = mutableListOf<String>()
        ReadingCycle(entry, config.copy(plans = ReadingPlans().select("pair"))).run({}) {
            heard += it.textFor(overlayVisible = false)
            if (it.chinese) assertEquals("通道；使用权，获取；访问", it.textFor(overlayVisible = true))
            true
        }
        assertEquals(listOf("access", "使用权，访问"), heard)
    }

    @Test fun unmarkedWordReadsUpToTwoDistinctSensesPerPartOfSpeech() = runTest {
        val entry = cat.copy(trans = listOf(TransItem("n", "；猫；猫"), TransItem("n.", "猫科动物；小猫"),
            TransItem("v", "； 追赶 ; 寻找；搜寻"), TransItem("adj", "敏捷的")))
        val heard = mutableListOf<String>()
        ReadingCycle(entry, config).run({}) {
            if (it.chinese) heard += it.text
            true
        }
        assertEquals(listOf("猫，猫科动物，追赶，寻找，敏捷的"), heard)
    }

    @Test fun inlineLabelsAreNotSpokenAndParenthesesStayIntact() {
        val entry = cat.copy(trans = listOf(
            TransItem("", "n. 通道；入口（门；通路）；机会；v. 访问；获取；进入"),
        ))
        assertEquals("通道，入口（门；通路），访问，获取", entry.listeningMeanings().spoken)
    }

    @Test fun validFocusDisablesFallbackForTheWholeWord() {
        val entry = cat.copy(trans = listOf(
            TransItem("n", "通道；入口"), TransItem("v", "访问；获取", listOf("获取")),
        ))
        assertEquals("获取", entry.listeningMeanings().spoken)
    }

    @Test fun silentFollowSharesTheTimedStay() = runTest {
        val settings = config.copy(autoSpeak = false, staySec = 4, displayMode = DisplayMode.FOLLOW)
        assertTrue(ReadingCycle(cat, settings).run({}) { error("unexpected speech") })
        assertEquals(4000L, currentTime)
    }

    @Test fun aDockedWordKeepsItsRemainingReadingWindow() = runTest {
        val window = RevealWindow(testScheduler.timeSource)
        window.reveal(42)
        delay(400)
        window.setDocked(true)
        delay(3000)
        window.setDocked(false)
        window.awaitReadingTime(42)
        assertEquals(5000L, currentTime)
    }

    @Test fun revealProtectsOnlyTheCurrentWordAndOnlyTheRemainingTwoSeconds() = runTest {
        val window = RevealWindow(testScheduler.timeSource)
        window.reveal(42)
        delay(200)
        window.awaitReadingTime(41)
        assertEquals(200L, currentTime)
        window.awaitReadingTime(42)
        assertEquals(2000L, currentTime)
        window.awaitReadingTime(42)
        assertEquals(2000L, currentTime)
    }

    private fun plan(vararg steps: ReadingKind, gaps: List<Int>) =
        ReadingPlans().save(ReadingPlan("custom", "自定义", steps.toList(), gapsMs = gaps))

    @Test fun repeatedSpellingHasSeparateSegmentsAndWaitsOnlyBetweenSteps() = runTest {
        val settings = config.copy(
            plans = plan(ENGLISH, SPELL, SPELL, ENGLISH, gaps = listOf(0, 1000, 900)),
            afterReadSec = 0,
            afterReadHalf = true,
            hidePron = true,
        )
        val heard = mutableListOf<String>()
        val times = mutableListOf<Long>()
        val frames = mutableListOf<ReadingProgress>()
        val segments = mutableListOf<Int>()
        ReadingCycle(cat, settings).run(frames::add) {
            heard += it.text
            times += currentTime
            val progress = frames.last()
            assertEquals(4, progress.segments)
            assertEquals(progress.stepIndex, (progress.fraction * 4).toInt())
            segments += (progress.fraction * 4).toInt()
            delay(250)
            true
        }
        assertEquals(listOf("cat", "C", "A", "T", "C", "A", "T", "cat"), heard)
        assertEquals(listOf(0, 1, 1, 1, 2, 2, 2, 3), segments)
        assertEquals(listOf(0L, 250L, 500L, 750L, 2000L, 2250L, 2500L, 3650L), times)
        assertEquals(4400L, currentTime)
    }

    @Test fun firstChineseRevealsWithoutExtraDelayAndLaterEnglishKeepsAnswerVisible() = runTest {
        val settings = config.copy(
            plans = plan(ENGLISH, CHINESE, ENGLISH, CHINESE, gaps = listOf(1000, 800, 1000)),
            delayMeaning = true,
        )
        val events = mutableListOf<Pair<Long, String>>()
        var shown = false
        ReadingCycle(cat, settings).run({ shown = it.revealed }) {
            events += currentTime to it.text
            assertEquals(events.size > 1, shown)
            !it.chinese
        }
        assertEquals(listOf(0L to "cat", 1000L to "猫", 1800L to "cat", 2800L to "猫"), events)
    }

    @Test fun tapOnlySkipsEveryChineseStepAndKeepsOnlyNextExecutableIncomingGap() = runTest {
        val settings = config.copy(
            plans = plan(ENGLISH, CHINESE, CHINESE, ENGLISH, CHINESE, gaps = listOf(1000, 900, 800, 600)),
            hideTrans = true,
            afterReadSec = 0,
        )
        val events = mutableListOf<Pair<Long, String>>()
        ReadingCycle(cat, settings).run({ assertFalse(it.revealed) }) {
            events += currentTime to it.text
            true
        }
        assertEquals(listOf(0L to "cat", 800L to "cat"), events)
        assertEquals(800L, currentTime)
    }

    @Test fun pauseInGapKeepsTheRemainingWaitAndDoesNotReplayCompletedSpeech() = runTest {
        val settings = config.copy(plans = plan(ENGLISH, CHINESE, gaps = listOf(1000)))
        val events = mutableListOf<Pair<Long, String>>()
        val cycle = ReadingCycle(cat, settings, testScheduler.timeSource)
        suspend fun play() = cycle.run({}) { events += currentTime to it.text; true }
        val job = launch { play() }
        advanceTimeBy(437)
        job.cancelAndJoin()
        delay(2000)
        play()
        assertEquals(listOf(0L to "cat", 3000L to "猫"), events)
    }

    @Test fun manualSilenceNeitherRevealsNorStartsATimer() = runTest {
        val settings = config.copy(displayMode = DisplayMode.MANUAL, autoSpeak = false, delayMeaning = true)
        assertFalse(ReadingCycle(cat, settings).run({ assertFalse(it.revealed) }) { error("Muted") })
        assertEquals(0L, currentTime)
    }

    @Test fun pausedSilentCountdownStillRevealsExactlyHalfwayThroughActiveTime() = runTest {
        val settings = config.copy(autoSpeak = false, staySec = 3, delayMeaning = true)
        val cycle = ReadingCycle(cat, settings, testScheduler.timeSource)
        var revealedAt: Long? = null
        suspend fun play() = cycle.run({
            if (it.revealed && revealedAt == null) revealedAt = currentTime
        }) { error("Automatic speech disabled") }
        val job = launch { play() }
        advanceTimeBy(437)
        job.cancelAndJoin()
        delay(2000)
        assertTrue(play())
        assertEquals(3500L, revealedAt)
        assertEquals(5000L, currentTime)
    }

    @Test fun lateTtsCompletionAfterCancellationCannotAdvanceOrReveal() = runTest {
        val settings = config.copy(plans = plan(ENGLISH, gaps = emptyList()), delayMeaning = true)
        val frames = mutableListOf<ReadingProgress>()
        val job = launch {
            ReadingCycle(cat, settings).run(frames::add) {
                withContext(NonCancellable) { delay(1000) }
                true
            }
        }
        advanceTimeBy(300)
        val before = frames.toList()
        job.cancelAndJoin()
        assertEquals(before, frames)
    }

    @Test fun delayedAnswerSurvivesVoiceFailureAfterTimerExpires() = runTest {
        val settings = config.copy(displayMode = DisplayMode.FLASH, staySec = 2, delayMeaning = true)
        var revealedAt: Long? = null
        ReadingCycle(cat, settings).run({
            if (it.revealed && revealedAt == null) revealedAt = currentTime
        }) { delay(5000); false }
        assertTrue(currentTime - checkNotNull(revealedAt) >= 1000L)
    }

    @Test fun delayedAnswerRemainsReadableWithoutChineseVoiceOrExtraHold() = runTest {
        for (mode in listOf(ReadingMode.WORD, ReadingMode.FULL)) {
            var revealedAt: Long? = null
            val settings = config.copy(plans = ReadingPlans.fromLegacy(mode), delayMeaning = true, afterReadSec = 0)
            ReadingCycle(cat, settings).run({
                if (it.revealed && revealedAt == null) revealedAt = currentTime
            }) { !it.chinese }
            assertTrue(currentTime - checkNotNull(revealedAt) >= 1000L)
        }
    }

    @Test fun fullSequenceWaitsForEachUtteranceThenHoldsOneSecond() = runTest {
        val events = mutableListOf<ReadingStep>()
        val frames = mutableListOf<ReadingProgress>()
        val advance = ReadingCycle(cat, config).run(frames::add) {
            events.add(it)
            delay(2000)
            true
        }
        assertTrue(advance)
        assertEquals(listOf("cat","C","A","T","cat","猫"), events.map { it.text })
        assertEquals(listOf(0,1,2), events.mapNotNull { it.letter })
        assertEquals(listOf("猫"), events.filter { it.chinese }.map { it.text })
        assertEquals(15000L, currentTime)
        assertEquals(1f, frames.last().fraction, 0.001f)
    }

    @Test fun lettersSkipPunctuationButKeepOffsetsAndTapOnlyNeverSpeaksMeaning() = runTest {
        val steps = mutableListOf<ReadingStep>()
        ReadingCycle(cat.copy(word = "a-b"), config.copy(hideTrans = true)).run({}) {
            steps.add(it)
            true
        }
        assertEquals(listOf("a-b","A","B","a-b"), steps.map { it.text })
        assertEquals(listOf(0,2), steps.mapNotNull { it.letter })
    }

    @Test fun missingChineseStillRevealsAfterRepeatAndCanAdvance() = runTest {
        var shown = false
        assertTrue(ReadingCycle(cat, config.copy(delayMeaning = true)).run({ shown = it.revealed }) {
            assertEquals(it.chinese, shown)
            !it.chinese
        })
        assertTrue(shown)
    }

    @Test fun silentOrFailedReadingFallsBackToTimerAndManualDoesNotAdvance() = runTest {
        for (settings in listOf(config, config.copy(autoSpeak = false))) {
            val start = currentTime
            val frames = mutableListOf<ReadingProgress>()
            val silentSettings = settings.copy(
                displayMode = DisplayMode.FLASH, staySec = 3, delayMeaning = true,
            )
            var revealedAt: Long? = null
            assertTrue(ReadingCycle(cat, silentSettings).run({
                frames.add(it)
                if (it.revealed && revealedAt == null) revealedAt = currentTime - start
            }) {
                assertTrue(settings.autoSpeak)
                false
            })
            assertEquals(3000L, currentTime - start)
            assertEquals(1500L, revealedAt)
            assertTrue(frames.last().revealed)
        }
        assertFalse(ReadingCycle(cat, config.copy(displayMode = DisplayMode.MANUAL)).run({}) { true })
    }

    @Test fun timedModeHonorsMinimumWithoutCuttingOffSlowSpeech() = runTest {
        val settings = config.copy(
            displayMode = DisplayMode.FLASH,
            plans = ReadingPlans.fromLegacy(ReadingMode.WORD),
            staySec = 30,
        ).clamped()
        for (duration in listOf(200L, 24000L)) {
            val start = currentTime
            assertTrue(ReadingCycle(cat, settings).run({}) { delay(duration); true })
            assertEquals(maxOf(20000L, duration), currentTime - start)
        }
    }

    @Test fun followModePlaysAllFiveHoldDurations() = runTest {
        val wordOnly = config.copy(plans = ReadingPlans.fromLegacy(ReadingMode.WORD))
        val holds = listOf(
            Triple(0, false, 0L),
            Triple(0, true, 500L),
            Triple(1, false, 1000L),
            Triple(1, true, 1500L),
            Triple(2, false, 2000L),
        )
        for ((seconds, half, wait) in holds) {
            val start = currentTime
            val settings = wordOnly.copy(afterReadSec = seconds, afterReadHalf = half).clamped()
            assertTrue(ReadingCycle(cat, settings).run({}) { delay(300); true })
            assertEquals(300L + wait, currentTime - start)
        }
    }

    @Test fun backgroundNeverFallsBackToSilentAdvancement() = runTest {
        val audio = config.copy(displayMode = DisplayMode.FLASH)
        for (settings in listOf(audio, audio.copy(autoSpeak = false))) {
            val cycle = ReadingCycle(cat, settings)
            val start = currentTime
            assertFalse(cycle.run({}, requireAudio = { true }) { false })
            assertEquals(start, currentTime)
            if (settings == audio) {
                val heard = mutableListOf<String>()
                assertTrue(cycle.run({}, requireAudio = { true }) { heard.add(it.text); true })
                assertEquals("cat", heard.first())
            }
        }
    }

    @Test fun audioRequirementCanChangeMidUtteranceWithoutRestartingTheWord() = runTest {
        var outside = false
        val heard = mutableListOf<String>()
        val wordOnly = config.copy(plans = plan(ENGLISH, gaps = emptyList()))
        val cycle = ReadingCycle(cat, wordOnly, testScheduler.timeSource)

        assertTrue(cycle.run({}, requireAudio = { outside }) { step ->
            heard += step.text
            delay(250L)
            outside = true
            delay(250L)
            true
        })
        assertEquals(listOf("cat"), heard)
    }

    @Test fun leavingTheAppStopsASilentFallbackAndKeepsTheFailedWordForRetry() = runTest {
        var outside = false
        val wordOnly = config.copy(plans = plan(ENGLISH, gaps = emptyList()), staySec = 8)
        val cycle = ReadingCycle(cat, wordOnly, testScheduler.timeSource)

        val reading = async { cycle.run({}, requireAudio = { outside }) { false } }
        advanceTimeBy(200L)
        outside = true
        assertFalse(reading.await())
        assertEquals(200L, currentTime)

        val heard = mutableListOf<String>()
        assertTrue(cycle.run({}, requireAudio = { outside }) { heard += it.text; true })
        assertEquals(listOf("cat"), heard)
    }

    @Test fun playOnLockScreenRetriesInterruptedSilentFallbackAtTheFailedLetter() = runTest {
        val cycle = ReadingCycle(cat, config, testScheduler.timeSource)
        val heard = mutableListOf<String>()
        val reading = launch {
            cycle.run({}) { heard += it.text; it.text != "A" }
        }
        advanceTimeBy(750)
        reading.cancelAndJoin()
        assertEquals(listOf("cat", "C", "A"), heard)
        assertTrue(cycle.run({}, requireAudio = { true }) { heard.add(it.text) })
        assertEquals(listOf("cat", "C", "A", "A", "T", "cat", "猫"), heard)
    }

    @Test fun manualPlayRetriesAfterVoiceReturnsEvenWhenBackInTheApp() = runTest {
        val cycle = ReadingCycle(cat, config.copy(displayMode = DisplayMode.MANUAL))
        assertFalse(cycle.run({}) { false })
        val heard = mutableListOf<String>()
        assertFalse(cycle.run({}) { heard.add(it.text) })
        assertEquals(listOf("cat", "C", "A", "T", "cat", "猫"), heard)
        assertTrue(cycle.manualCompleted)
    }

    @Test fun pauseResumesFromInterruptedLetterAndSkipsNoWords() = runTest {
        val cycle = ReadingCycle(cat, config)
        val heard = mutableListOf<String>()
        val job = launch {
            cycle.run({}) {
                heard.add(it.text)
                if (it.text == "A") awaitCancellation()
                true
            }
        }
        advanceUntilIdle()
        job.cancelAndJoin()
        assertEquals(listOf("cat","C","A"), heard)
        cycle.run({}) { heard.add(it.text); true }
        assertEquals(listOf("cat","C","A","A","T","cat","猫"), heard)
    }
}
