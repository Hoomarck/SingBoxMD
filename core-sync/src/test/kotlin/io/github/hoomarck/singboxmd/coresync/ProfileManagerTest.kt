package io.github.hoomarck.singboxmd.coresync

import io.github.hoomarck.singboxmd.coreconfig.ProfileItem
import io.github.hoomarck.singboxmd.coreconfig.ProfileStore
import io.github.hoomarck.singboxmd.coreconfig.RelaxedJson
import io.github.hoomarck.singboxmd.coreconfig.SharedJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.nio.file.Files
import java.time.Instant

class ProfileManagerTest {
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

    @Test
    fun importOnline_usesWindowsUserAgent_parsesHeaders_andStoresPascalCaseProfiles() {
        val body = """
            {"outbounds":[
              {"type":"vless","tag":"剩余流量：88.5 GB · 到期：2030/02/03"},
              {"type":"socks","tag":"已用流量：1.2 GB · 套餐到期：2029.07.08"},
              {"type":"socks","tag":"日本 02"},
              {"type":"selector","tag":"自动选择","outbounds":["日本 02"]},
              {"type":"direct","tag":"direct"}
            ]}
        """.trimIndent()
        server.enqueue(
            MockResponse(
                code = 200,
                headers = headersOfPairs(
                    "Content-Type" to "application/json; charset=utf-8",
                    "Subscription-Userinfo" to "upload=100; download=200; total=1000; expire=1893456000",
                ),
                body = body,
            ),
        )
        val core = temporaryFolder.newFolder("core").toPath()
        val manager = ProfileManager(core, client)
        val item = manager.importOnline(" 示例订阅 ", server.url("/sub/demo").toString(), 60)
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/sub/demo", request.target)
        assertEquals(ProfileManager.WINDOWS_USER_AGENT, request.headers["User-Agent"])
        assertEquals("sing-box/1.13.7", request.headers["User-Agent"])

        assertEquals("示例订阅", item.name)
        assertTrue(item.isRemote)
        assertEquals(60, item.updateIntervalMinutes)
        assertEquals(3, item.nodeCount)
        assertEquals(100L, item.uploadBytes)
        assertEquals(200L, item.downloadBytes)
        assertEquals(1000L, item.totalBytes)
        assertEquals(1893456000L, item.expireTimestamp)
        assertEquals("剩余 88.5 GB", item.parsedTrafficHint)
        assertEquals("2030-02-03", item.parsedExpireHint)
        assertNotNull(item.lastUpdated)
        assertEquals(32, item.id.length)
        assertEquals("${item.id}.json", item.fileName)
        assertEquals(1, manager.profiles.size)
        assertEquals(body, readUtf8(core.resolve("profiles/${item.fileName}")))

        val rawStore = RelaxedJson.parseToJsonElement(readUtf8(core.resolve("profiles.json"))).jsonObject
        assertEquals(setOf("Profiles"), rawStore.keys)
        val encodedItem = (rawStore.getValue("Profiles") as JsonArray)[0].jsonObject
        assertTrue(encodedItem.containsKey("Id"))
        assertTrue(encodedItem.containsKey("IsRemote"))
        assertTrue(encodedItem.containsKey("ParsedExpireHint"))
        assertFalse(encodedItem.containsKey("IsActive"))
        assertEquals("示例订阅", encodedItem.getValue("Name").jsonPrimitive.content)
    }

    @Test
    fun updateProfile_keepsOldHeaderFieldsWhenResponseOmitsThem_andRejectsBadUpdateWithoutReplacingFile() {
        val first = """{"outbounds":[{"type":"socks","tag":"日本 01"},{"type":"socks","tag":"香港 01"}]}"""
        val second = """{"outbounds":[{"type":"socks","tag":"新加坡 01"}]}"""
        server.enqueue(
            MockResponse(
                200,
                headersOfPairs("Subscription-Userinfo" to "upload=10; download=20; total=100; expire=1893456000"),
                first,
            ),
        )
        server.enqueue(MockResponse(200, headersOfPairs("Subscription-Userinfo" to "total=2000"), second))
        server.enqueue(MockResponse(500, body = "synthetic upstream failure"))
        val core = temporaryFolder.newFolder("update").toPath()
        val manager = ProfileManager(core, client)
        val original = manager.importOnline("demo", server.url("/sub").toString(), 30)
        assertEquals(2, original.nodeCount)

        val updated = manager.updateProfile(original)!!
        assertEquals(1, updated.nodeCount)
        assertEquals(10L, updated.uploadBytes)
        assertEquals(20L, updated.downloadBytes)
        assertEquals(2000L, updated.totalBytes)
        assertEquals(1893456000L, updated.expireTimestamp)
        assertEquals("", updated.parsedTrafficHint)
        assertEquals(second, readUtf8(core.resolve("profiles/${updated.fileName}")))
        assertEquals(updated, manager.profiles.single())
        assertThrows(IOException::class.java) { manager.updateProfile(updated) }
        assertEquals("failed update must not replace last good profile", second, readUtf8(core.resolve("profiles/${updated.fileName}")))
        assertEquals(updated, manager.profiles.single())
    }

