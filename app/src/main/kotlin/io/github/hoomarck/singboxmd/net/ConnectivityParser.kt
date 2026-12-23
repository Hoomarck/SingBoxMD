package io.github.hoomarck.singboxmd.net

import io.github.hoomarck.singboxmd.coreconfig.RelaxedJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.Locale

/**
 * Pure Kotlin response parsing and local-inbound discovery ported from
 * SingBoxWinUI Services/ConnectivityCheckService.cs. No Android or network
 * dependencies so every edge case is unit-testable on the JVM.
 */
object ConnectivityParser {
    private val IPV4_DELIMITERS = charArrayOf(
        ' ', '\t', '\r', '\n', '：', ':', '，', ',', '"', '{', '}', '[', ']', '(', ')',
    )
    private val ALLOWED_LISTEN = setOf("127.0.0.1", "0.0.0.0", "::", "::1")
    private val EMPTY_GEO = ExitIpInfo("", "", "")

    /**
     * Parses a probe payload: JSON sources go through field extraction; plain
     * text extracts the first IP of the requested family and splits the
     * myip.ipip.net "来自于" tail into region + ISP.
     */
    fun parsePayload(text: String?, isV6: Boolean): ExitIpInfo? {
        if (text.isNullOrBlank()) return null
        val trimmed = text.trimStart()
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            val root = runCatching { RelaxedJson.parseToJsonElement(text) }.getOrNull()
            if (root != null) {
                val geo = parseGeoElement(root)
                // JSON sources are not family-specific (e.g. ipwho.is is
                // dual-stack), so never let a v4 response fill the v6 row or
                // vice versa.
                if (geo.ip.isNotBlank() && matchesFamily(geo.ip, isV6)) {
                    return ExitIpInfo(geo.ip, geo.region, geo.isp)
                }
            }
        }

        val ip = extractIp(text, isV6)
        if (ip.isBlank()) return null

