package io.github.wordbar.ui.navigation

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Analytics
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.School
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import io.github.wordbar.di.AppContainer
import io.github.wordbar.ui.components.bounceClickable
import io.github.wordbar.ui.detail.WordDetailScreen
import io.github.wordbar.ui.home.HomeScreen
import io.github.wordbar.ui.library.ActiveBookWordsScreen
import io.github.wordbar.ui.library.AllLearnedScreen
import io.github.wordbar.ui.library.DateFilterScreen
import io.github.wordbar.ui.library.LibraryTabScreen
import io.github.wordbar.ui.library.RecentLearnedScreen
import io.github.wordbar.ui.library.WordbookDetailScreen
import io.github.wordbar.ui.library.WordbooksScreen
import io.github.wordbar.ui.player.ListeningScreen
import io.github.wordbar.ui.search.SearchScreen
import io.github.wordbar.ui.settings.SettingsPage
import io.github.wordbar.ui.settings.SettingsScreen
import io.github.wordbar.ui.stats.StatsScreen
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * 统一定义导航路径，并为含特殊字符的参数编码。
 */
object AppRoutes {
    const val PLAYER = "player"
    const val TABS = "tabs"
    const val SEARCH = "search"
    const val SETTINGS = "settings"

    fun settingsPage(page: SettingsPage): String =
        if (page == SettingsPage.INDEX) SETTINGS else "$SETTINGS/${page.name.lowercase()}"

    const val WORD_DETAIL_ARG = "wordId"
    const val WORD_DETAIL = "word_detail/{$WORD_DETAIL_ARG}"

    const val ACTIVE_BOOK = "library/active_book"
    const val RECENT_LEARNED = "library/recent"
    const val ALL_LEARNED = "library/all_learned"
    const val DATE_FILTER = "library/date_filter"
    const val WORDBOOKS = "library/wordbooks"

    const val WORDBOOK_DETAIL_ARG = "bookId"
    const val WORDBOOK_DETAIL = "library/wordbook/{$WORDBOOK_DETAIL_ARG}"

    const val SAVED_KEY_SELECTED_DATES = "selected_dates"

    fun wordDetail(wordId: Long): String = "word_detail/$wordId"

    fun wordbookDetail(bookId: String): String =
        "library/wordbook/${encodeRouteArg(bookId)}"

    internal fun encodeRouteArg(raw: String): String =
        URLEncoder.encode(raw, Charsets.UTF_8.name()).replace("+", "%20")

    internal fun decodeRouteArg(encoded: String): String =
        URLDecoder.decode(encoded.replace("+", "%2B"), Charsets.UTF_8.name())
}

/**
 * 底部导航的学习、词库和统计三个主页面。
 */
enum class MainTab(
    val label: String,
    val icon: ImageVector,
) {
    HOME("学习", Icons.Rounded.School),
    LIBRARY("词库", Icons.Rounded.Inventory2),
    STATS("统计", Icons.Rounded.Analytics),
}

/**
 * 承接快捷方式、桌面组件或悬浮窗发来的导航请求。
 */
data class PendingNavTarget(
    val id: Long,
    val tab: MainTab? = null,
    val route: String? = null,
    // 外部快捷方式只请求弹出确认框，不能直接切换服务。
    val confirmOverlayToggle: Boolean = false,
)

/**
 * 根导航保留主页面各自的状态，并处理子页面的横向切换。
 */
