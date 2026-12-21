package io.github.hoomarck.singboxmd.coreconfig

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PlaceholderExpanderTest {
    @Test
    fun regionRegexes_matchWindowsEnglishAndChineseAliases_withoutRussiaFalsePositive() {
        val tags = listOf(
            "HongKong 01", "Tokyo 02", "狮城 03", "Los Angeles 04", "Korea 05", "台北 06",
            "HKG 07", "US 08", "KOR 09", "Russia 10", "TW 11",
        )
        val outbounds = tags.joinToString(",") { """{"type":"socks","tag":"$it","server":"192.0.2.10","server_port":1080}""" }
        val groups = listOf("hk", "jp", "sg", "us", "kr", "tw").joinToString(",") { region ->
            """{"type":"selector","tag":"region-$region","outbounds":["__REGION:${region}__"]}"""
        }
        val root = RelaxedJson.parseToJsonElement("""{"outbounds":[$groups,$outbounds]}""").jsonObject
        val expanded = PlaceholderExpander.expand(root).config.getValue("outbounds").jsonArray.map { it.jsonObject }
        fun group(region: String): List<String> = expanded.first { it.getValue("tag").jsonPrimitive.content == "region-$region" }
            .getValue("outbounds").jsonArray.map { it.jsonPrimitive.content }

        assertEquals(listOf("HongKong 01", "HKG 07"), group("hk"))
        assertEquals(listOf("Tokyo 02"), group("jp"))
        assertEquals(listOf("狮城 03"), group("sg"))
        assertEquals(listOf("Los Angeles 04", "US 08"), group("us"))
        assertEquals(listOf("Korea 05", "KOR 09"), group("kr"))
        assertEquals(listOf("台北 06", "TW 11"), group("tw"))
    }

    @Test
    fun unknownDoubleUnderscorePlaceholder_throwsInsteadOfBeingSilentlyDropped() {
        val root = RelaxedJson.parseToJsonElement(
            """{"outbounds":[{"type":"selector","tag":"g","outbounds":["__REGION:zz__"]}]}""",
        ).jsonObject
        val error = assertThrows(ConfigSyntaxException::class.java) { PlaceholderExpander.expand(root) }
        assertEquals(true, error.message!!.contains("__REGION:zz__"))

        val unknown = RelaxedJson.parseToJsonElement(
            """{"outbounds":[{"type":"urltest","tag":"g","outbounds":["__NOT_A_PLACEHOLDER__"]}]}""",
        ).jsonObject
        assertThrows(ConfigSyntaxException::class.java) { PlaceholderExpander.expand(unknown) }
    }

    @Test
    fun asciiRegionCodes_useDotNetUnicodeWordBoundaries_whenAdjacentToHanziOrAccentedLetters() {
        // .NET's \w includes Unicode letters, so no \b exists between 路 and H, or between 点 and U.
        // A JVM ASCII-only \b would wrongly match these tags; loose ASCII codes with separators still match.
        val tags = listOf(
            "线路HK01", "节点US线路", "节点JP东", "区域SG甲", "节点KR乙", "线路TW丙",
            "JP东", "éUS", "αHK",
            "HK 01", "US-West", "é-US", "α-HK", "JP·东", "SG/01", "KR·01", "TW(01)",
        )
        val outbounds = tags.joinToString(",") { """{"type":"socks","tag":"$it","server":"192.0.2.10","server_port":1080}""" }
        val regions = listOf("hk", "jp", "sg", "us", "kr", "tw")
        val groups = regions.joinToString(",") { region ->
            """{"type":"selector","tag":"region-$region","outbounds":["__REGION:${region}__"]}"""
        }
        val root = RelaxedJson.parseToJsonElement("""{"outbounds":[$groups,$outbounds]}""").jsonObject
        val expanded = PlaceholderExpander.expand(root).config.getValue("outbounds").jsonArray.map { it.jsonObject }
        fun group(region: String): List<String> = expanded.first { it.getValue("tag").jsonPrimitive.content == "region-$region" }
            .getValue("outbounds").jsonArray.map { it.jsonPrimitive.content }

        // None of the first nine Unicode-letter-adjacent ASCII code tags may be classified by \b.
        // Non-word separators (spaces, hyphens, slashes, middle dots, parentheses) still allow a boundary.
        assertEquals(listOf("HK 01", "α-HK"), group("hk"))
        assertEquals(listOf("JP·东"), group("jp"))
        assertEquals(listOf("SG/01"), group("sg"))
        assertEquals(listOf("US-West", "é-US"), group("us"))
        assertEquals(listOf("KR·01"), group("kr"))
        assertEquals(listOf("TW(01)"), group("tw"))
    }

    @Test
    fun process_removesArrayOrderMarkerEvenWhenThereAreNoOutbounds_butLeavesNonArrayValueAlone() {
        val empty = RelaxedJson.parseToJsonElement("""{"x_outbound_order":["a","b"],"outbounds":[]}""").jsonObject
        val processed = PlaceholderExpander.process(empty).config
        assertEquals(setOf("outbounds"), processed.keys)

        val nonArray = RelaxedJson.parseToJsonElement("""{"x_outbound_order":"keep","outbounds":[{"type":"direct","tag":"direct"}]}""").jsonObject
        assertEquals(nonArray, PlaceholderExpander.process(nonArray).config)
    }
}
