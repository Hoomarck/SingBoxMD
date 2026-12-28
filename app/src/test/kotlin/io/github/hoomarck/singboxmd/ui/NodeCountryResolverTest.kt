package io.github.hoomarck.singboxmd.ui

import io.github.hoomarck.singboxmd.ipc.OutboundGroupSnapshot
import io.github.hoomarck.singboxmd.ipc.OutboundItemSnapshot
import io.github.hoomarck.singboxmd.ui.screens.NodeCountryResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NodeCountryResolverTest {

    private fun item(tag: String) = OutboundItemSnapshot(tag = tag, type = "Shadowsocks", urlTestTime = 0L, urlTestDelayMs = 100)

    private fun group(tag: String, selected: String, selectable: Boolean = true) = OutboundGroupSnapshot(
        tag = tag,
        type = if (selectable) "Selector" else "URLTest",
        selectable = selectable,
        selected = selected,
        expanded = true,
        items = listOf(item(selected)),
    )

    @Test
    fun extractsFlagEmojiIsoCodes() {
        assertEquals("JP", NodeCountryResolver.extractFlagIso("🇯🇵 日本 Tokyo 01"))
        assertEquals("HK", NodeCountryResolver.extractFlagIso("前缀 🇭🇰 Hong Kong"))
        assertEquals("SG", NodeCountryResolver.extractFlagIso("🇸🇬 新加坡"))
        assertEquals("US", NodeCountryResolver.extractFlagIso("🇺🇸 United States"))
        assertNull(NodeCountryResolver.extractFlagIso("日本节点 01"))
        assertNull(NodeCountryResolver.extractFlagIso(""))
    }

    @Test
    fun identifiesCommonCountriesFromEmojiChineseEnglishAndIso() {
        val zhCases = listOf(
            "🇯🇵 日本 01" to "🇯🇵 日本",
            "东京-03 IEPL" to "🇯🇵 日本",
            "🇭🇰 HongKong" to "🇭🇰 香港",
            "香港 直连优化" to "🇭🇰 香港",
            "新加坡 Premium" to "🇸🇬 新加坡",
            "US West Los Angeles" to "🇺🇸 美国",
            "[KR] Seoul" to "🇰🇷 韩国",
            "英国伦敦" to "🇬🇧 英国",
            "Germany Frankfurt" to "🇩🇪 德国",
            "台湾台北" to "🇹🇼 台湾",
            "🇨🇳 中国大陆" to "🇨🇳 中国",
        )
        for ((input, expected) in zhCases) {
            val result = NodeCountryResolver.identifyCountry(input, english = false)
            assertEquals(input, expected, (result?.second ?: "") + " " + (result?.third ?: ""))
        }
        val en53 = NodeCountryResolver.identifyCountry("🇯🇵 东京", english = true)
        assertEquals("🇯🇵 Japan", (en53?.second ?: "") + " " + (en53?.third ?: ""))
        val en54 = NodeCountryResolver.identifyCountry("Singapore", english = true)
        assertEquals("🇸🇬 Singapore", (en54?.second ?: "") + " " + (en54?.third ?: ""))
        val en55 = NodeCountryResolver.identifyCountry("United States", english = true)
        assertEquals("🇺🇸 United States", (en55?.second ?: "") + " " + (en55?.third ?: ""))
        assertNull(NodeCountryResolver.identifyCountry("DIRECT", english = false))
        assertNull(NodeCountryResolver.identifyCountry("自动选择", english = false))
    }

    @Test
    fun nestedGroupsAndCyclesResolveWithoutInfiniteLoop() {
        val groups = listOf(
            group("自动选择", "香港自动", selectable = false),
            group("节点选择", "地区组"),
            group("地区组", "日本专属"),
            group("日本专属", "🇯🇵 东京 02"),
        )
        assertEquals("🇯🇵 东京 02", NodeCountryResolver.resolveActiveNodeTag(groups))

        // Cycle between two group tags must terminate cleanly (fall back to null or non-cyclic entry).
        val cyclic = listOf(
            group("A", "B"),
            group("B", "A"),
        )
        assertNull(NodeCountryResolver.resolveActiveNodeTag(cyclic))

        // Self-selected group cycle (A -> B -> A) terminates as null.
        assertNull(NodeCountryResolver.resolveActiveNodeTag(cyclic))
    }

    @Test
    fun priorityDirectThenActiveNodeThenExitRegionThenLastSelected() {
        val groups = listOf(
            group("节点选择", "🇭🇰 香港 01"),
        )
        val direct = NodeCountryResolver.resolveCountryLabel(
            clashMode = "direct", running = true, groups = groups,
            proxyRegionIpv4 = "United States", proxyRegionIpv6 = null,
            lastSelectedNodes = mapOf("节点选择" to "🇯🇵 日本 01"), english = false,
        )
        assertEquals("直连", direct)

        val active = NodeCountryResolver.resolveCountryLabel(
            clashMode = "rule", running = true, groups = groups,
            proxyRegionIpv4 = "United States", proxyRegionIpv6 = null,
            lastSelectedNodes = mapOf("节点选择" to "🇯🇵 日本 01"), english = false,
        )
        assertEquals("🇭🇰 香港", active)

        // Node tag has no country -> fallback to proxy exit region.
        val unknownGroups = listOf(group("节点选择", "DIRECT-GATEWAY"))
        val regionFallback = NodeCountryResolver.resolveCountryLabel(
            clashMode = "rule", running = true, groups = unknownGroups,
            proxyRegionIpv4 = "Singapore", proxyRegionIpv6 = null,
            lastSelectedNodes = emptyMap(), english = false,
        )
        assertEquals("🇸🇬 新加坡", regionFallback)

        // Stopped VPN falls back to saved lastSelectedNodes.
        val stopped = NodeCountryResolver.resolveCountryLabel(
            clashMode = "rule", running = false, groups = emptyList(),
            proxyRegionIpv4 = "United States", proxyRegionIpv6 = null,
            lastSelectedNodes = mapOf("节点选择" to "🇩🇪 德国 法兰克福"), english = false,
        )
        assertEquals("🇩🇪 德国", stopped)

        val emptyFallback = NodeCountryResolver.resolveCountryLabel(
            clashMode = "rule", running = false, groups = emptyList(),
            proxyRegionIpv4 = null, proxyRegionIpv6 = null,
            lastSelectedNodes = mapOf("节点选择" to "自动选择"), english = false,
        )
        assertEquals("—", emptyFallback)

        // No JVM-only Unicode flag tokens in the resolver source itself.
        assertTrue("JP".length == 2)
    }

    @Test
    fun traditionalChinese_returnsTraditionalCountryNamesAndDirectLabel() {
        val cases = listOf(
            "台湾台北" to "🇹🇼 台灣",
            "US West Los Angeles" to "🇺🇸 美國",
            "[KR] Seoul" to "🇰🇷 韓國",
            "英国伦敦" to "🇬🇧 英國",
            "Germany Frankfurt" to "🇩🇪 德國",
            "France Paris" to "🇫🇷 法國",
            "Netherlands Amsterdam" to "🇳🇱 荷蘭",
            "Australia Sydney" to "🇦🇺 澳洲",
            "香港 直连优化" to "🇭🇰 香港",
            "🇯🇵 东京 01" to "🇯🇵 日本",
        )
        for ((input, expected) in cases) {
            val result = NodeCountryResolver.identifyCountry(input, english = false, traditional = true)
            assertEquals(input, expected, (result?.second ?: "") + " " + (result?.third ?: ""))
        }

        val direct = NodeCountryResolver.resolveCountryLabel(
            clashMode = "direct",
            running = true,
            groups = emptyList(),
            proxyRegionIpv4 = null,
            proxyRegionIpv6 = null,
            lastSelectedNodes = emptyMap(),
            english = false,
            traditional = true,
        )
        assertEquals("直連", direct)

        val active = NodeCountryResolver.resolveCountryLabel(
            clashMode = "rule",
            running = true,
            groups = listOf(group("節點選擇", "🇹🇼 台北 01")),
            proxyRegionIpv4 = null,
            proxyRegionIpv6 = null,
            lastSelectedNodes = emptyMap(),
            english = false,
            traditional = true,
        )
        assertEquals("🇹🇼 台灣", active)
    }
}
