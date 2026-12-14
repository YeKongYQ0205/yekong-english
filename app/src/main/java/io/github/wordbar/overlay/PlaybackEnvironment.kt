package io.github.wordbar.overlay

import io.github.wordbar.model.PlaybackSnapshot

// 暂停保留当前单词，停止会话才撤下显示。
internal val PlaybackSnapshot.hasStudyWord: Boolean
    get() = isOverlayRunning && currentWord != null

internal data class PlaybackEnvironment(
    val appForeground: Boolean,
    val screenInteractive: Boolean,
    val keyguardLocked: Boolean,
    val overlayGranted: Boolean,
) {
    private val unlocked get() = screenInteractive && !keyguardLocked

    fun showsOverlay(backgroundListening: Boolean, hasWord: Boolean): Boolean =
        hasWord && !backgroundListening && overlayGranted && !appForeground && unlocked

    fun inBackground(barAvailable: Boolean, mode: OverlayDisplayMode = OverlayDisplayMode.BAR): Boolean =
        mode != OverlayDisplayMode.EDGE_DOCKED && (!unlocked || (!appForeground && !(barAvailable && overlayGranted)))

    fun output(
        barAvailable: Boolean,
        speechEnabled: Boolean,
        zeroVolume: Boolean,
        mode: OverlayDisplayMode = OverlayDisplayMode.BAR,
    ): PlaybackOutput = when {
        !inBackground(barAvailable, mode) -> PlaybackOutput.VISIBLE
        !speechEnabled -> PlaybackOutput.PAUSE
        zeroVolume -> PlaybackOutput.TIMER
        else -> PlaybackOutput.AUDIO
    }
}

// 音量为零时继续轮播，听不到的后台计时不能当作学习。真正的朗读失败仍需暂停。
internal enum class PlaybackOutput {
    VISIBLE, AUDIO, TIMER, PAUSE;

    val requiresSpeech get() = this == AUDIO || this == PAUSE
    val creditAllowed get() = this == VISIBLE || this == AUDIO
}
