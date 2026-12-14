package io.github.wordbar.data

import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** 备份依次写入 WBK1、16 字节盐、12 字节随机数、密文和 128 位认证标签。 */
internal object BackupCipher {
    private val magic = "WBK1".encodeToByteArray()
    const val OVERHEAD = 4 + 16 + 12 + 16
    fun isEncrypted(bytes: ByteArray) = bytes.size >= 4 && magic.indices.all { bytes[it] == magic[it] }

    private fun cipher(mode: Int, password: CharArray, header: ByteArray): Cipher {
        require(password.size in 1..256) { "请输入备份密码" }
        val spec = PBEKeySpec(password, header.copyOfRange(4, 20), 600_000, 256)
        val key = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
        return try {
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, header, 20, 12))
                updateAAD(header)
            }
        } finally {
            key.fill(0)
        }
    }

    fun encrypt(payload: String, password: CharArray): ByteArray {
        require(password.size >= 10) { "备份密码至少 10 个字符" }
        val header = magic + ByteArray(28).also { SecureRandom().nextBytes(it) }
        return header + cipher(Cipher.ENCRYPT_MODE, password, header).doFinal(payload.encodeToByteArray())
    }

    // 先验证整个密文的认证标签，再把明文交给备份解析器。
    fun decrypt(bytes: ByteArray, password: CharArray): String {
        require(isEncrypted(bytes) && bytes.size > OVERHEAD) { "加密备份格式有误" }
        val clear = try {
            cipher(Cipher.DECRYPT_MODE, password, bytes.copyOf(32)).doFinal(bytes, 32, bytes.size - 32)
        } catch (e: GeneralSecurityException) {
            throw IllegalArgumentException("密码错误或备份文件已损坏", e)
        }
        return try {
            clear.decodeToString(throwOnInvalidSequence = true)
        } finally {
            clear.fill(0)
        }
    }
}
