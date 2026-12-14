package io.github.wordbar.overlay

import io.github.wordbar.model.DisplayMode
import io.github.wordbar.model.DisplaySettings
import io.github.wordbar.model.ReadingPlans
import io.github.wordbar.model.WordAnimation
import io.github.wordbar.model.WordChange

internal enum class MeaningReveal(val label: String) {
    IMMEDIATE("立即显示"), DELAYED("延迟揭晓"), TAP("点击揭晓")
}

internal val DisplaySettings.reveal: MeaningReveal
    get() = when {
        hideTrans -> MeaningReveal.TAP
        delayMeaning -> MeaningReveal.DELAYED
        else -> MeaningReveal.IMMEDIATE
    }

internal fun DisplaySettings.withReveal(choice: MeaningReveal) = copy(
    hideTrans = choice == MeaningReveal.TAP,
    delayMeaning = choice == MeaningReveal.DELAYED,
)

// 两个入口共用停留时间设置。跟读模式仅在朗读开启时按半秒调整。
internal data class StayControl(val afterReading: Boolean, val units: Int) {
    val range = if (afterReading) 0..DisplaySettings.MAX_AFTER_READ_SEC * 2
        else DisplaySettings.MIN_TIMED_STAY_SEC..DisplaySettings.MAX_TIMED_STAY_SEC
    val label = if (afterReading) "读完后停留" else "每词停留"
    val duration = when {
        !afterReading -> "$units 秒"
        units % 2 == 0 -> "${units / 2} 秒"
        else -> "${units / 2}.5 秒"
    }
}

internal val DisplaySettings.activeStay: StayControl?
    get() = when {
        displayMode == DisplayMode.MANUAL -> null
        autoSpeak && displayMode == DisplayMode.FOLLOW ->
            StayControl(true, afterReadSec * 2 + if (afterReadHalf) 1 else 0)
        else -> StayControl(false, staySec)
    }

internal fun DisplaySettings.adjustStay(delta: Int): DisplaySettings {
    val control = activeStay ?: return this
    val units = (control.units + delta).coerceIn(control.range)
    return if (control.afterReading) copy(afterReadSec = units / 2, afterReadHalf = units % 2 != 0)
    else copy(staySec = units)
}

// 静音只在当前会话生效，不能把临时使用的模式写回用户偏好。
internal fun DisplaySettings.forSession(muted: Boolean) =
    if (muted) copy(displayMode = DisplayMode.FLASH, autoSpeak = false) else this

// 这里只保留会改变朗读或计时的设置，调整颜色和位置不应让当前单词重读。
internal fun DisplaySettings.forPlayback() = DisplaySettings(
    displayMode = displayMode, staySec = staySec,
    autoSpeak = autoSpeak, accent = accent, speechRate = speechRate,
    duckAudio = duckAudio, hideTrans = hideTrans, delayMeaning = delayMeaning,
    plans = ReadingPlans().save(plans.active), spellingRate = spellingRate,
    afterReadSec = afterReadSec, afterReadHalf = afterReadHalf,
)

internal fun WordAnimation.resolve(change: WordChange) = when {
    this != WordAnimation.DEFAULT -> this
    change == WordChange.AUTO -> WordAnimation.FADE
    else -> WordAnimation.HORIZONTAL
}

