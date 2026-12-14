package io.github.wordbar.engine

import io.github.wordbar.model.Accent
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

// 模拟回调缺失和迟到，验证旧请求不会释放或结束新请求占用的语音引擎。
@OptIn(ExperimentalCoroutinesApi::class)
class SpeechRequestsTest {
    private var stops = 0
    private var resetEngine = false
    private val tapScope = TestScope()
    private val requests = SpeechRequests(this, tapScope) {
        resetEngine = it
        stops++
    }

    @Test fun muteCancelsTapAndBlocksSpeechUntilExplicitlyReleased() = tapScope.runTest {
        val tap = requests.begin(waiting = false)
        requests.setMuted(true)
        assertFalse(tap.completed.await())
        assertEquals(1, stops)
        assertFalse(requests.read { error("must not submit while muted") })
        assertTrue(requests.muted.value)
        requests.setMuted(false)
        assertTrue(requests.read {
            requests.begin().also { requests.finish(it.id, true) }
        })
    }

    @Test
    fun standaloneTapResetsStuckInitializationAndAllowsRetry() = tapScope.runTest {
        val tap = requests.begin(waiting = false)
        testScheduler.advanceTimeBy(5_001L)
        assertTrue(resetEngine)
        assertTrue(requests.canRecheck(initializing = false))
        assertFalse(tap.completed.await())
    }

    @Test
    fun standaloneTapMissingCallbackReleasesSpeakerWithoutStoppingReplacement() = tapScope.runTest {
        val first = requests.begin(waiting = false)
        first.submitted.complete(Unit)
        testScheduler.advanceTimeBy(1_000L)
        val replacement = requests.begin(waiting = false)
        replacement.submitted.complete(Unit)
        testScheduler.advanceTimeBy(29_001L)
        assertEquals(replacement, requests.active)
        testScheduler.advanceTimeBy(1_000L)
        assertEquals(null, requests.active)
        assertEquals(2, stops)
        assertTrue(resetEngine)
    }

    @Test fun automaticReadingCanRecoverOnceFromAServiceDisconnect() = runTest {
        var attempts = 0
        assertTrue(requests.read(retryOnce = true) {
            requests.begin().also { requests.finish(it.id, ++attempts == 2) }
        })
        assertEquals(2, attempts)
    }

    @Test fun persistentFailureDoesNotLoopAndManualPlayCanRetry() = runTest {
        var attempts = 0
        assertFalse(requests.read(retryOnce = true) {
            check(++attempts <= 2)
            requests.begin().also { requests.finish(it.id, false) }
        })
        assertEquals(2, attempts)
        assertTrue(requests.read { requests.begin().also { requests.finish(it.id, true) } })
    }

    @Test fun stopForNavigationCancelsPendingReconnectEvenBeforeNextWordIsReady() = runTest {
        val result = async(start = CoroutineStart.UNDISPATCHED) {
            var attempts = 0
            requests.read(retryOnce = true) {
                requests.begin().also { requests.finish(it.id, ++attempts == 2) }
            }
        }
        requests.stop()
        assertFalse(result.await())
        assertEquals(0, stops)
    }

    @Test
    fun settingsCanRecheckVoicesOnlyWhenNoReadingOrTapOwnsTheSpeaker() = tapScope.runTest {
        assertFalse(requests.canRecheck(initializing = true))
        for (waiting in listOf(true, false)) {
            val active = requests.begin(waiting)
            active.submitted.complete(Unit)
            assertFalse(requests.canRecheck(initializing = false))
            requests.finish(active.id, true)
            assertTrue(requests.canRecheck(initializing = false))
        }
    }

    @Test
    fun tappingPronunciationDuringSpellingResumesInterruptedLetter() = tapScope.runTest {
        val spoken = mutableListOf<String>()
        val reading = async(start = CoroutineStart.UNDISPATCHED) {
            requests.read {
                requests.begin().also {
                    spoken.add(it.id)
                    it.submitted.complete(Unit)
                }
            }
        }
        val tap = requests.begin(waiting = false)
        tap.submitted.complete(Unit)
        testScheduler.runCurrent()
        assertEquals(1, spoken.size)
        assertFalse(reading.isCompleted)
        requests.finish(tap.id, true)
        testScheduler.runCurrent()
        assertEquals(2, spoken.size)
        requests.finish(spoken.last(), true)
        assertTrue(reading.await())
    }

    @Test
    fun lateCompletionCannotFinishReplacement() = runTest {
        val first = requests.begin()
        first.submitted.complete(Unit)
        val old = async(start = CoroutineStart.UNDISPATCHED) { requests.await(first) }
        val second = requests.begin()
        second.submitted.complete(Unit)
        val current = async(start = CoroutineStart.UNDISPATCHED) { requests.await(second) }

        assertFalse(old.await())
        requests.finish(first.id, true)
        requests.finish(null, true)
        testScheduler.runCurrent()
        assertFalse(current.isCompleted)
        requests.finish(second.id, true)
        assertTrue(current.await())
    }

    @Test
    fun stopDuringInitializationDiscardsPendingSpeech() = runTest {
        val pending = requests.begin()
        val result = async(start = CoroutineStart.UNDISPATCHED) { requests.await(pending) }
        requests.stop()
        assertFalse(result.await())
        assertEquals(0L, testScheduler.currentTime)
        assertFalse(resetEngine)
        assertEquals(null, requests.active)
    }

    @Test
    fun cancellationStopsOnlyItsOwnAudio() = runTest {
        val speech = requests.begin()
        speech.submitted.complete(Unit)
        val waiting = async(start = CoroutineStart.UNDISPATCHED) { requests.await(speech) }
        waiting.cancelAndJoin()
        assertEquals(1, stops)
        assertEquals(null, requests.active)
    }

    @Test
    fun missingInitializationTimesOutAfterFiveSeconds() = runTest {
        assertFalse(requests.await(requests.begin()))
        assertEquals(5_000L, testScheduler.currentTime)
        assertTrue(resetEngine)
        assertEquals(null, requests.active)
    }

    @Test
    fun missingCompletionStopsAudioAndFails() = runTest {
        val speech = requests.begin()
        speech.submitted.complete(Unit)
        assertFalse(requests.await(speech))
        assertEquals(1, stops)
        assertTrue("A stalled engine must be replaced before the next Play", resetEngine)
        assertEquals(null, requests.active)
    }

    @Test
    fun missingChineseNeverUsesEnglishOrDisablesTheNextWord() {
        val availability = MutableStateFlow(TtsAvailability.READY)
        val englishOnly = { locale: Locale -> if (locale == Locale.US) 0 else -2 }
        assertFalse(selectSpeechLanguage(Accent.US, true, availability, englishOnly))
        assertEquals(TtsAvailability.READY, availability.value)
        assertTrue(selectSpeechLanguage(Accent.UK, false, availability, englishOnly))
    }

    @Test
    fun missingEnglishStillShowsTheVoiceWarning() {
        val availability = MutableStateFlow(TtsAvailability.READY)
        assertFalse(selectSpeechLanguage(Accent.US, false, availability) { -1 })
        assertEquals(TtsAvailability.MISSING_ENGLISH_VOICE, availability.value)
    }
}