@Composable
fun MainNavHost(
    container: AppContainer,
    initialTab: MainTab = MainTab.HOME,
    pendingNavTarget: PendingNavTarget? = null,
    onNavigationHandled: () -> Unit = {},
    onPinWidgetClick: (() -> Unit)? = null,
) {
    val navController = rememberNavController()
    var selectedTab by rememberSaveable { mutableStateOf(initialTab) }

    fun navigateSingleTop(route: String) {
        navController.navigate(route) {
            launchSingleTop = true
        }
    }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val actions = remember(container, navController, context, scope) {
        ListeningActions(context, container.coordinator, scope) { navigateSingleTop(AppRoutes.PLAYER) }
    }

    @Composable
    fun Page(content: @Composable () -> Unit) {
        val snapshot by container.coordinator.snapshot.collectAsState()
        Column(Modifier.fillMaxSize().then(
            if (snapshot.isOverlayRunning) Modifier.navigationBarsPadding() else Modifier
        )) {
            Box(Modifier.weight(1f)) { OpaqueRouteSurface(content) }
            MiniPlayer(container) { navigateSingleTop(AppRoutes.PLAYER) }
        }
    }

    fun navigateToWordDetail(wordId: Long) = navigateSingleTop(AppRoutes.wordDetail(wordId))

    fun popSafely(expectedRoute: String) {
        if (navController.currentBackStackEntry?.destination?.route == expectedRoute &&
            navController.previousBackStackEntry != null
        ) {
            navController.popBackStack()
        }
    }

    LaunchedEffect(pendingNavTarget?.id) {
        val target = pendingNavTarget ?: return@LaunchedEffect
        target.tab?.let { selectedTab = it }
        val route = target.route
        if (route == AppRoutes.PLAYER) {
            navigateSingleTop(route)
        } else if (route != null) {
            navController.navigate(route) {
                popUpTo(AppRoutes.TABS) { inclusive = false }
                launchSingleTop = true
            }
        } else {
            navController.popBackStack(AppRoutes.TABS, inclusive = false)
        }
        onNavigationHandled()
    }

    NavHost(
        navController = navController,
        startDestination = AppRoutes.TABS,
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        enterTransition = {
            slideInHorizontally(
                animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
            ) { it }
        },
        exitTransition = {
            slideOutHorizontally(
                animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
            ) { -(it * 0.22f).toInt() }
        },
        popEnterTransition = {
            slideInHorizontally(
                animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
            ) { -(it * 0.22f).toInt() }
        },
        popExitTransition = {
            slideOutHorizontally(
                animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
            ) { it }
        },
    ) {
        composable(AppRoutes.TABS) {
            OpaqueRouteSurface {
                MainTabsScreen(
                    container = container,
                    selectedTab = selectedTab,
                    actions = actions,
                    onSelectTab = { selectedTab = it },
                    onNavigateRoute = ::navigateSingleTop,
                )
            }
        }

        composable(AppRoutes.PLAYER) {
            OpaqueRouteSurface {
                ListeningScreen(container, onBack = { popSafely(AppRoutes.PLAYER) })
            }
        }

        composable(AppRoutes.SEARCH) {
            Page {
                SearchScreen(
                    container = container,
                    onBack = { popSafely(AppRoutes.SEARCH) },
                    onNavigateToWordDetail = ::navigateToWordDetail,
                )
            }
        }

        SettingsPage.entries.forEach { page ->
            val route = AppRoutes.settingsPage(page)
            composable(route) {
                Page {
                    SettingsScreen(
                        container = container,
                        page = page,
                        onOpenPage = { navigateSingleTop(AppRoutes.settingsPage(it)) },
                        onBack = { popSafely(route) },
                        onPinWidgetClick = onPinWidgetClick,
                    )
                }
            }
        }

        composable(
            route = AppRoutes.WORD_DETAIL,
            arguments = listOf(
                navArgument(AppRoutes.WORD_DETAIL_ARG) {
                    type = NavType.LongType
                },
            ),
        ) { backStackEntry ->
            val wordId = requireNotNull(backStackEntry.arguments).getLong(AppRoutes.WORD_DETAIL_ARG)
            Page {
                WordDetailScreen(
                    wordId = wordId,
                    container = container,
                    onBack = { popSafely(AppRoutes.WORD_DETAIL) },
                )
            }
        }

        composable(AppRoutes.ACTIVE_BOOK) {
            Page {
                ActiveBookWordsScreen(
                    container = container,
                    onBack = { popSafely(AppRoutes.ACTIVE_BOOK) },
                    onNavigateToWordDetail = ::navigateToWordDetail,
                )
            }
        }

        composable(AppRoutes.RECENT_LEARNED) {
            Page {
                RecentLearnedScreen(
                    onListen = actions::listen,
                    container = container,
                    onBack = { popSafely(AppRoutes.RECENT_LEARNED) },
                    onNavigateToWordDetail = ::navigateToWordDetail,
                )
            }
        }

        composable(AppRoutes.ALL_LEARNED) { backStackEntry ->
            val selectedDatesList by backStackEntry.savedStateHandle
                .getStateFlow(AppRoutes.SAVED_KEY_SELECTED_DATES, arrayListOf<String>())
                .collectAsState()
            val selectedDates = remember(selectedDatesList) { selectedDatesList.toSet() }
            Page {
                AllLearnedScreen(
                    onListen = actions::listen,
                    container = container,
                    selectedDates = selectedDates,
                    onOpenDateFilter = { navigateSingleTop(AppRoutes.DATE_FILTER) },
                    onClearDateFilter = {
                        backStackEntry.savedStateHandle[AppRoutes.SAVED_KEY_SELECTED_DATES] = arrayListOf<String>()
                    },
                    onBack = { popSafely(AppRoutes.ALL_LEARNED) },
                    onNavigateToWordDetail = ::navigateToWordDetail,
                )
            }
        }

        composable(AppRoutes.DATE_FILTER) {
            val initialDates = remember {
                navController.previousBackStackEntry
                    ?.savedStateHandle
                    ?.get<ArrayList<String>>(AppRoutes.SAVED_KEY_SELECTED_DATES)
                    ?.toSet()
                    .orEmpty()
            }
            Page {
                DateFilterScreen(
                    container = container,
                    initialSelectedDates = initialDates,
                    onConfirm = { confirmedDates ->
                        if (navController.currentBackStackEntry?.destination?.route == AppRoutes.DATE_FILTER) {
                            navController.previousBackStackEntry
                                ?.savedStateHandle
                                ?.set(AppRoutes.SAVED_KEY_SELECTED_DATES, ArrayList(confirmedDates))
                            popSafely(AppRoutes.DATE_FILTER)
                        }
                    },
                    onBack = { popSafely(AppRoutes.DATE_FILTER) },
                )
            }
        }

        composable(AppRoutes.WORDBOOKS) {
            Page {
                WordbooksScreen(
                    container = container,
                    onBack = { popSafely(AppRoutes.WORDBOOKS) },
                    onOpenWordbook = { bookId ->
                        navigateSingleTop(AppRoutes.wordbookDetail(bookId))
                    },
                )
            }
        }

        composable(
            route = AppRoutes.WORDBOOK_DETAIL,
            arguments = listOf(navArgument(AppRoutes.WORDBOOK_DETAIL_ARG) { type = NavType.StringType }),
        ) { backStackEntry ->
            val bookId = backStackEntry.arguments
                ?.getString(AppRoutes.WORDBOOK_DETAIL_ARG)
                .orEmpty()
            Page {
                WordbookDetailScreen(
                    onListen = actions::listen,
                    bookId = bookId,
                    container = container,
                    onBack = { popSafely(AppRoutes.WORDBOOK_DETAIL) },
                    onNavigateToWordDetail = ::navigateToWordDetail,
                )
            }
        }
    }
}