    @Test
    fun importLocal_validatesObject_copiesFile_andLeavesProfileRemoteFlagsAlone() {
        val root = temporaryFolder.newFolder("local-import").toPath()
        val source = temporaryFolder.newFile("local-source.json").toPath()
        val text = """{"outbounds":[{"type":"socks","tag":"已使用：2.5 GB · 过期：2031.1.2"},{"type":"direct","tag":"direct"}]}"""
        writeUtf8(source, text)
        val manager = ProfileManager(root, client)
        val item = manager.importLocal(source, "  本地示例  ")
        assertEquals("本地示例", item.name)
        assertFalse(item.isRemote)
        assertEquals("", item.url)
        assertEquals(1, item.nodeCount)
        assertEquals("已用 2.5 GB", item.parsedTrafficHint)
        assertEquals("2031-1-2", item.parsedExpireHint)
        assertEquals(text, readUtf8(root.resolve("profiles/${item.fileName}")))
        assertEquals(1, manager.profiles.size)

        val bad = temporaryFolder.newFile("invalid.json").toPath()
        writeUtf8(bad, "[1,2,3]")
        assertThrows(IOException::class.java) { manager.importLocal(bad) }
        assertEquals(1, manager.profiles.size)
        assertEquals(1, Files.newDirectoryStream(root.resolve("profiles"), "*.json").use { it.count() })
    }

    @Test
    fun load_migratesLegacyConfig_andNeverDropsUnknownWindowsSettings() {
        val root = temporaryFolder.newFolder("legacy-load").toPath()
        val config = """{"outbounds":[{"type":"socks","tag":"香港 01"},{"type":"socks","tag":"日本 01"},{"type":"direct","tag":"direct"}]}"""
        writeFile(root, "config.json", config)
        writeFile(
            root,
            "app_settings.json",
            """{"ActiveProfileId":"stale-id","WebDavPassword":"windows-sentinel","UnknownNested":{"keep":[1,{"zh":"中文"}]},"TunStack":"gvisor"}""",
        )
        val manager = ProfileManager(root, client)
        manager.load()
        val item = manager.profiles.single()
        assertEquals("默认配置", item.name)
        assertFalse(item.isRemote)
        assertEquals(2, item.nodeCount)
        assertEquals(item.id, manager.activeProfileId)
        assertEquals(item, manager.activeProfile)
        assertEquals(config, readUtf8(root.resolve("profiles/${item.fileName}")))
        val settings = RelaxedJson.parseToJsonElement(readUtf8(root.resolve("app_settings.json"))).jsonObject
        assertEquals(item.id, settings.getValue("ActiveProfileId").jsonPrimitive.content)
        assertEquals("windows-sentinel", settings.getValue("WebDavPassword").jsonPrimitive.content)
        assertEquals("gvisor", settings.getValue("TunStack").jsonPrimitive.content)
        assertTrue(readUtf8(root.resolve("app_settings.json")).contains("UnknownNested"))
    }

