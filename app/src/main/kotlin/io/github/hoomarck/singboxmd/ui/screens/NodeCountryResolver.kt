package io.github.hoomarck.singboxmd.ui.screens

import io.github.hoomarck.singboxmd.ipc.OutboundGroupSnapshot

/**
 * Pure Kotlin node-country resolver for the overview subscription card.
 * Uses only explicit ranges and ICU-safe patterns (no JVM-only Unicode flags).
 */
object NodeCountryResolver {

    private data class CountryEntry(
        val iso: String,
        val flag: String,
        val zh: String,
        val en: String,
        val keywords: List<String>,
    )

    private fun flagFromIso(iso: String): String {
        val sb = StringBuilder()
        for (ch in iso.uppercase()) {
            sb.appendCodePoint(0x1F1E6 + (ch.code - 'A'.code))
        }
        return sb.toString()
    }

    private val COUNTRIES: List<CountryEntry> = listOf(
        CountryEntry("HK", flagFromIso("HK"), "香港", "Hong Kong", listOf("香港", "港", "hong kong", "hongkong", "hk", "hkg")),
        CountryEntry("TW", flagFromIso("TW"), "台湾", "Taiwan", listOf("台湾", "台灣", "台北", "臺北", "台中", "臺中", "高雄", "新北", "tw", "twn", "taiwan")),
        CountryEntry("MO", flagFromIso("MO"), "澳门", "Macau", listOf("澳门", "澳門", "macau", "macao", "mo", "mac")),
        CountryEntry("JP", flagFromIso("JP"), "日本", "Japan", listOf("日本", "东京", "東京", "大阪", "京都", "埼玉", "千叶", "千葉", "福冈", "福岡", "jp", "jpn", "japan", "tokyo", "osaka")),
        CountryEntry("SG", flagFromIso("SG"), "新加坡", "Singapore", listOf("新加坡", "狮城", "獅城", "sg", "sgp", "singapore")),
        CountryEntry("US", flagFromIso("US"), "美国", "United States", listOf("美国", "美國", "美西", "美东", "美東", "硅谷", "聖何塞", "圣何塞", "洛杉矶", "洛杉磯", "西雅图", "紐約", "纽约", "芝加哥", "华盛顿", "usa", "us", "united states", "america", "los angeles", "san jose", "seattle", "new york", "california", "silicon valley")),
        CountryEntry("KR", flagFromIso("KR"), "韩国", "South Korea", listOf("韩国", "韓國", "首尔", "首爾", "kr", "kor", "korea", "seoul")),
        CountryEntry("GB", flagFromIso("GB"), "英国", "United Kingdom", listOf("英国", "英國", "伦敦", "倫敦", "gb", "gbr", "uk", "united kingdom", "london", "england")),
        CountryEntry("DE", flagFromIso("DE"), "德国", "Germany", listOf("德国", "德國", "法兰克福", "法蘭克福", "柏林", "慕尼黑", "de", "deu", "ger", "germany", "frankfurt", "berlin")),
        CountryEntry("FR", flagFromIso("FR"), "法国", "France", listOf("法国", "法國", "巴黎", "fr", "fra", "france", "paris")),
        CountryEntry("NL", flagFromIso("NL"), "荷兰", "Netherlands", listOf("荷兰", "荷蘭", "阿姆斯特丹", "nl", "nld", "netherlands", "holland", "amsterdam")),
        CountryEntry("CA", flagFromIso("CA"), "加拿大", "Canada", listOf("加拿大", "多伦多", "多倫多", "温哥华", "溫哥華", "蒙特利尔", "蒙特婁", "ca", "can", "canada", "toronto", "vancouver")),
        CountryEntry("AU", flagFromIso("AU"), "澳大利亚", "Australia", listOf("澳大利亚", "澳大利亞", "澳洲", "悉尼", "雪梨", "墨尔本", "au", "aus", "australia", "sydney", "melbourne")),
        CountryEntry("RU", flagFromIso("RU"), "俄罗斯", "Russia", listOf("俄罗斯", "俄羅斯", "莫斯科", "圣彼得堡", "ru", "rus", "russia", "moscow")),
        CountryEntry("IN", flagFromIso("IN"), "印度", "India", listOf("印度", "孟买", "孟買", "新德里", "in", "india", "mumbai")),
        CountryEntry("MY", flagFromIso("MY"), "马来西亚", "Malaysia", listOf("马来西亚", "馬來西亞", "吉隆坡", "my", "mys", "malaysia", "kuala lumpur")),
        CountryEntry("TH", flagFromIso("TH"), "泰国", "Thailand", listOf("泰国", "泰國", "曼谷", "th", "tha", "thailand", "bangkok")),
        CountryEntry("VN", flagFromIso("VN"), "越南", "Vietnam", listOf("越南", "河内", "河內", "胡志明", "vn", "vnm", "vietnam", "hanoi")),
        CountryEntry("PH", flagFromIso("PH"), "菲律宾", "Philippines", listOf("菲律宾", "菲律賓", "马尼拉", "馬尼拉", "ph", "phl", "philippines", "manila")),
        CountryEntry("TR", flagFromIso("TR"), "土耳其", "Turkey", listOf("土耳其", "伊斯坦布尔", "伊斯坦堡", "tr", "tur", "turkey", "turkiye", "istanbul")),
        CountryEntry("CH", flagFromIso("CH"), "瑞士", "Switzerland", listOf("瑞士", "苏黎世", "蘇黎世", "日内瓦", "ch", "che", "switzerland", "zurich")),
        CountryEntry("SE", flagFromIso("SE"), "瑞典", "Sweden", listOf("瑞典", "斯德哥尔摩", "斯德哥爾摩", "se", "swe", "sweden", "stockholm")),
        CountryEntry("IT", flagFromIso("IT"), "意大利", "Italy", listOf("意大利", "義大利", "米兰", "米蘭", "罗马", "羅馬", "it", "ita", "italy", "milan", "rome")),
        CountryEntry("ES", flagFromIso("ES"), "西班牙", "Spain", listOf("西班牙", "马德里", "馬德里", "巴塞罗那", "巴塞隆納", "es", "esp", "spain", "madrid", "barcelona")),
        CountryEntry("BR", flagFromIso("BR"), "巴西", "Brazil", listOf("巴西", "圣保罗", "聖保羅", "里约", "br", "bra", "brazil", "sao paulo")),
        CountryEntry("AR", flagFromIso("AR"), "阿根廷", "Argentina", listOf("阿根廷", "布宜诺斯艾利斯", "ar", "arg", "argentina", "buenos aires")),
        CountryEntry("AE", flagFromIso("AE"), "阿联酋", "United Arab Emirates", listOf("阿联酋", "阿聯酋", "迪拜", "杜拜", "阿布扎比", "ae", "are", "uae", "emirates", "dubai")),
        CountryEntry("CN", flagFromIso("CN"), "中国", "China", listOf("中国", "中國", "大陆", "大陸", "上海", "北京", "深圳", "广州", "广东", "浙江", "江苏", "山东", "cn", "chn", "china")),
        CountryEntry("NZ", flagFromIso("NZ"), "新西兰", "New Zealand", listOf("新西兰", "新西蘭", "紐西蘭", "奥克兰", "奧克蘭", "nz", "nzl", "new zealand")),
        CountryEntry("ID", flagFromIso("ID"), "印尼", "Indonesia", listOf("印尼", "印度尼西亚", "印度尼西亞", "雅加达", "雅加達", "id", "idn", "indonesia", "jakarta")),
        CountryEntry("PL", flagFromIso("PL"), "波兰", "Poland", listOf("波兰", "波蘭", "华沙", "華沙", "pl", "pol", "poland", "warsaw")),
        CountryEntry("FI", flagFromIso("FI"), "芬兰", "Finland", listOf("芬兰", "芬蘭", "赫尔辛基", "赫爾辛基", "fi", "fin", "finland", "helsinki")),
        CountryEntry("NO", flagFromIso("NO"), "挪威", "Norway", listOf("挪威", "奥斯陆", "奧斯陸", "oslo", "norway")),
        CountryEntry("DK", flagFromIso("DK"), "丹麦", "Denmark", listOf("丹麦", "丹麥", "哥本哈根", "denmark", "copenhagen")),
        CountryEntry("AT", flagFromIso("AT"), "奥地利", "Austria", listOf("奥地利", "奧地利", "维也纳", "維也納", "austria", "vienna")),
        CountryEntry("BE", flagFromIso("BE"), "比利时", "Belgium", listOf("比利时", "比利時", "布鲁塞尔", "belgium", "brussels")),
        CountryEntry("IE", flagFromIso("IE"), "爱尔兰", "Ireland", listOf("爱尔兰", "愛爾蘭", "都柏林", "ireland", "dublin")),
        CountryEntry("PT", flagFromIso("PT"), "葡萄牙", "Portugal", listOf("葡萄牙", "里斯本", "portugal", "lisbon")),
        CountryEntry("UA", flagFromIso("UA"), "乌克兰", "Ukraine", listOf("乌克兰", "烏克蘭", "基辅", "ukraine")),
        CountryEntry("IL", flagFromIso("IL"), "以色列", "Israel", listOf("以色列", "特拉维夫", "特拉維夫", "israel")),
        CountryEntry("ZA", flagFromIso("ZA"), "南非", "South Africa", listOf("南非", "约翰内斯堡", "約翰尼斯堡", "south africa")),
        CountryEntry("MX", flagFromIso("MX"), "墨西哥", "Mexico", listOf("墨西哥", "mexico")),
        CountryEntry("CL", flagFromIso("CL"), "智利", "Chile", listOf("智利", "santiago")),
        CountryEntry("KZ", flagFromIso("KZ"), "哈萨克斯坦", "Kazakhstan", listOf("哈萨克斯坦", "哈薩克", "阿拉木图", "阿拉木圖", "kazakhstan")),
    )

