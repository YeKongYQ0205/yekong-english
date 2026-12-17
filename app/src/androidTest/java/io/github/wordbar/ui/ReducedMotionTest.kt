package io.github.wordbar.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import io.github.wordbar.WordBarApplication
import io.github.wordbar.model.ThemeMode
import io.github.wordbar.ui.components.TabPages
import io.github.wordbar.ui.navigation.MainTab
import io.github.wordbar.ui.navigation.NavigationDock
import io.github.wordbar.ui.stats.DictPickerSheet
import io.github.wordbar.ui.theme.WordBarTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ReducedMotionTest {
    @get:Rule val ui = createComposeRule(effectContext = object : MotionDurationScale {
        override val scaleFactor = 0f
    })

    @Test fun bookPickerKeepsImportVisibleAndScrollsToTheLastBookWithMotionOff() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as WordBarApplication
        ui.setContent {
            WordBarTheme {
                DictPickerSheet(app.container, activeDictKey = "CET4", onDismiss = {})
            }
        }
        ui.waitUntil(10_000) {
            ui.onAllNodesWithText("GRE词汇").fetchSemanticsNodes().isNotEmpty()
        }
        val importButton = ui.onNodeWithText("导入本地词书", substring = true)
        importButton.assertIsDisplayed()
        ui.onNodeWithText("GRE词汇").performScrollTo().assertIsDisplayed()
        importButton.assertIsDisplayed()
        ui.onNodeWithText("完成").assertIsDisplayed()
    }

    @Test fun disablingSystemMotionSettlesBothPageAndSelectionWithoutWaiting() {
        ui.setContent {
            WordBarTheme(themeMode = ThemeMode.DARK) {
                var selected by remember { mutableStateOf(MainTab.HOME) }
                Column(Modifier.size(300.dp, 200.dp)) {
                    TabPages(selected, Modifier.weight(1f).testTag("content")) { page ->
                        Box(Modifier.fillMaxSize().background(if (page == MainTab.STATS) Color.Blue else Color.Black))
                    }
                    NavigationDock(selected) { selected = it }
                }
            }
        }
        val stats = ui.onNodeWithContentDescription("统计")
        ui.mainClock.autoAdvance = false
        stats.performClick()
        ui.mainClock.advanceTimeBy(64)
        val first = stats.assertIsSelected().captureToImage().asAndroidBitmap()
        assertEquals(Color.Blue, ui.onNodeWithTag("content").captureToImage().toPixelMap()[10, 10])
        ui.mainClock.autoAdvance = true
        assertTrue(first.sameAs(stats.captureToImage().asAndroidBitmap()))
    }
}
