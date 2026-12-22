package io.github.hoomarck.singboxmd.bg

import io.github.hoomarck.singboxmd.coreconfig.KernelVersion
import io.github.hoomarck.singboxmd.coreconfig.ProfileItem
import io.github.hoomarck.singboxmd.coreconfig.ProfileStore
import io.github.hoomarck.singboxmd.coreconfig.RelaxedJson
import io.github.hoomarck.singboxmd.coreconfig.SharedJson
import io.github.hoomarck.singboxmd.coresync.AndroidSettings
import io.github.hoomarck.singboxmd.coresync.AndroidSettingsStore
import io.github.hoomarck.singboxmd.coresync.PerAppProxyMode
import io.github.hoomarck.singboxmd.coresync.RuleSetManager
import io.github.hoomarck.singboxmd.coresync.TunStackMode
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path

class ServiceRuntimeLoaderTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val self = "io.github.hoomarck.singboxmd"

    @Test
    fun prepare_promotesPendingRuleSetsBeforeBuild_appliesMemoryMtuAndConfiguredTunStack() {
        val core = temporaryFolder.newFolder("core").toPath()
        val profile = ProfileItem(
            id = "p1",
            name = "公开测试订阅",
            isRemote = false,
            fileName = "p1.json",
            nodeCount = 2,
        )
        write(core, "profiles.json", SharedJson.encodeToString(ProfileStore.serializer(), ProfileStore(listOf(profile))))
        write(
            core,
            "profiles/p1.json",
            """
            {
              "dns": {"servers":[{"type":"local","tag":"local"}],"rules":[{"domain":["example.invalid"],"server":"local"}]},
              "outbounds": [
                {"type":"selector","tag":"节点选择","outbounds":["香港 01","日本 01"],"default":"香港 01"},
                {"type":"socks","tag":"香港 01","server":"192.0.2.11","server_port":1080,"version":"5"},
                {"type":"socks","tag":"日本 01","server":"192.0.2.12","server_port":1080,"version":"5"},
                {"type":"direct","tag":"direct"}
              ],
              "route": {
                "rule_set": [{"tag":"geosite_example","type":"local","format":"source","path":"../rulesets/geosite_example.json"}],
                "rules": [{"rule_set":"geosite_example","outbound":"节点选择"}],
                "final": "节点选择"
              }
            }
            """.trimIndent(),
        )
        write(
            core,
            "app_settings.json",
            """
            {
              "ActiveProfileId":"p1",
              "EnableIpv6":true,
              "ClashMode":"Global",
              "EnablePreMixin":false,
              "EnablePostMixin":false,
              "LastSelectedNodes":{"节点选择":"日本 01"},
              "WebDavPassword":"windows-only-secret",
              "UnknownKeep":{"zh":"中文"}
            }
            """.trimIndent(),
        )
        val srs = byteArrayOf('S'.code.toByte(), 'R'.code.toByte(), 'S'.code.toByte()) + ByteArray(20) { 7 }
        writeBytes(core, "rulesets/.pending/geosite_example.srs", srs)
        AndroidSettingsStore(core).save(
            AndroidSettings(
                perAppProxyMode = PerAppProxyMode.DISALLOW,
                perAppProxyPackages = setOf("com.example.bank", self),
                dynamicColor = false,
                tunMtu = 1400,
                tunStack = TunStackMode.MIXED,
                tunAutoRoute = true,
                tunStrictRoute = false,
                localProxyEnabled = true,
                localProxyPort = 7890,
            ),
        )

        val prepared = ServiceRuntimeLoader.prepare(core, KernelVersion(1, 14, 10), self)
        assertEquals("公开测试订阅", prepared.profileName)
        assertEquals(1, prepared.appliedPendingRuleSets)
        assertEquals(0, RuleSetManager(core).countPendingRuleSets())
        assertTrue(Files.isRegularFile(core.resolve("rulesets/geosite_example.srs")))
        assertEquals(listOf(self, "com.example.bank"), prepared.routingPolicy.disallowedPackages)
        assertTrue(prepared.routingPolicy.allowedPackages.isEmpty())

        val root = RelaxedJson.parseToJsonElement(
            String(Files.readAllBytes(core.resolve("running_config.json")), Charsets.UTF_8),
        ).jsonObject
        assertEquals(root, prepared.runtime.config)
        val tun = root.getValue("inbounds").jsonArray.map { it.jsonObject }.first { it.getValue("type").jsonPrimitive.content == "tun" }
        assertEquals("tun-in", tun.getValue("tag").jsonPrimitive.content)
        assertEquals(1400, tun.getValue("mtu").jsonPrimitive.int)
        assertTrue(tun.getValue("auto_route").jsonPrimitive.boolean)
        assertFalse(tun.getValue("strict_route").jsonPrimitive.boolean)
        assertEquals("mixed", tun.getValue("stack").jsonPrimitive.content)
        assertFalse(tun.containsKey("interface_name"))
        assertEquals(listOf("172.19.0.1/30", "fdfe:dcba:9876::1/126"), tun.getValue("address").jsonArray.map { it.jsonPrimitive.content })
        val mixed = root.getValue("inbounds").jsonArray.map { it.jsonObject }.first { it.getValue("type").jsonPrimitive.content == "mixed" }
        assertEquals(7890, mixed.getValue("listen_port").jsonPrimitive.int)

        val selector = root.getValue("outbounds").jsonArray.map { it.jsonObject }.first { it.getValue("tag").jsonPrimitive.content == "节点选择" }
        assertEquals("日本 01", selector.getValue("default").jsonPrimitive.content)
        val ruleSet = root.getValue("route").jsonObject.getValue("rule_set").jsonArray.single().jsonObject
        assertEquals("binary", ruleSet.getValue("format").jsonPrimitive.content)
        assertTrue(ruleSet.getValue("path").jsonPrimitive.content.endsWith("/rulesets/geosite_example.srs"))
        assertEquals("global", root.getValue("experimental").jsonObject.getValue("clash_api").jsonObject.getValue("default_mode").jsonPrimitive.content)
        val clashApi = root.getValue("experimental").jsonObject.getValue("clash_api").jsonObject
        assertFalse("Android must never expose an HTTP control port", clashApi.containsKey("external_controller"))

        val settingsAfter = RelaxedJson.parseToJsonElement(
            String(Files.readAllBytes(core.resolve("app_settings.json")), Charsets.UTF_8),
        ).jsonObject
        assertEquals("windows-only-secret", settingsAfter.getValue("WebDavPassword").jsonPrimitive.content)
        assertEquals("p1", settingsAfter.getValue("ActiveProfileId").jsonPrimitive.content)
        assertEquals("Global", settingsAfter.getValue("ClashMode").jsonPrimitive.content)
    }

    @Test
    fun prepare_withoutProfileReportsClearError_andInvalidPendingIsNotUsedInRunningConfig() {
        val emptyCore = temporaryFolder.newFolder("empty").toPath()
        val error = org.junit.Assert.assertThrows(IllegalStateException::class.java) {
            ServiceRuntimeLoader.prepare(emptyCore, KernelVersion(1, 14, 10), self)
        }
        assertTrue(error.message!!.contains("订阅"))

        val core = temporaryFolder.newFolder("minimal").toPath()
        write(core, "config.json", """{"outbounds":[{"type":"direct","tag":"direct"}]}""")
        val prepared = ServiceRuntimeLoader.prepare(core, KernelVersion(1, 14, 10), self)
        assertEquals("默认配置", prepared.profileName)
        assertEquals(0, prepared.appliedPendingRuleSets)
        val root = prepared.runtime.config
        val tun = root.getValue("inbounds").jsonArray.map { it.jsonObject }.first { it.getValue("type").jsonPrimitive.content == "tun" }
        assertEquals("gvisor", tun.getValue("stack").jsonPrimitive.content)
        val clashApi = root.getValue("experimental").jsonObject.getValue("clash_api").jsonObject
        assertFalse(clashApi.containsKey("external_controller"))
        assertEquals("rule", clashApi.getValue("default_mode").jsonPrimitive.content)
    }

    @Test
    fun prepare_ignoresWindowsIsTunEnabledAndLegacyAutoRouteToggle_alwaysWritesUsableAndroidTun() {
        for (isTunEnabled in listOf(false, true)) {
            val core = temporaryFolder.newFolder("mandatory-tun-$isTunEnabled").toPath()
            write(
                core,
                "config.json",
                """
                {
                  "inbounds": [
                    {"type":"tun","tag":"windows-tun","stack":"system","interface_name":"singbox-tun","auto_route":false,"strict_route":true},
                    {"type":"mixed","tag":"local-mixed","listen":"127.0.0.1","listen_port":7891}
                  ],
                  "outbounds": [{"type":"direct","tag":"direct"}]
                }
                """.trimIndent(),
            )
            write(
                core,
                "app_settings.json",
                """{"IsTunEnabled":$isTunEnabled,"TunAutoRoute":false,"EnableIpv6":false}""",
            )
            AndroidSettingsStore(core).save(
                AndroidSettings(tunMtu = 1400, tunAutoRoute = false, tunStrictRoute = false),
            )

            val prepared = ServiceRuntimeLoader.prepare(core, KernelVersion(1, 14, 10), self)
            assertEquals(
                "Windows IsTunEnabled=$isTunEnabled must not control the Android runtime",
                true,
                prepared.runtime.config.getValue("inbounds").jsonArray.any {
                    it.jsonObject.getValue("type").jsonPrimitive.content == "tun"
                },
            )
            val root = RelaxedJson.parseToJsonElement(
                String(Files.readAllBytes(core.resolve("running_config.json")), Charsets.UTF_8),
            ).jsonObject
            assertEquals(root, prepared.runtime.config)
            val inbounds = root.getValue("inbounds").jsonArray.map { it.jsonObject }
            val tuns = inbounds.filter { it.getValue("type").jsonPrimitive.content == "tun" }
            assertEquals(1, tuns.size)
            val tun = tuns.single()
            assertEquals("tun-in", tun.getValue("tag").jsonPrimitive.content)
            assertTrue(tun.getValue("auto_route").jsonPrimitive.boolean)
            assertFalse(tun.getValue("strict_route").jsonPrimitive.boolean)
            assertEquals(1400, tun.getValue("mtu").jsonPrimitive.int)
            assertEquals(listOf("172.19.0.1/30"), tun.getValue("address").jsonArray.map { it.jsonPrimitive.content })
            assertEquals("gvisor", tun.getValue("stack").jsonPrimitive.content)
            assertFalse(tun.containsKey("interface_name"))
            assertTrue(inbounds.any { it.getValue("tag").jsonPrimitive.content == "local-mixed" })
        }
    }

    @Test
    fun prepare_missingLocalRuleSets_failsAfterWritingConfig_withActionableMessage() {
        val core = temporaryFolder.newFolder("missing-rulesets").toPath()
        write(
            core,
            "config.json",
            """
            {
              "outbounds":[{"type":"direct","tag":"direct"}],
              "route":{"rule_set":[
                {"tag":"missing-geosite","type":"local","format":"source","path":"../rulesets/geosite_missing.json"},
                {"tag":"missing-geoip","type":"local","format":"binary","path":"../rulesets/geoip_missing.srs"},
                {"tag":"remote","type":"remote","format":"binary","path":"../rulesets/remote_not_checked.json","url":"https://rules.example.invalid/r.srs"}
              ]}
            }
            """.trimIndent(),
        )

        val error = org.junit.Assert.assertThrows(IllegalStateException::class.java) {
            ServiceRuntimeLoader.prepare(core, KernelVersion(1, 14, 10), self)
        }
        val message = error.message.orEmpty()
        assertTrue(message, message.contains("geosite_missing.json"))
        assertTrue(message, message.contains("geoip_missing.srs"))
        assertTrue(message, message.contains("设置 → 规则集管理"))
        assertFalse(message.contains("remote_not_checked.json"))
        assertFalse(message.contains("no such file"))

        val written = Files.readAllBytes(core.resolve("running_config.json")).toString(Charsets.UTF_8)
        val root = RelaxedJson.parseToJsonElement(written).jsonObject
        val entries = root.getValue("route").jsonObject.getValue("rule_set").jsonArray.map { it.jsonObject }
        val geosite = entries.first { it.getValue("tag").jsonPrimitive.content == "missing-geosite" }
        val geoip = entries.first { it.getValue("tag").jsonPrimitive.content == "missing-geoip" }
        assertTrue(geosite.getValue("path").jsonPrimitive.content.endsWith("/rulesets/geosite_missing.json"))
        assertFalse(geosite.getValue("path").jsonPrimitive.content.contains("../rulesets"))
        assertEquals("source", geosite.getValue("format").jsonPrimitive.content)
        assertTrue(geoip.getValue("path").jsonPrimitive.content.endsWith("/rulesets/geoip_missing.srs"))
        assertEquals("binary", geoip.getValue("format").jsonPrimitive.content)
    }

    @Test
    fun prepare_kernel115_omitsDeprecatedStack_whileRetainingLocalSetting() {
        val core = temporaryFolder.newFolder("kernel-115-stack").toPath()
        write(core, "config.json", """{"outbounds":[{"type":"direct","tag":"direct"}]}""")
        AndroidSettingsStore(core).save(AndroidSettings(tunStack = TunStackMode.SYSTEM))

        val prepared = ServiceRuntimeLoader.prepare(core, KernelVersion(1, 15, 0), self)
        val tun = prepared.runtime.config.getValue("inbounds").jsonArray.map { it.jsonObject }
            .single { it.getValue("type").jsonPrimitive.content == "tun" }
        assertFalse(tun.containsKey("stack"))
        assertFalse(tun.containsKey("interface_name"))
        assertEquals(TunStackMode.SYSTEM, prepared.androidSettings.tunStack)
        assertEquals(TunStackMode.SYSTEM, AndroidSettingsStore(core).load().tunStack)
    }

    private fun write(root: Path, relative: String, text: String) =
        writeBytes(root, relative, text.toByteArray(Charsets.UTF_8))

    private fun writeBytes(root: Path, relative: String, bytes: ByteArray) {
        val target = root.resolve(relative)
        target.parent?.let { Files.createDirectories(it) }
        Files.write(target, bytes)
    }
}