    /** Natural Taiwan Traditional Chinese display names keyed by ISO-3166 alpha-2. */
    private val TRADITIONAL_NAMES: Map<String, String> = mapOf(
        "HK" to "香港", "TW" to "台灣", "MO" to "澳門", "JP" to "日本",
        "SG" to "新加坡", "US" to "美國", "KR" to "韓國", "GB" to "英國",
        "DE" to "德國", "FR" to "法國", "NL" to "荷蘭", "CA" to "加拿大",
        "AU" to "澳洲", "RU" to "俄羅斯", "IN" to "印度", "MY" to "馬來西亞",
        "TH" to "泰國", "VN" to "越南", "PH" to "菲律賓", "TR" to "土耳其",
        "CH" to "瑞士", "SE" to "瑞典", "IT" to "義大利", "ES" to "西班牙",
        "BR" to "巴西", "AR" to "阿根廷", "AE" to "阿聯酋", "CN" to "中國",
        "NZ" to "紐西蘭", "ID" to "印尼", "PL" to "波蘭", "FI" to "芬蘭",
        "NO" to "挪威", "DK" to "丹麥", "AT" to "奧地利", "BE" to "比利時",
        "IE" to "愛爾蘭", "PT" to "葡萄牙", "UA" to "烏克蘭", "IL" to "以色列",
        "ZA" to "南非", "MX" to "墨西哥", "CL" to "智利", "KZ" to "哈薩克",
    )

