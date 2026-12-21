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
    fun tunDisabled_removesTun_andZeroMtuFallsBackTo9000_withoutStackOrInterfaceName() {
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
        val disabled = RuntimeConfigBuilder().compose(
            profile,
            RuntimeConfigOptions(filesDir = filesDir, kernelVersion = KernelVersion(1, 14, 10), tunEnabled = false),
        ).config
        val remaining = disabled.getValue("inbounds").jsonArray.map { it.jsonObject }
        assertEquals(1, remaining.size)
        assertEquals("m", remaining[0].getValue("tag").jsonPrimitive.content)

        val enabled = RuntimeConfigBuilder().compose(
            profile,
            RuntimeConfigOptions(
                filesDir = filesDir,
                kernelVersion = KernelVersion(1, 14, 10),
                tunEnabled = true,
                enableIpv6 = false,
                tun = TunOptions(mtu = 0, autoRoute = false, strictRoute = true),
            ),
        ).config
        val tun = enabled.getValue("inbounds").jsonArray.map { it.jsonObject }.first { it.getValue("type").jsonPrimitive.content == "tun" }
        assertEquals("tun-in", tun.getValue("tag").jsonPrimitive.content)
        assertEquals(9000, tun.getValue("mtu").jsonPrimitive.int)
        assertFalse(tun.getValue("auto_route").jsonPrimitive.boolean)
        assertTrue(tun.getValue("strict_route").jsonPrimitive.boolean)
        assertEquals(listOf("172.19.0.1/30"), tun.getValue("address").jsonArray.map { it.jsonPrimitive.content })
        assertFalse(tun.containsKey("stack"))
        assertFalse(tun.containsKey("interface_name"))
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
        assertEquals(1, inbounds.size)
        assertEquals("http-in", inbounds[0].getValue("tag").jsonPrimitive.content)

        val disabled = RuntimeConfigBuilder().compose(
            parse("""{"outbounds":[{"type":"direct","tag":"direct"}]}"""),
            RuntimeConfigOptions(filesDir = filesDir, kernelVersion = KernelVersion(1, 14, 10), tunEnabled = false),
        )
        assertNull(disabled.mixedPort)
        assertFalse(disabled.config.containsKey("inbounds"))
    }
}
