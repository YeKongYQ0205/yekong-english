package io.github.wordbar.ui

import io.github.wordbar.model.WordbookIds
import io.github.wordbar.ui.navigation.AppRoutes
import io.github.wordbar.ui.navigation.MainTab
import io.github.wordbar.ui.navigation.PendingNavTarget

private const val WORD_PREFIX = "wordbar://word/"

internal fun widgetWordUri(id: Long) = "$WORD_PREFIX$id"

internal fun launchTarget(action: String?, uri: String?, id: Long): PendingNavTarget? = when (action) {
    MainActivity.ACTION_OPEN_PLAYER -> PendingNavTarget(id, route = AppRoutes.PLAYER)
    MainActivity.ACTION_OPEN_WORD -> {
        val wordId = uri?.takeIf { it.startsWith(WORD_PREFIX) }
            ?.removePrefix(WORD_PREFIX)?.toLongOrNull()?.takeIf { it > 0 }
        if (wordId == null) PendingNavTarget(id, tab = MainTab.HOME)
        else PendingNavTarget(id, route = AppRoutes.wordDetail(wordId))
    }
    // 其他应用也能构造快捷方式请求，交给首页确认后再切换播放状态。
    MainActivity.ACTION_SHORTCUT_TOGGLE_OVERLAY ->
        PendingNavTarget(id, tab = MainTab.HOME, confirmOverlayToggle = true)
    MainActivity.ACTION_SHORTCUT_FAVORITES -> PendingNavTarget(
        id, route = AppRoutes.wordbookDetail(WordbookIds.DEFAULT_VOCAB),
    )
    MainActivity.ACTION_SHORTCUT_STATS -> PendingNavTarget(id, tab = MainTab.STATS)
    MainActivity.ACTION_OPEN_SETTINGS -> PendingNavTarget(id, route = AppRoutes.SETTINGS)
    else -> null
}
