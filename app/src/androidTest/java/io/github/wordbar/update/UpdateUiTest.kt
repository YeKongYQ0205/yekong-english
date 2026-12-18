package io.github.wordbar.update

import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import io.github.wordbar.ui.theme.WordBarTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

class UpdateUiTest {
    @get:Rule val ui = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private var stored = UpdatePreferences()
    private val device = object : UpdateDevice {
        override val pushAvailable = true
        override val canUpgrade = true
        override val foreground = true
        override fun load() = stored
        override fun save(value: UpdatePreferences) { stored = value }
        override fun configure(value: UpdatePreferences, previous: UpdatePreferences?) = true
        override fun post(release: Release) = error("前台不应发送通知")
        override fun clearNotification() = Unit
    }
    private val files = File(context.cacheDir, "update-ui-test").apply { mkdirs() }
    private val updates = Updates(scope, device, ReleaseClient("v1.3", files, { _, _ -> }) { url ->
        if (url.endsWith("yekong-english-v1.4.apk")) return@ReleaseClient "abc".byteInputStream()
        assertEquals(LATEST_API, url)
        val name = "yekong-english-v1.4.apk"
        """
            {"tag_name":"v1.4","draft":false,"prerelease":false,"body":"优化听词体验","assets":[
              {"name":"$name","state":"uploaded","size":3,
               "digest":"sha256:ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
               "browser_download_url":"https://github.com/YeKongYQ0205/yekong-english/releases/download/v1.4/$name"}
            ]}
        """.byteInputStream()
    })

    @After fun tearDown() = scope.cancel()

    @Test fun checkFromAboutAndPostpone() {
        ui.setContent {
            WordBarTheme {
                var show by remember { mutableStateOf(true) }
                if (show) AboutAppDialog(updates) { show = false }
                UpdateDialogs(updates)
            }
        }
        ui.onNodeWithText("自动检查更新").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("检查更新").performClick()
        dismissAvailable()
    }

    @Test fun declinePushStillShowsGitHubUpdate() {
        ui.setContent { WordBarTheme { UpdateDialogs(updates) } }
        ui.runOnIdle { updates.onStart() }
        ui.onNodeWithText("接收新版发布提醒？").assertIsDisplayed()
        ui.onNodeWithText("不开启").performClick()
        dismissAvailable()
        assertTrue(stored.automatic)
        assertFalse(stored.push)
    }

    @Test fun immediateUpdateWaitsForUserBeforeOpeningAndroidInstaller() {
        ui.setContent { WordBarTheme { UpdateDialogs(updates) } }
        ui.runOnIdle { updates.checkNow() }
        ui.waitUntil(timeoutMillis = 15_000) {
            ui.onAllNodesWithText("立即更新").fetchSemanticsNodes().isNotEmpty()
        }
        ui.onNodeWithText("立即更新").performClick()
        ui.waitUntil(timeoutMillis = 15_000) {
            ui.onAllNodesWithText("安装包已校验").fetchSemanticsNodes().isNotEmpty()
        }
        ui.onNodeWithText("稍后提醒").performClick()
        ui.runOnIdle { assertEquals(null, updates.dialog.value) }
    }

    @Test fun returningFromPermissionAfterRestartRechecksLocalApkAndWaitsForConfirmation() {
        ui.runOnIdle { updates.checkNow() }
        ui.waitUntil(timeoutMillis = 15_000) { updates.dialog.value is UpdateDialog.Available }
        ui.runOnIdle { updates.download() }
        ui.waitUntil(timeoutMillis = 15_000) { updates.dialog.value is UpdateDialog.Ready }
        ui.runOnIdle {
            val apk = (updates.dialog.value as UpdateDialog.Ready).apk
            assertTrue(updates.prepareForPermission(apk))
        }
        val restarted = Updates(scope, device, ReleaseClient("v1.3", files, { file, tag ->
            assertEquals("v1.4", tag)
            assertEquals("abc", file.readText())
        }) { throw AssertionError("恢复安装不应发起网络请求") })
        ui.setContent { WordBarTheme { UpdateDialogs(restarted) } }
        ui.runOnIdle { restarted.onStart() }
        ui.waitUntil(timeoutMillis = 15_000) {
            ui.onAllNodesWithText("安装包已校验").fetchSemanticsNodes().isNotEmpty()
        }
        ui.onNodeWithText("稍后提醒").performClick()
        ui.runOnIdle {
            assertEquals(null, stored.pendingInstall)
            assertEquals(null, restarted.dialog.value)
        }
    }

    private fun dismissAvailable() {
        ui.waitUntil(timeoutMillis = 15_000) {
            ui.onAllNodesWithText("发现新版本 v1.4").fetchSemanticsNodes().isNotEmpty()
        }
        ui.onNodeWithText("优化听词体验").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("稍后提醒").performClick()
        ui.runOnIdle { assertEquals("v1.4", stored.reminded) }
    }

    @Test fun installationOnlyGrantsTemporaryReadAccessToTheUpdateDirectory() {
        val intent = installIntent(context, File(context.cacheDir, "updates/verified.apk"))
        assertEquals("content", intent.data?.scheme)
        assertEquals("${context.packageName}.updates", intent.data?.authority)
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, intent.flags)
        assertEquals("application/vnd.android.package-archive", intent.type)
        assertThrows(IllegalArgumentException::class.java) {
            installIntent(context, File(context.cacheDir, "partial.apk"))
        }
    }
}
