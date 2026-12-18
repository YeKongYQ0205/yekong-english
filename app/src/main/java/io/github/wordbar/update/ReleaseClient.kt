package io.github.wordbar.update

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

internal data class DownloadedApk(val release: Release, val file: File, val checksum: String)

// 只保存授权往返所需的信息。恢复时只能读取本应用缓存中的固定文件。
@Serializable
internal data class PendingInstall(
    val fromVersion: String,
    val version: String,
    val size: Long,
    val checksum: String,
)

// 网络和文件操作仅在 IO 线程调用。检查版本不会请求校验文件或 APK。
internal class ReleaseClient(
    val version: String,
    private val cacheDir: File,
    private val verifyPackage: (File, String) -> Unit,
    private val open: (String) -> InputStream = ::openGitHub,
) {
    private val updatesDir = File(cacheDir, "updates")
    private val verifiedApk = File(updatesDir, "verified.apk")
    private val publishLock = Any()

    fun latest(): Release? = parseRelease(readText(LATEST_API, 512 * 1024), version)

    private fun readText(url: String, limit: Int): String = open(url).use { input ->
        val out = ByteArrayOutputStream()
        val block = ByteArray(8192)
        while (true) {
            val n = input.read(block)
            if (n < 0) break
            if (out.size() + n > limit) throw UpdateFailure("GitHub 返回的内容过大，请稍后再试。")
            out.write(block, 0, n)
        }
        out.toString(Charsets.UTF_8.name())
    }

    suspend fun download(release: Release, progress: (Long) -> Unit): DownloadedApk {
        val context = currentCoroutineContext()
        val checksum = release.checksum(
            if (release.hasChecksumFile) readText("${release.url}.sha256", 1024) else null,
        )
        context.ensureActive()
        val pending = File.createTempFile("update-", ".apk", cacheDir)
        try {
            open(release.url).use { input ->
                pending.outputStream().use { output ->
                    copyVerified(input, output, release.size, checksum) {
                        context.ensureActive()
                        progress(it)
                    }
                }
            }
            context.ensureActive()
            verifyPackage(pending, release.version)
            updatesDir.mkdirs()
            // 取消后立即重试时，旧下载不能在新下载之后覆盖已验签的文件。
            synchronized(publishLock) {
                context.ensureActive()
                Files.move(
                    pending.toPath(), verifiedApk.toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING,
                )
            }
            return DownloadedApk(release, verifiedApk, checksum)
        } finally {
            pending.delete()
        }
    }

    fun pendingInstall(apk: DownloadedApk) =
        PendingInstall(version, apk.release.version, apk.release.size, apk.checksum)

    fun restoreForInstall(pending: PendingInstall): DownloadedApk {
        if (pending.fromVersion != version || !isNewer(pending.version, version)) {
            throw UpdateFailure("应用版本已改变，请重新检查更新。")
        }
        val release = Release(pending.version, "", pending.size, pending.checksum, hasChecksumFile = false)
        return DownloadedApk(release, verifiedApk, pending.checksum).also(::verify)
    }

    // 从系统授权页回来后文件可能已被系统清理，交给安装器之前再次确认。
    fun verify(apk: DownloadedApk) {
        val digest = MessageDigest.getInstance("SHA-256")
        if (!apk.file.isFile || apk.file.length() != apk.release.size) throw UpdateFailure("安装包已失效，请重新下载。")
        apk.file.inputStream().use { input ->
            val block = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(block)
                if (n < 0) break
                digest.update(block, 0, n)
            }
        }
        if (digest.digest().hexDigest() != apk.checksum) throw UpdateFailure("安装包已改变，请重新下载。")
        verifyPackage(apk.file, apk.release.version)
    }
}

private fun openGitHub(url: String): InputStream {
    var address = url
    repeat(4) {
        val connection = URL(address).openConnection() as HttpsURLConnection
        connection.apply {
            instanceFollowRedirects = false
            useCaches = false
            connectTimeout = 12_000
            readTimeout = 25_000
            setRequestProperty("User-Agent", "Yekong-English-Android")
            if (url == LATEST_API) {
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            }
        }
        try {
            when (connection.responseCode) {
                200 -> return object : FilterInputStream(connection.inputStream) {
                    override fun close() {
                        try {
                            super.close()
                        } finally {
                            connection.disconnect()
                        }
                    }
                }
                301, 302, 303, 307, 308 -> {
                    val location = connection.getHeaderField("Location").orEmpty()
                    if (url == LATEST_API || !trustedAssetRedirect(location)) {
                        throw UpdateFailure("下载地址不属于 GitHub 发布服务，已停止下载。")
                    }
                    address = location
                    connection.disconnect()
                }
                403, 429 -> throw UpdateFailure("GitHub 暂时限制了访问，请稍后再试。")
                else -> throw IOException("GitHub HTTP ${connection.responseCode}")
            }
        } catch (error: Exception) {
            connection.disconnect()
            throw error
        }
    }
    throw UpdateFailure("下载地址跳转次数过多，请稍后再试。")
}
