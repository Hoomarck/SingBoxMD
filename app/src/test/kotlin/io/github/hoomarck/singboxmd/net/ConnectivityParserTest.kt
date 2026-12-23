package io.github.hoomarck.singboxmd.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectivityParserTest {
    @Test
    fun parsesMyIpIpIpNetTextWithRegionAndIsp() {
        val info = ConnectivityParser.parsePayload(
            "当前 IP：203.0.113.8 来自于：中国 山东 济南 电信",
            isV6 = false,
        )

        assertEquals(ExitIpInfo("203.0.113.8", "中国 山东 济南", "电信"), info)
    }

    @Test
    fun parsesPlainIpv4AndIpv6Text() {
        val v4 = ConnectivityParser.parsePayload("Your IP is 198.51.100.23.\n", isV6 = false)
        val v6 = ConnectivityParser.parsePayload("Current IP Address: 2001:0db8:0000:0000:0000:0000:0000:0001\n", isV6 = true)

        assertEquals("198.51.100.23", v4?.ip)
        assertEquals("", v4?.region)
        assertEquals("", v4?.isp)
        assertEquals("2001:db8::1", v6?.ip)
    }

    @Test
    fun parsesIpSbGeoipJson() {
        val info = ConnectivityParser.parsePayload(
            """{"ip":"203.0.113.9","country":"US","region":"California","city":"Los Angeles","isp":"Example ISP","org":"Example Org"}""",
            isV6 = false,
        )

        assertEquals("203.0.113.9", info?.ip)
        assertEquals("California Los Angeles", info?.region)
        assertEquals("Example ISP", info?.isp)
    }

    @Test
    fun parsesIpinfoIoJsonDroppingTwoLetterCountryAndDuplicates() {
        val info = ConnectivityParser.parsePayload(
            """{"ip":"198.51.100.7","city":"Singapore","region":"Singapore","country":"SG","org":"AS13335 Cloudflare, Inc."}""",
            isV6 = false,
        )

        assertEquals("198.51.100.7", info?.ip)
        assertEquals("Singapore", info?.region)
        assertEquals("AS13335 Cloudflare, Inc.", info?.isp)
    }

    @Test
    fun parsesIpwhoIsJsonWithNestedConnection() {
        val info = ConnectivityParser.parsePayload(
            """{"ip":"198.51.100.8","success":true,"country":"United States","region":"California","city":"San Jose","connection":{"isp":"Example ISP","org":"Example Org"}}""",
            isV6 = false,
        )

        assertEquals("198.51.100.8", info?.ip)
        assertEquals("United States California San Jose", info?.region)
        assertEquals("Example ISP", info?.isp)
    }

    @Test
    fun jsonParsingKeepsIpv4AndIpv6ChannelsIsolated() {
        val ipv4Json = """{"ip":"203.0.113.89","country":"Singapore","connection":{"isp":"Example ISP"}}"""
        val ipv6Json = """{"ip":"2001:db8:42:20:e8fb::1","country":"China"}"""

        assertNull(ConnectivityParser.parsePayload(ipv4Json, isV6 = true))
        assertNull(ConnectivityParser.parsePayload(ipv6Json, isV6 = false))
        assertEquals("203.0.113.89", ConnectivityParser.parsePayload(ipv4Json, isV6 = false)?.ip)
        assertEquals("2001:db8:42:20:e8fb::1", ConnectivityParser.parsePayload(ipv6Json, isV6 = true)?.ip)
    }

    @Test
    fun parsesIpApiComJsonUsingQueryAndRegionName() {
        val info = ConnectivityParser.parsePayload(
            """{"status":"success","country":"United States","regionName":"California","city":"San Jose","isp":"Example ISP","org":"Example Org","query":"198.51.100.9"}""",
            isV6 = false,
        )

        assertEquals("198.51.100.9", info?.ip)
        assertEquals("United States California San Jose", info?.region)
        assertEquals("Example ISP", info?.isp)
    }

    @Test
    fun parsesBaiduOpendataLocationAndOrigip() {
        val info = ConnectivityParser.parsePayload(
            """{"status":"0","t":"","data":[{"location":"山东省济南市 电信","origip":"203.0.113.10"}]}""",
            isV6 = false,
        )
        val geoOnly = ConnectivityParser.parseGeoOnly(
            """{"status":"0","data":[{"location":"北京市 联通","origip":"203.0.113.11"}]}""",
        )

        assertEquals("203.0.113.10", info?.ip)
        assertEquals("山东省济南市", info?.region)
        assertEquals("电信", info?.isp)
        assertEquals("203.0.113.11", geoOnly?.ip)
        assertEquals("北京市", geoOnly?.region)
        assertEquals("联通", geoOnly?.isp)
    }

    @Test
    fun buildRegionHandlesTwoLetterCountryCodesAndDeduplication() {
        assertEquals("Singapore", ConnectivityParser.buildRegion("SG", "Singapore", "Singapore"))
        assertEquals("US", ConnectivityParser.buildRegion("US", "", ""))
        assertEquals(
            "United States California",
            ConnectivityParser.buildRegion("United States", "California", "California"),
        )
        assertEquals("山东 济南", ConnectivityParser.buildRegion("CN", "山东", "济南"))
    }

    @Test
    fun extractsIpv4AndIpv6InIsolation() {
        val mixed = "IPv4 1.2.3.4 and IPv6 2001:db8::1 end"

        assertEquals("1.2.3.4", ConnectivityParser.extractIp(mixed, isV6 = false))
        assertEquals("2001:db8::1", ConnectivityParser.extractIp(mixed, isV6 = true))
        assertEquals("", ConnectivityParser.extractIp("only 1.2.3.4 here", isV6 = true))
        assertEquals("", ConnectivityParser.extractIp("only 2001:db8::1 here", isV6 = false))
        assertEquals("", ConnectivityParser.extractIp("broken 2001:::1 address", isV6 = true))
        assertEquals("", ConnectivityParser.extractIp("999.1.2.3", isV6 = false))
    }

    @Test
    fun invalidJsonFallsBackToPlainTextExtraction() {
        val info = ConnectivityParser.parsePayload("{not-json 198.51.100.42", isV6 = false)

        assertEquals("198.51.100.42", info?.ip)
    }

    @Test
    fun masksIpv4AndIpv6AndHandlesEmptyValues() {
        assertEquals("203.0.***.***", ConnectivityParser.maskIp("203.0.113.8"))
        assertEquals("2001:db8:****:****", ConnectivityParser.maskIp("2001:db8:85a3::8a2e:370:7334"))
        assertEquals("::****:****", ConnectivityParser.maskIp("::1"))
        assertEquals("***", ConnectivityParser.maskIp("not-an-ip"))
        assertEquals("--", ConnectivityParser.maskIp(null))
        assertEquals("--", ConnectivityParser.maskIp("  "))
        assertEquals("203.0.113.8", ConnectivityParser.formatIp("203.0.113.8", masked = false))
        assertEquals("203.0.***.***", ConnectivityParser.formatIp("203.0.113.8", masked = true))
        assertEquals("--", ConnectivityParser.formatIp("", masked = false))
    }

    @Test
    fun findsMixedInboundPortFromRunningConfig() {
        val mixed = """
            {"inbounds":[
              {"type":"tun","tag":"tun-in"},
              {"type":"mixed","tag":"mixed-in","listen":"127.0.0.1","listen_port":7890}
            ]}
        """.trimIndent()
        val http = """
            {"inbounds":[
              {"type":"http","listen":"0.0.0.0","listen_port":8080}
            ]}
        """.trimIndent()

        assertEquals(7890, ConnectivityParser.findLocalProxyPort(mixed))
        assertEquals(8080, ConnectivityParser.findLocalProxyPort(http))
    }

    @Test
    fun findsMixedInboundWithOmittedOrLoopbackListenAddress() {
        val omitted = """{"inbounds":[{"type":"mixed","listen_port":7891}]}"""
        val ipv6Loopback = """{"inbounds":[{"type":"http","listen":"::1","listen_port":7892}]}"""
        val ipv6Any = """{"inbounds":[{"type":"mixed","listen":"::","listen_port":7893}]}"""

        assertEquals(7891, ConnectivityParser.findLocalProxyPort(omitted))
        assertEquals(7892, ConnectivityParser.findLocalProxyPort(ipv6Loopback))
        assertEquals(7893, ConnectivityParser.findLocalProxyPort(ipv6Any))
    }

    @Test
    fun tunOnlyOrInvalidInboundsYieldNoLocalProxyPort() {
        val tunOnly = """{"inbounds":[{"type":"tun","tag":"tun-in"},{"type":"socks","listen_port":1080}]}"""
        val nonLocalListen = """{"inbounds":[{"type":"mixed","listen":"192.168.1.5","listen_port":7890}]}"""
        val invalidPort = """{"inbounds":[{"type":"mixed","listen":"127.0.0.1","listen_port":70000}]}"""
        val skipsInvalidAndUsesNext = """
            {"inbounds":[
              {"type":"mixed","listen":"192.168.1.5","listen_port":7890},
              {"type":"http","listen":"127.0.0.1","listen_port":7894}
            ]}
        """.trimIndent()

        assertNull(ConnectivityParser.findLocalProxyPort(tunOnly))
        assertNull(ConnectivityParser.findLocalProxyPort(nonLocalListen))
        assertNull(ConnectivityParser.findLocalProxyPort(invalidPort))
        assertNull(ConnectivityParser.findLocalProxyPort("{broken"))
        assertNull(ConnectivityParser.findLocalProxyPort(""))
        assertEquals(7894, ConnectivityParser.findLocalProxyPort(skipsInvalidAndUsesNext))
    }

    @Test
    fun resolveLocalProxyPortUsesSettingsOnlyAsFallback() {
        val mixed = """{"inbounds":[{"type":"mixed","listen":"127.0.0.1","listen_port":7890}]}"""
        val tunOnly = """{"inbounds":[{"type":"tun"}]}"""

        assertEquals(7890, ConnectivityParser.resolveLocalProxyPort(mixed, localProxyEnabled = false, localProxyPort = 7891))
        assertEquals(7891, ConnectivityParser.resolveLocalProxyPort(tunOnly, localProxyEnabled = true, localProxyPort = 7891))
        assertNull(ConnectivityParser.resolveLocalProxyPort(tunOnly, localProxyEnabled = false, localProxyPort = 7891))
        assertNull(ConnectivityParser.resolveLocalProxyPort(null, localProxyEnabled = false, localProxyPort = 7890))
    }

    @Test
    fun channelResultReportsWhetherAnyStackHasIp() {
        assertFalse(ChannelIpResult.EMPTY.hasIp)
        assertTrue(ChannelIpResult(ipv4 = ExitIpInfo("1.2.3.4", "", "")).hasIp)
        assertTrue(ChannelIpResult(ipv6 = ExitIpInfo("2001:db8::1", "", "")).hasIp)
    }
}
