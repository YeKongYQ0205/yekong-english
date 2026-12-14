package io.github.wordbar.data

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import io.github.wordbar.data.prefs.DataStoreSettingsRepository
import io.github.wordbar.model.DisplayMode
import io.github.wordbar.model.DisplaySettings
import io.github.wordbar.model.ReadingKind.CHINESE
import io.github.wordbar.model.ReadingKind.ENGLISH
import io.github.wordbar.model.ReadingKind.SPELL
import io.github.wordbar.model.ReadingMode
import io.github.wordbar.model.ReadingPlan
import io.github.wordbar.model.ReadingPlans
import io.github.wordbar.model.WordAnimation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// 区分首次安装和缺少新字段的历史配置，防止升级重置原有朗读习惯。
class ReadingSettingsTest {
    @Test fun upgradingMutedPrefsAndBackupsDisablesAutoSpeechAndPrefersTimedStay() {
        val prefs = mutablePreferencesOf(
            booleanPreferencesKey("muted") to true, booleanPreferencesKey("auto_speak") to true,
            intPreferencesKey("stay_sec") to 13, intPreferencesKey("silent_sec") to 5,
        )
        val legacy = """{"muted":true,"autoSpeak":true,"staySec":13,"silentSec":5}"""
        val backup = """{"version":3,"settings":$legacy}"""
        val current = """{"version":4,"settings":$legacy,"progress":[],"dailyStats":[],
            "learning":{"progress":{},"days":{},"pending":[]}}"""
        for (cfg in listOf(
            DataStoreSettingsRepository.readDisplaySettings(prefs),
            DictImporterExporter.parseFullBackupJson(backup).settings!!,
            DictImporterExporter.parseFullBackupJson(current).settings!!,
        )) {
            assertFalse(cfg.autoSpeak)
            assertEquals(13, cfg.staySec)
        }
    }

    @Test fun onlyFreshInstallsDefaultToNoFloatingBar() {
        val prefs = mutablePreferencesOf()
        val defaults = DataStoreSettingsRepository.readDisplaySettings(prefs)
        assertTrue(defaults.backgroundListening)
        val legacy = preferencesOf(stringPreferencesKey("dict_key") to "CET4")
        assertFalse(DataStoreSettingsRepository.readDisplaySettings(legacy).backgroundListening)
        DataStoreSettingsRepository.writeDisplaySettings(prefs, defaults.copy(backgroundListening = false))
        assertFalse(DataStoreSettingsRepository.readDisplaySettings(prefs).backgroundListening)
        assertEquals(0, defaults.dailyGoal)
        val settings = defaults.copy(backgroundListening = true, dailyGoal = 31, staySec = 20)
        DataStoreSettingsRepository.writeDisplaySettings(prefs, settings)
        assertEquals(settings, DataStoreSettingsRepository.readDisplaySettings(prefs))
        val json = DictImporterExporter.exportFullBackupJson(emptyList(), emptyList(), settings = settings)
        assertEquals(settings, DictImporterExporter.parseFullBackupJson(json).settings)
        assertEquals(999, settings.copy(dailyGoal = Int.MAX_VALUE).clamped().dailyGoal)
    }

    @Test fun fallbackToLegacySilentOnlyWhenTimedStayIsAbsent() {
        for (value in listOf(-1, 2, 8, 19, 20, 21, 60, Int.MAX_VALUE)) {
            val expected = value.coerceIn(2, 20)
            val prefs = preferencesOf(intPreferencesKey("silent_sec") to value)
            assertEquals(expected, DataStoreSettingsRepository.readDisplaySettings(prefs).staySec)
            val json = """{"version":3,"settings":{"silentSec":$value}}"""
            assertEquals(expected, DictImporterExporter.parseFullBackupJson(json).settings!!.staySec)
        }
    }

    @Test
    fun legacyPreferencesUseTheSavedSharedTimerForSilentPlayback() {
        for (seconds in listOf(10, 30)) {
            val prefs = preferencesOf(intPreferencesKey("stay_sec") to seconds)
            val migrated = DataStoreSettingsRepository.readDisplaySettings(prefs)
            assertEquals(minOf(seconds, 20), migrated.staySec)
        }
    }

