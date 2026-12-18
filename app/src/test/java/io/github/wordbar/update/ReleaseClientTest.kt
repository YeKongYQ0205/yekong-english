package io.github.wordbar.update

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.util.concurrent.CancellationException

class ReleaseClientTest {
    @get:Rule val cache = TemporaryFolder()
    private val name = "yekong-english-v1.4.apk"
    private val url = "https://github.com/YeKongYQ0205/yekong-english/releases/download/v1.4/$name"
    private val hash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    private val files = mutableMapOf(
        LATEST_API to """
            {"tag_name":"v1.4","draft":false,"prerelease":false,"assets":[
              {"name":"$name","state":"uploaded","size":3,"digest":"sha256:$hash","browser_download_url":"$url"},
              {"name":"$name.sha256","state":"uploaded","size":90,"browser_download_url":"$url.sha256"}
            ]}
        """.trimIndent(),
        "$url.sha256" to "$hash  $name",
        url to "abc",
    )
    private val requests = mutableListOf<String>()
    private var validSigner = true
    private val client get() = ReleaseClient("v1.3", cache.root, { file, tag ->
        assertEquals("v1.4", tag)
        assertEquals("abc", file.readText())
        if (!validSigner) throw UpdateFailure("签名错误")
    }) { address ->
        requests += address
        files[address]?.byteInputStream() ?: throw IOException()
    }

    @Test fun checkingDoesNotDownloadAndOnlyValidatedApksArePublished() = runTest {
        val release = client.latest()!!
        assertEquals(listOf(LATEST_API), requests)
        val ready = client.download(release) {}
        assertEquals(listOf(LATEST_API, "$url.sha256", url), requests)
        assertArrayEquals("abc".toByteArray(), ready.file.readBytes())
        assertTrue(ready.file.parentFile!!.name == "updates")
        client.verify(ready)
        ready.file.writeText("xyz")
        assertThrows(UpdateFailure::class.java) { client.verify(ready) }
    }

    @Test fun authorizationCanResumeOfflineAfterProcessRestart() = runTest {
        val first = client
        val ready = first.download(first.latest()!!) {}
        val saved = Json.encodeToString(first.pendingInstall(ready))
        requests.clear()
        files.clear()

        val restored = client.restoreForInstall(Json.decodeFromString<PendingInstall>(saved))
        assertEquals("v1.4", restored.release.version)
        assertEquals(3L, restored.release.size)
        assertEquals(hash, restored.checksum)
        assertEquals(ready.file, restored.file)
        assertTrue(requests.isEmpty())
    }

    @Test fun restoringAnInstallRechecksTheSignerAndFileContents() = runTest {
        val ready = client.download(client.latest()!!) {}
        val pending = client.pendingInstall(ready)
        validSigner = false
        assertThrows(UpdateFailure::class.java) { client.restoreForInstall(pending) }
        validSigner = true
        ready.file.writeText("xyz")
        assertThrows(UpdateFailure::class.java) { client.restoreForInstall(pending) }
    }

    @Test fun cannotRestoreAfterCacheLossOrAnInterveningAppUpdate() = runTest {
        val ready = client.download(client.latest()!!) {}
        val pending = client.pendingInstall(ready)
        val emptyCache = ReleaseClient("v1.3", cache.newFolder(), { _, _ -> })
        assertThrows(UpdateFailure::class.java) { emptyCache.restoreForInstall(pending) }
        for (installed in listOf("v1.2", "v1.3.1", "v1.4", "v1.5")) {
            val changedApp = ReleaseClient(installed, cache.root, { _, _ -> })
            assertThrows(UpdateFailure::class.java) { changedApp.restoreForInstall(pending) }
        }
        assertThrows(UpdateFailure::class.java) { client.restoreForInstall(pending.copy(version = "v1.3")) }
    }

    @Test fun cancellationTruncationBadSignerAndNetworkErrorLeaveNoFiles() = runTest {
        val release = client.latest()!!
        suspend fun failure(type: Class<*>, progress: (Long) -> Unit = {}) {
            val error = runCatching { client.download(release, progress) }.exceptionOrNull()
            assertTrue("$error", type.isInstance(error))
            assertFalse(cache.root.walk().any { it.isFile })
        }
        failure(CancellationException::class.java) { throw CancellationException() }
        validSigner = false
        failure(UpdateFailure::class.java)
        validSigner = true
        files[url] = "a"
        failure(UpdateFailure::class.java)
        files.remove(url)
        failure(IOException::class.java)
    }

    @Test fun boundsReleaseJsonAndRejectsUnexpectedChecksumBeforeOpeningApk() = runTest {
        val release = client.latest()!!
        files["$url.sha256"] = "$hash  other.apk"
        val error = runCatching { client.download(release) {} }.exceptionOrNull()
        assertTrue(error is UpdateFailure)
        assertFalse(requests.contains(url))
        files[LATEST_API] = files.getValue(LATEST_API) + " ".repeat(1024 * 1024)
        assertThrows(UpdateFailure::class.java) { client.latest() }
    }
}
