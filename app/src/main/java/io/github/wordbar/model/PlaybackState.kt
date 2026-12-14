package io.github.wordbar.model

enum class ListeningProgress { NONE, HEARD, MANUAL_END }

enum class WordChange { AUTO, NEXT, PREVIOUS }

// revision 标识本次展示。即使再次遇到同一个单词，也不能沿用上一轮的揭晓或朗读进度。
data class PlaybackSnapshot(
    val revision: Long = 0L,
    val change: WordChange = WordChange.AUTO,
    val currentWord: WordEntry? = null,
    val isCurrentFavorite: Boolean = false,
    val dictKey: String = "CET4",
    val dictName: String = "大学英语四级",
    val sessionMode: StudySessionMode = StudySessionMode.LEARN,
    val queueIndex: Int = 0,
    val queueTotal: Int = 0,
    val activeBookLearnedCount: Int = 0,
    val activeBookUnlearnedCount: Int = 0,
    val activeBookTotalCount: Int = 0,
    val todayLearned: Int = 0,
    val todayReviewed: Int = 0,
    val listeningProgress: ListeningProgress = ListeningProgress.NONE,
    val isPaused: Boolean = false,
    val isOverlayRunning: Boolean = false,
    val toastMessage: String? = null,
    val playlistTitle: String? = null,
    internal val playlistStopped: Boolean = false,
)