        var region = ""
        var isp = ""
        val marker = text.indexOf("来自于")
        if (marker >= 0) {
            val tail = text.substring(marker + 3).trim(' ', '：', ':', '\r', '\n', '\t')
            val split = splitRegionIsp(tail)
            region = split.first
            isp = split.second
        }
        return ExitIpInfo(ip, region, isp)
    }

    /** Geo-only lookup response: only JSON objects are meaningful. */
    fun parseGeoOnly(text: String?): ExitIpInfo? {
        if (text.isNullOrBlank()) return null
        if (!text.trimStart().startsWith("{")) return null
        val root = runCatching { RelaxedJson.parseToJsonElement(text) }.getOrNull() ?: return null
        if (root !is JsonObject) return null
        return parseGeoElement(root)
    }

    /**
     * Unified extraction for ip.sb, ipinfo.io, ipwho.is, ip-api.com, ipify,
     * ident.me and Baidu opendata (data[0].location + origip).
     */
    fun parseGeoElement(root: JsonElement): ExitIpInfo {
        if (root !is JsonObject) return EMPTY_GEO

        val data = root["data"]
        if (data is JsonArray && data.isNotEmpty()) {
            val first = data[0] as? JsonObject ?: return EMPTY_GEO
            val location = firstString(first, "location")
            val baiduIp = firstString(first, "origip", "Origip", "OriginQuery")
            if (location.isNotBlank()) {
                val (region, isp) = splitRegionIsp(location)
                return ExitIpInfo(baiduIp, region, isp)
            }
            return EMPTY_GEO
        }

        val ip = firstString(root, "ip", "query", "originip")
        val country = firstString(root, "country", "country_name")
        val regionName = firstString(root, "region", "regionName", "province", "region_name")
        val city = firstString(root, "city")
        val region = buildRegion(country, regionName, city)

        var isp = firstString(root, "isp", "org", "organization", "asn_organization", "aso")
        if (isp.isBlank()) isp = nestedString(root, "connection", "isp", "org")
        if (isp.isBlank()) isp = nestedString(root, "asn", "organization", "name")
        if (isp.isBlank()) {
            val asn = root["asn"] as? JsonObject
            val org = asn?.get("organization") as? JsonObject
            if (org != null) isp = firstString(org, "name")
        }
        return ExitIpInfo(ip, region, isp)
    }

    /** "山东省济南市 电信" -> ("山东省济南市", "电信"): the last whitespace segment is the ISP. */
    fun splitRegionIsp(text: String): Pair<String, String> {
        val value = text.trim()
        if (value.isEmpty()) return "" to ""
        val parts = value.split(' ', '\t', ',', '，').filter { it.isNotEmpty() }
        if (parts.size <= 1) return value to ""
        return parts.dropLast(1).joinToString(" ") to parts.last()
    }

    /**
     * Two-letter country codes are dropped when province/city detail exists,
     * avoiding half-translated text such as "SG Singapore"; duplicates are
     * removed case-insensitively.
     */
    fun buildRegion(country: String, regionName: String, city: String): String {
        val c = country.trim()
        val r = regionName.trim()
        val cityText = city.trim()
        val isCountryCode = c.length == 2 && c.all { it in 'A'..'Z' || it in 'a'..'z' }
        val hasDetail = r.isNotEmpty() || cityText.isNotEmpty()
        return if (isCountryCode && hasDetail) {
            joinDistinct(listOf(r, cityText))
        } else {
            joinDistinct(listOf(c, r, cityText))
        }
    }

    /** First IP of the requested family found in free text. */
    fun extractIp(text: String, isV6: Boolean): String {
        if (isV6) {
            for (candidate in ipv6Candidates(text)) {
                val normalized = normalizeIpv6(candidate)
                if (normalized != null) return normalized
            }
            return ""
        }
        for (token in text.split(*IPV4_DELIMITERS)) {
            val normalized = normalizeIpv4(token)
            if (normalized != null) return normalized
        }
        return ""
    }

    /**
     * Reference-compatible masking: IPv4 keeps the first two octets and hides
     * the last two; IPv6 keeps the first two groups. Empty input shows "--".
     */
    fun maskIp(rawIp: String?): String {
        val ip = rawIp?.trim().orEmpty()
        if (ip.isEmpty()) return "--"
        if (ip.contains(':')) {
            val groups = ip.split(':')
            return if (groups.size > 2) "${groups[0]}:${groups[1]}:****:****" else "****"
        }
        val parts = ip.split('.')
        return if (parts.size == 4) "${parts[0]}.${parts[1]}.***.***" else "***"
    }

    fun formatIp(rawIp: String?, masked: Boolean): String {
        if (rawIp.isNullOrBlank()) return "--"
        return if (masked) maskIp(rawIp) else rawIp
    }

    /**
     * Finds the first usable local mixed/http inbound port in
     * running_config.json. Inbounds whose listen address is not loopback/wildcard
     * (or omitted) are ignored.
     */
    fun findLocalProxyPort(runningConfig: JsonElement?): Int? {
        val root = runningConfig as? JsonObject ?: return null
        val inbounds = root["inbounds"] as? JsonArray ?: return null
        for (element in inbounds) {
            val inbound = element as? JsonObject ?: continue
            val type = stringValue(inbound["type"])?.lowercase(Locale.ROOT) ?: continue
            if (type != "mixed" && type != "http") continue
            val port = primitiveContent(inbound["listen_port"])?.toIntOrNull() ?: continue
            if (port !in 1..65535) continue
            val listen = primitiveContent(inbound["listen"])
            if (listen.isNullOrEmpty() || listen in ALLOWED_LISTEN) return port
        }
        return null
    }

    fun findLocalProxyPort(runningConfigText: String?): Int? {
        if (runningConfigText.isNullOrBlank()) return null
        val root = runCatching { RelaxedJson.parseToJsonElement(runningConfigText) }.getOrNull() ?: return null
        return findLocalProxyPort(root)
    }

    /**
     * Running config is authoritative. AndroidSettings.localProxyEnabled is
     * only an auxiliary fallback (e.g. the setting was just enabled but the
     * runtime config has not been rewritten yet).
     */
    fun resolveLocalProxyPort(
        runningConfigText: String?,
        localProxyEnabled: Boolean,
        localProxyPort: Int,
    ): Int? {
        findLocalProxyPort(runningConfigText)?.let { return it }
        return if (localProxyEnabled && localProxyPort in 1..65535) localProxyPort else null
    }

    private fun joinDistinct(values: List<String>): String {
        val parts = ArrayList<String>(values.size)
        for (value in values) {
            if (value.isBlank()) continue
            if (parts.none { it.equals(value, ignoreCase = true) }) parts.add(value)
        }
        return parts.joinToString(" ")
    }

    private fun normalizeIpv4(token: String): String? {
        val cleaned = token.trimEnd('.')
        if (cleaned.isEmpty()) return null
        val parts = cleaned.split('.')
        if (parts.size != 4) return null
        val octets = IntArray(4)
        for (index in parts.indices) {
            val part = parts[index]
            if (part.isEmpty() || part.length > 3) return null
            if (part.any { it !in '0'..'9' }) return null
            if (part.length > 1 && part[0] == '0') return null
            val value = part.toIntOrNull() ?: return null
            if (value !in 0..255) return null
            octets[index] = value
        }
        return octets.joinToString(".")
    }

    private fun matchesFamily(ip: String, isV6: Boolean): Boolean {
        val value = ip.trim()
        return if (isV6) normalizeIpv6(value) != null else normalizeIpv4(value) != null
    }

    private fun ipv6Candidates(text: String): Sequence<String> = sequence {
        val current = StringBuilder()
        for (ch in text) {
            if (ch in '0'..'9' || ch in 'a'..'f' || ch in 'A'..'F' || ch == ':') {
                current.append(ch)
            } else {
                if (current.length >= 4) yield(current.toString())
                current.setLength(0)
            }
        }
        if (current.length >= 4) yield(current.toString())
    }

    private fun normalizeIpv6(candidate: String): String? {
        if (!candidate.contains(':')) return null
        val lower = candidate.lowercase(Locale.ROOT)
        val firstDouble = lower.indexOf("::")
        val groups: List<Int>
        if (firstDouble >= 0) {
            if (lower.indexOf("::", firstDouble + 1) >= 0) return null
            val left = parseIpv6Groups(lower.substring(0, firstDouble)) ?: return null
            val right = parseIpv6Groups(lower.substring(firstDouble + 2)) ?: return null
            val missing = 8 - left.size - right.size
            if (missing < 1) return null
            groups = left + List(missing) { 0 } + right
        } else {
            val parsed = parseIpv6Groups(lower) ?: return null
            if (parsed.size != 8) return null
            groups = parsed
        }
        if (groups.size != 8) return null
        return formatIpv6(groups)
    }

    private fun parseIpv6Groups(part: String): List<Int>? {
        if (part.isEmpty()) return emptyList()
        val groups = part.split(':')
        val result = ArrayList<Int>(groups.size)
        for (group in groups) {
            if (group.isEmpty() || group.length > 4) return null
            val value = group.toIntOrNull(16) ?: return null
            result.add(value)
        }
        return result
    }

    private fun formatIpv6(groups: List<Int>): String {
        var bestStart = -1
        var bestLength = 0
        var index = 0
        while (index < 8) {
            if (groups[index] == 0) {
                var end = index
                while (end < 8 && groups[end] == 0) end++
                if (end - index > bestLength) {
                    bestLength = end - index
                    bestStart = index
                }
                index = end
            } else {
                index++
            }
        }
        val out = StringBuilder()
        var cursor = 0
        while (cursor < 8) {
            if (bestLength >= 2 && cursor == bestStart) {
                out.append("::")
                cursor += bestLength
                if (cursor == 8) break
            } else {
                if (out.isNotEmpty() && !out.endsWith(":")) out.append(':')
                out.append(Integer.toHexString(groups[cursor]))
                cursor++
            }
        }
        return out.toString()
    }

    private fun firstString(root: JsonObject, vararg names: String): String {
        for (name in names) {
            val text = stringValue(root[name])
            if (!text.isNullOrBlank()) return text
        }
        return ""
    }

    private fun nestedString(root: JsonObject, parent: String, vararg names: String): String {
        val nested = root[parent] as? JsonObject ?: return ""
        return firstString(nested, *names)
    }

    private fun stringValue(element: JsonElement?): String? {
        val primitive = element as? JsonPrimitive ?: return null
        return if (primitive.isString) primitive.content else null
    }

    private fun primitiveContent(element: JsonElement?): String? {
        val primitive = element as? JsonPrimitive ?: return null
        return primitive.content
    }
}
