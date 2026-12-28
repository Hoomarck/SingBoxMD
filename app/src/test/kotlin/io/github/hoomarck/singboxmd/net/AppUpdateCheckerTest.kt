package io.github.hoomarck.singboxmd.net

import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.TimeUnit

class AppUpdateCheckerTest {
    @Test
    fun isNewerVersion_comparesNumericSegmentsAndPrefixes() {
        val newer = listOf(
            "1.0.0" to "v1.0.1",
            "1.0.0" to "V1.1.0",
            "1.2.0" to "v1.10.0",
            "1.9.9" to "v1.10.0",
            "2.0.0" to "v10.0.0",
            "1.0.0-rc.1" to "1.0.0",
            "1.0.0-rc.1" to "v1.0.0",
            "1.0.0-rc.1" to "1.0.0-rc.2",
            "1.0.0-rc.2" to "1.0.0-rc.10",
            "1.0.0-alpha" to "1.0.0-alpha.1",
            "1.0.0-1" to "1.0.0-alpha",
        )
        for ((current, latest) in newer) {
            assertTrue("$latest should be newer than $current", isNewerVersion(current, latest))
        }
        val notNewer = listOf(
            "1.0.0" to "1.0.0",
            "1.0.0" to "v1.0.0",
            "v1.0.0" to "V1.0.0",
            "1.0.1" to "1.0.0",
            "1.10.0" to "1.2.0",
            "1.0.0" to "1.0.0-rc.1",
            "1.0.0-rc.10" to "1.0.0-rc.2",
            "1.0.0-alpha.1" to "1.0.0-alpha",
            "1.0.0" to "not-a-version",
            "not-a-version" to "1.0.0",
            "1.0" to "1.0.0",
            "1.0.0" to "1.0.0.",
        )
        for ((current, latest) in notNewer) {
            assertFalse("$latest should not be newer than $current", isNewerVersion(current, latest))
        }
        assertFalse(isNewerVersion("1.0.0+old", "v1.0.0+new"))
        assertFalse(isNewerVersion("1.0.0+old", "v1.0.0"))
    }

    @Test
    fun clientConfiguration_usesShortTimeouts() {
        val client = createUpdateHttpClient()
        try {
            assertTrue(client.connectTimeoutMillis == TimeUnit.SECONDS.toMillis(5).toInt())
            assertTrue(client.callTimeoutMillis == TimeUnit.SECONDS.toMillis(8).toInt())
            assertFalse(client.retryOnConnectionFailure)
        } finally {
            shutdown(client)
        }
    }

    @Test
    fun checkForUpdate_requestsLatestStableEndpointWithHeaders() = runSuspend {
        var captured: okhttp3.Request? = null
        val checker = AppUpdateChecker { request ->
            captured = request
            UpdateHttpResponse(404, "{\"message\":\"Not Found\"}")
        }
        val result = checker.checkForUpdate("1.0.0")
        assertEquals(AppUpdateCheckResult.UpToDate, result)
        val request = requireNotNull(captured)
        assertEquals("https://api.github.com/repos/Hoomarck/SingBoxMD/releases/latest", request.url.toString())
        assertEquals("application/vnd.github+json", request.header("Accept"))
        assertEquals("SingboxMD/1.0.0", request.header("User-Agent"))
        assertEquals("GET", request.method)
    }

    @Test
    fun checkForUpdate_parsesStableNewerReleaseAndFallsBackToReleasePage() = runSuspend {
        val payload = """
            {
              "tag_name": "v1.2.0",
              "html_url": "",
              "body": "## Changes\n- Faster connect",
              "published_at": "2026-12-28T00:00:00Z",
              "draft": false,
              "prerelease": false
            }
        """.trimIndent()
        val checker = AppUpdateChecker { UpdateHttpResponse(200, payload) }
        val result = checker.checkForUpdate("1.0.0")
        assertEquals(
            AppUpdateCheckResult.UpdateAvailable(
                AppUpdateInfo(
                    latestVersion = "1.2.0",
                    releaseUrl = UPDATE_RELEASE_FALLBACK_URL,
                    releaseNotes = "## Changes\n- Faster connect",
                    publishedAt = "2026-12-28T00:00:00Z",
                ),
            ),
            result,
        )
    }

    @Test
    fun checkForUpdate_keepsProvidedHtmlUrl() = runSuspend {
        val checker = AppUpdateChecker {
            UpdateHttpResponse(
                200,
                """{"tag_name":"V2.3.4","html_url":"https://github.com/Hoomarck/SingBoxMD/releases/tag/v2.3.4","body":null,"published_at":null}""",
            )
        }
        val info = (checker.checkForUpdate("1.0.0") as AppUpdateCheckResult.UpdateAvailable).info
        assertEquals("2.3.4", info.latestVersion)
        assertEquals("https://github.com/Hoomarck/SingBoxMD/releases/tag/v2.3.4", info.releaseUrl)
        assertEquals("", info.releaseNotes)
        assertEquals("", info.publishedAt)
    }

    @Test
    fun checkForUpdate_ignoresDraftAndPrereleaseFlags() = runSuspend {
        val draft = """{"tag_name":"v9.0.0","html_url":"https://example.test","body":"draft","draft":true,"prerelease":false}"""
        val prerelease = """{"tag_name":"v9.0.0","html_url":"https://example.test","body":"rc","draft":false,"prerelease":true}"""
        for (payload in listOf(draft, prerelease)) {
            val checker = AppUpdateChecker { UpdateHttpResponse(200, payload) }
            assertEquals(AppUpdateCheckResult.UpToDate, checker.checkForUpdate("1.0.0"))
        }
    }

    @Test
    fun checkForUpdate_sameOrOlderOrPrereleaseLatestMeansUpToDate() = runSuspend {
        val tags = listOf("v1.0.0", "v0.9.9", "v1.0.0-rc.1")
        for (tag in tags) {
            val checker = AppUpdateChecker {
                UpdateHttpResponse(200, """{"tag_name":"$tag","html_url":"https://example.test","body":""}""")
            }
            assertEquals("tag=$tag", AppUpdateCheckResult.UpToDate, checker.checkForUpdate("1.0.0"))
        }
    }

    @Test
    fun checkForUpdate_non404HttpErrorAndMalformedPayloadThrowIoException() = runSuspend {
        for ((code, body) in listOf(403 to "rate limited", 500 to "", 200 to "{ broken", 200 to "{}")) {
            val checker = AppUpdateChecker { UpdateHttpResponse(code, body) }
            var thrown: Throwable? = null
            try {
                checker.checkForUpdate("1.0.0")
            } catch (error: Throwable) {
                thrown = error
            }
            assertTrue("code=$code body=$body must throw IOException", thrown is IOException)
        }
    }

    @Test
    fun summarizeReleaseNotes_compactsBlankLinesAndCapsLength() {
        assertEquals("", summarizeReleaseNotes("  \n "))
        assertEquals("Line 1\n\nLine 2", summarizeReleaseNotes("  Line 1\r\n\r\n\r\nLine 2  "))
        val capped = summarizeReleaseNotes("abcdefghij", maxChars = 5)
        assertEquals("abcde…", capped)
        assertEquals("", summarizeReleaseNotes("abc", maxChars = 0))
    }

    private fun runSuspend(block: suspend () -> Unit) {
        kotlinx.coroutines.runBlocking { block() }
    }

    private fun shutdown(client: OkHttpClient) {
        runCatching { client.dispatcher.cancelAll() }
        runCatching { client.connectionPool.evictAll() }
        runCatching { client.dispatcher.executorService.shutdown() }
    }
}
