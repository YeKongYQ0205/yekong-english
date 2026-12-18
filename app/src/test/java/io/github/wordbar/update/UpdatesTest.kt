package io.github.wordbar.update

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
class UpdatesTest {
    @get:Rule val cache = TemporaryFolder()
    private var tag = "v1.4"
    private var offline = false
    private var now = 123_456_789L
    private var checks = 0
    private val device = FakeDevice()
    private fun TestScope.updates() = createUpdates(StandardTestDispatcher(testScheduler))
    private fun CoroutineScope.createUpdates(
        io: CoroutineDispatcher,
        asset: () -> InputStream = { "abc".byteInputStream() },
    ) = Updates(
        this, device, ReleaseClient("v1.3", cache.root, { _, _ -> }) { url ->
            if (url != LATEST_API) return@ReleaseClient asset()
            checks++
            if (offline) throw IOException()
            val name = "yekong-english-$tag.apk"
            """
                {"tag_name":"$tag","draft":false,"prerelease":false,"assets":[
                  {"name":"$name","state":"uploaded","size":3,
                   "digest":"sha256:ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                   "browser_download_url":"https://github.com/YeKongYQ0205/yekong-english/releases/download/$tag/$name"}
                ]}
            """.byteInputStream()
        }, io, { now },
    )

    @Test fun lateNetworkErrorAfterCancelCannotReplaceNewCheckResult() = runBlocking {
        withTimeout(10_000) {
            val opened = CompletableDeferred<Unit>()
            val releaseRead = CountDownLatch(1)
            val updates = createUpdates(Dispatchers.IO) {
                opened.complete(Unit)
                check(releaseRead.await(8, TimeUnit.SECONDS))
                throw IOException()
            }
            updates.checkNow()
            updates.dialog.first { it is UpdateDialog.Available }
            updates.download()
            opened.await()
            val download = coroutineContext[Job]!!.children.single()
            try {
                updates.dismiss()
                tag = "v1.5"
                updates.checkNow()
                updates.dialog.first { it is UpdateDialog.Available }
            } finally {
                releaseRead.countDown()
            }
            download.join()
            assertEquals("v1.5", (updates.dialog.value as? UpdateDialog.Available)?.release?.version)
        }
    }

    @Test fun oldCurrentDialogCannotBlockPushAndStaysFreshOnReturn() = runTest {
        device.stored = UpdatePreferences(push = true, asked = true)
        val updates = updates()
        tag = "v1.3"
        updates.checkNow()
        advanceUntilIdle()
        assertEquals(UpdateDialog.Current, updates.dialog.value)
        device.foreground = false
        tag = "v1.4"
        assertTrue(updates.background(tag))
        assertEquals(listOf("v1.4"), device.notices)
        device.foreground = true
        updates.onStart()
        advanceUntilIdle()
        assertEquals("v1.4", (updates.dialog.value as? UpdateDialog.Available)?.release?.version)
    }

    @Test fun periodicCheckUpdatesStaleDialogEvenWithoutNotificationPermission() = runTest {
        val updates = updates()
        updates.checkNow()
        advanceUntilIdle()
        device.foreground = false
        device.allowed = false
        now += 6 * 60 * 60_000L
        tag = "v1.5"
        assertTrue(updates.background(null))
        assertEquals(2, checks)
        device.foreground = true
        updates.onStart()
        advanceUntilIdle()
        assertEquals("v1.5", (updates.dialog.value as? UpdateDialog.Available)?.release?.version)
    }

    @Test fun foregroundDisplayWithoutPostponeDoesNotRearmBackgroundNotification() = runTest {
        device.foreground = false
        val updates = updates()
        assertTrue(updates.background(null))
        now += 25 * 60 * 60_000L
        device.foreground = true
        updates.onStart()
        advanceUntilIdle()
        assertTrue(updates.dialog.value is UpdateDialog.Available)
        now += 25 * 60 * 60_000L
        device.foreground = false
        assertTrue(updates().background(null))
        assertEquals(listOf("v1.4"), device.notices)
    }

    @Test fun closingWithBackDoesNotOptInToAnotherNotification() = runTest {
        device.foreground = false
        val updates = updates()
        updates.background(null)
        device.foreground = true
        updates.checkNow()
        advanceUntilIdle()
        updates.dismiss()
        device.foreground = false
        now += 25 * 60 * 60_000L
        updates.background(null)
        assertEquals(listOf("v1.4"), device.notices)
    }