    @Test
    fun legacyBackupsRetainSavedSharedTimersAndUseDefaultsWhenAbsent() {
        for (version in 1..3) {
            for (seconds in listOf(null, 10, 30)) {
                val timer = seconds?.let { """"staySec":$it""" }.orEmpty()
                val migrated = DictImporterExporter.parseFullBackupJson(
                    """{"version":$version,"settings":{$timer}}""",
                ).settings!!
                assertEquals(minOf(seconds ?: 10, 20), migrated.staySec)
            }
        }
    }

    @Test
    fun twentySecondStaySurvivesBackupAndPreferences() {
        val settings = DisplaySettings(staySec = 20)
        val prefs = mutablePreferencesOf()
        DataStoreSettingsRepository.writeDisplaySettings(prefs, settings)
        assertEquals(settings, DataStoreSettingsRepository.readDisplaySettings(prefs))
        val json = DictImporterExporter.exportFullBackupJson(emptyList(), emptyList(), settings = settings)
        assertEquals(settings, DictImporterExporter.parseFullBackupJson(json).settings)
    }

    @Test
    fun migratingEachLegacyModeIsIdempotentAndPreservesMute() {
        for ((mode, steps) in mapOf(
            "FULL" to listOf(ENGLISH, SPELL, ENGLISH, CHINESE),
            "WORD_MEANING" to listOf(ENGLISH, CHINESE),
            "WORD" to listOf(ENGLISH),
            "SPELL" to listOf(ENGLISH, SPELL, ENGLISH),
        )) {
            val prefs = mutablePreferencesOf(
                stringPreferencesKey("reading_mode") to mode,
                booleanPreferencesKey("hide_pron") to true,
                booleanPreferencesKey("auto_speak") to true,
            )
            val settings = DataStoreSettingsRepository.readDisplaySettings(prefs)
            val backup = DictImporterExporter.parseFullBackupJson(
                """{"version":3,"settings":{"readingMode":"$mode","hidePron":true,"autoSpeak":true}}""",
            ).settings!!
            assertEquals(settings, backup)
            assertTrue(settings.hidePron && !settings.autoSpeak)
            assertEquals(steps, settings.plans.active.steps)
            assertEquals(if (mode == "WORD" || mode == "SPELL") 4 else 3, settings.plans.all.size)
            assertEquals(3, settings.plans.all.count { it.builtIn })
            DataStoreSettingsRepository.writeDisplaySettings(prefs, settings)
            assertEquals(settings, DataStoreSettingsRepository.readDisplaySettings(prefs))
            val json = DictImporterExporter.exportFullBackupJson(emptyList(), emptyList(), settings = settings)
            assertEquals(settings, DictImporterExporter.parseFullBackupJson(json).settings)
        }
    }

    @Test
    fun plansAndGlobalControlsSurviveSwitchingAndRestoreIndependently() {
        val templates = ReadingPlans()
        val repeat = templates.all.last().withGap(0, 300)
        val custom = ReadingPlan("custom", "重复拼读", listOf(ENGLISH, SPELL, SPELL), listOf(0, 1000))
        val original = DisplaySettings(
            plans = templates.save(repeat).save(custom), autoSpeak = false, staySec = 17,
            afterReadSec = 1, afterReadHalf = true, animation = WordAnimation.VERTICAL,
            animationMs = 350, delayMeaning = true, lockPosition = true,
        )
        val switched = original.copy(plans = original.plans.select(repeat.id))
        val prefs = mutablePreferencesOf()
        for (settings in listOf(original, switched, switched.copy(autoSpeak = true, hidePron = true))) {
            DataStoreSettingsRepository.writeDisplaySettings(prefs, settings)
            assertEquals(settings, DataStoreSettingsRepository.readDisplaySettings(prefs))
            val json = DictImporterExporter.exportFullBackupJson(emptyList(), emptyList(), settings = settings)
            assertEquals(settings, DictImporterExporter.parseFullBackupJson(json).settings)
        }
    }

