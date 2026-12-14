package io.github.wordbar.ui

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import io.github.wordbar.WordBarApplication
import io.github.wordbar.model.DisplayMode
import io.github.wordbar.model.DisplaySettings
import io.github.wordbar.overlay.MeaningReveal
import io.github.wordbar.overlay.reveal
import io.github.wordbar.overlay.withReveal
import io.github.wordbar.ui.player.ListeningOptions
import io.github.wordbar.ui.settings.SettingsPage
import io.github.wordbar.ui.settings.SettingsScreen
import io.github.wordbar.ui.theme.WordBarTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class QuickSettingsUiTest {
    @get:Rule val ui = createComposeRule()
    private val container = (InstrumentationRegistry.getInstrumentation().targetContext
        .applicationContext as WordBarApplication).container
    private val coordinator = container.coordinator
    private lateinit var original: DisplaySettings
    private val wasMuted = container.speechEngine.muted.value

    @Before fun prepare() {
        runBlocking {
            coordinator.ensureInitialized()
            original = coordinator.settings.value
            coordinator.updateSettings {
                it.copy(displayMode = DisplayMode.FOLLOW).withReveal(MeaningReveal.IMMEDIATE)
            }
        }
        container.speechEngine.setMuted(false)
    }

    @After fun restore() {
        container.speechEngine.setMuted(wasMuted)
        if (::original.isInitialized) runBlocking {
            coordinator.updateSettings { original }
        }
    }

    private fun openOptions() {
        ui.setContent {
            WordBarTheme {
                var open by remember { mutableStateOf(true) }
                if (open) {
                    ListeningOptions(
                        container, coordinator.settings.collectAsState().value, remaining = null,
                        onDismiss = { open = false }, onStop = { open = false },
                    )
                }
            }
        }
    }

    @Test fun bothChoicesStaySelectedAndPersistWithoutClosingTheSheet() {
        openOptions()
        ui.onNodeWithText("手动").performScrollTo().performClick()
        ui.onNodeWithText("点击揭晓").performScrollTo().performClick()
        ui.waitUntil(5_000) {
            val settings = coordinator.settings.value
            settings.displayMode == DisplayMode.MANUAL && settings.reveal == MeaningReveal.TAP
        }
        ui.onNodeWithText("手动").assertIsSelected()
        ui.onNodeWithText("点击揭晓").assertIsSelected()
        val saved = runBlocking { container.settingsRepository.getCurrent() }
        assertEquals(DisplayMode.MANUAL, saved.displayMode)
        assertTrue(saved.hideTrans && !saved.delayMeaning)
        ui.onNodeWithText("停止随身听").performScrollTo().assertIsDisplayed()
    }

    @Test fun temporaryMuteLocksOnlyWordSwitchingAndPreservesTheSavedMode() {
        container.speechEngine.setMuted(true)
        openOptions()
        ui.onNodeWithText("定时").assertIsSelected().assertIsNotEnabled()
        ui.onNodeWithText("手动").assertIsNotEnabled()
        ui.onNodeWithText("延迟揭晓").performScrollTo().performClick()
        ui.waitUntil(5_000) { coordinator.settings.value.reveal == MeaningReveal.DELAYED }
        ui.onNodeWithText("解除静音", substring = true).performScrollTo().performClick()
        ui.onNodeWithText("跟读").assertIsEnabled().assertIsSelected()
        ui.onNodeWithText("延迟揭晓").assertIsSelected()
        assertEquals(DisplayMode.FOLLOW, runBlocking { container.settingsRepository.getCurrent() }.displayMode)
    }

    @Test fun profileCardAboveLearningSettingsReflectsOnlySavedChanges() {
        ui.setContent {
            WordBarTheme { SettingsScreen(container, SettingsPage.INDEX, {}, {}) }
        }
        val profile = ui.onNodeWithText("编辑个人资料").assertIsDisplayed().assertHasClickAction()
        val learning = ui.onNodeWithText("学习与播放")
        assertTrue(profile.fetchSemanticsNode().boundsInRoot.bottom <= learning.fetchSemanticsNode().boundsInRoot.top)
        ui.onNodeWithText("个人信息").assertDoesNotExist()
        profile.performClick()
        ui.onNodeWithText("个人资料").assertIsDisplayed()
        ui.onNode(hasSetTextAction()).performTextReplacement("不保存")
        ui.onNodeWithText("取消").performClick()
        profile.assertTextContains(original.userNickname)
        profile.performClick()
        val nickname = "随身听用户123456789012345"
        ui.onNode(hasSetTextAction()).performTextReplacement(nickname)
        ui.onNodeWithText("保存").performClick()
        ui.waitUntil(5_000) { coordinator.settings.value.userNickname == nickname }
        profile.assertTextContains(nickname)
    }
}
