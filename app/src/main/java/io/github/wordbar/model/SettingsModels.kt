package io.github.wordbar.model

enum class DisplayMode(val label: String) {
    FOLLOW("跟读"), FLASH("定时"), MANUAL("手动");

    companion object {
        // 旧版滚动模式已合并到跟读，未知值也按跟读处理。
        fun fromStored(value: String?): DisplayMode = when (value) {
            null, "SCROLL" -> FOLLOW
            else -> entries.firstOrNull { it.name == value } ?: FOLLOW
        }
    }
}
enum class ReadingMode { WORD, WORD_MEANING, SPELL, FULL }
enum class WordAnimation(val label: String) {
    DEFAULT("默认"), NONE("无动画"), FADE("淡入淡出"), VERTICAL("上下滚动"), HORIZONTAL("左右翻页"), SCALE("轻微缩放")
}
enum class PlayOrder { SEQ, RAND }
enum class Accent { US, UK }
enum class ThemePreset { BLUE, PURPLE, GREEN, ORANGE, DARK, DYNAMIC }
enum class ThemeMode { SYSTEM, LIGHT, DARK }
enum class StudySessionMode { LEARN, REVIEW }

/** 兼容旧版偏好和备份格式，当前悬浮条固定使用暂停和收藏。 */
@kotlinx.serialization.Serializable
data class BarButtons(
    val showPrev: Boolean = false,
    val showPause: Boolean = true,
    val showNext: Boolean = false,
    val showFavorite: Boolean = true,
    val showSettings: Boolean = false,
    val showDock: Boolean = false,
    val showSpeak: Boolean = false,
) {
    fun enabledCount(): Int {
        var c = 0
        if (showPrev) c++
        if (showPause) c++
        if (showNext) c++
        if (showSpeak) c++
        if (showFavorite) c++
        if (showSettings) c++
        if (showDock) c++
        return c
    }

    fun toMask(): Int {
        var mask = 0
        if (showPrev) mask = mask or BIT_PREV
        if (showPause) mask = mask or BIT_PAUSE
        if (showNext) mask = mask or BIT_NEXT
        if (showFavorite) mask = mask or BIT_FAVORITE
        if (showSettings) mask = mask or BIT_SETTINGS
        if (showDock) mask = mask or BIT_DOCK
        if (showSpeak) mask = mask or BIT_SPEAK
        return mask
    }

    companion object {
        private const val BIT_PREV = 1 shl 0
        private const val BIT_PAUSE = 1 shl 1
        private const val BIT_NEXT = 1 shl 2
        // 保留位索引 3 和 4，避免旧版持久化的按钮位掩码被解读成新功能。
        private const val BIT_FAVORITE = 1 shl 5
        private const val BIT_SETTINGS = 1 shl 6
        private const val BIT_DOCK = 1 shl 7
        private const val BIT_SPEAK = 1 shl 8

        val DEFAULT = BarButtons()

        fun fromMask(mask: Int): BarButtons = BarButtons(
            showPrev = (mask and BIT_PREV) != 0,
            showPause = (mask and BIT_PAUSE) != 0,
            showNext = (mask and BIT_NEXT) != 0,
            showFavorite = (mask and BIT_FAVORITE) != 0,
            showSettings = (mask and BIT_SETTINGS) != 0,
            showDock = (mask and BIT_DOCK) != 0,
            showSpeak = (mask and BIT_SPEAK) != 0,
        )
    }
}

@kotlinx.serialization.Serializable
data class DisplaySettings(
    val dictKey: String = "CET4",
    val displayMode: DisplayMode = DisplayMode.FOLLOW,
    val staySec: Int = 10,
    val scrollSpeedDp: Int = 55,
    val playOrder: PlayOrder = PlayOrder.RAND,
    val sessionMode: StudySessionMode = StudySessionMode.LEARN,
    val autoSpeak: Boolean = true,
    val readingMode: ReadingMode = ReadingMode.FULL,
    val delayMeaning: Boolean = false,
    val showProgress: Boolean = true,
    val highlightLetter: Boolean = true,
    val spellingRate: Float = 1f,
    val afterReadSec: Int = 1,
    val tapToSpeak: Boolean = false,
    val accent: Accent = Accent.US,
    val speechRate: Float = 0.92f,
    val hidePron: Boolean = false,
    val hideTrans: Boolean = false,
    val duckAudio: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val themePreset: ThemePreset = ThemePreset.BLUE,
    val userNickname: String = "背单词",
    val fontSizeSp: Int = 15,
    val barOpacity: Float = 0.92f,
    val barWidthFraction: Float = 0.86f,
    val barButtons: BarButtons = BarButtons.DEFAULT,
    val overlayXFraction: Float = 0.5f,
    val overlayYPx: Int = 120,
    val autoDockLandscape: Boolean = true,
    val lockPosition: Boolean = false,
    val bootReminder: Boolean = false,
    val lastWordId: Long = -1L,
    val plans: ReadingPlans = ReadingPlans.fromLegacy(readingMode),
    // 开启后切到其他应用时继续听词并隐藏悬浮条，设置页的显示开关与此值相反。
    val backgroundListening: Boolean = false,
    val dailyGoal: Int = 0,
    val afterReadHalf: Boolean = false,
    val animation: WordAnimation = WordAnimation.DEFAULT,
    val animationMs: Int = 250,
) {
    fun clamped(): DisplaySettings = copy(
        staySec = staySec.coerceIn(MIN_TIMED_STAY_SEC, MAX_TIMED_STAY_SEC),
        scrollSpeedDp = scrollSpeedDp.coerceIn(20, 140),
        speechRate = speechRate.coerceIn(0.60f, 1.40f),
        spellingRate = if (spellingRate.isFinite()) spellingRate.coerceIn(0.60f, 1.40f) else 1f,
        afterReadSec = afterReadSec.coerceIn(0, MAX_AFTER_READ_SEC),
        afterReadHalf = afterReadHalf && afterReadSec in 0 until MAX_AFTER_READ_SEC,
        plans = plans.validated(),
        dailyGoal = dailyGoal.coerceIn(0, 999),
        animationMs = animationMs.coerceIn(100, 500),
        delayMeaning = delayMeaning && !hideTrans,
        userNickname = userNickname.trim().ifEmpty { "背单词" }.take(20),
        fontSizeSp = fontSizeSp.coerceIn(12, 22),
        barOpacity = barOpacity.coerceIn(0.50f, 1.00f),
        barWidthFraction = barWidthFraction.coerceIn(0.60f, 0.98f),
        overlayXFraction = overlayXFraction.coerceIn(0.0f, 1.0f),
        overlayYPx = overlayYPx.coerceAtLeast(0),
    )

    companion object {
        const val MIN_TIMED_STAY_SEC = 2
        const val MAX_TIMED_STAY_SEC = 20
        const val MAX_AFTER_READ_SEC = 2
    }
}
