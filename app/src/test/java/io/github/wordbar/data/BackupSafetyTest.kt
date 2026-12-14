package io.github.wordbar.data

import androidx.datastore.preferences.core.mutablePreferencesOf
import io.github.wordbar.data.prefs.DataStoreSettingsRepository
import io.github.wordbar.model.DisplaySettings
import org.junit.Assert.*
import org.junit.Test

// 恢复中断时只认已提交的设置，损坏的加密备份应在解析前失败。
class BackupSafetyTest {
    @Test fun interruptedTransactionRetainsOnlyCommittedSettings() {
        val old = DisplaySettings(autoSpeak = false, overlayYPx = 410, userNickname = "原有")
        val new = DisplaySettings(userNickname = "新设置")
        for (committed in listOf(null, "earlier", "current")) {
            val prefs = mutablePreferencesOf()
            DataStoreSettingsRepository.writeDisplaySettings(prefs, old)
            DataStoreSettingsRepository.stage(prefs, "current", new)
            DataStoreSettingsRepository.reconcile(prefs, committed)
            DataStoreSettingsRepository.reconcile(prefs, null)
            assertEquals(if (committed == "current") new else old, DataStoreSettingsRepository.readDisplaySettings(prefs))
        }
    }

    @Test fun protectedBackupsAuthenticateBeforeParsing() {
        val payload = """{"content":"测试"}"""
        val password = "correct horse 123".toCharArray()
        val bytes = BackupCipher.encrypt(payload, password)
        assertFalse(bytes.contentEquals(BackupCipher.encrypt(payload, password)))
        assertEquals(payload, BackupCipher.decrypt(bytes, password))
        assertThrows(IllegalArgumentException::class.java) { BackupCipher.decrypt(bytes, "wrong".toCharArray()) }
        bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
        assertThrows(IllegalArgumentException::class.java) { BackupCipher.decrypt(bytes, password) }
    }
}
