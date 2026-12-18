package io.github.wordbar.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class GitHubReleasesTest {
    private val hash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    private val name = "yekong-english-v1.10.apk"
    private val url = "https://github.com/YeKongYQ0205/yekong-english/releases/download/v1.10/$name"
    private val json = """
        {
          "tag_name":"v1.10", "draft":false, "prerelease":false, "id":123,
          "body":"[下载](https://example.org)\n## 体验改进\n<img src='abc'>\n- **修正** 闪退\n## 安装与升级\n其他内容",
          "assets":[
            {"name":"$name","state":"uploaded","size":3,"digest":"sha256:$hash","browser_download_url":"$url"},
            {"name":"$name.sha256","state":"uploaded","size":91,"browser_download_url":"$url.sha256"}
          ]
        }
    """.trimIndent()

    @Test fun checksStableNumericVersionsAndKeepsOnlyReadableNotes() {
        val release = checkNotNull(parseRelease(json, "v1.9.9"))
        assertEquals("v1.10", release.version)
        assertEquals("体验改进\n• 修正 闪退", release.notes)
        assertEquals(url, release.url)
        assertEquals(3L, release.size)
        assertEquals(hash, release.checksum("$hash  $name\n"))
        assertFalse(isNewer("v1.10", "v1.10.0"))
        assertTrue(isNewer("v1.10.1", "v1.10"))
        assertNull(parseRelease(json, "v1.10"))
        assertNull(parseRelease(json, "v2.0"))
        assertNull(parseRelease(json.replace("false", "true"), "v1.0"))
        assertNull(parseRelease(json.replace("\"prerelease\":false", "\"prerelease\":true"), "v1.0"))
        listOf("1", "v2.", "v1.2-beta", "v1.3.4.5", "v999999999999.2", "v2.5/a").forEach {
            assertFalse(it, isNewer(it, "v1.2"))
        }
    }

    @Test fun rejectsForeignMissingOrInvalidAssetsAndMalformedMetadata() {
        listOf(
            json.replace("github.com/", "github.com.example.net/"),
            json.replace("YeKongYQ0205", "another"),
            json.replace("uploaded", "open"),
            json.replace(name, "other.apk"),
            json.replace("sha256:$hash", "sha256:no"),
            json.replace("\"size\":3", "\"size\":0"),
            json.replace("\"size\":3", "\"size\":9999999999"),
            json.replace("\"draft\":false,", ""),
            "{",
        ).forEach {
            assertThrows(UpdateFailure::class.java) { parseRelease(it, "v1.0") }
        }
    }

    @Test fun validatesDigestAndChecksumFileWhenPresent() {
        val withoutFile = json.replace("$name.sha256", "notes.txt")
        assertEquals(hash, parseRelease(withoutFile, "v1.0")!!.checksum(null))
        val noDigest = json.replace("\"sha256:$hash\"", "null")
        val release = parseRelease(noDigest, "v1.0")!!
        assertEquals(hash, release.checksum("$hash  $name\r\n"))
        assertThrows(UpdateFailure::class.java) { parseRelease(noDigest.replace("$name.sha256", "x"), "v1.0") }
        assertThrows(UpdateFailure::class.java) { release.checksum("$hash  other.apk") }
        assertThrows(UpdateFailure::class.java) { release.checksum(null) }
        assertThrows(UpdateFailure::class.java) {
            parseRelease(json, "v1.0")!!.checksum("${"1".repeat(64)}  $name")
        }
    }

    @Test fun redirectsAreRestrictedToGitHubReleaseStorage() {
        assertTrue(trustedAssetRedirect("https://release-assets.githubusercontent.com/1234?sig=xyz"))
        listOf(
            "http://release-assets.githubusercontent.com/1234",
            "https://release-assets.githubusercontent.com.evil.net/test",
            "https://evil.net@objects.githubusercontent.com/test",
            "https://objects.githubusercontent.com:8080/test",
            "file:///tmp/test",
            "garbage",
        ).forEach { assertFalse(it, trustedAssetRedirect(it)) }
    }

    @Test fun verifiesEveryByteBeforeAcceptingDownload() {
        val output = ByteArrayOutputStream()
        val progress = mutableListOf<Long>()
        copyVerified("abc".byteInputStream(), output, 3, hash) { progress.add(it) }
        assertEquals("abc", output.toString("UTF-8"))
        assertEquals(3L, progress.last())
        listOf("abcx", "ab", "xyz").forEach { bytes ->
            assertThrows(UpdateFailure::class.java) {
                copyVerified(bytes.byteInputStream(), ByteArrayOutputStream(), 3, hash) {}
            }
        }
    }

    @Test fun enforcesPackageTagMinimumBuildAndOfficialSignerOnBothSides() {
        val signer = "78e1b399bc09c42eb1542ee314bcee46a0fd820a34a7fed1b302d1e012e707dd"
        val installed = ApkIdentity("io.github.wordbar", "v1.3", 10, signer)
        val newer = installed.copy(version = "v1.4", code = 11)
        verifyUpgrade(installed, newer, "v1.4")
        listOf(
            newer.copy(packageName = "io.github.wordbar.debug"),
            newer.copy(version = "v1.5"),
            newer.copy(code = 10),
            newer.copy(signer = hash),
        ).forEach { apk ->
            assertThrows(UpdateFailure::class.java) { verifyUpgrade(installed, apk, "v1.4") }
        }
        assertThrows(UpdateFailure::class.java) {
            verifyUpgrade(installed.copy(signer = hash), newer.copy(signer = hash), "v1.4")
        }
        assertThrows(UpdateFailure::class.java) {
            verifyUpgrade(installed, newer.copy(version = "v1.1"), "v1.1")
        }
    }
}
