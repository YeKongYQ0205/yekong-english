package io.github.wordbar.ui.navigation

import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Analytics
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.rounded.Analytics
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.School
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import io.github.wordbar.di.AppContainer
import io.github.wordbar.model.WordEntry
import io.github.wordbar.ui.components.TabPages
import io.github.wordbar.ui.components.disableDuringExit
import io.github.wordbar.ui.components.searchExpansion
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
    val outline: ImageVector,
) {
    HOME("学习", Icons.Rounded.School, Icons.Outlined.School),
    LIBRARY("词库", Icons.Rounded.Inventory2, Icons.Outlined.Inventory2),
    STATS("统计", Icons.Rounded.Analytics, Icons.Outlined.Analytics),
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
    fun AnimatedContentScope.Page(content: @Composable () -> Unit) {
        val snapshot by container.coordinator.snapshot.collectAsState()
        OpaqueRouteSurface {
            Column(Modifier.fillMaxSize().then(
                if (snapshot.isOverlayRunning) Modifier.navigationBarsPadding() else Modifier
            )) {
                Box(Modifier.weight(1f).fillMaxWidth(), propagateMinConstraints = true) { content() }
                MiniPlayer(container) { navigateSingleTop(AppRoutes.PLAYER) }
            }
        }
    }

    // 路由仍只保存 ID，当前点选的词条可直接用于详情首帧。
    var selectedWord by remember { mutableStateOf<WordEntry?>(null) }
    fun navigateToWordDetail(word: WordEntry) {
        selectedWord = word
        navigateSingleTop(AppRoutes.wordDetail(word.id))
    }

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

    val direction = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1 else -1
    val inset = with(LocalDensity.current) { 36.dp.roundToPx() } * direction
    NavHost(
        navController = navController,
        startDestination = AppRoutes.TABS,
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        enterTransition = {
            val appear = fadeIn(tween(180, easing = LinearOutSlowInEasing))
            when (targetState.destination.route) {
                AppRoutes.PLAYER -> EnterTransition.None
                AppRoutes.SETTINGS, AppRoutes.SEARCH -> appear
                else -> appear + slideInHorizontally(tween(260, easing = LinearOutSlowInEasing)) { inset }
            }
        },
        exitTransition = {
            if (targetState.destination.route == AppRoutes.PLAYER) {
                scaleOut(playerOpen, targetScale = .94f)
            } else fadeOut(tween(140))
        },
        popEnterTransition = {
            if (initialState.destination.route == AppRoutes.PLAYER) {
                scaleIn(playerClose, initialScale = .94f)
            } else fadeIn(tween(180))
        },
        popExitTransition = {
            val leave = fadeOut(tween(160, easing = FastOutLinearInEasing))
            when (initialState.destination.route) {
                AppRoutes.PLAYER -> ExitTransition.None
                AppRoutes.SETTINGS, AppRoutes.SEARCH -> leave
                else -> leave + slideOutHorizontally(tween(200)) { inset }
            }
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
            PlayerSurface {
                ListeningScreen(container, onBack = { popSafely(AppRoutes.PLAYER) })
            }
        }

        composable(AppRoutes.SEARCH) {
            val expansion by transition.searchExpansion { it == EnterExitState.Visible }
            Page {
                SearchScreen(
                    container = container,
                    onBack = { popSafely(AppRoutes.SEARCH) },
                    onNavigateToWordDetail = ::navigateToWordDetail,
                    searchExpansion = { expansion },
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
                    initialWord = selectedWord,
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

private val playerOpen = tween<Float>(340)
private val playerClose = tween<Float>(260, easing = FastOutLinearInEasing)

/** 遮罩留在原页面上，播放器单独升降。由导航进度同时控制，返回时可以原路收起。 */
@Composable
private fun AnimatedContentScope.PlayerSurface(content: @Composable () -> Unit) {
    val progress by transition.animateFloat(
        transitionSpec = { if (targetState == EnterExitState.Visible) playerOpen else playerClose },
        label = "player_expansion",
    ) { if (it == EnterExitState.Visible) 1f else 0f }
    val scrim = MaterialTheme.colorScheme.scrim
    Box(Modifier.fillMaxSize().drawBehind { drawRect(scrim, alpha = .24f * progress) }) {
        OpaqueRouteSurface(
            modifier = Modifier.graphicsLayer {
                val remaining = (1f - progress).coerceIn(0f, 1f)
                translationY = size.height * remaining
                if (remaining > 0f) {
                    val corner = 24.dp * (remaining * 5f).coerceAtMost(1f)
                    shape = RoundedCornerShape(topStart = corner, topEnd = corner)
                    clip = true
                }
            },
            content = content,
        )
    }
}

@Composable
private fun AnimatedContentScope.OpaqueRouteSurface(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    // 返回过程中退出页仍在上层，不能再次触发它的返回、播放或收藏操作。
    val input = if (transition.targetState == EnterExitState.Visible) Modifier else Modifier.disableDuringExit()
    Surface(
        modifier = modifier.fillMaxSize().then(input),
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
    // 先绘制当前页，统计概览的准备工作留到首帧之后。
    var prepareStats by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        withFrameNanos { }
        prepareStats = true
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        TabPages(
            selected = selectedTab,
            retained = MainTab.STATS.takeIf { prepareStats },
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.background),
        ) { tab ->
            when (tab) {
                MainTab.HOME -> HomeScreen(
                    onStudy = actions::study,
                    preparingStudy = actions.preparingStudy,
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
                    active = selectedTab == MainTab.STATS,
                    onOpenStudy = { onSelectTab(MainTab.HOME) },
                    onOpenBook = { onNavigateRoute(AppRoutes.ACTIVE_BOOK) },
                )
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
            NavigationDock(selectedTab, onSelectTab)
        }
    }
}
