package io.github.hoomarck.singboxmd.coreconfig

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KernelCompatMigratorTest {
    private fun migrate(text: String, version: String): JsonObject =
        KernelCompatMigrator.migrate(RelaxedJson.parseToJsonElement(text).jsonObject, KernelVersion.parse(version)).config

    @Test
    fun forwardMigrations_areStrictlyGatedBetweenOneFourteenNinetyNine_andOneFifteenZero() {
        val input = """
            {
              "inbounds": [{"type":"tun","tag":"tun-in","stack":"system"}],
              "outbounds": [
                {"type":"http","tag":"tls-segment","tls":{"enabled":true,"fragment":true}},
                {"type":"http","tag":"tls-record","tls":{"enabled":true,"record_fragment":true}},
                {"type":"http","tag":"tls-modern","tls":{"enabled":true,"fragment":"record"}},
                {"type":"naive","tag":"h2","quic":false,"stream_receive_window":"16MiB"},
                {"type":"naive","tag":"quic","quic":true,"quic_session_receive_window":"32MiB"}
              ],
              "route": {"rules":[
                {"action":"route-options","tls_fragment":true},
                {"action":"route-options","tls_record_fragment":true}
              ]}
            }
        """.trimIndent()

        val old = migrate(input, "1.14.99")
        val oldOutbounds = old.getValue("outbounds").jsonArray.map { it.jsonObject }
        assertTrue(oldOutbounds[0].getValue("tls").jsonObject.getValue("fragment").jsonPrimitive.boolean)
        assertTrue(oldOutbounds[1].getValue("tls").jsonObject.getValue("record_fragment").jsonPrimitive.boolean)
        assertEquals("16MiB", oldOutbounds[3].getValue("stream_receive_window").jsonPrimitive.content)
        assertFalse(oldOutbounds[3].containsKey("connection_receive_window"))
        assertEquals("32MiB", oldOutbounds[4].getValue("quic_session_receive_window").jsonPrimitive.content)
        assertFalse(oldOutbounds[4].containsKey("connection_receive_window"))
        assertEquals("system", old.getValue("inbounds").jsonArray[0].jsonObject.getValue("stack").jsonPrimitive.content)
        val oldRules = old.getValue("route").jsonObject.getValue("rules").jsonArray.map { it.jsonObject }
        assertTrue(oldRules[0].getValue("tls_fragment").jsonPrimitive.boolean)
        assertTrue(oldRules[1].getValue("tls_record_fragment").jsonPrimitive.boolean)

        val new = migrate(input, "1.15.0")
        val outbounds = new.getValue("outbounds").jsonArray.map { it.jsonObject }
        assertEquals("segment", outbounds[0].getValue("tls").jsonObject.getValue("fragment").jsonPrimitive.content)
        assertEquals("record", outbounds[1].getValue("tls").jsonObject.getValue("fragment").jsonPrimitive.content)
        assertFalse(outbounds[1].getValue("tls").jsonObject.containsKey("record_fragment"))
        assertEquals("record", outbounds[2].getValue("tls").jsonObject.getValue("fragment").jsonPrimitive.content)
        assertEquals("8MiB", outbounds[3].getValue("stream_receive_window").jsonPrimitive.content)
        assertEquals("16MiB", outbounds[3].getValue("connection_receive_window").jsonPrimitive.content)
        assertEquals("32MiB", outbounds[4].getValue("connection_receive_window").jsonPrimitive.content)
        assertFalse(outbounds[4].containsKey("quic_session_receive_window"))
        assertFalse(new.getValue("inbounds").jsonArray[0].jsonObject.containsKey("stack"))
        val rules = new.getValue("route").jsonObject.getValue("rules").jsonArray.map { it.jsonObject }
        assertEquals("segment", rules[0].getValue("tls_fragment").jsonPrimitive.content)
        assertEquals("record", rules[1].getValue("tls_fragment").jsonPrimitive.content)
        assertFalse(rules[1].containsKey("tls_record_fragment"))
    }

    @Test
    fun forward115_windowValue_acceptsUnicodeWhitespaceAndDigitsOnBothEngines() {
        val input = """
            {"outbounds":[{"type":"naive","tag":"h2","quic":false,"stream_receive_window":"${'\u00A0'}１６${'\u3000'}MiB${'\u00A0'}"}]}
        """.trimIndent()
        val outbounds = migrate(input, "1.15.0").getValue("outbounds").jsonArray.map { it.jsonObject }
        assertEquals("8MiB", outbounds.single().getValue("stream_receive_window").jsonPrimitive.content)
    }

    @Test
    fun legacyDnsMigration_supportsHttpsH3DhcpTcp_andBracketedIpv6() {
        val config = migrate(
            """
            {"dns":{"servers":[
              "https://dns.example:8443/custom",
              "h3://[2001:db8::53]:443/q",
              "dhcp://auto",
              "dhcp://en0",
              {"address":"[2001:db8::54]:853","tag":"v6-tls","address_resolver":"boot"},
              {"address":"tcp://192.0.2.9"}
            ]}}
            """.trimIndent(),
            "1.14.0",
        )
        val servers = config.getValue("dns").jsonObject.getValue("servers").jsonArray.map { it.jsonObject }
        assertEquals("dns-1", servers[0].getValue("tag").jsonPrimitive.content)
        assertEquals("https", servers[0].getValue("type").jsonPrimitive.content)
        assertEquals("dns.example", servers[0].getValue("server").jsonPrimitive.content)
        assertEquals(8443, servers[0].getValue("server_port").jsonPrimitive.int)
        assertEquals("/custom", servers[0].getValue("path").jsonPrimitive.content)
        assertEquals("http3", servers[1].getValue("type").jsonPrimitive.content)
        assertEquals("2001:db8::53", servers[1].getValue("server").jsonPrimitive.content)
        assertEquals(443, servers[1].getValue("server_port").jsonPrimitive.int)
        assertEquals("/q", servers[1].getValue("path").jsonPrimitive.content)
        assertEquals("dhcp", servers[2].getValue("type").jsonPrimitive.content)
        assertFalse(servers[2].containsKey("server"))
        assertEquals("en0", servers[3].getValue("server").jsonPrimitive.content)
        assertEquals("v6-tls", servers[4].getValue("tag").jsonPrimitive.content)
        assertEquals("udp", servers[4].getValue("type").jsonPrimitive.content)
        assertEquals("2001:db8::54", servers[4].getValue("server").jsonPrimitive.content)
        assertEquals(853, servers[4].getValue("server_port").jsonPrimitive.int)
        assertEquals("boot", servers[4].getValue("domain_resolver").jsonPrimitive.content)
        assertEquals("dns-6", servers[5].getValue("tag").jsonPrimitive.content)
        assertEquals("tcp", servers[5].getValue("type").jsonPrimitive.content)
        assertEquals("192.0.2.9", servers[5].getValue("server").jsonPrimitive.content)
    }

    @Test
    fun storeRdrcFalse_isRemovedWithoutStoreDns_andExistingStoreDnsFalseIsPreserved() {
        val falseConfig = migrate(
            """{"dns":{"independent_cache":true},"experimental":{"cache_file":{"store_rdrc":false,"store_selected":true}}}""",
            "1.14.0",
        )
        val dns = falseConfig.getValue("dns").jsonObject
        assertFalse(dns.containsKey("independent_cache"))
        val cache = falseConfig.getValue("experimental").jsonObject.getValue("cache_file").jsonObject
        assertFalse(cache.containsKey("store_rdrc"))
        assertFalse(cache.containsKey("store_dns"))

        val preserved = migrate(
            """{"experimental":{"cache_file":{"store_rdrc":true,"store_dns":false}}}""",
            "1.14.0",
        )
        val preservedCache = preserved.getValue("experimental").jsonObject.getValue("cache_file").jsonObject
        assertFalse(preservedCache.containsKey("store_rdrc"))
        assertFalse(preservedCache.getValue("store_dns").jsonPrimitive.boolean)
    }

    @Test
    fun detourResolver_injectsLocalBootstrap_whenNoDetourFreeServerExists() {
        val config = migrate(
            """
            {
              "dns":{"servers":[{"type":"udp","tag":"remote","server":"192.0.2.53","detour":"direct"}]},
              "outbounds":[{"type":"direct","tag":"direct"}]
            }
            """.trimIndent(),
            "1.14.0",
        )
        val dns = config.getValue("dns").jsonObject
        val servers = dns.getValue("servers").jsonArray.map { it.jsonObject }
        assertEquals(2, servers.size)
        assertEquals("dns-bootstrap", servers[1].getValue("tag").jsonPrimitive.content)
        assertEquals("local", servers[1].getValue("type").jsonPrimitive.content)
        assertEquals(
            "dns-bootstrap",
            config.getValue("outbounds").jsonArray[0].jsonObject.getValue("domain_resolver").jsonPrimitive.content,
        )
        assertEquals("remote", config.getValue("route").jsonObject.getValue("default_domain_resolver").jsonPrimitive.content)
    }
}