    @Test
    fun preferencesAndBackupsShortenOnlyLongGapsAndKeepTheSelectedPlan() {
        val plans = """{"selectedId":"custom","all":[
            {"id":"repeat","name":"重复跟读","steps":["ENGLISH","CHINESE","ENGLISH","CHINESE"],"gapsMs":[1200,300,700]},
            {"id":"custom","name":"重复拼读","steps":["ENGLISH","SPELL","SPELL","ENGLISH"],"gapsMs":[0,10000,900]}
        ]}"""
        val prefs = preferencesOf(stringPreferencesKey("reading_plans") to plans)
        val stored = DataStoreSettingsRepository.readDisplaySettings(prefs)
        val restored = DictImporterExporter.parseFullBackupJson(
            """{"version":3,"settings":{"plans":$plans}}""",
        ).settings!!
        for (settings in listOf(stored, restored)) {
            assertEquals("custom", settings.plans.selectedId)
            assertEquals("重复拼读", settings.plans.active.name)
            assertEquals(listOf(ENGLISH, SPELL, SPELL, ENGLISH), settings.plans.active.steps)
            assertEquals(listOf(0, 1000, 900), settings.plans.active.gapsMs)
            assertEquals(listOf(1000, 300, 700), settings.plans.select("repeat").active.gapsMs)
            val saved = mutablePreferencesOf()
            DataStoreSettingsRepository.writeDisplaySettings(saved, settings)
            assertEquals(settings, DataStoreSettingsRepository.readDisplaySettings(saved))
            val json = DictImporterExporter.exportFullBackupJson(emptyList(), emptyList(), settings = settings)
            assertEquals(settings, DictImporterExporter.parseFullBackupJson(json).settings)
        }
    }

    @Test
    fun badPlanDataDoesNotDiscardUnrelatedSettingsOrValidPlans() {
        val settings = DictImporterExporter.parseFullBackupJson(
            """{"version":3,"settings":{"muted":true,"silentSec":100,"animation":"unknown",
                "animationMs":-5,"afterReadSec":15,"afterReadHalf":true,
                "plans":{"selectedId":"missing","all":[
                    {"id":"a","name":"a","steps":["CHINESE"]},
                    {"id":"b","name":"b","steps":["ENGLISH","SPELL"],"gapsMs":[]},
                    {"id":"c","name":"c","steps":["ENGLISH","SPELL"],"gapsMs":[11111]},
                    {"id":"d","name":"d","steps":["UNKNOWN"]},
                    {"id":"ok","name":"ok","steps":["ENGLISH"]},
                    {"id":"ok","name":"duplicate","steps":["ENGLISH"]}
                ]}}}""",
        ).settings!!
        assertEquals(ReadingPlans().active, settings.plans.active)
        assertEquals(listOf("ok"), settings.plans.all.filterNot { it.builtIn }.map { it.name })
        assertEquals(20, settings.staySec)
        assertEquals(100, settings.animationMs)
        assertEquals(WordAnimation.DEFAULT, settings.animation)
        assertFalse(settings.afterReadHalf)
        assertFalse(settings.autoSpeak)
        val corrupted = DataStoreSettingsRepository.readDisplaySettings(
            preferencesOf(
                stringPreferencesKey("reading_plans") to "{",
                stringPreferencesKey("reading_mode") to "WORD",
            ),
        )
        assertEquals(listOf(ENGLISH), corrupted.plans.active.steps)
    }

    @Test
    fun legacyMuteOnlyAffectsAutomaticSpeechUntilReEnabled() {
        val prefs = mutablePreferencesOf(
            booleanPreferencesKey("hide_pron") to true,
            booleanPreferencesKey("auto_speak") to true,
        )
        val migrated = DataStoreSettingsRepository.readDisplaySettings(prefs)
        DataStoreSettingsRepository.writeDisplaySettings(prefs, migrated)
        assertFalse(migrated.autoSpeak)
        DataStoreSettingsRepository.writeDisplaySettings(prefs, migrated.copy(autoSpeak = true))
        assertTrue(DataStoreSettingsRepository.readDisplaySettings(prefs).autoSpeak)
    }

