package io.github.wordbar.ui

import io.github.wordbar.data.InMemoryCatalogDao
import io.github.wordbar.data.InMemoryUserDao
import io.github.wordbar.data.RoomWordRepository
import io.github.wordbar.model.DisplaySettings
import io.github.wordbar.model.ThemeMode
import io.github.wordbar.model.WordbookIds
import io.github.wordbar.ui.navigation.AppRoutes
import io.github.wordbar.ui.navigation.MainTab
import io.github.wordbar.ui.settings.SettingsPage
import io.github.wordbar.ui.theme.resolveDarkTheme
import io.github.wordbar.widget.maskWidgetMeaning
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// 覆盖外部启动入口，确保非法词条 ID 不会跳到其他单词或自动开始播放。
class ThemeAndRoutesTest {

    @Test fun mediaTapOnlyOpensPlayerWithoutStartingOrToggling() {
        val target = requireNotNull(launchTarget("io.github.wordbar.OPEN_PLAYER", null, 3))
        assertEquals("player", target.route)
        assertFalse(target.confirmOverlayToggle)
    }

    @Test
    fun detailRoutesDistinguishSameSpellingInDifferentDictionaries() = runTest {
        val repo = RoomWordRepository(InMemoryCatalogDao(), InMemoryUserDao())
        val builtIn = repo.getWordById(1)!!
        repo.saveCustomBook("custom_dup", "Duplicate", listOf(builtIn))
        val custom = repo.getWordsForDict("custom_dup").single()
        assertEquals(builtIn.wordLower, custom.wordLower)
        val route = AppRoutes.wordDetail(custom.id)
        val routedId = route.substringAfterLast('/').toLong()
        assertEquals("custom_dup", repo.getWordById(routedId)?.dictKey)
        repo.deleteCustomBook("custom_dup")
        assertNull(repo.getWordById(routedId))
    }

    @Test
    fun widgetRequestsKeepTheDisplayedIdAndRejectMalformedIds() {
        fun fromWidget(uri: String?) = launchTarget("io.github.wordbar.OPEN_WORD", uri, 1)
        assertEquals("word_detail/4294967301", fromWidget(widgetWordUri(4294967301L))?.route)
        for (invalid in listOf(null, "wordbar://word/-1", "wordbar://word/3/settings", "3", "wordbar://word/0")) {
            assertNull(fromWidget(invalid)?.route)
        }
    }

    @Test
    fun externalRequestsCannotResumeAndToggleRequiresConsent() {
        assertNull(launchTarget("io.github.wordbar.ACTION_RESUME_OVERLAY", null, 1))
        val toggle = launchTarget("io.github.wordbar.SHORTCUT_TOGGLE_OVERLAY", null, 2)!!
        assertTrue(toggle.confirmOverlayToggle)
        assertEquals(MainTab.HOME, toggle.tab)
        assertEquals(MainTab.STATS, launchTarget("io.github.wordbar.SHORTCUT_STATS", null, 3)?.tab)
    }

    @Test
    fun widgetPreviewDoesNotRevealDelayedOrHiddenAnswers() {
        assertTrue(DisplaySettings(delayMeaning = true).maskWidgetMeaning)
        assertTrue(DisplaySettings(hideTrans = true).maskWidgetMeaning)
        assertFalse(DisplaySettings().maskWidgetMeaning)
    }

    @Test
    fun resolveDarkThemeCoversAllSixThemeModeAndSystemDarkCombinations() {
        assertTrue(resolveDarkTheme(ThemeMode.SYSTEM, systemDark = true))
        assertFalse(resolveDarkTheme(ThemeMode.SYSTEM, systemDark = false))

        assertFalse(resolveDarkTheme(ThemeMode.LIGHT, systemDark = true))
        assertFalse(resolveDarkTheme(ThemeMode.LIGHT, systemDark = false))

        assertTrue(resolveDarkTheme(ThemeMode.DARK, systemDark = true))
        assertTrue(resolveDarkTheme(ThemeMode.DARK, systemDark = false))
    }

    @Test
    fun wordbookDetailRouteEncodesAndRoundTripsBookIds() {
        val ids = listOf(
            WordbookIds.DEFAULT_VOCAB,
            "wb_abc123",
            "c++ 100% /?#",
            "高频 错词/2026?v=1#top",
        )

        for (bookId in ids) {
            val route = AppRoutes.wordbookDetail(bookId)
            assertTrue("Expected prefix for $bookId: $route", route.startsWith("library/wordbook/"))
            val encodedSegment = route.removePrefix("library/wordbook/")
            assertFalse("Segment must not contain raw '/' for $bookId: $encodedSegment", encodedSegment.contains('/'))
            assertEquals(bookId, AppRoutes.decodeRouteArg(encodedSegment))
        }
    }

    @Test
    fun settingsShortcutsAndSectionsHaveDistinctDestinations() {
        assertEquals(AppRoutes.SETTINGS, AppRoutes.settingsPage(SettingsPage.INDEX))
        val routes = SettingsPage.entries.map(AppRoutes::settingsPage)
        assertEquals(routes.size, routes.toSet().size)
        assertTrue(routes.contains("settings/speech"))
    }

    @Test
    fun mainTabsContainExactlyThreeTopLevelTabsInOrder() {
        assertEquals(listOf(MainTab.HOME, MainTab.LIBRARY, MainTab.STATS), MainTab.entries)
    }
}