    @Test fun pendingInstallIsNotInterruptedByNewerVersionAndDismissShowsIt() = runTest {
        device.stored = UpdatePreferences(push = true, asked = true)
        val updates = updates()
        updates.checkNow()
        advanceUntilIdle()
        updates.download()
        advanceUntilIdle()
        tag = "v1.5"
        assertTrue(updates.background(tag))
        assertTrue(updates.dialog.value is UpdateDialog.Ready)
        updates.dismiss()
        advanceUntilIdle()
        assertEquals("v1.5", (updates.dialog.value as? UpdateDialog.Available)?.release?.version)
    }

    @Test fun processRestartDuringPermissionRestoresOnlyVerifiedApkEvenWhenOfflineAndAutomaticOff() = runTest {
        val first = updates()
        first.checkNow()
        advanceUntilIdle()
        first.download()
        advanceUntilIdle()
        val apk = (first.dialog.value as UpdateDialog.Ready).apk
        first.setAutomatic(false)
        assertTrue(first.prepareForPermission(apk))
        device.stored = Json.decodeFromString<UpdatePreferences>(Json.encodeToString(device.stored))
        offline = true
        val restarted = updates()
        restarted.onStart()
        advanceUntilIdle()
        assertEquals("v1.4", (restarted.dialog.value as? UpdateDialog.Ready)?.apk?.release?.version)
        assertEquals(1, checks)
        restarted.dismiss()
        val next = updates()
        next.onStart()
        advanceUntilIdle()
        assertNull(next.dialog.value)
    }

    @Test fun changedFileCannotBeRestoredOrReopenedAfterFailure() = runTest {
        val first = updates()
        first.checkNow()
        advanceUntilIdle()
        first.download()
        advanceUntilIdle()
        val apk = (first.dialog.value as UpdateDialog.Ready).apk
        assertTrue(first.prepareForPermission(apk))
        apk.file.writeText("bad")
        val restarted = updates()
        restarted.onStart()
        advanceUntilIdle()
        assertTrue(restarted.dialog.value is UpdateDialog.Failure)
        assertNull(device.stored.pendingInstall)
    }

    @Test fun permissionReturnRequiresExplicitInstallAndInstallerHandoffDoesNotRearmNotice() = runTest {
        device.foreground = false
        val first = updates()
        first.background(null)
        device.foreground = true
        first.checkNow()
        advanceUntilIdle()
        first.download()
        advanceUntilIdle()
        val apk = (first.dialog.value as UpdateDialog.Ready).apk
        assertTrue(first.prepareForPermission(apk))
        first.onStart()
        advanceUntilIdle()
        assertTrue(first.verifyForInstall(apk))
        assertTrue(first.dialog.value is UpdateDialog.Ready)
        first.dismiss()
        assertNull(device.stored.pendingInstall)
        assertNull(first.dialog.value)
        assertTrue(device.stored.notified)
        assertFalse(first.prepareForPermission(apk))
    }

    @Test fun declineConsentShowsUpdateFoundWhileInBackground() = runTest {
        device.pushAvailable = true
        val updates = updates()
        updates.onStart()
        device.foreground = false
        assertTrue(updates.background(null))
        device.foreground = true
        updates.dismiss()
        advanceUntilIdle()
        assertTrue(updates.dialog.value is UpdateDialog.Available)
        assertEquals(1, checks)
    }

    @Test fun lateOlderHintCannotReplaceHigherVersionWhileWaitingForInstall() = runTest {
        device.stored = UpdatePreferences(push = true, asked = true)
        val updates = updates()
        updates.checkNow()
        advanceUntilIdle()
        updates.download()
        advanceUntilIdle()
        tag = "v1.6"
        assertTrue(updates.background(tag))
        tag = "v1.5"
        assertTrue(updates.background(tag))
        updates.dismiss()
        assertEquals("v1.6", (updates.dialog.value as? UpdateDialog.Available)?.release?.version)
    }

    @Test fun tappingNewNotificationOnColdStartKeepsBothPermissionResumeAndManualCheck() = runTest {
        device.stored = UpdatePreferences(push = true, asked = true)
        val first = updates()
        first.checkNow()
        advanceUntilIdle()
        first.download()
        advanceUntilIdle()
        assertTrue(first.prepareForPermission((first.dialog.value as UpdateDialog.Ready).apk))
        device.foreground = false
        tag = "v1.5"
        assertTrue(first.background(tag))
        assertEquals(listOf("v1.5"), device.notices)
        device.foreground = true
        val restarted = updates()
        restarted.checkNow()
        restarted.onStart()
        advanceUntilIdle()
        assertEquals("v1.4", (restarted.dialog.value as UpdateDialog.Ready).apk.release.version)
        restarted.postpone()
        advanceUntilIdle()
        assertEquals("v1.5", (restarted.dialog.value as? UpdateDialog.Available)?.release?.version)
        assertTrue(device.stored.notified)
    }