    private fun localizedName(entry: CountryEntry, english: Boolean, traditional: Boolean): String = when {
        english -> entry.en
        traditional -> TRADITIONAL_NAMES[entry.iso] ?: entry.zh
        else -> entry.zh
    }

    /** Extracts a two-letter ISO country code from a regional-indicator flag emoji pair. */
    fun extractFlagIso(text: String): String? {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            if (cp in 0x1F1E6..0x1F1FF) {
                val nextIndex = i + Character.charCount(cp)
                if (nextIndex < text.length) {
                    val next = text.codePointAt(nextIndex)
                    if (next in 0x1F1E6..0x1F1FF) {
                        val first = 'A' + (cp - 0x1F1E6)
                        val second = 'A' + (next - 0x1F1E6)
                        return "" + first + second
                    }
                }
            }
            i += Character.charCount(cp)
        }
        return null
    }

    private val isoToEntry: Map<String, CountryEntry> = COUNTRIES.associateBy { it.iso }

    /** Returns (iso, flag, name) for the best country match in [text], or null. */
    fun identifyCountry(text: String?, english: Boolean, traditional: Boolean = false): Triple<String, String, String>? {
        if (text.isNullOrBlank()) return null
        val flagIso = extractFlagIso(text)
        if (flagIso != null) {
            val entry = isoToEntry[flagIso]
            if (entry != null) return Triple(entry.iso, entry.flag, localizedName(entry, english, traditional))
            // Valid ISO pair not in our table still formats its flag with ISO label.
            return Triple(flagIso, flagFromIso(flagIso), flagIso)
        }
        val lower = text.lowercase()
        // Exact short-code token match first (prevents 'in' matching 'india' or 'us' matching 'user').
        val tokens = lower.split(' ', '-', '_', '|', '/', ':', '(', ')', '[', ']', '【', '】', '·', '.').map { it.trim() }.filter { it.isNotEmpty() }
        for (entry in COUNTRIES) {
            val matchedToken = entry.keywords.any { kw ->
                kw.length <= 3 && kw.all { it in 'a'..'z' } && kw in tokens
            }
            if (matchedToken) {
                return Triple(entry.iso, entry.flag, localizedName(entry, english, traditional))
            }
        }
        for (entry in COUNTRIES) {
            for (kw in entry.keywords) {
                if (kw.length <= 3 && kw.all { it in 'a'..'z' }) continue
                if (lower.contains(kw)) {
                    return Triple(entry.iso, entry.flag, localizedName(entry, english, traditional))
                }
            }
        }
        return null
    }

    private fun labelFor(iso: String, flag: String, english: Boolean, traditional: Boolean = false): String {
        val entry = isoToEntry[iso]
        val name = if (entry != null) localizedName(entry, english, traditional) else iso
        return "$flag $name"
    }

    /**
     * Resolves the active proxy exit country label, following the 4-step priority:
     * 1. direct clash mode -> 直连 / Direct
     * 2. running & groups -> first selectable group, recursively expanding selected child groups (cycle-safe)
     * 3. running & proxy exit region available -> connectivityResult proxy region
     * 4. VPN disconnected -> shared.lastSelectedNodes saved node names
     * Fallback -> "—"
     */
    fun resolveCountryLabel(
        clashMode: String,
        running: Boolean,
        groups: List<OutboundGroupSnapshot>,
        proxyRegionIpv4: String?,
        proxyRegionIpv6: String?,
        lastSelectedNodes: Map<String, String>,
        english: Boolean,
        traditional: Boolean = false,
    ): String {
        if (clashMode.equals("direct", ignoreCase = true)) {
            return when {
                english -> "Direct"
                traditional -> "直連"
                else -> "直连"
            }
        }
        if (running && groups.isNotEmpty()) {
            val nodeTag = resolveActiveNodeTag(groups)
            val match = identifyCountry(nodeTag, english, traditional)
            if (match != null) {
                return labelFor(match.first, match.second, english, traditional)
            }
            val region = proxyRegionIpv4?.takeIf { it.isNotBlank() } ?: proxyRegionIpv6
            val fromRegion = identifyCountry(region, english, traditional)
            if (fromRegion != null) {
                return labelFor(fromRegion.first, fromRegion.second, english, traditional)
            }
            return "—"
        }
        val fromLast = lastSelectedNodes.values.firstNotNullOfOrNull { value ->
            identifyCountry(value, english, traditional)
        }
        if (fromLast != null) {
            return labelFor(fromLast.first, fromLast.second, english, traditional)
        }
        return "—"
    }

    /** Finds the active leaf node tag starting from the first selectable group. */
    fun resolveActiveNodeTag(groups: List<OutboundGroupSnapshot>): String? {
        val byTag = groups.associateBy { it.tag }
        val root = groups.firstOrNull { it.selectable } ?: groups.firstOrNull() ?: return null
        val visited = HashSet<String>()
        var current: OutboundGroupSnapshot? = root
        while (current != null) {
            if (!visited.add(current.tag)) return null
            val sel = current.selected
            if (sel.isBlank()) return null
            val childGroup = byTag[sel]
            if (childGroup != null && childGroup.selectable) {
                current = childGroup
            } else {
                return sel
            }
        }
        return null
    }
}
