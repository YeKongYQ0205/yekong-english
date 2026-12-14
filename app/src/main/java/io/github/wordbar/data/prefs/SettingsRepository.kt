package io.github.wordbar.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.wordbar.data.WordRepository
import io.github.wordbar.model.Accent
import io.github.wordbar.model.BarButtons
import io.github.wordbar.model.DisplayMode
import io.github.wordbar.model.DisplaySettings
import io.github.wordbar.model.PlayOrder
import io.github.wordbar.model.ReadingMode
import io.github.wordbar.model.ReadingPlan
import io.github.wordbar.model.ReadingPlans
import io.github.wordbar.model.StudySessionMode
import io.github.wordbar.model.ThemeMode
import io.github.wordbar.model.ThemePreset
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement

private val Context.wordBarDataStore: DataStore<Preferences> by preferencesDataStore(name = "wordbar_settings")

// 方案按条解析，单个方案含未知步骤时仍能保留其余可用方案。
internal object ReadingPlansJson {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(plans: ReadingPlans): JsonElement = json.encodeToJsonElement(plans.validated())

    fun decode(raw: String?, legacy: ReadingMode): ReadingPlans {
        val element = try {
            raw?.let { json.parseToJsonElement(it) }
        } catch (_: SerializationException) {
            null
        }
        return decode(element, legacy)
    }