    @Test
    fun preferencesAndBackupsClampTwoAndAHalfSecondFollowDelayToTwoSeconds() {
        for (seconds in listOf(2, 15)) {
            val stored = DataStoreSettingsRepository.readDisplaySettings(
                preferencesOf(
                    intPreferencesKey("after_read_sec") to seconds,
                    booleanPreferencesKey("after_read_half") to true,
                ),
            )
            val restored = DictImporterExporter.parseFullBackupJson(
                """{"version":3,"settings":{"afterReadSec":$seconds,"afterReadHalf":true}}""",
            ).settings!!
            for (settings in listOf(stored, restored)) {
                assertEquals(2, settings.afterReadSec)
                assertFalse(settings.afterReadHalf)
            }
        }
    }

    @Test
    fun freshInstallStartsWithAutomaticReading() {
        val settings = DataStoreSettingsRepository.readDisplaySettings(preferencesOf())
        assertEquals(10, settings.staySec)
        assertTrue(settings.autoSpeak)
        assertEquals("FOLLOW", settings.displayMode.name)
        assertEquals(ReadingMode.FULL, settings.readingMode)
        assertEquals(1, settings.afterReadSec)
        assertTrue(settings.highlightLetter)
        assertTrue(settings.showProgress)
        assertFalse(settings.delayMeaning)
    }

    @Test
    fun preferencesAndBackupRetainCustomReadingSettings() {
        val expected = DisplaySettings(
            displayMode = DisplayMode.MANUAL,
            readingMode = ReadingMode.WORD_MEANING,
            delayMeaning = true,
            showProgress = false,
            highlightLetter = false,
            spellingRate = 0.8f,
            afterReadSec = 2,
        )
        val prefs = mutablePreferencesOf()
        DataStoreSettingsRepository.writeDisplaySettings(prefs, expected)
        assertEquals(expected, DataStoreSettingsRepository.readDisplaySettings(prefs))

        val json = DictImporterExporter.exportFullBackupJson(emptyList(), emptyList(), settings = expected)
        assertEquals(expected, DictImporterExporter.parseFullBackupJson(json).settings)
    }

    @Test
    fun invalidBackupFavorsTapToRevealAndBoundsReadingControls() {
        val settings = DictImporterExporter.parseFullBackupJson(
            """{"version":3,"settings":{"readingMode":"unknown","hideTrans":true,"delayMeaning":true,
                "spellingRate":3.0,"afterReadSec":-1}}""",
        ).settings!!
        assertTrue(settings.hideTrans)
        assertFalse(settings.delayMeaning)
        assertEquals(ReadingMode.FULL, settings.readingMode)
        assertEquals(1.4f, settings.spellingRate, 0.001f)
        assertEquals(0, settings.afterReadSec)
    }

    @Test
    fun oldPreferencesKeepMuteWhenMigratingScroll() {
        val settings = DataStoreSettingsRepository.readDisplaySettings(
            preferencesOf(
                stringPreferencesKey("display_mode") to "SCROLL",
                booleanPreferencesKey("auto_speak") to false,
            ),
        )
        assertEquals("FOLLOW", settings.displayMode.name)
        assertFalse(settings.autoSpeak)
    }

    @Test
    fun legacyBackupsPreserveTimedPlaybackAndMigrateScroll() {
        for (version in 2..3) {
            for ((old, expected) in listOf("SCROLL" to "FOLLOW", "FLASH" to "FLASH")) {
                val settings = DictImporterExporter.parseFullBackupJson(
                    """{"version":$version,"settings":{"displayMode":"$old","staySec":12}}""",
                ).settings!!
                assertEquals(expected, settings.displayMode.name)
                assertEquals(12, settings.staySec)
                assertFalse(settings.autoSpeak)
            }
        }
    }
}