    @Test
    fun load_backfillsOldProfileHints_andSetActiveAndDeleteUpdateAstSafely() {
        val root = temporaryFolder.newFolder("backfill").toPath()
        val p1 = ProfileItem(id = "p1", name = "旧订阅", isRemote = true, url = "https://profiles.example.invalid/a", fileName = "p1.json")
        val p2 = ProfileItem(id = "p2", name = "本地", fileName = "p2.json")
        writeFile(root, "profiles.json", SharedJson.encodeToString(ProfileStore.serializer(), ProfileStore(listOf(p1, p2))))
        writeFile(
            root,
            "profiles/p1.json",
            """{"outbounds":[{"type":"socks","tag":"已用：1.5 GB · 到期：2032.03.04"}]}""",
        )
        writeFile(root, "profiles/p2.json", """{"outbounds":[]}""")
        writeFile(root, "app_settings.json", """{"ActiveProfileId":"missing","WebDavPassword":"do-not-touch","UnknownFlag":true}""")
        val manager = ProfileManager(root, client)
        manager.load()
        assertEquals("p1", manager.activeProfileId)
        val loaded = manager.findById("p1")!!
        assertEquals(1, loaded.nodeCount)
        assertEquals("已用 1.5 GB", loaded.parsedTrafficHint)
        assertEquals("2032-03-04", loaded.parsedExpireHint)
        val persisted = SharedJson.decodeFromString(ProfileStore.serializer(), readUtf8(root.resolve("profiles.json")))
        assertEquals(loaded, persisted.profiles.first())
        assertTrue(manager.setActive(p2))
        assertEquals("p2", manager.activeProfileId)
        val after = RelaxedJson.parseToJsonElement(readUtf8(root.resolve("app_settings.json"))).jsonObject
        assertEquals("p2", after.getValue("ActiveProfileId").jsonPrimitive.content)
        assertEquals("do-not-touch", after.getValue("WebDavPassword").jsonPrimitive.content)
        assertTrue(manager.delete(p2))
        assertEquals("p1", manager.activeProfileId)
        assertFalse(Files.exists(root.resolve("profiles/p2.json")))
        assertEquals(listOf("p1"), manager.profiles.map { it.id })
        val now = Instant.parse("2026-12-21T08:00:00Z")
        assertTrue(manager.isDue(loaded.copy(lastUpdated = "2026-12-21T06:00:00Z", updateIntervalMinutes = 60), now))
        assertFalse(manager.isDue(loaded.copy(lastUpdated = "2026-12-21T07:30:00Z", updateIntervalMinutes = 60), now))
        assertFalse(manager.isDue(loaded.copy(updateIntervalMinutes = 0), now))
    }

    @Test
    fun headerAndSummaryParsers_handleMalformedInputs_usedTrafficFallback_expiryNormalization_andEmpty() {
        val info = ProfileManager.parseSubscriptionUserInfo(
            " upload = 12 ; DOWNLOAD=34; Total=56; expire=0; garbage; bad=x; Expire=-5 ",
        )!!
        assertEquals(12L, info.uploadBytes)
        assertEquals(34L, info.downloadBytes)
        assertEquals(56L, info.totalBytes)
        assertNull(info.expireTimestamp)
        assertNull(ProfileManager.parseSubscriptionUserInfo("total=abc; expire=-1; junk"))
        assertNull(ProfileManager.parseSubscriptionUserInfo("   "))
        assertEquals(
            987654321L,
            ProfileManager.parseSubscriptionUserInfo("expire=987654321")!!.expireTimestamp,
        )

        val used = ProfileManager.parseSummaryText(
            """{"outbounds":[{"type":"socks","tag":"线路 · 已使用：2.5 GB · 过期：2031.1.2"},{"type":"block","tag":"已用：9 GB"}]}""",
        )
        assertEquals(1, used.nodeCount)
        assertEquals("已用 2.5 GB", used.trafficHint)
        assertEquals("2031-1-2", used.expireHint)
        // Explicit Unicode classes accept ideographic spaces, NBSP and fullwidth digits
        // identically on the JVM and Android's ICU-backed regex engine.
        val unicodeSpaces = ProfileManager.parseSummaryText(
            """{"outbounds":[{"type":"socks","tag":"剩余流量：${'\u3000'}88.5 GB · 到期：${'\u00A0'}2030/02/03"}]}""",
        )
        assertEquals("剩余 88.5 GB", unicodeSpaces.trafficHint)
        assertEquals("2030-02-03", unicodeSpaces.expireHint)
        val unicodeDigits = ProfileManager.parseSummaryText(
            """{"outbounds":[{"type":"socks","tag":"剩余流量：８８ GB · 到期：２０３０/０２/０３"}]}""",
        )
        assertEquals("剩余 ８８ GB", unicodeDigits.trafficHint)
        assertEquals("２０３０-０２-０３", unicodeDigits.expireHint)
        assertEquals(ProfileSummary.EMPTY, ProfileManager.parseSummaryText("{ broken"))
        assertEquals(ProfileSummary.EMPTY, ProfileManager.parseSummaryText("{}"))
        val emptyPath = temporaryFolder.newFolder("no-profile").toPath().resolve("missing.json")
        assertEquals(ProfileSummary.EMPTY, ProfileManager.parseSummary(emptyPath))
    }

