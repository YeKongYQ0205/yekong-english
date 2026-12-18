package io.github.wordbar.update

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PushRegistrationTest {
    private val sdk = FakePushService()

    @Test fun neverCallsTheSdkWithoutConsentOrAnOutstandingStop() = runTest {
        val push = PushRegistration(this, sdk)
        push.disable()
        push.enable()
        push.command(2003, 1)
        push.command(0, 42)
        advanceUntilIdle()
        assertTrue(sdk.calls.isEmpty())
        assertFalse(sdk.needsStop)
    }

    @Test fun reenableResumesOnlyAStoppedServiceAndChecksAgain() = runTest {
        val push = PushRegistration(this, sdk)
        sdk.consent = true
        push.enable()
        push.enable()
        runCurrent()
        push.command(2003, 0)
        advanceUntilIdle()
        sdk.consent = false
        push.disable()
        assertFalse(sdk.needsStop)
        sdk.consent = true
        push.enable()
        runCurrent()
        push.command(2004, 1)
        push.command(2003, 1)
        runCurrent()
        assertEquals("resume", sdk.calls.last())
        sdk.reply = { push.command(2003, 0) }
        advanceUntilIdle()
        push.command(2003, 1)
        advanceUntilIdle()
        assertEquals(listOf("init", "query", "stop", "init", "query", "resume", "query"), sdk.calls)
        assertTrue(sdk.needsStop)
    }

    @Test fun revocationWinsOverQueuedStatusRegistrationAndRetryCallbacks() = runTest {
        val push = PushRegistration(this, sdk)
        sdk.consent = true
        push.enable()
        runCurrent()
        push.command(2003, 1)
        sdk.consent = false
        push.disable()
        push.command(2003, 1)
        push.command(0, 42)
        advanceUntilIdle()
        assertEquals(listOf("init", "query", "stop"), sdk.calls)
        sdk.consent = true
        push.enable()
        runCurrent()
        push.command(2003, 1)
        runCurrent()
        sdk.consent = false
        push.disable()
        advanceUntilIdle()
        assertEquals(listOf("init", "query", "resume", "stop"), sdk.calls.takeLast(4))
    }

    @Test fun registrationFailureUnknownStatusTimeoutAndFailedResumeAllRollBack() = runTest {
        for (failure in listOf("registration", "unknown", "timeout", "resume", "stopped")) {
            val sdk = FakePushService()
            val push = PushRegistration(this, sdk)
            sdk.consent = true
            sdk.onFailure = { push.disable() }
            sdk.failResume = failure == "resume"
            if (failure == "stopped") sdk.reply = { push.command(2003, 1) }
            push.enable()
            runCurrent()
            when (failure) {
                "registration" -> {
                    push.command(2003, 0)
                    runCurrent()
                    push.command(0, 1005)
                }
                "unknown" -> push.command(2003, 42)
                "resume" -> push.command(2003, 1)
            }
            advanceUntilIdle()
            assertFalse(failure, sdk.consent)
            assertFalse(failure, sdk.needsStop)
            assertEquals(failure, listOf("failure", "stop"), sdk.calls.takeLast(2))
            assertTrue(sdk.calls.count { it == "resume" } <= 1)
        }
    }

    @Test fun failedStopIsRetriedOnRestartAndNewConsentCancelsPendingStop() = runTest {
        val push = PushRegistration(this, sdk)
        sdk.needsStop = true
        sdk.failStop = true
        push.disable()
        advanceUntilIdle()
        assertTrue(sdk.needsStop)
        assertEquals(listOf("stop", "stop"), sdk.calls)
        val restarted = PushRegistration(this, sdk)
        sdk.failStop = false
        restarted.disable()
        assertFalse(sdk.needsStop)
        sdk.needsStop = true
        sdk.failStop = true
        restarted.disable()
        sdk.consent = true
        sdk.reply = { restarted.command(2003, 0) }
        restarted.enable()
        advanceUntilIdle()
        assertEquals(listOf("stop", "init", "query"), sdk.calls.takeLast(3))
    }

    private class FakePushService : PushRegistration.Service {
        override var consent = false
        override var needsStop = false
        val calls = mutableListOf<String>()
        var failResume = false
        var failStop = false
        var reply: () -> Unit = {}
        var onFailure: () -> Unit = {}
        override fun initialize() { calls += "init" }
        override fun query() {
            calls += "query"
            reply()
        }
        override fun resume() {
            calls += "resume"
            check(!failResume)
        }
        override fun stop() {
            calls += "stop"
            check(!failStop)
        }
        override fun failed() {
            calls += "failure"
            consent = false
            onFailure()
        }
    }
}
