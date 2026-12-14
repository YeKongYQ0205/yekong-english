package io.github.wordbar.widget

import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import androidx.glance.appwidget.action.actionStartActivity
import io.github.wordbar.model.DisplaySettings
import io.github.wordbar.ui.MainActivity
import io.github.wordbar.ui.widgetWordUri

internal val DisplaySettings.maskWidgetMeaning: Boolean
    get() = hideTrans || delayMeaning

// 将词条 ID 写入跳转地址，播放队列前进后仍能打开用户点击的那张词卡。
internal fun openWidgetWord(context: Context, wordId: Long?) = actionStartActivity(
    Intent(context, MainActivity::class.java).apply {
        action = MainActivity.ACTION_OPEN_WORD
        if (wordId != null) data = widgetWordUri(wordId).toUri()
    },
)
