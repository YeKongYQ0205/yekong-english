package io.github.wordbar.data

import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlinx.serialization.json.Json

internal const val MAX_IMPORT_ROWS = 50_000
internal const val MAX_FIELD_LENGTH = 16_384
private const val MAX_DEPTH = 32
private const val MAX_JSON_PARTS = 500_000
internal const val MAX_BACKUP_ROWS = 150_000
internal const val MAX_LOCAL_BYTES = 64 * 1024 * 1024
internal const val MAX_LOCAL_ROWS = 500_000

private fun byteLimit(backup: Boolean) = (if (backup) 16 else 8) * 1024 * 1024

internal fun readImportText(input: InputStream, backup: Boolean): String {
    return readBounded(input, byteLimit(backup)).decodeToString(throwOnInvalidSequence = true)
}

internal fun readBackupBytes(input: InputStream): ByteArray =
    readBounded(input, byteLimit(true) + BackupCipher.OVERHEAD)

// 多读一个字节才能区分刚好到达上限和仍有后续内容的输入流。
private fun readBounded(input: InputStream, limit: Int): ByteArray {
    val buffer = ByteArray(8192)
    val bytes = ByteArrayOutputStream()
    while (true) {
        val n = input.read(buffer, 0, minOf(buffer.size, limit - bytes.size() + 1))
        if (n < 0) break
        require(n > 0 && bytes.size() + n <= limit) { "无法读取文件或文件超过 ${limit / 1024 / 1024} MiB" }
        bytes.write(buffer, 0, n)
    }
    return bytes.toByteArray()
}

internal data class JsonShape(val keys: Set<String>, val version4: Boolean)

// 未使用的字段也需检查嵌套深度和长度。
// 新版备份直接解码为数据对象，必须在反序列化前拒绝根对象的重复键。
internal fun checkImportLimits(
    raw: String, backup: Boolean, json: Boolean = true, local: Boolean = false,
): JsonShape {
    val limit = if (local) MAX_LOCAL_BYTES else byteLimit(backup)
    require(raw.length <= limit && (raw.length <= limit / 3 || raw.toByteArray().size <= limit)) {
        "文件超过 ${limit / 1024 / 1024} MiB"
    }
    if (!json) return JsonShape(emptySet(), false)
    var depth = 0
    var parts = 0
    val keys = mutableSetOf<String>()
    var keyStart = -1
    var version4 = false
    val partLimit = when {
        local -> 8_000_000
        backup -> 2_000_000
        else -> MAX_JSON_PARTS
    }
    var quoted = false
    var escaped = false
    var length = 0
    for ((index, ch) in raw.withIndex()) {
        if (quoted) {
            when {
                escaped -> escaped = false
                ch == '\\' -> escaped = true
                ch == '"' -> quoted = false
            }
            if (quoted) require(++length <= MAX_FIELD_LENGTH) { "JSON 字段过长" }
        } else {
            when (ch) {
                '"' -> {
                    quoted = true
                    if (backup && depth == 1) keyStart = index
                    length = 0
                }
                '{', '[' -> {
                    require(++depth <= MAX_DEPTH) { "JSON 嵌套过深" }
                    parts++
                }
                '}', ']' -> require(--depth >= 0) { "JSON 结构无效" }
                ',' -> parts++
                ':' -> if (backup && depth == 1) {
                    require(keyStart >= 0 && keys.size < 256) { "备份字段无效或过多" }
                    val key = Json.decodeFromString<String>(raw.substring(keyStart, index).trimEnd())
                    require(keys.add(key)) { "备份字段重复" }
                    if (key == "version") {
                        var start = index + 1
                        while (start < raw.length && raw[start].isWhitespace()) start++
                        var end = start
                        while (end < raw.length && raw[end] !in ",}") end++
                        version4 = raw.substring(start, end).trimEnd() == "4"
                    }
                }
            }
            require(parts <= partLimit) { "JSON 数据项过多" }
        }
    }
    require(!quoted && depth == 0) { "JSON 结构无效" }
    require(version4 || parts <= MAX_JSON_PARTS) { "JSON 数据项过多" }
    return JsonShape(keys, version4)
}
