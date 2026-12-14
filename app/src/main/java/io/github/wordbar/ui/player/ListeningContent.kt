package io.github.wordbar.ui.player

import io.github.wordbar.engine.ReadingProgress
import io.github.wordbar.model.Accent
import io.github.wordbar.model.DisplaySettings
import io.github.wordbar.model.PlaybackSnapshot
import io.github.wordbar.model.StudySessionMode
import io.github.wordbar.model.WordEntry
import io.github.wordbar.model.listeningMeanings

// 每学完一个新词，队列会缩短。此时显示剩余词数比反复显示第一词更有用。
internal val PlaybackSnapshot.positionLabel: String
    get() = if (playlistTitle == null && sessionMode == StudySessionMode.LEARN) {
        "剩余 $queueTotal 词"
    } else {
        "$queueIndex / $queueTotal"
    }

internal data class ListeningContent(
    val phonetic: String?,
    val meaning: String?,
    val canReveal: Boolean,
    val focusRanges: List<IntRange> = emptyList(),
)

internal fun WordEntry.listeningContent(
    settings: DisplaySettings,
    progress: ReadingProgress? = null,
    hidden: Boolean = false,
    peeked: Boolean = false,
): ListeningContent {
    // 临时揭晓只对当前词生效。隐藏时同时移除文字和加粗区间，防止提前显示答案。
    val masked = !peeked && (hidden || settings.hideTrans || (settings.delayMeaning && progress?.revealed != true))
    val definitions = listeningMeanings()
    return ListeningContent(
        phonetic = primaryPhonetic(settings.accent == Accent.UK).takeUnless { settings.hidePron || it.isBlank() },
        meaning = definitions.text.takeUnless { masked || it.isEmpty() },
        canReveal = masked && definitions.text.isNotEmpty(),
        focusRanges = if (masked) emptyList() else definitions.focusRanges,
    )
}

internal fun PlaybackSnapshot.shouldResumeAfterDetail(current: PlaybackSnapshot): Boolean =
    isOverlayRunning && !isPaused && current.isOverlayRunning && current.isPaused && revision == current.revision