    @Test fun stalePushResponseCannotReplaceANewerNotificationAfterRestart() = runTest {
        device.stored = UpdatePreferences(push = true, asked = true)
        device.foreground = false
        for (version in listOf("v1.6", "v1.5", "v1.6")) {
            tag = version
            assertTrue(updates().background(tag))
        }
        assertEquals(listOf("v1.6"), device.notices)
    }

    @Test fun periodicRefreshClearsWithdrawnAvailableRelease() = runTest {
        val updates = updates()
        updates.onStart()
        advanceUntilIdle()
        assertTrue(updates.dialog.value is UpdateDialog.Available)
        tag = "v1.3"
        device.foreground = false
        now += 6 * 60 * 60_000L
        assertTrue(updates.background(null))
        assertNull(updates.dialog.value)
    }

    @Test fun obsoleteQueuedPushAfterUpgradeDoesNotCheckOrRetry() = runTest {
        device.stored = UpdatePreferences(push = true, asked = true)
        val updates = updates()
        assertTrue(updates.background("v1.3"))
        assertEquals(0, checks)
    }

    @Test fun disablingAutomaticWhileNewVersionIsQueuedDropsIt() = runTest {
        device.stored = UpdatePreferences(push = true, asked = true)
        val updates = updates()
        updates.checkNow()
        advanceUntilIdle()
        updates.download()
        advanceUntilIdle()
        tag = "v1.5"
        assertTrue(updates.background(tag))
        updates.setAutomatic(false)
        updates.dismiss()
        advanceUntilIdle()
        assertNull(updates.dialog.value)
    }

    @Test fun startupAndPushCoalesceAndManualCheckIgnoresPostponement() = runTest {
        device.stored = UpdatePreferences(push = true, asked = true)
        val updates = updates()
        updates.onStart()
        updates.onStart()
        advanceUntilIdle()
        assertEquals(1, checks)
        assertTrue(updates.dialog.value is UpdateDialog.Available)
        updates.postpone()
        assertTrue(updates.background("v1.4"))
        assertNull(updates.dialog.value)
        assertTrue(device.notices.isEmpty())
        updates.checkNow()
        advanceUntilIdle()
        assertTrue(updates.dialog.value is UpdateDialog.Available)
        updates.postpone()
        tag = "v1.5"
        assertTrue(updates.background(tag))
        assertEquals(tag, (updates.dialog.value as UpdateDialog.Available).release.version)
    }

    @Test fun noPermissionFallsBackToForegroundAndPostponementSurvivesRestart() = runTest {
        device.foreground = false
        device.allowed = false
        assertTrue(updates().background(null))
        assertTrue(device.notices.isEmpty())
        device.foreground = true
        val first = updates()
        first.onStart()
        advanceUntilIdle()
        assertTrue(first.dialog.value is UpdateDialog.Available)
        first.postpone()
        now += 8 * 60 * 60_000
        val next = updates()
        next.onStart()
        advanceUntilIdle()
        assertNull(next.dialog.value)
        now += 17 * 60 * 60_000
        next.onStart()
        advanceUntilIdle()
        assertTrue(next.dialog.value is UpdateDialog.Available)
    }

    @Test fun sendsOneBackgroundNoticeAndRetriesIfReleaseIsNotVisibleYet() = runTest {
        device.foreground = false
        device.stored = UpdatePreferences(push = true, asked = true)
        val updates = updates()
        assertFalse(updates.background("v1.5"))
        assertTrue(device.notices.isEmpty())
        tag = "v1.5"
        assertTrue(updates.background(tag))
        assertTrue(updates.background(tag))
        assertTrue(updates.background(null))
        now += 36 * 60 * 60_000L
        assertTrue(updates().background(null))
        assertEquals(listOf(tag), device.notices)
        tag = "v1.6"
        assertTrue(updates.background(tag))
        assertEquals(listOf("v1.5", "v1.6"), device.notices)
    }

