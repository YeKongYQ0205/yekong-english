package io.github.wordbar.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.platform.app.InstrumentationRegistry
import io.github.wordbar.WordBarApplication
import io.github.wordbar.model.DisplaySettings
import io.github.wordbar.model.PlaybackSnapshot
import io.github.wordbar.model.StudySessionMode
import io.github.wordbar.model.TransItem
import io.github.wordbar.model.WordAnimation
import io.github.wordbar.model.WordChange
import io.github.wordbar.model.WordEntry
import io.github.wordbar.ui.components.AnimatedStarButton
import io.github.wordbar.ui.components.BounceSurface
import io.github.wordbar.ui.components.PlayPauseIcon
import io.github.wordbar.ui.components.SegmentedRow
import io.github.wordbar.ui.components.TabPages
import io.github.wordbar.ui.components.WordListScaffold
import io.github.wordbar.ui.components.WordListSection
import io.github.wordbar.ui.components.slidingIndicator
import io.github.wordbar.ui.home.HomeScreen
import io.github.wordbar.ui.navigation.AppRoutes
import io.github.wordbar.ui.navigation.MainNavHost
import io.github.wordbar.ui.navigation.MainTab
import io.github.wordbar.ui.navigation.NavigationDock
import io.github.wordbar.ui.navigation.PendingNavTarget
import io.github.wordbar.ui.player.wordArrival
import io.github.wordbar.ui.stats.StatText
import io.github.wordbar.ui.stats.StatsScreen
import io.github.wordbar.ui.stats.statsState
import io.github.wordbar.ui.theme.WordBarTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class InteractionMotionTest {
    @get:Rule val ui = createComposeRule()

    @Test fun hiddenStatsKeepTheirLastResultAndResumeWithFreshData() {
        val days = MutableStateFlow(3)
        var active by mutableStateOf(false)
        ui.setContent {
            val result by days.statsState(active, initial = 0)
            BasicText("学习 $result 天")
        }
        ui.onNodeWithText("学习 0 天").assertIsDisplayed()
        ui.runOnIdle {
            assertEquals(0, days.subscriptionCount.value)
            active = true
        }
        ui.waitUntil { ui.onAllNodesWithText("学习 3 天").fetchSemanticsNodes().isNotEmpty() }
        ui.runOnIdle { active = false }
        ui.waitUntil { days.subscriptionCount.value == 0 }
        days.value = 7
        ui.onNodeWithText("学习 3 天").assertIsDisplayed()
        ui.runOnIdle { active = true }
        ui.waitUntil { ui.onAllNodesWithText("学习 7 天").fetchSemanticsNodes().isNotEmpty() }
        ui.runOnIdle { assertEquals(1, days.subscriptionCount.value) }
    }

    @Test fun preparedTabIsMeasuredOnceButOnlyTheSelectedTabIsInteractive() {
        var selected by mutableIntStateOf(0)
        var prepared by mutableStateOf(false)
        var created = 0
        var disposed = 0
        var measured = 0
        var taps = 0
        val measureProbe = Modifier.layout { child, constraints ->
            measured++
            val placeable = child.measure(constraints)
            layout(placeable.width, placeable.height) { placeable.place(0, 0) }
        }
        ui.setContent {
            TabPages(selected, Modifier.size(120.dp).testTag("host"), retained = 2.takeIf { prepared }) { tab ->
                if (tab == 2) {
                    DisposableEffect(Unit) {
                        created++
                        onDispose { disposed++ }
                    }
                    Box(Modifier.fillMaxSize().then(measureProbe).clickable { taps++ }) {
                        BasicText("统计卡片")
                    }
                } else {
                    Box(Modifier.fillMaxSize()) { BasicText("学习页") }
                }
            }
        }
        ui.runOnIdle {
            assertEquals(0, created)
            prepared = true
        }
        ui.onNodeWithText("统计卡片").assertDoesNotExist()
        ui.onNodeWithTag("host").performTouchInput { click() }
        ui.runOnIdle {
            assertEquals(1, created)
            assertEquals(1, measured)
            assertEquals(0, taps)
            selected = 2
        }
        ui.onNodeWithText("统计卡片").assertIsDisplayed().performClick()
        ui.runOnIdle { selected = 0 }
        ui.onNodeWithText("统计卡片").assertDoesNotExist()
        ui.onNodeWithTag("host").performTouchInput { click() }
        ui.runOnIdle { selected = 2 }
        ui.onNodeWithText("统计卡片").assertIsDisplayed()
        ui.runOnIdle {
            assertEquals(1, taps)
            assertEquals(1, created)
            assertEquals(1, measured)
            assertEquals(0, disposed)
            selected = 0
            prepared = false
        }
        ui.runOnIdle { assertEquals(1, disposed) }
    }

    @Test fun rapidTabSwitchesKeepTheLastSelectionAndRestoreTheTrend() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as WordBarApplication
        ui.setContent { WordBarTheme { MainNavHost(app.container) } }
        val home = ui.onNodeWithContentDescription("学习")
        val library = ui.onNodeWithContentDescription("词库")
        val stats = ui.onNodeWithContentDescription("统计")
        home.assertIsSelected()
        stats.performClick()
        ui.onNodeWithText("趋势").performClick()
        ui.onNodeWithText("30 天").performClick()
        library.performClick()
        ui.onNodeWithText("近日已学").assertIsDisplayed()

        ui.mainClock.autoAdvance = false
        home.performClick()
        ui.mainClock.advanceTimeByFrame()
        ui.onNodeWithText("近日已学").assertDoesNotExist()
        stats.performClick()
        ui.mainClock.advanceTimeByFrame()
        home.performClick()
        ui.mainClock.advanceTimeByFrame()
        stats.performClick()
        ui.mainClock.autoAdvance = true

        stats.assertIsSelected()
        home.assertIsNotSelected()
        library.assertIsNotSelected()
        ui.onNodeWithText("近日已学").assertDoesNotExist()
        ui.onNodeWithText("趋势").assertIsSelected()
        ui.onNodeWithText("30 天").assertIsSelected()
    }

    @Test fun tabSemanticsChangeImmediatelyWhileTheIndicatorTravelsWithoutMovingTheHitArea() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as WordBarApplication
        ui.setContent { WordBarTheme { MainNavHost(app.container) } }
        fun select(tab: SemanticsNodeInteraction) {
            val bounds = tab.fetchSemanticsNode().boundsInRoot
            ui.mainClock.autoAdvance = false
            tab.performClick()
            ui.mainClock.advanceTimeByFrame()
            ui.waitForIdle()
            tab.assertIsSelected()
            ui.mainClock.advanceTimeBy(80)
            val moving = tab.captureToImage().asAndroidBitmap()
            assertEquals(bounds, tab.fetchSemanticsNode().boundsInRoot)
            ui.mainClock.autoAdvance = true
            ui.waitForIdle()
            val settled = tab.assertIsSelected().captureToImage().asAndroidBitmap()
            assertFalse(moving.sameAs(settled))
            assertEquals(bounds, tab.fetchSemanticsNode().boundsInRoot)
            tab.performClick()
            assertTrue(settled.sameAs(tab.captureToImage().asAndroidBitmap()))
        }
        select(ui.onNodeWithContentDescription("统计"))
        select(ui.onNodeWithText("趋势"))
        select(ui.onNodeWithText("累计"))
        select(ui.onNodeWithContentDescription("学习"))
    }

    @Test fun draggingTheDockPreviewsWithoutNavigatingAndCommitsOnlyOnRelease() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as WordBarApplication
        ui.setContent { WordBarTheme { MainNavHost(app.container) } }
        val home = ui.onNodeWithContentDescription("学习")
        val library = ui.onNodeWithContentDescription("词库")
        val stats = ui.onNodeWithContentDescription("统计")
        val original = home.captureToImage().asAndroidBitmap()
        home.performTouchInput {
            down(center)
            moveTo(center + Offset(width.toFloat(), 0f))
        }
        home.assertIsSelected()
        library.assertIsNotSelected()
        ui.onNodeWithText("近日已学").assertDoesNotExist()
        assertFalse(original.sameAs(home.captureToImage().asAndroidBitmap()))
        home.performTouchInput { cancel() }
        assertTrue(original.sameAs(home.assertIsSelected().captureToImage().asAndroidBitmap()))

        home.performTouchInput {
            down(center)
            moveTo(center + Offset(width.toFloat(), 0f))
            moveTo(center + Offset(width * 2f, 0f))
            up()
        }
        stats.assertIsSelected()
        ui.onNodeWithText("学习日历").assertIsDisplayed()
        library.performTouchInput { click() }
        library.assertIsSelected()
        ui.onNodeWithText("近日已学").assertIsDisplayed()
    }

    @Test fun releasingAFastDockDragSettlesFromTheFingerPosition() {
        ui.setContent {
            WordBarTheme {
                var selected by remember { mutableStateOf(MainTab.HOME) }
                Box(Modifier.size(300.dp, 56.dp).testTag("dock")) {
                    NavigationDock(selected) { selected = it }
                }
            }
        }
        val home = ui.onNodeWithContentDescription("学习")
        val dock = ui.onNodeWithTag("dock")
        // 取图标上方一行，测量胶囊中心，不依赖主题颜色。
        val start = dock.captureToImage().toPixelMap()
        val y = start.height / 4
        val capsule = start[start.width / 6, y]
        fun centerX(): Float {
            val image = dock.captureToImage().toPixelMap()
            val pixels = (0 until image.width).filter { image[it, y] == capsule }
            return pixels.average().toFloat() / image.width
        }
        ui.mainClock.autoAdvance = false
        home.performTouchInput {
            down(center)
            moveTo(center + Offset(1.7f * width, 0f))
        }
        ui.mainClock.advanceTimeByFrame()
        val held = centerX()
        assertEquals(2.2f / 3f, held, .02f)
        home.performTouchInput { up() }
        ui.mainClock.advanceTimeByFrame()
        val released = centerX()
        assertTrue("Dock jumped back from $held to $released on release", released >= held - .02f)
        ui.mainClock.autoAdvance = true
        ui.onNodeWithContentDescription("统计").assertIsSelected()
        assertEquals(2.5f / 3f, centerX(), .02f)
    }

    @Test fun tappingEmptySpaceOnTheNewTabCannotTriggerThePreviousPage() {
        var selected by mutableIntStateOf(0)
        var clicks = 0
        ui.setContent {
            TabPages(selected, Modifier.size(120.dp).testTag("pages")) { tab ->
                val action = if (tab == 0) Modifier.clickable { clicks++ } else Modifier
                Box(Modifier.fillMaxSize().then(action))
            }
        }
        ui.mainClock.autoAdvance = false
        ui.runOnIdle { selected = 1 }
        ui.mainClock.advanceTimeByFrame()
        ui.onNodeWithTag("pages").performTouchInput { click() }
        ui.mainClock.autoAdvance = true
        ui.runOnIdle { assertEquals(0, clicks) }
    }

    @Test fun dockMirrorsDraggingAndDiscardsReleaseOutsideTheBar() {
        val changes = mutableListOf<MainTab>()
        ui.setContent {
            var selected by remember { mutableStateOf(MainTab.HOME) }
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                WordBarTheme {
                    Box(Modifier.size(300.dp, 150.dp), contentAlignment = Alignment.Center) {
                        NavigationDock(selected) {
                            changes += it
                            selected = it
                        }
                    }
                }
            }
        }
        val home = ui.onNodeWithContentDescription("学习")
        home.performTouchInput {
            down(center)
            moveTo(center - Offset(width.toFloat(), 0f))
            moveTo(center - Offset(width.toFloat(), height.toFloat()))
            up()
        }
        home.assertIsSelected()
        ui.runOnIdle { assertTrue(changes.isEmpty()) }
        home.performTouchInput { swipe(center, center - Offset(2f * width, 0f), 320) }
        ui.onNodeWithContentDescription("统计").assertIsSelected()
        ui.runOnIdle { assertEquals(listOf(MainTab.STATS), changes) }
    }

    @Test fun tabFadeCoversTheWholeFrameAndSettlesOnTheLastSelection() {
        var selected by mutableIntStateOf(0)
        val colors = listOf(Color.Black, Color.Blue, Color.Red)
        ui.setContent {
            TabPages(selected, Modifier.size(120.dp).background(Color.White).testTag("pages"), retained = 2) { tab ->
                Box(Modifier.fillMaxSize().background(colors[tab]))
            }
        }
        ui.mainClock.autoAdvance = false
        val pages = ui.onNodeWithTag("pages")
        ui.runOnIdle { selected = 2 }
        ui.mainClock.advanceTimeBy(112)
        val midway = pages.captureToImage().toPixelMap()
        val blend = midway[midway.width / 2, midway.height / 2]
        assertTrue("Should fade from black to red: $blend", blend.red in 0.08f..0.92f)
        assertEquals(0f, blend.green, .01f)
        assertEquals(0f, blend.blue, .01f)
        var last = blend
        for (target in listOf(1, 2, 0, 2, 1)) {
            ui.runOnIdle { selected = target }
            ui.mainClock.advanceTimeByFrame()
            ui.waitForIdle()
            val frame = pages.captureToImage().toPixelMap()
            val current = frame[frame.width / 2, frame.height / 2]
            assertEquals("Interrupted fade from $last to $current", last.red, current.red, .22f)
            assertEquals("Interrupted fade from $last to $current", last.blue, current.blue, .22f)
            last = current
            for (x in listOf(0, frame.width / 2, frame.width - 1)) {
                // 三页都不含绿色，任何白底漏出都会使绿色分量上升。
                assertEquals("Frame of tab $target at x=$x", 0f, frame[x, frame.height / 2].green, .01f)
            }
        }
        ui.mainClock.autoAdvance = true
        val settled = pages.captureToImage().toPixelMap()
        for (x in listOf(0, settled.width / 2, settled.width - 1)) {
            assertEquals(colors[selected], settled[x, settled.height / 2])
        }
    }

    @Test fun openingStatsBeforePreparationFinishesShowsAllCardsImmediately() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as WordBarApplication
        var active by mutableStateOf(false)
        ui.setContent { WordBarTheme { if (active) StatsScreen(app.container, {}, {}) } }
        ui.mainClock.autoAdvance = false
        ui.runOnIdle { active = true }
        ui.mainClock.advanceTimeByFrame()
        ui.onNodeWithText("今日新学").assertIsDisplayed()
        ui.onNodeWithText("在学词书").assertIsDisplayed()
        ui.onNodeWithText("学习日历").assertIsDisplayed()
        ui.mainClock.autoAdvance = true
    }

    @Test fun listSearchAcceptsInputDuringExpansionAndReopensAfterInterruptedDismissal() {
        ui.setContent {
            WordBarTheme {
                WordListScaffold(
                    title = "词表", sections = emptyList(), favoriteLowers = emptySet(),
                    preferUk = false, hidePron = false, onBack = {}, onSpeak = {},
                    onStarClick = {}, onStarLongClick = {}, onOpenDetail = {},
                )
            }
        }
        val search = ui.onNodeWithContentDescription("搜索词表")
        val field = ui.onNode(hasSetTextAction())
        val listCount = ui.onNodeWithText("0 词")
        val top = listCount.fetchSemanticsNode().boundsInRoot.top
        ui.mainClock.autoAdvance = false
        search.performClick()
        ui.mainClock.advanceTimeBy(64)
        search.assertDoesNotExist()
        field.assertIsFocused().performTextInput("ab")
        ui.mainClock.advanceTimeBy(32)
        ui.onNodeWithContentDescription("清除").assertIsDisplayed()
        ui.onNodeWithText("取消").performClick()
        ui.mainClock.advanceTimeBy(48)
        field.assertDoesNotExist()
        ui.onNodeWithContentDescription("清除").assertDoesNotExist()
        search.performClick()
        ui.mainClock.autoAdvance = true
        field.assertIsFocused()
        ui.onNodeWithText("搜索词表内单词").assertIsDisplayed()
        assertEquals(top, listCount.fetchSemanticsNode().boundsInRoot.top, 1f)
        ui.onNodeWithText("取消").performClick()
        search.assertIsDisplayed()
        field.assertDoesNotExist()
    }

    @Test fun dateMenuKeepsOneAccessibleActionWhileItsArrowTurns() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as WordBarApplication
        ui.setContent { WordBarTheme { MainNavHost(app.container, initialTab = MainTab.LIBRARY) } }
        ui.onNodeWithText("近日已学").performClick()
        val open = ui.onNodeWithContentDescription("切换日期").assertIsDisplayed()
        val close = ui.onNodeWithContentDescription("收起日期选择")
        ui.mainClock.autoAdvance = false
        open.performClick()
        ui.mainClock.advanceTimeBy(64)
        open.assertDoesNotExist()
        close.assertIsDisplayed()
        ui.onNodeWithText("昨天", substring = true).performClick()
        ui.mainClock.autoAdvance = true
        close.assertDoesNotExist()
        open.assertIsDisplayed()
        ui.onNodeWithText("昨天").assertIsDisplayed()
    }

    @Test fun bookSearchCanStartBeforeWordsArriveWithoutFlashingEmptyResults() {
        var loading by mutableStateOf(true)
        ui.setContent {
            WordBarTheme {
                WordListScaffold(
                    title = "词表", sections = emptyList(), favoriteLowers = emptySet(),
                    preferUk = false, hidePron = false, onBack = {}, onSpeak = {},
                    onStarClick = {}, onStarLongClick = {}, onOpenDetail = {},
                    emptyText = if (loading) "" else "暂无单词",
                )
            }
        }
        ui.onNodeWithText("0 词").assertDoesNotExist()
        ui.onNodeWithContentDescription("搜索词表").performClick()
        ui.onNode(hasSetTextAction()).performTextInput("test")
        ui.onNodeWithText("未找到相关单词").assertDoesNotExist()
        ui.runOnIdle { loading = false }
        ui.onNodeWithText("未找到相关单词").assertIsDisplayed()
        ui.onNodeWithText("取消").performClick()
        ui.onNodeWithText("0 词").assertIsDisplayed()
        ui.onNodeWithText("暂无单词").assertIsDisplayed()
    }

    @Test fun listSearchLeavesRoomForSuggestionsAboveALandscapeKeyboard() {
        val word = WordEntry(1, "test", "ace", "ace", "", "", listOf(TransItem(tran = "王牌")), emptyList(), emptyList())
        ui.setContent {
            WordBarTheme {
                // 模拟横屏软键盘弹出后仅剩的可用区域，避免依赖设备安装的输入法。
                Box(Modifier.size(360.dp, 108.dp).consumeWindowInsets(WindowInsets.safeDrawing)) {
                    WordListScaffold(
                        title = "词表", sections = listOf(WordListSection(words = listOf(word))),
                        favoriteLowers = emptySet(), preferUk = false, hidePron = false,
                        onBack = {}, onSpeak = {}, onStarClick = {}, onStarLongClick = {}, onOpenDetail = {},
                    )
                }
            }
        }
        ui.onNodeWithContentDescription("搜索词表").performClick()
        val field = ui.onNode(hasSetTextAction())
        field.performTextInput("xyz")
        ui.onNodeWithText("未找到相关单词").assertIsDisplayed()
        field.performTextReplacement("ac")
        ui.onNodeWithText("王牌").assertIsDisplayed().performClick()
        field.assertDoesNotExist()
        ui.onNodeWithText("1 词").assertIsDisplayed()
    }

    @Test fun fullScreenSearchReleasesFocusAndOldActionsOnReturn() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as WordBarApplication
        ui.setContent { WordBarTheme { MainNavHost(app.container) } }
        val search = ui.onNodeWithContentDescription("搜索单词")
        val field = ui.onNode(hasSetTextAction())
        search.performClick()
        field.assertIsFocused().performTextInput("acid")
        ui.onNodeWithContentDescription("清除").performClick()
        field.assertIsFocused()
        ui.onNodeWithContentDescription("清除").assertDoesNotExist()
        ui.mainClock.autoAdvance = false
        ui.onNodeWithText("取消").performClick()
        ui.mainClock.advanceTimeBy(64)
        field.assertDoesNotExist()
        search.assertIsDisplayed()
        ui.mainClock.autoAdvance = true
        search.performClick()
        field.assertIsFocused()
    }

    @Test fun settingsAndBackAppearAtTheirFinalPositionAsSoonAsComposed() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as WordBarApplication
        ui.setContent { WordBarTheme { MainNavHost(app.container) } }
        fun navigate(action: String, destination: String) {
            ui.mainClock.autoAdvance = false
            ui.onNodeWithContentDescription(action).performClick()
            ui.mainClock.advanceTimeByFrame()
            // NavHost 先同步返回栈。只有目标尚未组合时才推进到下一帧。
            if (ui.onAllNodesWithContentDescription(destination).fetchSemanticsNodes().isEmpty()) {
                ui.mainClock.advanceTimeByFrame()
            }
            val target = ui.onNodeWithContentDescription(destination)
            val first = target.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            ui.mainClock.autoAdvance = true
            assertEquals(target.fetchSemanticsNode().boundsInRoot, first)
        }
        navigate("用户设置", "返回")
        navigate("返回", "用户设置")
    }

    @Test fun playerRisesFromBelowAndGivesBackTheOriginalTabWhenCollapsed() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as WordBarApplication
        var request by mutableStateOf<PendingNavTarget?>(null)
        ui.setContent {
            WordBarTheme {
                MainNavHost(app.container, initialTab = MainTab.LIBRARY, pendingNavTarget = request)
            }
        }
        val collapse = ui.onNodeWithContentDescription("收起随身听")
        val library = ui.onNodeWithContentDescription("词库")
        library.assertIsSelected()
        ui.mainClock.autoAdvance = false
        ui.runOnIdle { request = PendingNavTarget(1, route = AppRoutes.PLAYER) }
        ui.mainClock.advanceTimeBy(144)
        library.assertDoesNotExist()
        val rising = collapse.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
        ui.mainClock.advanceTimeBy(400)
        assertTrue(rising > collapse.fetchSemanticsNode().boundsInRoot.top)
        collapse.performClick()
        ui.mainClock.advanceTimeBy(80)
        collapse.assertDoesNotExist()
        ui.mainClock.autoAdvance = true
        library.assertIsSelected()
        ui.onNodeWithText("在学词书").assertIsDisplayed()
    }

    @Test fun starAnimationUsesOneAccessibleActionAndCanReverseDuringFill() {
        var saved by mutableStateOf(false)
        var longPresses = 0
        ui.setContent {
            WordBarTheme {
                AnimatedStarButton(saved, { saved = !saved }, { longPresses++ }, Modifier.size(48.dp))
            }
        }
        val save = ui.onNodeWithContentDescription("加入生词本")
        val unsave = ui.onNodeWithContentDescription("已加入生词本")
        val first = save.captureToImage().asAndroidBitmap()
        ui.mainClock.autoAdvance = false
        // 系统波纹独立于 Compose 测试时钟。先单独验证填充动画，再验证触摸操作。
        save.performSemanticsAction(SemanticsActions.OnClick)
        ui.mainClock.advanceTimeBy(96)
        save.assertDoesNotExist()
        assertFalse(first.sameAs(unsave.captureToImage().asAndroidBitmap()))
        unsave.performSemanticsAction(SemanticsActions.OnClick)
        ui.mainClock.autoAdvance = true
        unsave.assertDoesNotExist()
        assertTrue(first.sameAs(save.captureToImage().asAndroidBitmap()))
        save.performTouchInput { longClick() }
        ui.runOnIdle {
            assertEquals(1, longPresses)
            assertFalse(saved)
        }
        save.performTouchInput { click() }
        unsave.assertIsDisplayed()
        ui.runOnIdle { assertTrue(saved) }
    }

    @Test fun activeBookFiltersShowTheMatchingBookCountsAndReturnToAllWords() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as WordBarApplication
        ui.setContent { WordBarTheme { MainNavHost(app.container, initialTab = MainTab.LIBRARY) } }
        ui.onNodeWithText("在学词书").performClick()
        val book = runBlocking {
            app.container.wordRepository.getActiveBookProgress(app.container.coordinator.settings.value.dictKey)
        }
        fun expectCount(count: Int, empty: String) {
            val text = if (count == 0) empty else "$count 词"
            ui.waitUntil(10_000) { ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText(text).assertIsDisplayed()
        }
        expectCount(book.totalCount, "当前词书暂无单词")
        ui.onNodeWithText("全部").performClick()
        ui.onNodeWithText("已学").performClick()
        expectCount(book.learnedCount, "还没有已学单词")
        ui.onNodeWithText("已学").performClick()
        ui.onNodeWithText("未学").performClick()
        expectCount(book.unlearnedCount, "没有未学单词")
        ui.onNodeWithText("未学").performClick()
        ui.onNodeWithText("全部").performClick()
        expectCount(book.totalCount, "当前词书暂无单词")
    }

    @Test fun openingWordDetailAndReturningKeepsTheSelectedWordOnScreen() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as WordBarApplication
        ui.setContent { WordBarTheme { MainNavHost(app.container, initialTab = MainTab.LIBRARY) } }
        ui.onNodeWithText("在学词书").performClick()
        val word = runBlocking {
            val key = app.container.coordinator.settings.value.dictKey
            app.container.wordRepository.getActiveBookWordsAlphabetical(key).first().word
        }
        ui.waitUntil(10_000) { ui.onAllNodesWithText(word).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText(word).performClick()
        val detail = ui.onNodeWithContentDescription("查看释义详情").assertIsDisplayed()
        val list = ui.onNodeWithContentDescription("搜索词表")
        ui.mainClock.autoAdvance = false
        detail.performClick()
        // 返回栈更新和目标页组合各一帧，未推进下一次异步查询结果的重组。
        ui.mainClock.advanceTimeBy(32)
        ui.onNodeWithContentDescription("美音朗读").assertIsDisplayed()
        ui.mainClock.autoAdvance = true
        ui.onNodeWithText(word).assertIsDisplayed()
        ui.mainClock.autoAdvance = false
        ui.onNodeWithContentDescription("返回").performClick()
        ui.mainClock.advanceTimeByFrame()
        if (!list.isDisplayed()) ui.mainClock.advanceTimeByFrame()
        list.assertIsDisplayed()
        detail.assertIsDisplayed()
        ui.mainClock.autoAdvance = true
        ui.onNodeWithText(word).assertIsDisplayed()
    }

    @Test fun segmentedRowsAllowOnlyOneActiveOptionAcrossRowsDuringRetargeting() {
        ui.setContent {
            WordBarTheme {
                var selected by remember { mutableIntStateOf(0) }
                Column {
                    SegmentedRow(listOf(0 to "默认", 1 to "无动画"), selected) { selected = it }
                    SegmentedRow(listOf(2 to "淡入淡出", 3 to "上下滚动"), selected) { selected = it }
                }
            }
        }
        ui.mainClock.autoAdvance = false
        ui.onNodeWithText("无动画").performClick()
        ui.mainClock.advanceTimeBy(64)
        ui.onNodeWithText("淡入淡出").performClick()
        ui.mainClock.advanceTimeBy(64)
        ui.onNodeWithText("上下滚动").performClick()
        ui.mainClock.autoAdvance = true
        ui.onNodeWithText("上下滚动").assertIsSelected()
        ui.onAllNodes(isSelected()).assertCountEquals(1)
    }

    @Test fun indicatorTravelsBetweenSlotsAndClearsWhenNothingIsSelected() {
        var selected by mutableIntStateOf(0)
        ui.setContent {
            Box(Modifier.size(240.dp, 48.dp).testTag("track").slidingIndicator(selected, 3, Color.Red))
        }
        val track = ui.onNodeWithTag("track")
        fun center(): Float? {
            val pixels = track.captureToImage().toPixelMap()
            val red = (0 until pixels.width).filter { pixels[it, pixels.height / 2] == Color.Red }
            return if (red.isEmpty()) null else red.average().toFloat() / pixels.width
        }
        assertEquals(1f / 6f, requireNotNull(center()), .02f)
        ui.mainClock.autoAdvance = false
        ui.runOnIdle { selected = 2 }
        ui.mainClock.advanceTimeBy(96)
        assertTrue(requireNotNull(center()) in 0.22f..0.78f)
        ui.runOnIdle { selected = 1 }
        ui.mainClock.autoAdvance = true
        assertEquals(.5f, requireNotNull(center()), .02f)
        ui.runOnIdle { selected = -1 }
        assertNull(center())
    }

    @Test fun wordArrivalCanReverseAndTheNoneSettingBypassesIt() {
        var snapshot by mutableStateOf(PlaybackSnapshot())
        var settings by mutableStateOf(DisplaySettings(animationMs = 400))
        ui.setContent {
            Box(Modifier.size(120.dp).background(Color.White).testTag("word")) {
                Box(Modifier.fillMaxSize().wordArrival(snapshot, settings).background(Color.Blue))
            }
        }
        val word = ui.onNodeWithTag("word")
        fun edges(): Pair<Float, Float> {
            val pixels = word.captureToImage().toPixelMap()
            val inset = pixels.width / 20
            return pixels[inset, pixels.height / 2].red to pixels[pixels.width - inset, pixels.height / 2].red
        }
        assertEquals(0f to 0f, edges())
        ui.mainClock.autoAdvance = false
        ui.runOnIdle { snapshot = PlaybackSnapshot(1, WordChange.NEXT) }
        ui.mainClock.advanceTimeBy(96)
        val next = edges()
        assertTrue(next.first > next.second)
        ui.runOnIdle { snapshot = PlaybackSnapshot(2, WordChange.PREVIOUS) }
        ui.mainClock.advanceTimeBy(96)
        val previous = edges()
        assertTrue(previous.first < previous.second)
        ui.runOnIdle {
            settings = settings.copy(animation = WordAnimation.NONE)
            snapshot = PlaybackSnapshot(3, WordChange.NEXT)
        }
        ui.mainClock.advanceTimeBy(32)
        assertEquals(0f to 0f, edges())
        ui.mainClock.autoAdvance = true
    }

    @Test fun studyWaitIndicatorOnlyAppearsForSlowStartsAndResetsBetweenModes() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as WordBarApplication
        var preparing by mutableStateOf<StudySessionMode?>(null)
        ui.setContent {
            WordBarTheme {
                HomeScreen(app.container, {}, {}, preparingStudy = preparing, onStudy = {})
            }
        }
        val learn = ui.onNodeWithContentDescription("正在准备学习")
        val review = ui.onNodeWithContentDescription("正在准备回顾")
        ui.mainClock.autoAdvance = false
        ui.runOnIdle { preparing = StudySessionMode.LEARN }
        ui.mainClock.advanceTimeBy(96)
        learn.assertDoesNotExist()
        ui.runOnIdle { preparing = StudySessionMode.REVIEW }
        ui.mainClock.advanceTimeBy(256)
        learn.assertDoesNotExist()
        review.assertIsDisplayed()
        ui.runOnIdle { preparing = null }
        ui.mainClock.autoAdvance = true
        review.assertDoesNotExist()
    }

    @Test fun playPauseChangesItsActionImmediatelyAndCanReverseBeforeSettling() {
        var paused by mutableStateOf(false)
        ui.setContent {
            PlayPauseIcon(paused, if (paused) "播放" else "暂停", Modifier.size(40.dp), Color.Blue)
        }
        ui.mainClock.autoAdvance = false
        ui.runOnIdle { paused = true }
        ui.mainClock.advanceTimeBy(80)
        ui.onNodeWithContentDescription("播放").assertIsDisplayed()
        ui.onNodeWithContentDescription("暂停").assertDoesNotExist()
        ui.runOnIdle { paused = false }
        ui.mainClock.autoAdvance = true
        ui.onNodeWithContentDescription("暂停").assertIsDisplayed()
        ui.onNodeWithContentDescription("播放").assertDoesNotExist()
    }

    @Test fun statsLabelsKeepTheRequestedSizeUnlessWidthOrHeightRequiresShrinking() {
        ui.setContent {
            WordBarTheme {
                Column {
                    BasicText("学习统计", Modifier.testTag("reference"), style = TextStyle(fontSize = 24.sp))
                    StatText("学习统计", 24, Modifier.width(220.dp).testTag("full"))
                    StatText("学习统计", 24, Modifier.width(68.dp).testTag("narrow"))
                    StatText("学习统计", 24, Modifier.height(16.dp).testTag("short"))
                }
            }
        }
        fun layout(tag: String): TextLayoutResult {
            val results = mutableListOf<TextLayoutResult>()
            ui.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
            return results.single()
        }
        val full = layout("full")
        val narrow = layout("narrow")
        assertEquals(layout("reference").getLineRight(0), full.getLineRight(0), 2f)
        assertTrue(narrow.getLineRight(0) < full.getLineRight(0))
        assertFalse(narrow.isLineEllipsized(0))
        val short = layout("short")
        assertTrue("Text should fit the available height", short.getLineBottom(0) <= short.size.height + .5f)
        assertFalse(short.isLineEllipsized(0))
    }

    @Test fun cancelledAndLongPressGesturesNeverTriggerTheShortClick() {
        var clicks = 0
        var longClicks = 0
        ui.setContent {
            WordBarTheme {
                BounceSurface(
                    onClick = { clicks++ }, onLongClick = { longClicks++ },
                    modifier = Modifier.size(120.dp, 56.dp), hapticFeedback = false,
                ) { Text("收藏") }
            }
        }
        val button = ui.onNodeWithText("收藏")
        button.performTouchInput {
            down(center)
            advanceEventTime(120)
            cancel()
        }
        button.performTouchInput { longClick() }
        ui.runOnIdle {
            assertEquals(0, clicks)
            assertEquals(1, longClicks)
        }
        button.performTouchInput { click() }
        ui.runOnIdle { assertEquals(1, clicks) }
    }
}
