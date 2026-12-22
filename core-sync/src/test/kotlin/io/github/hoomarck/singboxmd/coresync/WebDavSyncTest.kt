package io.github.hoomarck.singboxmd.coresync

import io.github.hoomarck.singboxmd.coreconfig.RelaxedJson
import io.github.hoomarck.singboxmd.coreconfig.SharedHash
import io.github.hoomarck.singboxmd.coreconfig.SharedJson
import io.github.hoomarck.singboxmd.coreconfig.SyncManifest
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Base64
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

class WebDavSyncTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var server: MockWebServer
    private val client = OkHttpClient()

    @Before
    fun startServer() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun stopServer() {
        server.close()
    }

    private fun endpoint(username: String = "", password: String = "") =
        WebDavEndpoint(server.url("/dav").toString(), username, password)

    @Test
    fun probe_headSuccess_readsWeakEtagRawLengthAndBasicAuth_withSingleHeadRequest() {
        val fake = FakeWebDav(payload = ByteArray(23) { 0x5A }, headEtag = "W/\"abc\"")
        fake.lastModified = "Mon, 21 Dec 2026 07:00:00 GMT"
        server.dispatcher = fake
        val manager = BackupRestoreManager(temporaryFolder.newFolder("head").toPath(), client)
        val result = manager.probeRemote(endpoint("demo-user", "demo-pass"))
        assertTrue(result.exists)
        assertEquals("W/\"abc\"", result.etag)
        assertEquals(23L, result.contentLength)
        assertEquals("Mon, 21 Dec 2026 07:00:00 GMT", result.lastModified)
        assertEquals(listOf("HEAD"), fake.methods())
        val req = fake.requests.single()
        assertEquals("/dav/singbox-backup-latest.zip", req.target)
        val expectedAuth = "Basic " + Base64.getEncoder().encodeToString("demo-user:demo-pass".toByteArray())
        assertEquals(expectedAuth, req.headers["Authorization"])
    }

    @Test
    fun probe_head405And501_fallBackToPropfindDepthZero_andParseNamespacedProperties() {
        val fake = FakeWebDav(payload = ByteArray(10) { 1 })
        server.dispatcher = fake
        val manager = BackupRestoreManager(temporaryFolder.newFolder("propfind").toPath(), client)
        for (headCode in listOf(405, 501)) {
            fake.requests.clear()
            fake.headCode = headCode
            fake.headEtag = "ignored-on-head"
            fake.propfindCode = 207
            fake.propfindEtag = "W/\"xml-$headCode\""
            fake.propfindLastModified = "Mon, 21 Dec 2026 07:30:00 GMT"
            fake.propfindLength = 321L
            val result = manager.probeRemote(endpoint())
            assertTrue(result.exists)
            assertEquals("W/\"xml-$headCode\"", result.etag)
            assertEquals("Mon, 21 Dec 2026 07:30:00 GMT", result.lastModified)
            assertEquals(321L, result.contentLength)
            assertEquals(listOf("HEAD", "PROPFIND"), fake.methods())
            val prop = fake.requests[1]
            assertEquals("/dav/singbox-backup-latest.zip", prop.target)
            assertEquals("0", prop.headers["Depth"])
            val body = prop.body?.utf8().orEmpty()
            assertTrue(body.contains("propfind"))
            assertTrue(body.contains("getetag"))
            assertTrue(body.contains("getlastmodified"))
            assertTrue(body.contains("getcontentlength"))
        }
    }

    @Test
    fun probe_headSuccessMissingEtag_fallsBackToPropfind_andUsesHeadValuesAsFallback() {
        val fake = FakeWebDav(payload = ByteArray(11) { 2 }, headEtag = "unused")
        fake.lastModified = "Mon, 21 Dec 2026 06:00:00 GMT"
        fake.propfindEtag = "\"prop-only\""
        fake.propfindLength = 11L
        server.dispatcher = fake
        val manager = BackupRestoreManager(temporaryFolder.newFolder("no-etag-head").toPath(), client)

        fake.headEtag = null
        val fromProp = manager.probeRemote(endpoint())
        assertTrue(fromProp.exists)
        assertEquals("\"prop-only\"", fromProp.etag)
        assertEquals(11L, fromProp.contentLength)
        assertEquals(listOf("HEAD", "PROPFIND"), fake.methods())

        fake.requests.clear()
        fake.propfindCode = 500
        val fallbackToHead = manager.probeRemote(endpoint())
        assertTrue(fallbackToHead.exists)
        assertEquals(null, fallbackToHead.etag)
        assertEquals("Mon, 21 Dec 2026 06:00:00 GMT", fallbackToHead.lastModified)
        assertEquals(11L, fallbackToHead.contentLength)
        assertEquals(listOf("HEAD", "PROPFIND"), fake.methods())
    }

    @Test
    fun etagComparison_ignoresWhitespaceWeakPrefixCaseAndOuterQuotes_butEmptyNeverEquals() {
        assertTrue(BackupRestoreManager.etagsEqual("W/\"abc\"", "\"abc\""))
        assertTrue(BackupRestoreManager.etagsEqual("  w/\"abc\"  ", "\"abc\""))
        assertTrue(BackupRestoreManager.etagsEqual("W/ \"abc\"", "abc"))
        assertTrue(BackupRestoreManager.etagsEqual("\"abc\"", "abc"))
        assertTrue(BackupRestoreManager.etagsEqual("\"Abc\"", "Abc"))
        assertFalse(BackupRestoreManager.etagsEqual("W/\"abc\"", "\"abd\""))
        assertFalse(BackupRestoreManager.etagsEqual("\"Abc\"", "\"abc\""))
        assertFalse(BackupRestoreManager.etagsEqual("", "\"\""))
        assertFalse(BackupRestoreManager.etagsEqual(null, null))
        assertFalse(BackupRestoreManager.etagsEqual("W/", "W/"))
    }

    @Test
    fun autoBackup_withoutLocalBaseline_blocksOverwrite_andConflictCheckSuggestsRemotePlusOne() {
        val core = temporaryFolder.newFolder("no-baseline").toPath()
        val manager = BackupRestoreManager(core, client, fixedClock())
        manager.ensureAndroidSettingsFile()
        writeFile(core, "config.json", """{"local":"must not overwrite cloud"}""")
        val remotePayload = buildTextZip(
            "config.json" to """{"remote":true}""",
            "sync_manifest.json" to SharedJson.encodeToString(
                SyncManifest.serializer(),
                SyncManifest(1, 5, "2026-12-20T10:00:00Z", "windows", "a".repeat(64)),
            ),
        )
        val fake = FakeWebDav(payload = remotePayload, headEtag = "\"remote-5\"")
        server.dispatcher = fake
        val conflict = manager.checkRemoteConflict(endpoint())
        assertTrue(conflict.hasConflict)
        assertTrue(conflict.remoteExists)
        assertEquals(6, conflict.suggestedNextRevision)
        assertEquals("windows", conflict.remoteSourceDevice)
        val result = manager.autoBackup(endpoint())
        assertEquals(AutoBackupStatus.SKIPPED_REMOTE_NEWER, result.status)
        assertEquals(5, result.revision)
        assertEquals("windows", result.remoteSourceDevice)
        assertEquals(0, fake.putCount.get())
        assertFalse(Files.exists(core.resolve("sync_state.json")))
        assertEquals("""{"local":"must not overwrite cloud"}""", readUtf8(core.resolve("config.json")))
        assertEquals(listOf("HEAD", "GET", "HEAD", "GET"), fake.methods())
    }

    @Test
    fun autoBackup_remoteEtagChanged_blocksEvenWhenLocalAndManifestHashLookSame() {
        val core = temporaryFolder.newFolder("cloud-newer").toPath()
        val manager = BackupRestoreManager(core, client, fixedClock())
        manager.ensureAndroidSettingsFile()
        writeFile(core, "config.json", """{"same":"local"}""")
        val localHash = manager.computeSharedHash()
        manager.recordSyncedState("W/\"v1\"", SyncManifest(1, 1, "2026-12-20T09:00:00Z", "android", localHash))
        val stateBefore = Files.readAllBytes(core.resolve("sync_state.json"))
        val remotePayload = buildTextZip(
            "config.json" to """{"changed":"on another device"}""",
            "sync_manifest.json" to SharedJson.encodeToString(
                SyncManifest.serializer(),
                SyncManifest(1, 2, "2026-12-21T10:00:00Z", "windows", localHash),
            ),
        )
        val fake = FakeWebDav(payload = remotePayload, headEtag = "\"v2\"")
        server.dispatcher = fake
        val conflict = manager.checkRemoteConflict(endpoint())
        assertTrue(conflict.hasConflict)
        assertEquals(3, conflict.suggestedNextRevision)
        assertEquals("windows", conflict.remoteSourceDevice)
        val result = manager.autoBackup(endpoint())
        assertEquals(AutoBackupStatus.SKIPPED_REMOTE_NEWER, result.status)
        assertEquals(2, result.revision)
        assertEquals(0, fake.putCount.get())
        assertArrayEquals("state must remain at the old baseline", stateBefore, Files.readAllBytes(core.resolve("sync_state.json")))
        assertEquals("W/\"v1\"", manager.loadSyncState()!!.lastSyncedEtag)
    }

    @Test
    fun autoBackup_localSharedHashUnchanged_skipsUpload_evenWhenBaselineEtagIsWeakAndCloudStrong() {
        val core = temporaryFolder.newFolder("no-change").toPath()
        val manager = BackupRestoreManager(core, client, fixedClock())
        manager.ensureAndroidSettingsFile()
        writeFile(core, "config.json", """{"stable":true}""")
        val hash = manager.computeSharedHash()
        manager.recordSyncedState("W/\"same\"", SyncManifest(1, 3, "2026-12-20T09:00:00Z", "android", hash))
        val remotePayload = buildTextZip(
            "config.json" to """{"stable":true}""",
            "sync_manifest.json" to SharedJson.encodeToString(
                SyncManifest.serializer(),
                SyncManifest(1, 3, "2026-12-20T09:00:00Z", "windows", hash),
            ),
        )
        val fake = FakeWebDav(payload = remotePayload, headEtag = "\"same\"")
        server.dispatcher = fake
        val conflict = manager.checkRemoteConflict(endpoint())
        assertFalse(conflict.hasConflict)
        assertEquals(4, conflict.suggestedNextRevision)
        val result = manager.autoBackup(endpoint())
        assertEquals(AutoBackupStatus.SKIPPED_NO_CHANGES, result.status)
        assertEquals(3, result.revision)
        assertEquals(0, fake.putCount.get())
        assertEquals(listOf("HEAD", "HEAD"), fake.methods())
        assertEquals("W/\"same\"", manager.loadSyncState()!!.lastSyncedEtag)
    }

    @Test
    fun autoBackup_cloudSameButLocalChanged_uploadsNextRevision_andStoresRawWeakResponseEtag() {
        val core = temporaryFolder.newFolder("upload-change").toPath()
        val manager = BackupRestoreManager(core, client, fixedClock())
        manager.ensureAndroidSettingsFile()
        val hashBefore = manager.computeSharedHash()
        manager.recordSyncedState("\"same\"", SyncManifest(1, 4, "2026-12-20T08:00:00Z", "android", hashBefore))
        writeFile(core, "config.json", """{"changed":"locally"}""")
        val localHash = manager.computeSharedHash()
        assertNotEquals(hashBefore, localHash)
        val oldRemote = buildTextZip(
            "config.json" to """{"old":true}""",
            "sync_manifest.json" to SharedJson.encodeToString(
                SyncManifest.serializer(),
                SyncManifest(1, 4, "2026-12-20T08:00:00Z", "android", hashBefore),
            ),
        )
        val fake = FakeWebDav(payload = oldRemote, headEtag = "\"same\"", uploadEtag = "W/\"v5-weak\"")
        server.dispatcher = fake
        val result = manager.autoBackup(endpoint())
        assertEquals(AutoBackupStatus.UPLOADED, result.status)
        assertEquals(5, result.revision)
        assertEquals(localHash, result.syncState!!.lastSyncedSharedHash)
        assertEquals("W/\"v5-weak\"", result.syncState!!.lastSyncedEtag)
        assertEquals("W/\"v5-weak\"", result.etag)
        assertEquals(localHash, result.syncState!!.lastSyncedSharedHash)
        assertTrue(result.payloadBytes > 0)
        assertEquals(localHash, result.syncState!!.lastSyncedSharedHash)
        assertEquals(
            listOf("HEAD", "MKCOL", "PUT"),
            fake.methods(),
        )
        val putRequest = fake.requests.first { it.method == "PUT" }
        assertEquals("application/zip", putRequest.headers["Content-Type"]?.substringBefore(';'))
        val uploadedBytes = putRequest.body!!.toByteArray()
        assertEquals(result.payloadBytes, uploadedBytes.size)
        val uploadedManifest = manager.tryReadManifest(uploadedBytes)!!
        assertEquals(5, uploadedManifest.revision)
        assertEquals("android", uploadedManifest.sourceDevice)
        assertEquals(localHash, uploadedManifest.sharedHash)
        assertTrue(readZipEntries(uploadedBytes).containsKey("android_settings.json"))
        assertFalse(readZipEntries(uploadedBytes).containsKey("sync_state.json"))
        val state = manager.loadSyncState()!!
        assertEquals("W/\"v5-weak\"", state.lastSyncedEtag)
        assertEquals(5, state.lastSyncedRevision)
        assertEquals(localHash, state.lastSyncedSharedHash)
        assertEquals("2026-12-21T12:00:00Z", state.lastSyncedAt)
    }

    @Test
    fun autoBackup_whenServerOmitsEtag_comparesManifestAndUsesRemoteRevisionForNextUpload() {
        val core = temporaryFolder.newFolder("no-server-etag").toPath()
        val manager = BackupRestoreManager(core, client, fixedClock())
        manager.ensureAndroidSettingsFile()
        val hashBefore = manager.computeSharedHash()
        manager.recordSyncedState("\"old-etag\"", SyncManifest(1, 4, "2026-12-20T08:00:00Z", "android", hashBefore))
        writeFile(core, "config.json", """{"changed":"after baseline"}""")
        val localHash = manager.computeSharedHash()
        assertNotEquals(hashBefore, localHash)
        val cloudPayload = buildTextZip(
            "config.json" to """{"same":"old baseline"}""",
            "sync_manifest.json" to SharedJson.encodeToString(
                SyncManifest.serializer(),
                SyncManifest(1, 4, "2026-12-20T08:00:00Z", "android", hashBefore),
            ),
        )
        // HEAD succeeds without ETag, PROPFIND supplies no ETag either -> fall back to manifest compare.
        val fake = FakeWebDav(payload = cloudPayload, headEtag = null, uploadEtag = "\"v5-server\"")
        server.dispatcher = fake
        val conflict = manager.checkRemoteConflict(endpoint())
        assertFalse(conflict.hasConflict)
        assertEquals(5, conflict.suggestedNextRevision)
        val result = manager.autoBackup(endpoint())
        assertEquals(AutoBackupStatus.UPLOADED, result.status)
        assertEquals(5, result.revision)
        assertEquals(localHash, result.syncState!!.lastSyncedSharedHash)
        assertEquals("\"v5-server\"", result.syncState!!.lastSyncedEtag)
        assertEquals(1, fake.putCount.get())
        assertEquals(
            listOf("HEAD", "PROPFIND", "GET", "HEAD", "PROPFIND", "GET", "MKCOL", "PUT"),
            fake.methods(),
        )
        assertEquals(5, manager.tryReadManifest(fake.lastPut!!)!!.revision)
    }

    @Test
    fun forceBackup_ignoresNewerRemoteConflict_butUsesMaxLocalRemotePlusOne_monotonically() {
        val core = temporaryFolder.newFolder("force").toPath()
        val manager = BackupRestoreManager(core, client, fixedClock())
        manager.ensureAndroidSettingsFile()
        writeFile(core, "config.json", """{"local":"forced"}""")
        val hash = manager.computeSharedHash()
        manager.recordSyncedState("\"local-old\"", SyncManifest(1, 2, "2026-12-20T08:00:00Z", "android", hash))
        val remote = buildTextZip(
            "config.json" to """{"remote":"newer"}""",
            "sync_manifest.json" to SharedJson.encodeToString(
                SyncManifest.serializer(),
                SyncManifest(1, 7, "2026-12-21T09:00:00Z", "windows", "b".repeat(64)),
            ),
        )
        val fake = FakeWebDav(payload = remote, headEtag = "\"remote-7\"", uploadEtag = "\"forced-8\"")
        server.dispatcher = fake
        val first = manager.forceBackup(endpoint())
        assertEquals(8, first.manifest!!.revision)
        assertEquals("android", first.manifest!!.sourceDevice)
        assertEquals(hash, first.manifest!!.sharedHash)
        assertEquals("\"forced-8\"", first.etag)
        assertEquals(1, fake.putCount.get())
        assertEquals(8, manager.tryReadManifest(fake.lastPut!!)!!.revision)
        assertEquals(8, manager.loadSyncState()!!.lastSyncedRevision)
        assertEquals("\"forced-8\"", manager.loadSyncState()!!.lastSyncedEtag)
        assertTrue(fake.methods().take(2).containsAll(listOf("HEAD", "GET")))

        fake.requests.clear()
        fake.uploadEtag = "\"forced-9\""
        val second = manager.forceBackup(endpoint())
        assertEquals(9, second.manifest!!.revision)
        assertTrue(second.manifest!!.revision > first.manifest!!.revision)
        assertEquals("\"forced-9\"", manager.loadSyncState()!!.lastSyncedEtag)
        assertEquals(9, manager.loadSyncState()!!.lastSyncedRevision)
        assertEquals(2, fake.putCount.get())
        assertEquals("same-tag baseline should not need a remote manifest peek", listOf("HEAD", "MKCOL", "PUT"), fake.methods())
        assertEquals(9, manager.tryReadManifest(fake.lastPut!!)!!.revision)
    }

    @Test
    fun restoreFromWebDav_roundTripsCloudArchive_recomputesHash_andRetainsRawResponseWeakEtag() {
        val sourceCore = temporaryFolder.newFolder("source").toPath()
        val sourceManager = BackupRestoreManager(sourceCore, client, fixedClock())
        sourceManager.ensureAndroidSettingsFile()
        val appSettings = """{"Language":"zh-CN","WebDavPassword":"source-windows-secret","UnknownWindows":{"nested":[1,2,3]}}"""
        writeFile(sourceCore, "app_settings.json", appSettings)
        writeFile(sourceCore, "config.json", """{"from":"cloud"}""")
        writeFile(sourceCore, "profiles.json", """{"Profiles":[{"Id":"p1","Name":"示例","FileName":"p1.json"}]}""")
        val sourceHash = sourceManager.computeSharedHash()
        val manifest = SyncManifest(1, 9, "2026-12-21T11:00:00Z", "windows", sourceHash)
        val payload = sourceManager.createBackup(manifest)

        val fake = FakeWebDav(payload = payload, headEtag = "W/\"remote-9\"")
        server.dispatcher = fake
        val targetCore = temporaryFolder.newFolder("restored-from-cloud").toPath()
        val targetManager = BackupRestoreManager(targetCore, client, fixedClock())
        val result = targetManager.restoreFromWebDav(endpoint())
        assertEquals(manifest, result.manifest)
        assertEquals(4, result.filesRestored)
        val state = requireNotNull(result.syncState)
        assertEquals("W/\"remote-9\"", state.lastSyncedEtag)
        assertEquals(9, state.lastSyncedRevision)
        val recomputed = SharedHash.compute(targetCore)
        assertEquals(recomputed, result.sharedHash)
        assertEquals(recomputed, state.lastSyncedSharedHash)
        assertEquals(state, targetManager.loadSyncState())
        assertEquals(appSettings, readUtf8(targetCore.resolve("app_settings.json")))
        assertEquals("""{"from":"cloud"}""", readUtf8(targetCore.resolve("config.json")))
        assertEquals(listOf("GET"), fake.methods())
        assertFalse(Files.exists(targetCore.resolve("sync_manifest.json")))
    }

    private fun fixedClock(): Clock = Clock.fixed(Instant.parse("2026-12-21T12:00:00Z"), ZoneOffset.UTC)

    private class FakeWebDav(
        var payload: ByteArray? = null,
        var headEtag: String? = null,
        var uploadEtag: String? = null,
    ) : Dispatcher() {
        val requests: MutableList<RecordedRequest> = Collections.synchronizedList(ArrayList())
        val putCount = AtomicInteger()
        var headCode: Int = 200
        var propfindCode: Int = 207
        var propfindEtag: String? = null
        var propfindLastModified: String? = null
        var propfindLength: Long? = null
        var lastModified: String? = null
        var lastPut: ByteArray? = null

        fun methods(): List<String> = synchronized(requests) { requests.map { it.method } }

        override fun dispatch(request: RecordedRequest): MockResponse {
            requests.add(request)
            val headers = okhttp3.Headers.Builder()
            return when (request.method) {
                "MKCOL" -> MockResponse(201)
                "HEAD" -> {
                    if (headCode != 200) MockResponse(headCode)
                    else {
                        val bytes = payload ?: return MockResponse(404)
                        headers.add("Content-Length", bytes.size.toString())
                        headEtag?.let { headers.add("ETag", it) }
                        lastModified?.let { headers.add("Last-Modified", it) }
                        MockResponse.Builder().code(200).clearHeaders().headers(headers.build()).build()
                    }
                }

                "PROPFIND" -> {
                    if (propfindCode != 207) MockResponse(propfindCode)
                    else {
                        val tag = propfindEtag ?: headEtag
                        val xml = buildString {
                            append("""<?xml version="1.0" encoding="utf-8"?>""")
                            append("""<D:multistatus xmlns:D="DAV:"><D:response><D:href>/dav/</D:href><D:propstat><D:prop>""")
                            if (tag != null) append("<D:getetag>").append(tag.replace("&", "&amp;").replace("<", "&lt;")).append("</D:getetag>")
                            propfindLastModified?.let { append("<D:getlastmodified>").append(it).append("</D:getlastmodified>") }
                            propfindLength?.let { append("<D:getcontentlength>").append(it).append("</D:getcontentlength>") }
                            append("</D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response></D:multistatus>")
                        }
                        MockResponse(207, headersOfPairs("Content-Type" to "application/xml; charset=utf-8"), xml)
                    }
                }

                "GET" -> {
                    val bytes = payload ?: return MockResponse(404)
                    val b = headers.build().newBuilder().add("Content-Type", "application/zip")
                    headEtag?.let { b.add("ETag", it) }
                    MockResponse.Builder().code(200).headers(b.build()).body(Buffer().write(bytes)).build()
                }

                "PUT" -> {
                    val body = request.body?.toByteArray() ?: ByteArray(0)
                    putCount.incrementAndGet()
                    lastPut = body
                    payload = body
                    uploadEtag?.let { headEtag = it }
                    val b = okhttp3.Headers.Builder()
                    uploadEtag?.let { b.add("ETag", it) }
                    MockResponse(201, b.build(), "")
                }

                else -> MockResponse(405)
            }
        }
    }
}
