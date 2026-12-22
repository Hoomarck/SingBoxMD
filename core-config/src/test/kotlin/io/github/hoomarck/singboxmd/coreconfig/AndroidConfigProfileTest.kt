package io.github.hoomarck.singboxmd.coreconfig

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AndroidConfigProfileTest {
    @get:Rule
    val temporaryFolder: TemporaryFolder = TemporaryFolder()

    private fun parse(text: String): JsonObject = RelaxedJson.parseToJsonElement(text).jsonObject

    @Test
    fun tunIsAlwaysInjectedWithAutoRoute_evenWhenLegacyFlagOrToggleIsFalse() {
        val filesDir = temporaryFolder.newFolder("tun-files").toPath()
        val profile = parse(
            """{
              "inbounds":[
                {"type":"tun","tag":"tun","stack":"system","interface_name":"win-tun"},
                {"type":"mixed","tag":"m","listen_port":7891}
              ],
              "outbounds":[{"type":"direct","tag":"direct"}]
            }""",
        )
        for (tunEnabled in listOf(false, true)) {
            val result = RuntimeConfigBuilder().compose(
                profile,
                RuntimeConfigOptions(
                    filesDir = filesDir,
                    kernelVersion = KernelVersion(1, 14, 10),
                    tunEnabled = tunEnabled,
                    enableIpv6 = false,
                    tun = TunOptions(mtu = 0, autoRoute = false, strictRoute = true),
                ),
            )
            val inbounds = result.config.getValue("inbounds").jsonArray.map { it.jsonObject }
            assertEquals(2, inbounds.size)
            assertEquals("m", inbounds.single { it.getValue("tag").jsonPrimitive.content == "m" }.getValue("tag").jsonPrimitive.content)
            val tun = inbounds.single { it.getValue("type").jsonPrimitive.content == "tun" }
            assertEquals("tun-in", tun.getValue("tag").jsonPrimitive.content)
            assertEquals(9000, tun.getValue("mtu").jsonPrimitive.int)
            assertTrue("Android must force auto_route=true (tunEnabled=$tunEnabled)", tun.getValue("auto_route").jsonPrimitive.boolean)
            assertTrue(tun.getValue("strict_route").jsonPrimitive.boolean)
            assertEquals(listOf("172.19.0.1/30"), tun.getValue("address").jsonArray.map { it.jsonPrimitive.content })
            assertEquals("gvisor", tun.getValue("stack").jsonPrimitive.content)
            assertFalse(tun.containsKey("interface_name"))
            assertTrue(result.notes.any { it.contains("强制启用 TUN") })
        }
    }

    @Test
    fun tunStack_isEmittedBefore115_andOmittedAtOrAbove115() {
        val filesDir = temporaryFolder.newFolder("tun-stack-files").toPath()
        val profile = parse("""{"outbounds":[{"type":"direct","tag":"direct"}]}""")
        fun tunFor(kernel: KernelVersion, stack: String = "gvisor"): JsonObject {
            val result = RuntimeConfigBuilder().compose(
                profile,
                RuntimeConfigOptions(
                    filesDir = filesDir,
                    kernelVersion = kernel,
                    tun = TunOptions(stack = stack),
                ),
            )
            return result.config.getValue("inbounds").jsonArray.map { it.jsonObject }
                .single { it.getValue("type").jsonPrimitive.content == "tun" }
        }

        assertEquals("gvisor", tunFor(KernelVersion(1, 14, 10)).getValue("stack").jsonPrimitive.content)
        assertEquals("mixed", tunFor(KernelVersion(1, 14, 99), "mixed").getValue("stack").jsonPrimitive.content)
        assertEquals("system", tunFor(KernelVersion(1, 13, 9), "system").getValue("stack").jsonPrimitive.content)
        assertFalse("empty stack disables the pre-1.15 field", tunFor(KernelVersion(1, 14, 10), "").containsKey("stack"))

        for (kernel in listOf(KernelVersion(1, 15, 0), KernelVersion(1, 16, 0))) {
            val tun = tunFor(kernel, "gvisor")
            assertFalse("sing-box $kernel deprecated stack", tun.containsKey("stack"))
            assertFalse(tun.containsKey("interface_name"))
        }
    }

    @Test
    fun applyRuleSetPaths_missingWindowsRelativeReferences_mapIntoFilesDirRulesets() {
        val filesDir = temporaryFolder.newFolder("missing-ruleset-files").toPath()
        val rulesetsDir = filesDir.resolve("rulesets").toAbsolutePath().normalize()
        val expectedRulesetsDir = rulesetsDir.toString().replace('\\', '/')
        val profile = parse(
            """{
              "outbounds":[{"type":"direct","tag":"direct"}],
              "route":{"rule_set":[
                {"tag":"missing-geosite","type":"local","format":"source","path":"../rulesets/geosite_missing.json"},
                {"tag":"missing-srs","type":"local","format":"binary","path":"..\\rulesets\\geoip_missing.srs"},
                {"tag":"missing-custom","type":"local","format":"source","path":"../rulesets/custom_missing.json"},
                {"tag":"remote","type":"remote","format":"binary","path":"../rulesets/not_local.json","url":"https://rules.example.invalid/not_local.json"}
              ]}
            }""",
        )
        val result = RuntimeConfigBuilder().compose(
            profile,
            RuntimeConfigOptions(filesDir = filesDir, kernelVersion = KernelVersion(1, 14, 10)),
        )
        val entries = result.config.getValue("route").jsonObject.getValue("rule_set").jsonArray
            .map { it.jsonObject }.associateBy { it.getValue("tag").jsonPrimitive.content }

        val geosite = entries.getValue("missing-geosite")
        assertEquals("$expectedRulesetsDir/geosite_missing.json", geosite.getValue("path").jsonPrimitive.content)
        assertEquals("source", geosite.getValue("format").jsonPrimitive.content)
        assertFalse(geosite.getValue("path").jsonPrimitive.content.contains("../"))

        val geoip = entries.getValue("missing-srs")
        assertEquals("$expectedRulesetsDir/geoip_missing.srs", geoip.getValue("path").jsonPrimitive.content)
        assertEquals("binary", geoip.getValue("format").jsonPrimitive.content)

        val custom = entries.getValue("missing-custom")
        assertEquals("$expectedRulesetsDir/custom_missing.json", custom.getValue("path").jsonPrimitive.content)
        assertEquals("source", custom.getValue("format").jsonPrimitive.content)

        val remote = entries.getValue("remote")
        assertEquals("../rulesets/not_local.json", remote.getValue("path").jsonPrimitive.content)
        assertEquals("https://rules.example.invalid/not_local.json", remote.getValue("url").jsonPrimitive.content)
    }

    @Test
    fun clashApi_neverInjectsExternalController_andUnknownModeFallsBackToRule() {
        val filesDir = temporaryFolder.newFolder("api-files").toPath()
        val profile = parse(
            """{
              "experimental":{"clash_api":{"default_mode":"global","secret":"synthetic-value"}},
              "outbounds":[{"type":"direct","tag":"direct"}]
            }""",
        )
        val result = RuntimeConfigBuilder().compose(
            profile,
            RuntimeConfigOptions(
                filesDir = filesDir,
                kernelVersion = KernelVersion(1, 14, 10),
                tunEnabled = false,
                clashMode = "  UNKNOWN-MODE ",
            ),
        )
        val api = result.config.getValue("experimental").jsonObject.getValue("clash_api").jsonObject
        assertEquals("rule", api.getValue("default_mode").jsonPrimitive.content)
        assertFalse(api.containsKey("external_controller"))
        assertEquals("synthetic-value", api.getValue("secret").jsonPrimitive.content)
        assertNull(result.clashController)
        assertEquals("synthetic-value", result.clashSecret)
        assertNull(result.mixedPort)
    }

    @Test
    fun localProxy_reusesExistingHttpPort_onlyWhenEnabled() {
        val filesDir = temporaryFolder.newFolder("mixed-files").toPath()
        val withHttp = parse(
            """{
              "inbounds":[{"type":"http","tag":"http-in","listen":"127.0.0.1","listen_port":8888}],
              "outbounds":[{"type":"direct","tag":"direct"}]
            }""",
        )
        val enabled = RuntimeConfigBuilder().compose(
            withHttp,
            RuntimeConfigOptions(
                filesDir = filesDir,
                kernelVersion = KernelVersion(1, 14, 10),
                tunEnabled = false,
                localProxyEnabled = true,
            ),
        )
        assertEquals(8888, enabled.mixedPort)
        val inbounds = enabled.config.getValue("inbounds").jsonArray.map { it.jsonObject }
        val nonTun = inbounds.filterNot { it.getValue("type").jsonPrimitive.content == "tun" }
        assertEquals(1, nonTun.size)
        assertEquals("http-in", nonTun[0].getValue("tag").jsonPrimitive.content)

        val disabled = RuntimeConfigBuilder().compose(
            parse("""{"outbounds":[{"type":"direct","tag":"direct"}]}"""),
            RuntimeConfigOptions(filesDir = filesDir, kernelVersion = KernelVersion(1, 14, 10), tunEnabled = false),
        )
        assertNull(disabled.mixedPort)
        val disabledInbounds = disabled.config.getValue("inbounds").jsonArray.map { it.jsonObject }
        assertEquals(listOf("tun"), disabledInbounds.map { it.getValue("type").jsonPrimitive.content })
    }

    @Test
    fun localProxy_explicitAndroidPort_overridesExistingAndInjectedInbound() {
        val filesDir = temporaryFolder.newFolder("mixed-explicit-files").toPath()
        val withExisting = parse(
            """{
              "inbounds":[{"type":"mixed","tag":"existing-mixed","listen":"0.0.0.0","listen_port":8888}],
              "outbounds":[{"type":"direct","tag":"direct"}]
            }""",
        )
        val overridden = RuntimeConfigBuilder().compose(
            withExisting,
            RuntimeConfigOptions(
                filesDir = filesDir,
                kernelVersion = KernelVersion(1, 14, 10),
                tunEnabled = false,
                localProxyEnabled = true,
                localProxyPort = 20808,
            ),
        )
        assertEquals(20808, overridden.mixedPort)
        val existing = overridden.config.getValue("inbounds").jsonArray.map { it.jsonObject }
            .single { it.getValue("tag").jsonPrimitive.content == "existing-mixed" }
        assertEquals("existing-mixed", existing.getValue("tag").jsonPrimitive.content)
        assertEquals("127.0.0.1", existing.getValue("listen").jsonPrimitive.content)
        assertEquals(20808, existing.getValue("listen_port").jsonPrimitive.int)

        val injected = RuntimeConfigBuilder().compose(
            parse("""{"outbounds":[{"type":"direct","tag":"direct"}]}"""),
            RuntimeConfigOptions(
                filesDir = filesDir,
                kernelVersion = KernelVersion(1, 14, 10),
                tunEnabled = false,
                localProxyEnabled = true,
                localProxyPort = 20809,
            ),
        )
        assertEquals(20809, injected.mixedPort)
        val mixed = injected.config.getValue("inbounds").jsonArray.map { it.jsonObject }
            .single { it.getValue("type").jsonPrimitive.content == "mixed" }
        assertEquals("mixed", mixed.getValue("type").jsonPrimitive.content)
        assertEquals(20809, mixed.getValue("listen_port").jsonPrimitive.int)
        assertEquals("127.0.0.1", mixed.getValue("listen").jsonPrimitive.content)

        val invalidPrivilegedPort = RuntimeConfigBuilder().compose(
            parse("""{"outbounds":[{"type":"direct","tag":"direct"}]}"""),
            RuntimeConfigOptions(
                filesDir = filesDir,
                kernelVersion = KernelVersion(1, 14, 10),
                tunEnabled = false,
                localProxyEnabled = true,
                localProxyPort = 80,
            ),
        )
        assertEquals(7890, invalidPrivilegedPort.mixedPort)
        val fallback = invalidPrivilegedPort.config.getValue("inbounds").jsonArray.map { it.jsonObject }
            .single { it.getValue("type").jsonPrimitive.content == "mixed" }
        assertEquals(7890, fallback.getValue("listen_port").jsonPrimitive.int)
    }
}
