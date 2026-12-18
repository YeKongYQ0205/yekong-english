package io.github.wordbar.update

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.InputStream
import java.io.OutputStream
import java.net.URI
import java.security.MessageDigest

private const val REPOSITORY = "YeKongYQ0205/yekong-english"
internal const val RELEASES_PAGE = "https://github.com/$REPOSITORY/releases/latest"
internal const val LATEST_API = "https://api.github.com/repos/$REPOSITORY/releases/latest"
private const val MAX_APK_SIZE = 256L * 1024 * 1024
private const val INVALID_RELEASE = "新版安装包或校验信息不完整，请稍后再试。"
private const val INVALID_FILE = "安装包校验失败，已停止安装。请重新下载。"
private val versionPattern = Regex("""v[0-9]{1,9}\.[0-9]{1,9}(\.[0-9]{1,9})?""")
private val shaPattern = Regex("[a-fA-F0-9]{64}")
private val json = Json { ignoreUnknownKeys = true }

internal class UpdateFailure(message: String) : Exception(message)

private fun versionParts(value: String): List<Int>? =
    value.takeIf(versionPattern::matches)?.drop(1)?.split('.')?.map(String::toInt)

internal fun isNewer(candidate: String, current: String): Boolean {
    val next = versionParts(candidate) ?: return false
    val installed = versionParts(current) ?: return false
    for (i in 0..2) {
        val a = next.getOrNull(i) ?: 0
        val b = installed.getOrNull(i) ?: 0
        if (a != b) return a > b
    }
    return false
}

@Serializable
private data class GitHubRelease(
    @SerialName("tag_name") val tag: String,
    val draft: Boolean,
    val prerelease: Boolean,
    val body: String? = null,
    val assets: List<Asset>,
)

@Serializable
private data class Asset(
    val name: String,
    val state: String,
    val size: Long,
    val digest: String? = null,
    @SerialName("browser_download_url") val url: String,
)

internal data class Release(
    val version: String,
    val notes: String,
    val size: Long,
    val digest: String?,
    val hasChecksumFile: Boolean,
) {
    val filename get() = "yekong-english-$version.apk"
    val url get() = "https://github.com/$REPOSITORY/releases/download/$version/$filename"

    fun checksum(file: String?): String {
        if (!hasChecksumFile) return digest ?: throw UpdateFailure(INVALID_RELEASE)
        val parts = file?.trim()?.split(Regex("""[ \t]+"""), limit = 2)
        if (parts == null || parts.size != 2 || parts[1] != filename || !shaPattern.matches(parts[0])) {
            throw UpdateFailure(INVALID_RELEASE)
        }
        val hash = parts[0].lowercase()
        if (digest != null && hash != digest) throw UpdateFailure(INVALID_FILE)
        return hash
    }
}

internal fun parseRelease(response: String, installed: String): Release? {
    val data = try {
        json.decodeFromString<GitHubRelease>(response)
    } catch (_: IllegalArgumentException) {
        throw UpdateFailure("无法读取 GitHub 发布信息，请稍后再试。")
    }
    if (data.draft || data.prerelease) return null
    if (!versionPattern.matches(data.tag)) throw UpdateFailure(INVALID_RELEASE)
    if (!isNewer(data.tag, installed)) return null

    val name = "yekong-english-${data.tag}.apk"
    val apk = data.assets.singleOrNull { it.name == name } ?: throw UpdateFailure(INVALID_RELEASE)
    val checksums = data.assets.filter { it.name == "$name.sha256" }
    val digest = apk.digest?.let {
        if (!it.startsWith("sha256:") || !shaPattern.matches(it.drop(7))) throw UpdateFailure(INVALID_RELEASE)
        it.drop(7).lowercase()
    }
    val release = Release(data.tag, readableNotes(data.body.orEmpty()), apk.size, digest, checksums.isNotEmpty())
    if (apk.url != release.url || apk.state != "uploaded" || apk.size !in 1..MAX_APK_SIZE ||
        (checksums.isEmpty() && digest == null) || checksums.size > 1 ||
        checksums.any { it.state != "uploaded" || it.size !in 1..1024 || it.url != "${release.url}.sha256" }
    ) throw UpdateFailure(INVALID_RELEASE)
    return release
}

private fun readableNotes(body: String): String = body.take(8192).lineSequence()
    .map { it.trim() }
    .takeWhile { it != "## 安装与升级" && it != "## 文件校验" }
    .filterNot { it.startsWith("<") || it.startsWith("![") || it.contains("](http") }
    .map { it.trimStart('#', ' ').replace("**", "").replace("`", "").replaceFirst(Regex("^[-*] "), "• ") }
    .filter { it.isNotBlank() }
    .joinToString("\n").take(1200)

internal fun trustedAssetRedirect(value: String): Boolean {
    val uri = runCatching { URI(value) }.getOrNull() ?: return false
    return uri.scheme == "https" && uri.rawUserInfo == null && uri.port in listOf(-1, 443) &&
        uri.host in setOf("release-assets.githubusercontent.com", "objects.githubusercontent.com", "github-releases.githubusercontent.com")
}

internal fun ByteArray.hexDigest(): String = joinToString("") { "%02x".format(it) }

internal fun copyVerified(
    input: InputStream,
    output: OutputStream,
    size: Long,
    expected: String,
    progress: (Long) -> Unit,
) {
    val sha = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        total += count
        if (total > size) throw UpdateFailure(INVALID_FILE)
        sha.update(buffer, 0, count)
        output.write(buffer, 0, count)
        progress(total)
    }
    if (total != size || sha.digest().hexDigest() != expected) throw UpdateFailure(INVALID_FILE)
}

// 与正式版发布工作流共用同一证书指纹。测试版和自行签名的构建不能代替正式版升级。
internal data class ApkIdentity(val packageName: String, val version: String, val code: Long, val signer: String) {
    val isOfficial: Boolean
        get() = packageName == "io.github.wordbar" &&
            signer == "78e1b399bc09c42eb1542ee314bcee46a0fd820a34a7fed1b302d1e012e707dd"
}

internal fun verifyUpgrade(installed: ApkIdentity, apk: ApkIdentity, tag: String) {
    if (!installed.isOfficial || !apk.isOfficial || apk.version != tag || !isNewer(tag, installed.version) ||
        apk.code <= installed.code
    ) throw UpdateFailure("包名、版本或签名与正式升级要求不符，已停止安装。")
}