    @Test
    fun updateProfileMetadata_roundTripsWindowsFields_andNeverRewritesConfigBody() {
        val root = temporaryFolder.newFolder("metadata-edit").toPath()
        val manager = ProfileManager(root, client)
        val local = manager.createLocal("  本地示例  ")
        val localBody = manager.readProfileConfig(local)
        assertEquals(ProfileManager.DEFAULT_LOCAL_CONFIG, localBody)
        assertEquals(0, local.nodeCount)
        assertFalse(local.isRemote)

        val renamed = manager.updateProfileMetadata(local, "  新名称  ", "   ", 1440)
        assertEquals(local.id, renamed.id)
        assertEquals(local.fileName, renamed.fileName)
        assertEquals("新名称", renamed.name)
        assertFalse(renamed.isRemote)
        assertEquals("", renamed.url)
        assertEquals(0, renamed.updateIntervalMinutes)
        assertEquals(localBody, manager.readProfileConfig(renamed))

        val converted = manager.updateProfileMetadata(renamed, "在线化", " https://sub.example.test/a ", 4320)
        assertTrue(converted.isRemote)
        assertEquals("https://sub.example.test/a", converted.url)
        assertEquals(4320, converted.updateIntervalMinutes)
        assertEquals(localBody, readUtf8(root.resolve("profiles/${converted.fileName}")))
        val reloaded = ProfileManager(root, client).also { it.load() }.profiles.single()
        assertEquals(converted, reloaded)
        val encoded = (RelaxedJson.parseToJsonElement(readUtf8(root.resolve("profiles.json"))).jsonObject.getValue("Profiles") as JsonArray)[0].jsonObject
        assertEquals("在线化", encoded.getValue("Name").jsonPrimitive.content)
        assertEquals("https://sub.example.test/a", encoded.getValue("Url").jsonPrimitive.content)
        assertEquals(4320, encoded.getValue("UpdateIntervalMinutes").jsonPrimitive.content.toInt())
        assertTrue(encoded.getValue("IsRemote").jsonPrimitive.content.toBoolean())

        assertThrows(IllegalArgumentException::class.java) { manager.updateProfileMetadata(converted, "x", "   ", 60) }
        assertThrows(IllegalArgumentException::class.java) { manager.updateProfileMetadata(converted, "   ", converted.url, 60) }
        assertThrows(IllegalArgumentException::class.java) { manager.updateProfileMetadata(renamed, "x", "ftp://bad", 60) }
        assertThrows(IllegalArgumentException::class.java) { manager.updateProfileMetadata(renamed, "x", "", -1) }
        assertEquals(converted, manager.profiles.single())
    }

    @Test
    fun addProfile_createsManualLocal_orImportsValidatedOnline_andPreservesSchema() {
        val root = temporaryFolder.newFolder("manual-add").toPath()
        val manager = ProfileManager(root, client)

        val local = manager.addProfile("  手动本地  ", "   ", 4320)
        assertEquals("手动本地", local.name)
        assertFalse(local.isRemote)
        assertEquals("", local.url)
        assertEquals(0, local.updateIntervalMinutes)
        assertEquals(ProfileManager.DEFAULT_LOCAL_CONFIG, manager.readProfileConfig(local))
        assertTrue(Files.isRegularFile(root.resolve("profiles/${local.fileName}")))

        val body = """{"outbounds":[{"type":"socks","tag":"手动在线"}]}"""
        server.enqueue(MockResponse(200, body = body))
        val online = manager.addProfile(" 手动在线 ", server.url("/manual").toString(), 4320)
        assertEquals("手动在线", online.name)
        assertTrue(online.isRemote)
        assertEquals(4320, online.updateIntervalMinutes)
        assertEquals(1, online.nodeCount)
        assertEquals(body, manager.readProfileConfig(online))
        assertEquals("/manual", server.takeRequest().target)
        assertEquals(listOf("手动本地", "手动在线"), manager.profiles.map { it.name })

        assertThrows(IllegalArgumentException::class.java) { manager.addProfile("   ", "", 0) }
        assertThrows(IllegalArgumentException::class.java) { manager.addProfile("x", "ftp://not-http", 0) }
        assertThrows(IllegalArgumentException::class.java) { manager.addProfile("x", "", -1) }
        assertEquals(2, manager.profiles.size)
    }