@Composable
private fun OpaqueRouteSurface(
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
        content = content,
    )
}

@Composable
private fun MainTabsScreen(
    container: AppContainer,
    actions: ListeningActions,
    selectedTab: MainTab,
    onSelectTab: (MainTab) -> Unit,
    onNavigateRoute: (String) -> Unit,
) {
    val stateHolder = rememberSaveableStateHolder()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.background),
        ) {
            stateHolder.SaveableStateProvider(selectedTab) {
                when (selectedTab) {
                    MainTab.HOME -> HomeScreen(
                        onStudy = actions::study,
                        container = container,
                        onNavigateToSearch = { onNavigateRoute(AppRoutes.SEARCH) },
                        onNavigateToSettings = { onNavigateRoute(AppRoutes.SETTINGS) },
                    )
                    MainTab.LIBRARY -> LibraryTabScreen(
                        container = container,
                        onOpenActiveBook = { onNavigateRoute(AppRoutes.ACTIVE_BOOK) },
                        onOpenRecentLearned = { onNavigateRoute(AppRoutes.RECENT_LEARNED) },
                        onOpenAllLearned = { onNavigateRoute(AppRoutes.ALL_LEARNED) },
                        onOpenWordbooks = { onNavigateRoute(AppRoutes.WORDBOOKS) },
                    )
                    MainTab.STATS -> StatsScreen(
                        container = container,
                        onOpenStudy = { onSelectTab(MainTab.HOME) },
                        onOpenBook = { onNavigateRoute(AppRoutes.ACTIVE_BOOK) },
                    )
                }
            }
        }

        MiniPlayer(container) { onNavigateRoute(AppRoutes.PLAYER) }
        MinimalBottomBar(
            selectedTab = selectedTab,
            onSelectTab = onSelectTab,
        )
    }
}

@Composable
private fun MinimalBottomBar(
    selectedTab: MainTab,
    onSelectTab: (MainTab) -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding(),
        ) {
            HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MainTab.entries.forEach { tab ->
                    val selected = tab == selectedTab
                    val iconScale by animateFloatAsState(
                        targetValue = if (selected) 1.0f else 0.90f,
                        animationSpec = spring(dampingRatio = 0.65f, stiffness = 600f),
                        label = "bottom_tab_scale",
                    )
                    val iconTint by animateColorAsState(
                        targetValue = if (selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        animationSpec = tween(durationMillis = 160),
                        label = "bottom_tab_tint",
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .bounceClickable(pressedScale = 0.90f) { onSelectTab(tab) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = tab.icon,
                            contentDescription = tab.label,
                            tint = iconTint,
                            modifier = Modifier
                                .size(25.dp)
                                .graphicsLayer {
                                    scaleX = iconScale
                                    scaleY = iconScale
                                },
                        )
                    }
                }
            }
        }
    }
}