    fun decode(element: JsonElement?, legacy: ReadingMode): ReadingPlans {
        val obj = element as? JsonObject ?: return ReadingPlans.fromLegacy(legacy)
        val entries = obj["all"] as? JsonArray ?: return ReadingPlans.fromLegacy(legacy)
        val selected = (obj["selectedId"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        // 步骤损坏或出现未知的朗读类型时，只舍弃受影响的方案。
        val plans = entries.mapNotNull {
            try {
                json.decodeFromJsonElement<ReadingPlan>(it)
            } catch (_: IllegalArgumentException) {
                null
            }
        }
        return ReadingPlans(plans, selected).validated()
    }
}

interface SettingsRepository {
    val settings: Flow<DisplaySettings>
    suspend fun getCurrent(): DisplaySettings
    suspend fun update(transform: (DisplaySettings) -> DisplaySettings): DisplaySettings
    fun bookCursor(settings: DisplaySettings): Long?
    fun saveBookCursor(settings: DisplaySettings, wordId: Long)
    fun clearBookCursors()
    suspend fun getLastWordId(): Long = getCurrent().lastWordId
    suspend fun saveLastWordId(wordId: Long) {
        update { it.copy(lastWordId = wordId) }
    }
}

class DataStoreSettingsRepository(
    context: Context,
    private val committedRestore: suspend () -> String?,
) : SettingsRepository {
    private val appContext = context.applicationContext
    private val dataStore = appContext.wordBarDataStore
    private val cursorPrefs = appContext.getSharedPreferences("wordbar_playback_cursor", Context.MODE_PRIVATE)

    override val settings: Flow<DisplaySettings> = dataStore.data
        .map { prefs -> readDisplaySettings(prefs) }
        .distinctUntilChanged()

    // DataStore 无法加入 Room 事务，写入新设置时同时保存旧值。
    // 等对应的 Room 事务提交并留下凭据后，才可清除旧值。
    private val restoreMutex = Mutex()

    private suspend fun recover() {
        if (dataStore.data.first()[RESTORE_TOKEN] == null) return
        val receipt = committedRestore()
        dataStore.edit { reconcile(it, receipt) }
    }

    suspend fun restoringSettings(
        token: String,
        replacement: DisplaySettings,
        transaction: suspend (stageSettings: suspend () -> Unit) -> Unit,
    ) = restoreMutex.withLock {
        recover()
        try {
            transaction { dataStore.edit { stage(it, token, replacement.clamped()) } }
        } finally {
            recover()
        }
    }

    override suspend fun getCurrent(): DisplaySettings = restoreMutex.withLock {
        recover()
        settings.first()
    }

    private fun cursorKey(settings: DisplaySettings) =
        "$CURSOR_KEY_LAST_WORD_ID:${settings.sessionMode.name}:${settings.dictKey}"

    override fun bookCursor(settings: DisplaySettings): Long? =
        cursorPrefs.getLong(cursorKey(settings), -1L).takeIf { it > 0L }

    override fun saveBookCursor(settings: DisplaySettings, wordId: Long) {
        cursorPrefs.edit().putLong(cursorKey(settings), wordId).apply()
    }

    override fun clearBookCursors() {
        val editor = cursorPrefs.edit()
        cursorPrefs.all.keys.filter { it.startsWith("$CURSOR_KEY_LAST_WORD_ID:") }.forEach { editor.remove(it) }
        editor.apply()
    }

    override suspend fun getLastWordId(): Long {
        if (cursorPrefs.contains(CURSOR_KEY_LAST_WORD_ID)) {
            return cursorPrefs.getLong(CURSOR_KEY_LAST_WORD_ID, -1L)
        }
        // 旧游标的预装词条编号可能指向另一词库，仅迁移处于自定义词条编号范围内的位置。
        val legacy = cursorPrefs.getLong("last_word_id", Long.MIN_VALUE)
            .takeUnless { it == Long.MIN_VALUE } ?: dataStore.data.first()[KEY_LAST_WORD_ID] ?: -1L
        val restored = legacy.takeIf { it >= WordRepository.CUSTOM_ID_OFFSET } ?: -1L
        saveLastWordId(restored)
        return restored
    }

    override suspend fun saveLastWordId(wordId: Long) {
        if (cursorPrefs.getLong(CURSOR_KEY_LAST_WORD_ID, Long.MIN_VALUE) == wordId) return
        cursorPrefs.edit().putLong(CURSOR_KEY_LAST_WORD_ID, wordId).apply()
    }

    override suspend fun update(transform: (DisplaySettings) -> DisplaySettings): DisplaySettings = restoreMutex.withLock {
        recover()
        var saved = DisplaySettings()
        dataStore.edit { mutable ->
            val current = readDisplaySettings(mutable)
            saved = transform(current).clamped()
            writeDisplaySettings(mutable, saved)
        }
        if (saved.lastWordId != -1L) {
            saveLastWordId(saved.lastWordId)
        }
        saved
    }

    companion object {
        private val RESTORE_TOKEN = stringPreferencesKey("restore_token")
        private val PREVIOUS_SETTINGS = stringPreferencesKey("restore_previous_settings")
        private val journal = Json { encodeDefaults = true; ignoreUnknownKeys = true }

        internal fun stage(prefs: MutablePreferences, token: String, replacement: DisplaySettings) {
            check(prefs[RESTORE_TOKEN] == null)
            prefs[PREVIOUS_SETTINGS] = journal.encodeToString(DisplaySettings.serializer(), readDisplaySettings(prefs))
            prefs[RESTORE_TOKEN] = token
            writeDisplaySettings(prefs, replacement)
        }

        internal fun reconcile(prefs: MutablePreferences, committed: String?) {
            val token = prefs[RESTORE_TOKEN] ?: return
            if (committed != token) {
                val old = journal.decodeFromString(DisplaySettings.serializer(), checkNotNull(prefs[PREVIOUS_SETTINGS]))
                writeDisplaySettings(prefs, old)
            }
            prefs.remove(PREVIOUS_SETTINGS)
            prefs.remove(RESTORE_TOKEN)
        }

        private const val CURSOR_KEY_LAST_WORD_ID = "last_word_id_catalog_v2"
        private val KEY_DICT = stringPreferencesKey("dict_key")
        private val KEY_MODE = stringPreferencesKey("display_mode")
        private val KEY_STAY_SEC = intPreferencesKey("stay_sec")
        private val KEY_SPEED = intPreferencesKey("scroll_speed_dp")
        private val KEY_ORDER = stringPreferencesKey("play_order")
        private val KEY_SESSION_MODE = stringPreferencesKey("session_mode")
        private val KEY_AUTO_SPEAK = booleanPreferencesKey("auto_speak")
        private val KEY_READING_MODE = stringPreferencesKey("reading_mode")
        private val KEY_READING_PLANS = stringPreferencesKey("reading_plans")
        private val KEY_MUTED = booleanPreferencesKey("muted")
        private val KEY_LISTENING = booleanPreferencesKey("background_listening")
        private val KEY_DAILY_GOAL = intPreferencesKey("daily_new_goal")
        private val KEY_SILENT_SEC = intPreferencesKey("silent_sec")
        private val KEY_AFTER_READ_HALF = booleanPreferencesKey("after_read_half")
        private val KEY_ANIMATION = stringPreferencesKey("word_animation")
        private val KEY_ANIMATION_MS = intPreferencesKey("word_animation_ms")
        private val KEY_DELAY_MEANING = booleanPreferencesKey("delay_meaning")
        private val KEY_SHOW_PROGRESS = booleanPreferencesKey("show_progress")
        private val KEY_HIGHLIGHT_LETTER = booleanPreferencesKey("highlight_letter")
        private val KEY_SPELLING_RATE = floatPreferencesKey("spelling_rate")
        private val KEY_AFTER_READ_SEC = intPreferencesKey("after_read_sec")
        private val KEY_TAP_SPEAK = booleanPreferencesKey("tap_to_speak")
        private val KEY_ACCENT = stringPreferencesKey("accent")
        private val KEY_SPEECH_RATE = floatPreferencesKey("speech_rate")
        private val KEY_HIDE_PRON = booleanPreferencesKey("hide_pron")
        private val KEY_HIDE_TRANS = booleanPreferencesKey("hide_trans")
        private val KEY_DUCK_AUDIO = booleanPreferencesKey("duck_audio")
        private val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        private val KEY_THEME = stringPreferencesKey("theme_preset")
        private val KEY_USER_NICKNAME = stringPreferencesKey("user_nickname")
        private val KEY_FONT_SIZE = intPreferencesKey("font_size_sp")
        private val KEY_OPACITY = floatPreferencesKey("bar_opacity")
        private val KEY_WIDTH_FRAC = floatPreferencesKey("bar_width_fraction")
        private val KEY_BTN_MASK = intPreferencesKey("bar_buttons_mask")
        private val KEY_POS_X_FRAC = floatPreferencesKey("overlay_x_fraction")
        private val KEY_POS_Y_PX = intPreferencesKey("overlay_y_px")
        private val KEY_AUTO_DOCK_LAND = booleanPreferencesKey("auto_dock_landscape")
        private val KEY_LOCK_POSITION = booleanPreferencesKey("lock_position")
        private val KEY_BOOT_REMINDER = booleanPreferencesKey("boot_reminder")
        private val KEY_LAST_WORD_ID = longPreferencesKey("last_word_id")

        internal fun readDisplaySettings(prefs: Preferences): DisplaySettings {
            val defaults = DisplaySettings()
            val readingMode = enumOrDefault(prefs[KEY_READING_MODE], defaults.readingMode)
            val hidePron = prefs[KEY_HIDE_PRON] ?: defaults.hidePron
            return DisplaySettings(
                dictKey = prefs[KEY_DICT] ?: defaults.dictKey,
                displayMode = DisplayMode.fromStored(prefs[KEY_MODE]),
                staySec = prefs[KEY_STAY_SEC] ?: prefs[KEY_SILENT_SEC] ?: defaults.staySec,
                scrollSpeedDp = prefs[KEY_SPEED] ?: defaults.scrollSpeedDp,
                playOrder = enumOrDefault(prefs[KEY_ORDER], defaults.playOrder),
                sessionMode = enumOrDefault(prefs[KEY_SESSION_MODE], defaults.sessionMode),
                // 旧版没有独立的声音选项，隐藏音标也会关闭发音。
                autoSpeak = (prefs[KEY_AUTO_SPEAK] ?: defaults.autoSpeak) && !(prefs[KEY_MUTED] ?: hidePron),
                readingMode = readingMode,
                plans = ReadingPlansJson.decode(prefs[KEY_READING_PLANS], readingMode),
                // 没有任何偏好记录时按新安装处理，旧版本默认使用悬浮条。
                backgroundListening = prefs[KEY_LISTENING] ?: prefs.asMap().isEmpty(),
                dailyGoal = prefs[KEY_DAILY_GOAL] ?: defaults.dailyGoal,
                afterReadHalf = prefs[KEY_AFTER_READ_HALF] ?: defaults.afterReadHalf,
                animation = enumOrDefault(prefs[KEY_ANIMATION], defaults.animation),
                animationMs = prefs[KEY_ANIMATION_MS] ?: defaults.animationMs,
                delayMeaning = prefs[KEY_DELAY_MEANING] ?: defaults.delayMeaning,
                showProgress = prefs[KEY_SHOW_PROGRESS] ?: defaults.showProgress,
                highlightLetter = prefs[KEY_HIGHLIGHT_LETTER] ?: defaults.highlightLetter,
                spellingRate = prefs[KEY_SPELLING_RATE] ?: defaults.spellingRate,
                afterReadSec = prefs[KEY_AFTER_READ_SEC] ?: defaults.afterReadSec,
                tapToSpeak = prefs[KEY_TAP_SPEAK] ?: defaults.tapToSpeak,
                accent = enumOrDefault(prefs[KEY_ACCENT], defaults.accent),
                speechRate = prefs[KEY_SPEECH_RATE] ?: defaults.speechRate,
                hidePron = hidePron,
                hideTrans = prefs[KEY_HIDE_TRANS] ?: defaults.hideTrans,
                duckAudio = prefs[KEY_DUCK_AUDIO] ?: defaults.duckAudio,
                themeMode = enumOrDefault(prefs[KEY_THEME_MODE], defaults.themeMode),
                themePreset = enumOrDefault(prefs[KEY_THEME], defaults.themePreset),
                userNickname = prefs[KEY_USER_NICKNAME] ?: defaults.userNickname,
                fontSizeSp = prefs[KEY_FONT_SIZE] ?: defaults.fontSizeSp,
                barOpacity = prefs[KEY_OPACITY] ?: defaults.barOpacity,
                barWidthFraction = prefs[KEY_WIDTH_FRAC] ?: defaults.barWidthFraction,
                barButtons = prefs[KEY_BTN_MASK]?.let { BarButtons.fromMask(it) } ?: defaults.barButtons,
                overlayXFraction = prefs[KEY_POS_X_FRAC] ?: defaults.overlayXFraction,
                overlayYPx = prefs[KEY_POS_Y_PX] ?: defaults.overlayYPx,
                autoDockLandscape = prefs[KEY_AUTO_DOCK_LAND] ?: defaults.autoDockLandscape,
                lockPosition = prefs[KEY_LOCK_POSITION] ?: defaults.lockPosition,
                bootReminder = prefs[KEY_BOOT_REMINDER] ?: defaults.bootReminder,
                lastWordId = -1L,
            ).clamped()
        }

        internal fun writeDisplaySettings(mutable: MutablePreferences, saved: DisplaySettings) {
            mutable[KEY_DICT] = saved.dictKey
            mutable[KEY_MODE] = saved.displayMode.name
            mutable[KEY_STAY_SEC] = saved.staySec
            mutable[KEY_SPEED] = saved.scrollSpeedDp
            mutable[KEY_ORDER] = saved.playOrder.name
            mutable[KEY_SESSION_MODE] = saved.sessionMode.name
            mutable[KEY_AUTO_SPEAK] = saved.autoSpeak
            mutable[KEY_READING_MODE] = saved.readingMode.name
            mutable[KEY_READING_PLANS] = ReadingPlansJson.encode(saved.plans).toString()
            mutable[KEY_MUTED] = false // 区分独立的隐藏音标选项与旧版同时静音的设置。
            mutable[KEY_LISTENING] = saved.backgroundListening
            mutable[KEY_DAILY_GOAL] = saved.dailyGoal
            mutable.remove(KEY_SILENT_SEC)
            mutable[KEY_AFTER_READ_HALF] = saved.afterReadHalf
            mutable[KEY_ANIMATION] = saved.animation.name
            mutable[KEY_ANIMATION_MS] = saved.animationMs
            mutable[KEY_DELAY_MEANING] = saved.delayMeaning
            mutable[KEY_SHOW_PROGRESS] = saved.showProgress
            mutable[KEY_HIGHLIGHT_LETTER] = saved.highlightLetter
            mutable[KEY_SPELLING_RATE] = saved.spellingRate
            mutable[KEY_AFTER_READ_SEC] = saved.afterReadSec
            mutable[KEY_TAP_SPEAK] = saved.tapToSpeak
            mutable[KEY_ACCENT] = saved.accent.name
            mutable[KEY_SPEECH_RATE] = saved.speechRate
            mutable[KEY_HIDE_PRON] = saved.hidePron
            mutable[KEY_HIDE_TRANS] = saved.hideTrans
            mutable[KEY_DUCK_AUDIO] = saved.duckAudio
            mutable[KEY_THEME_MODE] = saved.themeMode.name
            mutable[KEY_THEME] = saved.themePreset.name
            mutable[KEY_USER_NICKNAME] = saved.userNickname
            mutable[KEY_FONT_SIZE] = saved.fontSizeSp
            mutable[KEY_OPACITY] = saved.barOpacity
            mutable[KEY_WIDTH_FRAC] = saved.barWidthFraction
            mutable[KEY_BTN_MASK] = saved.barButtons.toMask()
            mutable[KEY_POS_X_FRAC] = saved.overlayXFraction
            mutable[KEY_POS_Y_PX] = saved.overlayYPx
            mutable[KEY_AUTO_DOCK_LAND] = saved.autoDockLandscape
            mutable[KEY_LOCK_POSITION] = saved.lockPosition
            mutable[KEY_BOOT_REMINDER] = saved.bootReminder
        }

        private inline fun <reified T : Enum<T>> enumOrDefault(raw: String?, default: T): T {
            if (raw == null) return default
            return runCatching { enumValueOf<T>(raw) }.getOrDefault(default)
        }
    }
}