    @Test
    fun importLocalText_validatesAndStoresLocalProfile_withDefaultAndExplicitNames() {
        val root = temporaryFolder.newFolder("local-text").toPath()
        val manager = ProfileManager(root)
        val text = """{"outbounds":[{"type":"socks","tag":"本地 01"},{"type":"socks","tag":"剩余流量：12 GB"},{"type":"direct","tag":"direct"}]}"""
        val first = manager.importLocalText(text)
        assertEquals("本地配置 1", first.name)
        assertFalse(first.isRemote)
        assertEquals("", first.url)
        assertEquals(2, first.nodeCount)
        assertEquals("剩余 12 GB", first.parsedTrafficHint)
        assertEquals(text, manager.readProfileConfig(first))
        assertEquals("${first.id}.json", first.fileName)

        val second = manager.importLocalText("""{"outbounds":[]}""", "  手动命名  ")
        assertEquals("手动命名", second.name)
        assertEquals("本地配置 3", manager.importLocalText("""{"outbounds":[]}""").name)
        assertFalse("text import is local-only and must not create an HTTP client", manager.isHttpClientInitialized)

        val reloaded = ProfileManager(root)
        reloaded.load()
        assertEquals(listOf(first.id, second.id), reloaded.profiles.take(2).map { it.id })
        assertEquals(text, reloaded.readProfileConfig(reloaded.findById(first.id)!!))
    }

    @Test
    fun importLocalText_rejectsInvalidJsonWithoutSideEffects_andImportLocalKeepsFileNameDefault() {
        val root = temporaryFolder.newFolder("local-text-invalid").toPath()
        val manager = ProfileManager(root)
        assertThrows(IOException::class.java) { manager.importLocalText("{ broken") }
        assertThrows(IOException::class.java) { manager.importLocalText("[1,2,3]") }
        assertTrue(manager.profiles.isEmpty())
        assertFalse(Files.exists(root.resolve("profiles.json")))

        val source = temporaryFolder.newFile("clipboard-source.json").toPath()
        writeUtf8(source, """{"outbounds":[]}""")
        val item = manager.importLocal(source)
        assertEquals("clipboard-source", item.name)
        assertFalse(item.isRemote)
    }

    @Test
    fun download_rejectsOversizedSubscriptionResponseWithoutReadingIt() {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .header("Content-Length", (ProfileManager.MAX_PROFILE_RESPONSE_BYTES + 1L).toString())
                .body("{}".toResponseBody("application/json".toMediaType()))
                .build()
        }.build()
        val root = temporaryFolder.newFolder("oversized-profile").toPath()
        val manager = ProfileManager(root, client)
        val error = assertThrows(IOException::class.java) {
            manager.importOnline("超大订阅", "https://sub.example.invalid/oversized", 60)
        }
        assertTrue(error.message.orEmpty().contains("上限"))
        assertTrue(manager.profiles.isEmpty())
    }

    @Test
    fun deleteLastProfile_clearsActiveId_andReloadNeverCreatesGhostDefault() {
        val root = temporaryFolder.newFolder("delete-last-profile").toPath()
        val manager = ProfileManager(root)
        val item = manager.createLocal("唯一订阅")
        manager.load()
        assertEquals(item.id, manager.activeProfileId)
        val stored = manager.findById(item.id)!!
        assertTrue(manager.delete(stored))
        assertTrue(manager.profiles.isEmpty())
        assertEquals("", manager.activeProfileId)
        val settings = RelaxedJson.parseToJsonElement(readUtf8(root.resolve("app_settings.json"))).jsonObject
        assertEquals("", settings.getValue("ActiveProfileId").jsonPrimitive.content)

        val reloaded = ProfileManager(root)
        reloaded.load()
        assertTrue("deleting the last subscription must not resurrect a ghost default", reloaded.profiles.isEmpty())
        assertEquals("", reloaded.activeProfileId)
        assertTrue(Files.exists(root.resolve("profiles.json")))
    }

    @Test
    fun load_freshEmptyDirectoryWithoutConfig_doesNotCreateGhostDefault() {
        val root = temporaryFolder.newFolder("fresh-empty-load").toPath()
        val manager = ProfileManager(root)
        manager.load()
        assertTrue(manager.profiles.isEmpty())
        assertEquals("", manager.activeProfileId)
        assertFalse(Files.exists(root.resolve("profiles.json")))
    }
}