    @Test fun initializationFailureKeepsGithubChecksAndDoesNotShowPushAsEnabled() = runTest {
        device.pushAvailable = true
        device.pushWorks = false
        val updates = updates()
        updates.onStart()
        updates.setPush(true)
        advanceUntilIdle()
        assertFalse(updates.settings.value.push)
        assertFalse(device.stored.push)
        assertTrue(device.stored.automatic)
        assertTrue(updates.dialog.value is UpdateDialog.Available)
    }

    @Test fun explicitPostponementRearmsOneNotificationAfterOneDay() = runTest {
        val updates = updates()
        device.foreground = false
        assertTrue(updates.background(null))
        device.foreground = true
        updates.checkNow()
        advanceUntilIdle()
        updates.postpone()
        device.foreground = false
        now += 12 * 60 * 60_000L
        assertTrue(updates.background(null))
        assertEquals(listOf(tag), device.notices)
        now += 13 * 60 * 60_000L
        assertTrue(updates.background(null))
        assertEquals(listOf(tag, tag), device.notices)
    }

    @Test fun noPushBeforeOptInAndDisablingAutomaticChecksWithdrawsConsent() = runTest {
        device.pushAvailable = true
        val updates = updates()
        updates.onStart()
        assertEquals(UpdateDialog.Consent, updates.dialog.value)
        assertFalse(device.stored.push)
        assertTrue(updates.background("v1.4"))
        assertEquals(0, checks)
        updates.setPush(true)
        assertTrue(device.configured.last().push)
        updates.setAutomatic(false)
        assertFalse(device.configured.last().push)
        assertTrue(updates.background("v1.4"))
        updates.onStart()
        advanceUntilIdle()
        assertNull(updates.dialog.value)
        assertEquals(0, checks)
        updates.checkNow()
        advanceUntilIdle()
        assertTrue(updates.dialog.value is UpdateDialog.Available)
    }

    @Test fun failedAutomaticCheckStaysSilentAndManualHasRetry() = runTest {
        offline = true
        val updates = updates()
        updates.onStart()
        advanceUntilIdle()
        assertNull(updates.dialog.value)
        updates.checkNow()
        advanceUntilIdle()
        assertTrue(updates.dialog.value is UpdateDialog.Failure)
        tag = "v1.3"
        offline = false
        updates.checkNow()
        advanceUntilIdle()
        assertEquals(UpdateDialog.Current, updates.dialog.value)
    }

    @Test fun downloadIsExplicitAndCancelledWorkCannotReopenDialog() = runTest {
        val updates = updates()
        updates.checkNow()
        advanceUntilIdle()
        assertFalse(cache.root.walk().any { it.isFile })
        updates.download()
        updates.dismiss()
        advanceUntilIdle()
        assertNull(updates.dialog.value)
        updates.checkNow()
        advanceUntilIdle()
        updates.download()
        advanceUntilIdle()
        assertTrue(updates.dialog.value is UpdateDialog.Ready)
    }

    @Test fun nonOfficialInstallCanCheckButCannotDownloadAnIncompatibleApk() = runTest {
        device.canUpgrade = false
        val updates = updates()
        updates.checkNow()
        advanceUntilIdle()
        updates.download()
        advanceUntilIdle()
        assertTrue(updates.dialog.value is UpdateDialog.Available)
        assertFalse(cache.root.walk().any { it.isFile })
    }

    @Test fun customMessageOnlyAllowsAnExactNewVersionHint() {
        assertEquals("v1.4", releaseHint("yekong-release:v1.4", "v1.3"))
        listOf(null, "v1.4", "yekong-release:v1.3.0", "yekong-release:v1.5-beta",
            "yekong-release:v1.4\nhttps://example.org/apk", "yekong-release:v1.2").forEach {
            assertNull(releaseHint(it, "v1.3"))
        }
    }

    private class FakeDevice : UpdateDevice {
        override var foreground = true
        override var canUpgrade = true
        override var pushAvailable = false
        var pushWorks = true
        var allowed = true
        var stored = UpdatePreferences()
        val configured = mutableListOf<UpdatePreferences>()
        val notices = mutableListOf<String>()
        override fun load() = stored
        override fun save(value: UpdatePreferences) { stored = value }
        override fun configure(value: UpdatePreferences, previous: UpdatePreferences?): Boolean {
            configured.add(value)
            return !value.push || pushWorks
        }
        override fun post(release: Release): Boolean {
            if (allowed) notices += release.version
            return allowed
        }
        override fun clearNotification() = Unit
    }
}
