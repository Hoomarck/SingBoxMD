package io.github.hoomarck.singboxmd.coresync

import io.github.hoomarck.singboxmd.coreconfig.RelaxedJson
import io.github.hoomarck.singboxmd.coreconfig.SharedHash
import io.github.hoomarck.singboxmd.coreconfig.SharedJson
import io.github.hoomarck.singboxmd.coreconfig.SyncManifest
import io.github.hoomarck.singboxmd.coreconfig.SyncState
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

class BackupRestoreManagerTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun parseObject(text: String): JsonObject = RelaxedJson.parseToJsonElement(text).jsonObject

    @Test
    fun appSettingsAstPatch_preservesWindowsExclusiveAndUnknownNestedFields_andPatchesOnlySharedKeys() {
        val core = temporaryFolder.newFolder("ast").toPath()
        val original = """
            {
              "AutoStartApp": true,
              "WebDavPassword": "windows-secret-sentinel",
              "EnablePreMixin": false,
              "Language": "zh-CN",
              "ActiveProfileId": "old-windows-profile",
              "AutoTestDelay": false,
              "LastSelectedNodes": {"港组": "旧节点", "nested": {"b": 2, "a": 1}},
              "UnknownFuture": {"nested": [1, {"x": "保留中文"}], "flag": true},
              "TunStack": "gvisor"
            }
        """.trimIndent()
        writeFile(core, "app_settings.json", original)
        val manager = BackupRestoreManager(core, OkHttpClient())
        val beforeHash = manager.computeSharedHash()

        val sharedBefore = manager.readSharedSettings()
        assertEquals(
            setOf("EnablePreMixin", "Language", "ActiveProfileId", "AutoTestDelay", "LastSelectedNodes"),
            sharedBefore.keys,
        )
        assertFalse("absent shared defaults are not invented when reading", sharedBefore.containsKey("ClashMode"))
        assertFalse(sharedBefore.containsKey("WebDavPassword"))
        assertFalse(sharedBefore.containsKey("UnknownFuture"))

        // Unrecognized patch keys are ignored and cannot overwrite Windows-only values.
        val ignored = manager.updateSharedSettings(
            parseObject("""{"WebDavPassword":"hacked","UnknownFuture":{"drop":true},"AutoStartCore":true}"""),
        )
        assertEquals(parseObject(original), ignored)
        assertEquals(beforeHash, manager.computeSharedHash())

        val merged = manager.updateSharedSettings(
            parseObject(
                """{
                  "ActiveProfileId":"android-profile",
                  "EnablePreMixin":true,
                  "Language":"en-US",
                  "LastSelectedNodes":{"组A":"新节点","中文组":"日本 01"},
                  "RuleSetUpdateIntervalHours":12,
                  "WebDavPassword":"hacked",
                  "UnknownFuture":{"drop":true},
                  "ClashMode":"Direct"
                }""",
            ),
        )
        val expected = parseObject(
            """
            {
              "AutoStartApp": true,
              "WebDavPassword": "windows-secret-sentinel",
              "EnablePreMixin": true,
              "Language": "en-US",
              "ActiveProfileId": "android-profile",
              "AutoTestDelay": false,
              "LastSelectedNodes": {"组A": "新节点", "中文组": "日本 01"},
              "UnknownFuture": {"nested": [1, {"x": "保留中文"}], "flag": true},
              "TunStack": "gvisor",
              "ClashMode": "Direct",
              "RuleSetUpdateIntervalHours": 12
            }
            """.trimIndent(),
        )
        assertEquals(expected, merged)
        assertEquals(merged, parseObject(readUtf8(core.resolve("app_settings.json"))))
        assertEquals("windows-secret-sentinel", merged.getValue("WebDavPassword").jsonPrimitive.content)
        assertTrue(readUtf8(core.resolve("app_settings.json")).contains("保留中文"))
        assertFalse("absent SpeedTestUrl must not be defaulted by AST patching", merged.containsKey("SpeedTestUrl"))
        assertNotEquals(beforeHash, manager.computeSharedHash())
        assertEquals(SharedHash.compute(core), manager.computeSharedHash())
    }

    @Test
    fun androidSettings_roundTripsDedicatedModel_withLocalTunStackOnly() {
        val core = temporaryFolder.newFolder("android-settings").toPath()
        val manager = BackupRestoreManager(core, OkHttpClient())
        val settings = AndroidSettings(
            perAppProxyMode = PerAppProxyMode.DISALLOW,
            perAppProxyPackages = linkedSetOf("com.example.bank", "com.example.chat"),
            dynamicColor = false,
            tunMtu = 1400,
            tunStack = TunStackMode.MIXED,
            tunAutoRoute = false,
            tunStrictRoute = true,
            localProxyEnabled = true,
            localProxyPort = 8899,
            webDavUrl = "https://dav.example.test/root",
            webDavUsername = "alice",
            webDavPassword = "local-webdav-secret",
        )
        val encoded = manager.saveAndroidSettings(settings)
        val raw = parseObject(encoded)
        assertEquals(
            setOf(
                "perAppProxyMode", "perAppProxyPackages", "dynamicColor", "tunMtu", "tunStack",
                "tunAutoRoute", "tunStrictRoute", "localProxyEnabled", "localProxyPort", "themeMode",
                "themeSeed", "customThemeColor",
                "webDavUrl", "webDavUsername", "webDavPassword", "autoCheckAppUpdate",
            ),
            raw.keys,
        )
        assertEquals(listOf("tunStack"), raw.keys.filter { it.contains("stack", ignoreCase = true) })
        assertFalse(encoded.contains("\"TunStack\""))
        assertFalse(encoded.contains("\"stack\""))
        assertEquals(settings, manager.loadAndroidSettings())
        assertEquals(settings, manager.ensureAndroidSettingsFile())
        assertEquals(settings, manager.loadAndroidSettings())
        assertFalse(readUtf8(core.resolve("android_settings.json")).contains("\"TunStack\""))
    }

    @Test
    fun createBackup_hasContractEntriesOnly_usesAndroidManifestAndComputedSharedHash() {
        val core = temporaryFolder.newFolder("backup").toPath()
        val appSettings = """{"Language":"zh-CN","ActiveProfileId":"p1","WebDavPassword":"keep-secret","Unknown":{"中文":"原样"}}"""
        val config = """{"log":{"level":"info"}}"""
        writeFile(core, "app_settings.json", appSettings)
        writeFile(core, "profiles.json", """{"Profiles":[{"Id":"p1","Name":"示例"}]}""")
        writeFile(core, "mixin_pre.json", """{"log":{"level":"debug"}}""")
        writeFile(core, "mixin_post.json", """{"route":{"final":"direct"}}""")
        writeFile(core, "config.json", config)
        writeFile(core, "profiles/alpha.json", """{"outbounds":[]}""")
        writeFile(core, "profiles/中文.json", """{"outbounds":[]}""")
        // None of these may enter the archive.
        writeFile(core, "sync_state.json", """{"lastSyncedRevision":99}""")
        writeFile(core, "running_config.json", """{"ignored":true}""")
        writeFile(core, "cache.db", "ignored")
        writeFile(core, "random.json", "ignored")
        writeFile(core, "profiles/ignore.txt", "ignored")
        writeFile(core, "profiles/nested/deep.json", "ignored")
        val manager = BackupRestoreManager(core, OkHttpClient())
        val bytes = manager.createBackup()
        val entries = readZipEntries(bytes)
        assertEquals(
            listOf(
                "app_settings.json",
                "android_settings.json",
                "profiles.json",
                "mixin_pre.json",
                "mixin_post.json",
                "config.json",
                "profiles/alpha.json",
                "profiles/中文.json",
                "sync_manifest.json",
            ),
            entries.keys.toList(),
        )
        assertArrayEquals(appSettings.toByteArray(), entries.getValue("app_settings.json"))
        assertArrayEquals(config.toByteArray(), entries.getValue("config.json"))
        assertEquals(
            AndroidSettings(),
            SharedJson.decodeFromString(AndroidSettings.serializer(), entries.getValue("android_settings.json").toString(Charsets.UTF_8)),
        )
        val manifest = manager.tryReadManifest(bytes)!!
        assertEquals(1, manifest.schemaVersion)
        assertEquals("existing local baseline revision 99 leads to next revision 100", 100, manifest.revision)
        assertEquals("android", manifest.sourceDevice)
        assertTrue(manifest.updatedAt.isNotBlank())
        assertEquals(SharedHash.compute(core), manifest.sharedHash)
        assertEquals(
            manifest,
            SharedJson.decodeFromString(
                SyncManifest.serializer(),
                entries.getValue("sync_manifest.json").toString(Charsets.UTF_8),
            ),
        )
        assertNotNull("existing local baseline is retained on disk", manager.loadSyncState())
        assertEquals(99, manager.loadSyncState()!!.lastSyncedRevision)
    }

    @Test
    fun syncStateRetainsRawWeakEtag_andIsNeverWrittenIntoBackup() {
        val core = temporaryFolder.newFolder("state").toPath()
        writeFile(core, "config.json", """{"outbounds":[{"type":"direct","tag":"direct"}]}""")
        val manager = BackupRestoreManager(core, OkHttpClient())
        manager.ensureAndroidSettingsFile()
        val hash = manager.computeSharedHash()
        val manifest = SyncManifest(1, 6, "2026-12-21T00:00:00Z", "android", hash)
        val state = manager.recordSyncedState("  W/\"abc\"  ", manifest, overrideSharedHash = hash)
        assertEquals("W/\"abc\"", state.lastSyncedEtag)
        assertEquals(6, state.lastSyncedRevision)
        assertEquals(hash, state.lastSyncedSharedHash)
        assertTrue(state.lastSyncedAt.isNotBlank())
        val reloaded = manager.loadSyncState()!!
        assertEquals(state, reloaded)
        val rawState = parseObject(readUtf8(core.resolve("sync_state.json")))
        assertEquals("W/\"abc\"", rawState.getValue("lastSyncedEtag").jsonPrimitive.content)
        assertEquals(setOf("lastSyncedEtag", "lastSyncedRevision", "lastSyncedSharedHash", "lastSyncedAt"), rawState.keys)
        val backupEntries = readZipEntries(manager.createBackup(SyncManifest(1, 7, "2026-12-21T00:00:00Z", "android", hash)))
        assertFalse(backupEntries.containsKey("sync_state.json"))
        assertEquals(
            7,
            SharedJson.decodeFromString(
                SyncManifest.serializer(),
                backupEntries.getValue("sync_manifest.json").toString(Charsets.UTF_8),
            ).revision,
        )
    }

    @Test
    fun restore_skipsManifestAndStateWrites_recomputesLocalHash_andCompatibleWithExistingFiles() {
        val core = temporaryFolder.newFolder("restore").toPath()
        writeFile(core, "sync_manifest.json", "LOCAL-MANIFEST-MUST-STAY")
        val previous = SyncState("\"local-etag\"", 4, "0".repeat(64), "2026-12-20T00:00:00Z")
        writeFile(core, "sync_state.json", SharedJson.encodeToString(SyncState.serializer(), previous))
        writeFile(core, "app_settings.json", """{"Language":"zh-CN","UnknownKeep":true}""")
        val manifest = SyncManifest(1, 7, "2026-12-21T01:02:03Z", "windows", "f".repeat(64))
        val archiveState = SyncState("ARCHIVE-EVIL", 999, "e".repeat(64), "1999-01-01T00:00:00Z")
        val zip = buildZip(
            listOf(
                "config.json" to """{"new":"config"}""".toByteArray(),
                "mixin_pre.json" to """{"log":{"level":"debug"}}""".toByteArray(),
                "android_settings.json" to managerAndroidSettingsJson(),
                "profiles/new.json" to """{"outbounds":[]}""".toByteArray(),
                "profiles/" to ByteArray(0),
                "sync_manifest.json" to SharedJson.encodeToString(SyncManifest.serializer(), manifest).toByteArray(),
                "sync_state.json" to SharedJson.encodeToString(SyncState.serializer(), archiveState).toByteArray(),
            ),
        )
        val manager = BackupRestoreManager(core, OkHttpClient())
        val result = manager.restore(zip)
        assertEquals(4, result.filesRestored)
        assertEquals(manifest, result.manifest)
        assertEquals("""{"new":"config"}""", readUtf8(core.resolve("config.json")))
        assertTrue(Files.isRegularFile(core.resolve("profiles/new.json")))
        assertEquals("LOCAL-MANIFEST-MUST-STAY", readUtf8(core.resolve("sync_manifest.json")))
        val newHash = SharedHash.compute(core)
        assertEquals(newHash, result.sharedHash)
        assertNull("local import must not fabricate a cloud baseline", result.syncState)
        assertNull("old cloud ETag must not survive local restore", manager.loadSyncState())
        assertFalse(Files.exists(core.resolve("sync_state.json")))
        assertFalse(readUtf8(core.resolve("app_settings.json")).contains("ARCHIVE-EVIL"))
    }

    @Test
    fun restore_acceptsLegacyArchiveWithoutManifest_andRecomputesHashOverFreshExtraction() {
        val core = temporaryFolder.newFolder("old-backup").toPath()
        val previous = SyncState("\"existing-etag\"", 4, "0".repeat(64), "2026-12-20T00:00:00Z")
        writeFile(core, "sync_state.json", SharedJson.encodeToString(SyncState.serializer(), previous))
        writeFile(core, "app_settings.json", """{"Language":"zh-CN","ActiveProfileId":"p1"}""")
        writeFile(core, "config.json", """{"old":"config"}""")
        val zip = buildTextZip(
            "config.json" to """{"restoredFromLegacy":true}""",
            "profiles.json" to """{"Profiles":[{"Id":"p1","FileName":"p1.json"}]}""",
        )
        val manager = BackupRestoreManager(core, OkHttpClient())
        val result = manager.restore(zip)
        assertNull(result.manifest)
        assertEquals(2, result.filesRestored)
        assertEquals("""{"restoredFromLegacy":true}""", readUtf8(core.resolve("config.json")))
        val recomputed = SharedHash.compute(core)
        assertEquals(recomputed, result.sharedHash)
        assertNull(result.syncState)
        assertNull(manager.loadSyncState())
        assertFalse(Files.exists(core.resolve("sync_state.json")))
        assertFalse(Files.exists(core.resolve("sync_manifest.json")))
    }

    @Test
    fun restore_rejectsZipSlipAbsoluteDriveAndBackslashTraversal_beforeWritingAnyEntry() {
        val maliciousNames = listOf(
            "../escape.txt",
            "profiles/../../escape.txt",
            "/absolute.txt",
            "C:/drive.txt",
            "C:\\drive.txt",
            "..\\escape.txt",
            "profiles/a/../../../escape.txt",
        )
        maliciousNames.forEachIndexed { index, badName ->
            val sandbox = temporaryFolder.newFolder("slip-$index").toPath()
            val core = sandbox.resolve("core")
            val zip = buildTextZip("safe-first.txt" to "must not be written", badName to "evil")
            val manager = BackupRestoreManager(core, OkHttpClient())
            assertThrows(UnsafeArchiveException::class.java) { manager.restore(zip) }
            assertFalse("safe entry must not be written before all paths validate: $badName", Files.exists(core.resolve("safe-first.txt")))
            assertFalse(Files.exists(sandbox.resolve("escape.txt")))
            assertFalse(Files.exists(core.resolve("sync_state.json")))
        }
        val manager = BackupRestoreManager(temporaryFolder.newFolder("bad-zip").toPath(), OkHttpClient())
        assertThrows(UnsafeArchiveException::class.java) { manager.restore("not a zip".toByteArray()) }
    }

    @Test
    fun restore_canTriggerMissingRuleSetScanAndQueueSrsRepairForStoppedOrRestart() {
        val srs = sampleSrs(8)
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.target == "/geo/geosite/example.srs") MockResponse(200, body = srs.decodeToString())
                else MockResponse(404)
        }
        server.start()
        try {
            val core = temporaryFolder.newFolder("repair").toPath()
            val baseUrl = server.url("/").toString() + "geo/{category}/{short}.json"
            val zip = buildTextZip(
                "config.json" to """{"route":{"rule_set":[{"tag":"gs","type":"local","format":"source","path":"../rulesets/geosite_example.json"}]}}""",
            )
            val ruleSets = RuleSetManager(core, client = OkHttpClient(), defaultBaseUrl = baseUrl)
            val manager = BackupRestoreManager(core, OkHttpClient(), defaultRuleSetBaseUrl = baseUrl)
            val result = manager.restore(zip, repairMissingRuleSets = true, ruleSetManager = ruleSets, coreRunning = true)
            assertEquals(listOf("geosite_example.json"), result.missingRuleSets)
            assertEquals(RuleSetOutcome.PENDING, result.ruleSetResults.single().outcome)
            assertFalse(Files.exists(core.resolve("rulesets/geosite_example.srs")))
            assertArrayEquals(srs, Files.readAllBytes(core.resolve("rulesets/.pending/geosite_example.srs")))
            assertEquals(1, ruleSets.applyPending())
            assertArrayEquals(srs, Files.readAllBytes(core.resolve("rulesets/geosite_example.srs")))
        } finally {
            server.close()
        }
    }

    @Test
    fun localRestore_clearsCloudBaseline_soImportedDataCannotBeReportedAsAlreadySynced() {
        val core = temporaryFolder.newFolder("local-baseline").toPath()
        val manager = BackupRestoreManager(core, OkHttpClient())
        manager.ensureAndroidSettingsFile()
        writeFile(core, "config.json", """{"old":true}""")
        val oldHash = manager.computeSharedHash()
        manager.recordSyncedState(
            "\"cloud-etag\"",
            SyncManifest(1, 5, "2026-12-21T00:00:00Z", "windows", oldHash),
        )
        assertNotNull(manager.loadSyncState())

        val zip = buildTextZip(
            "app_settings.json" to """{"Language":"en-US","ActiveProfileId":"restored"}""",
            "config.json" to """{"restored":true}""",
        )
        val result = manager.restore(zip)
        assertEquals(2, result.filesRestored)
        assertNull(result.syncState)
        assertNull("stale ETag + new hash would make autoBackup skip upload", manager.loadSyncState())
        assertFalse(Files.exists(core.resolve("sync_state.json")))
    }

    @Test
    fun restore_rejectsNonContractPathsAndInvalidJsonBeforeAnyLiveWrite() {
        val forbidden = listOf(
            "rulesets/geosite_example.srs",
            "rulesets/.pending/geosite_example.srs",
            "running_config.json",
            ".core_running",
            ".restore-staging-forged",
        )
        forbidden.forEachIndexed { index, badPath ->
            val core = temporaryFolder.newFolder("forbidden-$index").toPath()
            val zip = buildTextZip(
                "config.json" to """{"mustNotLand":true}""",
                badPath to "forged",
            )
            val manager = BackupRestoreManager(core, OkHttpClient())
            assertThrows(UnsafeArchiveException::class.java) { manager.restore(zip) }
            assertFalse("no live file may be written for rejected path $badPath", Files.exists(core.resolve("config.json")))
            assertFalse(Files.exists(core.resolve(badPath)))
        }

        val core = temporaryFolder.newFolder("invalid-json").toPath()
        val manager = BackupRestoreManager(core, OkHttpClient())
        val zip = buildTextZip(
            "config.json" to """{"safe":true}""",
            "app_settings.json" to "{ not valid json",
        )
        assertThrows(UnsafeArchiveException::class.java) { manager.restore(zip) }
        assertFalse(Files.exists(core.resolve("config.json")))
        assertFalse(Files.exists(core.resolve("app_settings.json")))
    }

    @Test
    fun restore_repairUsesRestoredActiveProfileMixinsAndRuleSetBaseUrl() {
        val srs = sampleSrs(8)
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.target == "/mirror/geosite/example.srs") MockResponse(200, body = srs.decodeToString())
                else MockResponse(404)
        }
        server.start()
        try {
            val core = temporaryFolder.newFolder("repair-restored-profile").toPath()
            val mirror = server.url("/").toString() + "mirror/{category}/{short}.json"
            val zip = buildTextZip(
                "app_settings.json" to
                    """{"ActiveProfileId":"p1","EnablePreMixin":false,"EnablePostMixin":false,"RuleSetBaseUrl":"$mirror"}""",
                "profiles.json" to """{"Profiles":[{"Id":"p1","Name":"Restored","FileName":"p1.json"}]}""",
                "profiles/p1.json" to
                    """{"route":{"rule_set":[{"tag":"gs","type":"local","format":"source","path":"../rulesets/geosite_example.json"}]}}""",
            )
            val wrongDefault = server.url("/wrong/").toString() + "{category}/{short}.json"
            val ruleSets = RuleSetManager(core, client = OkHttpClient(), defaultBaseUrl = wrongDefault)
            val manager = BackupRestoreManager(core, OkHttpClient(), defaultRuleSetBaseUrl = wrongDefault)
            val result = manager.restore(
                zipBytes = zip,
                repairMissingRuleSets = true,
                ruleSetManager = ruleSets,
                coreRunning = false,
            )
            assertEquals(listOf("geosite_example.json"), result.missingRuleSets)
            assertEquals(RuleSetOutcome.DOWNLOADED, result.ruleSetResults.single().outcome)
            assertArrayEquals(srs, Files.readAllBytes(core.resolve("rulesets/geosite_example.srs")))
        } finally {
            server.close()
        }
    }

    @Test
    fun androidSettings_restoredInvalidValues_areSanitizedAndRewrittenSafely() {
        val core = temporaryFolder.newFolder("android-sanitize").toPath()
        writeFile(
            core,
            "android_settings.json",
            """
                {
                  "perAppProxyMode":"bogus",
                  "perAppProxyPackages":["com.example.keep",""],
                  "dynamicColor":false,
                  "tunMtu":80,
                  "tunAutoRoute":true,
                  "tunStrictRoute":true,
                  "localProxyEnabled":true,
                  "localProxyPort":80
                }
            """.trimIndent(),
        )
        val manager = BackupRestoreManager(core, OkHttpClient())
        val loaded = manager.loadAndroidSettings()
        assertEquals(PerAppProxyMode.OFF, loaded.perAppProxyMode)
        assertEquals(setOf("com.example.keep"), loaded.perAppProxyPackages)
        assertEquals(9000, loaded.tunMtu)
        assertEquals(7890, loaded.localProxyPort)
        val rewritten = parseObject(readUtf8(core.resolve("android_settings.json")))
        assertEquals(7890, rewritten.getValue("localProxyPort").jsonPrimitive.content.toInt())
        assertEquals(9000, rewritten.getValue("tunMtu").jsonPrimitive.content.toInt())
        assertEquals(TunStackMode.GVISOR, rewritten.getValue("tunStack").jsonPrimitive.content)
        assertEquals("", loaded.webDavUrl)
        assertEquals("", loaded.webDavUsername)
        assertEquals("", loaded.webDavPassword)
    }

    @Test
    fun restore_rejectsZipBombEntryAboveSixteenMegabytes() {
        val core = temporaryFolder.newFolder("zip-bomb-entry").toPath()
        val huge = ByteArray(BackupRestoreManager.MAX_ARCHIVE_ENTRY_BYTES + 1) { ' '.code.toByte() }
        val zip = buildZip(listOf("config.json" to huge))
        assertTrue("test archive should be tiny despite huge expansion", zip.size < 100_000)
        val error = assertThrows(UnsafeArchiveException::class.java) {
            BackupRestoreManager(core, OkHttpClient()).restore(zip)
        }
        assertTrue(error.message.orEmpty().contains("上限"))
        assertFalse(Files.exists(core.resolve("config.json")))
    }

    @Test
    fun tryReadManifest_rejectsOversizedManifest() {
        val core = temporaryFolder.newFolder("oversized-manifest").toPath()
        val hugeManifest = "{\"x\":\"" + "a".repeat(BackupRestoreManager.MAX_MANIFEST_BYTES) + "\"}"
        val zip = buildTextZip("sync_manifest.json" to hugeManifest)
        val manager = BackupRestoreManager(core, OkHttpClient())
        val error = assertThrows(UnsafeArchiveException::class.java) { manager.tryReadManifest(zip) }
        assertTrue(error.message.orEmpty().contains("上限"))
    }

    @Test
    fun downloadFromWebDav_rejectsOversizedResponseWithoutBuffering() {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .header("Content-Length", (BackupRestoreManager.MAX_WEBDAV_DOWNLOAD_BYTES + 1L).toString())
                .body("small".toResponseBody("application/zip".toMediaType()))
                .build()
        }.build()
        val core = temporaryFolder.newFolder("oversized-download").toPath()
        val manager = BackupRestoreManager(core, client)
        val error = assertThrows(IOException::class.java) {
            manager.downloadFromWebDav(WebDavEndpoint("https://dav.example.invalid/root", "alice", "secret"))
        }
        assertTrue(error.message.orEmpty().contains("上限"))
    }

    @Test
    fun localExport_sanitizesWebDavPassword_andRestorePreservesItOnlyForSameAccount() {
        val core = temporaryFolder.newFolder("sanitize-export").toPath()
        val manager = BackupRestoreManager(core, OkHttpClient())
        manager.saveAndroidSettings(
            AndroidSettings(
                webDavUrl = "https://dav.example.invalid/root",
                webDavUsername = "alice",
                webDavPassword = "local-secret",
            ),
        )
        val sanitized = manager.createBackup(sanitizeCredentials = true)
        val entries = readZipEntries(sanitized)
        val archived = SharedJson.decodeFromString(
            AndroidSettings.serializer(),
            entries.getValue("android_settings.json").toString(Charsets.UTF_8),
        )
        assertEquals("", archived.webDavPassword)
        assertEquals("alice", archived.webDavUsername)
        assertEquals("https://dav.example.invalid/root", archived.webDavUrl)
        assertEquals("on-disk password must stay untouched", "local-secret", manager.loadAndroidSettings().webDavPassword)
        assertTrue(readUtf8(core.resolve("android_settings.json")).contains("local-secret"))

        val plain = SharedJson.decodeFromString(
            AndroidSettings.serializer(),
            readZipEntries(manager.createBackup()).getValue("android_settings.json").toString(Charsets.UTF_8),
        )
        assertEquals("default backup keeps cloud contract unchanged", "local-secret", plain.webDavPassword)

        val restored = manager.restore(sanitized)
        assertEquals(1, restored.filesRestored)
        assertEquals("same-account restore keeps the local password", "local-secret", manager.loadAndroidSettings().webDavPassword)

        val otherCore = temporaryFolder.newFolder("sanitize-other-account").toPath()
        val other = BackupRestoreManager(otherCore, OkHttpClient())
        other.saveAndroidSettings(
            AndroidSettings(
                webDavUrl = "https://dav.example.invalid/root",
                webDavUsername = "bob",
                webDavPassword = "other-secret",
            ),
        )
        other.restore(sanitized)
        assertEquals("different account must not inherit another password", "", other.loadAndroidSettings().webDavPassword)
    }

    private fun managerAndroidSettingsJson(): ByteArray =
        SharedJson.encodeToString(AndroidSettings.serializer(), AndroidSettings()).toByteArray()
}
