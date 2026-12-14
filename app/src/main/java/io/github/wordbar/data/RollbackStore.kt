package io.github.wordbar.data

import java.io.File

/** 由 AppContainer 串行调用。新回滚文件只有在数据库事务提交后才会生效。 */
internal class RollbackStore(directory: File, private val committedSlot: suspend () -> String?) {
    private val original = File(directory, "before-overwrite.json")
    private val alternate = File(directory, "before-overwrite-alt.json")
    private val legacyBackup = File(directory, "${original.name}.bak")
    private val legacyTemp = File(directory, "${original.name}.new")
    private val files = listOf(original, alternate, legacyBackup, legacyTemp)

    private suspend fun active(): File = when (committedSlot()) {
        null -> if (legacyBackup.exists()) legacyBackup else original
        original.name -> original
        alternate.name -> alternate
        else -> error("本机备份标记无效")
    }

    suspend fun exists() = active().isFile

    suspend fun read(): String {
        val file = active()
        require(file.length() in 1..MAX_LOCAL_BYTES.toLong()) { "本机备份大小无效" }
        return file.readBytes().decodeToString(throwOnInvalidSequence = true)
    }

    fun clear() {
        files.forEach { it.delete() }
        check(files.none { it.exists() }) { "本机备份未能删除" }
    }

    suspend fun replace(json: String, commit: suspend (String) -> Unit) {
        val next = if (active() == alternate) original else alternate
        try {
            writeAndVerify(next, json)
            commit(next.name)
        } finally {
            // 提交后协调设置仍可能抛出异常，不能据此判定事务已回滚。
            // 无法读取提交凭据时保留两份文件，留待下次启动核对。
            val keep = active()
            files.filter { it != keep }.forEach { it.delete() }
        }
    }

    private fun writeAndVerify(file: File, json: String) {
        val bytes = json.encodeToByteArray()
        require(bytes.size in 1..MAX_LOCAL_BYTES)
        file.outputStream().use { out ->
            out.write(bytes)
            out.fd.sync()
        }
        file.inputStream().use { input ->
            val block = ByteArray(8192)
            var offset = 0
            while (offset < bytes.size) {
                val n = input.read(block)
                check(n > 0 && offset + n <= bytes.size)
                for (i in 0 until n) check(block[i] == bytes[offset + i])
                offset += n
            }
            check(input.read() == -1)
        }
    }
}
