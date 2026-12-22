package io.github.hoomarck.singboxmd.coreconfig

import kotlinx.serialization.json.JsonObject
import java.util.Locale

/**
 * Group-placeholder expansion, dangling-reference cleanup and panel ordering.
 * Ported from Windows RuntimeConfigBuilder (ExpandPlaceholders,
 * PruneDanglingOutbounds, ApplyOutboundOrder).
 */
object PlaceholderExpander {
    private val GROUP_TYPES = setOf("selector", "urltest")
    private val NON_NODE_TYPES = setOf("selector", "urltest", "direct", "block", "dns")
    private val LOCAL_SERVER_NAMES = setOf("127.0.0.1", "localhost", "::1")
    private val INFO_NODE_PATTERN = Regex("剩余流量|距离下次重置|套餐到期|到期时间|官网|更新订阅")
    private val MULTIPLIER_PATTERN = Regex("倍率")
    private val REGION_PLACEHOLDER_PATTERN = Regex("""^__REGION:([a-z]{2})__$""")
    // .NET \b treats Unicode letters/marks/digits/connector punctuation as word characters.
    // JVM's default \b is ASCII-only, which would wrongly match "线路HK01". Express the
    // boundary explicitly with the .NET \w categories around the ASCII region codes.
    private const val DOTNET_WORD_CHAR = """[\p{L}\p{Mn}\p{Nd}\p{Pc}]"""
    private fun codeWord(codes: String): String = """(?<!$DOTNET_WORD_CHAR)(?:$codes)(?!$DOTNET_WORD_CHAR)"""

    private val REGION_PATTERNS = mapOf(
        "hk" to Regex("""香港|Hong[\s\p{Z}]*Kong|${codeWord("HK|HKG")}""", RegexOption.IGNORE_CASE),
        "jp" to Regex("""日本|东京|大阪|Tokyo|Osaka|${codeWord("JP|JPN")}""", RegexOption.IGNORE_CASE),
        "sg" to Regex("""新加坡|狮城|Singapore|${codeWord("SG|SGP")}""", RegexOption.IGNORE_CASE),
        "us" to Regex(
            """美国|洛杉矶|凤凰城|堪萨斯|西雅图|圣何塞|达拉斯|纽约|Los[\s\p{Z}]*Angeles|Phoenix|Kansas|${codeWord("US|USA")}""",
            RegexOption.IGNORE_CASE,
        ),
        "kr" to Regex("""韩国|首尔|Korea|${codeWord("KR|KOR")}""", RegexOption.IGNORE_CASE),
        "tw" to Regex("""台湾|台灣|台北|Taipei|${codeWord("TW|TWN")}""", RegexOption.IGNORE_CASE),
    )

    /** Expands placeholders (including __FAKEIP__) and prunes dangling groups. */
    @JvmStatic
    fun expand(root: JsonObject): ConfigTransformResult {
        val tree = root.toJValue() as JObject
        val notes = mutableListOf<String>()
        applyExpansion(tree, notes)
        return ConfigTransformResult(tree.toJsonElement() as JsonObject, notes.toList())
    }

    /** Applies only the x_outbound_order stable sort and removes the marker key. */
    @JvmStatic
    fun applyOutboundOrder(root: JsonObject): ConfigTransformResult {
        val tree = root.toJValue() as JObject
        val notes = mutableListOf<String>()
        applyOutboundOrderInPlace(tree, notes)
        return ConfigTransformResult(tree.toJsonElement() as JsonObject, notes.toList())
    }

    /** Windows order: expand + prune first, then x_outbound_order. */
    @JvmStatic
    fun process(root: JsonObject): ConfigTransformResult {
        val tree = root.toJValue() as JObject
        val notes = mutableListOf<String>()
        applyExpansion(tree, notes)
        applyOutboundOrderInPlace(tree, notes)
        return ConfigTransformResult(tree.toJsonElement() as JsonObject, notes.toList())
    }

    internal fun applyExpansion(root: JObject, notes: MutableList<String>) {
        val fakeIpReplaced = expandDnsFakeIp(root, notes)
        val outbounds = root.arrayAt("outbounds")
        if (outbounds == null || outbounds.items.isEmpty()) return

        val nodes = collectNodeTags(outbounds)
        val autoNodes = nodes.filter { !MULTIPLIER_PATTERN.containsMatchIn(it) }
        var replaced = 0

        for (node in outbounds.items) {
            if (node !is JObject) continue
            val type = node.stringAt("type")?.lowercase(Locale.ROOT) ?: continue
            if (type !in GROUP_TYPES) continue
            val refs = node.arrayAt("outbounds") ?: continue
            val containsPlaceholder = refs.items.any { it is JString && it.value.startsWith("__") }
            if (!containsPlaceholder) continue

            val tag = node.stringAt("tag") ?: "(无 tag)"
            val expanded = JArray()
            for (item in refs.items) {
                if (item !is JString) {
                    expanded.items.add(item.deepCopy())
                    continue
                }
                val text = item.value
                if (!text.startsWith("__")) {
                    expanded.items.add(JString(text))
                    continue
                }
                val resolved = resolvePlaceholder(text, nodes, autoNodes)
                    ?: throw ConfigSyntaxException("拓展配置里的占位符无法识别：$text（出站：$tag）")
                for (nodeTag in resolved) expanded.items.add(JString(nodeTag))
                replaced++
            }
            node["outbounds"] = expanded
        }

        if (replaced == 0 && !fakeIpReplaced) return
        notes.add("已展开全局拓展占位符（替换 $replaced 处，节点池 ${nodes.size} 个）")
        pruneDanglingOutbounds(root, outbounds, notes)
    }

    private fun expandDnsFakeIp(root: JObject, notes: MutableList<String>): Boolean {
        val dns = root.objectAt("dns") ?: return false
        val rules = dns.arrayAt("rules") ?: return false
        val pending = rules.items.filterIsInstance<JObject>().filter { it.stringAt("server") == "__FAKEIP__" }
        if (pending.isEmpty()) return false

        var servers = dns.arrayAt("servers")
        var fakeIpTag: String? = null
        if (servers != null) {
            for (node in servers.items) {
                if (node !is JObject || !node.stringAt("type").equals("fakeip", ignoreCase = true)) continue
                val candidate = node.stringAt("tag")
                if (!candidate.isNullOrEmpty()) {
                    fakeIpTag = candidate
                    break
                }
            }
        }

        if (fakeIpTag.isNullOrEmpty()) {
            fakeIpTag = "fakeip-mixin"
            if (servers == null) servers = dns.getOrCreateArray("servers")
            servers.items.add(JObject().apply {
                this["type"] = JString("fakeip")
                this["tag"] = JString(fakeIpTag)
                this["inet4_range"] = JString("198.18.0.0/15")
            })
            notes.add("DNS 没有 fakeip 服务器，已注入 fakeip-mixin（198.18.0.0/15）")
        } else {
            notes.add("DNS 占位符 __FAKEIP__ 复用现有 fakeip 服务器：$fakeIpTag")
        }

        for (rule in pending) rule["server"] = JString(fakeIpTag)
        return true
    }

    private fun collectNodeTags(outbounds: JArray): List<String> {
        val tags = ArrayList<String>()
        for (node in outbounds.items) {
            if (node !is JObject) continue
            val tag = node.stringAt("tag")
            val type = node.stringAt("type")
            if (tag.isNullOrEmpty() || type.isNullOrEmpty()) continue
            if (type.lowercase(Locale.ROOT) in NON_NODE_TYPES) continue
            if (INFO_NODE_PATTERN.containsMatchIn(tag)) continue
            val server = node.stringAt("server")
            if (server != null && server.lowercase(Locale.ROOT) in LOCAL_SERVER_NAMES) continue
            tags.add(tag)
        }
        return tags
    }

    private fun resolvePlaceholder(text: String, all: List<String>, auto: List<String>): List<String>? {
        if (text == "__ALL__") return all
        if (text == "__AUTO__") return auto
        val match = REGION_PLACEHOLDER_PATTERN.matchEntire(text) ?: return null
        val pattern = REGION_PATTERNS[match.groupValues[1]] ?: return null
        return all.filter { pattern.containsMatchIn(it) }
    }

    private fun pruneDanglingOutbounds(root: JObject, outbounds: JArray, notes: MutableList<String>) {
        val removedGroups = mutableListOf<String>()
        val droppedRefs = LinkedHashSet<String>()

        while (true) {
            val existing = outbounds.items.filterIsInstance<JObject>()
                .mapNotNull { it.stringAt("tag")?.takeIf { tag -> tag.isNotEmpty() } }
                .toHashSet()
            var changed = false

            for (index in outbounds.items.indices.reversed()) {
                val group = outbounds.items[index] as? JObject ?: continue
                val type = group.stringAt("type")?.lowercase(Locale.ROOT) ?: continue
                if (type !in GROUP_TYPES) continue
                val refs = group.arrayAt("outbounds") ?: continue

                if (refs.items.isEmpty()) {
                    removedGroups.add(group.stringAt("tag") ?: "(无 tag)")
                    outbounds.items.removeAt(index)
                    changed = true
                    continue
                }

                for (refIndex in refs.items.indices.reversed()) {
                    val refTag = (refs.items[refIndex] as? JString)?.value ?: continue
                    if (refTag in existing) continue
                    refs.items.removeAt(refIndex)
                    droppedRefs.add(refTag)
                    changed = true
                }

                val groupTag = group.stringAt("tag")
                val defaultTag = group.stringAt("default")
                if (defaultTag != null && defaultTag !in existing && refs.items.isNotEmpty()) {
                    val fallback = (refs.items[0] as? JString)?.value
                    if (fallback != null) {
                        group["default"] = JString(fallback)
                        notes.add("$groupTag 的默认出口 $defaultTag 不存在，已改为 $fallback")
                    }
                }
            }
            if (!changed) break
        }

        if (removedGroups.isNotEmpty()) {
            notes.add("已移除空出站组：" + removedGroups.distinct().joinToString("、"))
        }
        if (droppedRefs.isNotEmpty()) {
            notes.add("[警告] 以下出站引用在本次订阅中不存在，已摘除：" + droppedRefs.joinToString("、"))
        }
        if (removedGroups.isEmpty() && droppedRefs.isEmpty()) return

        val route = root.objectAt("route") ?: return
        val remaining = outbounds.items.filterIsInstance<JObject>()
            .mapNotNull { it.stringAt("tag")?.takeIf { tag -> tag.isNotEmpty() } }
            .toHashSet()

        val finalTag = route.stringAt("final")
        if (!finalTag.isNullOrEmpty() && finalTag !in remaining) {
            val fallback = findFirstOutboundTag(outbounds, "selector")
                ?: findFirstOutboundTag(outbounds, "direct")
            if (!fallback.isNullOrEmpty()) {
                route["final"] = JString(fallback)
                notes.add("route.final 原指向已不存在的 $finalTag，已改为 $fallback")
            }
        }

        val rules = route.arrayAt("rules") ?: return
        val newFinal = route.stringAt("final")
        for (rule in rules.items) {
            if (rule !is JObject) continue
            val outboundTag = rule.stringAt("outbound") ?: continue
            if (outboundTag in remaining || newFinal.isNullOrEmpty()) continue
            rule["outbound"] = JString(newFinal)
            notes.add("[警告] 规则出口 $outboundTag 不存在，已改为 $newFinal")
        }
    }

    private fun findFirstOutboundTag(outbounds: JArray, type: String): String? {
        for (node in outbounds.items) {
            if (node !is JObject) continue
            if (!node.stringAt("type").equals(type, ignoreCase = true)) continue
            val tag = node.stringAt("tag")
            if (!tag.isNullOrEmpty()) return tag
        }
        return null
    }

    internal fun applyOutboundOrderInPlace(root: JObject, notes: MutableList<String>) {
        val order = root["x_outbound_order"] as? JArray ?: return
        root.remove("x_outbound_order")
        val outbounds = root.arrayAt("outbounds")
        if (outbounds == null || outbounds.items.isEmpty()) return

        val rank = LinkedHashMap<String, Int>()
        for (node in order.items) {
            if (node is JString && node.value.isNotEmpty() && node.value !in rank) {
                rank[node.value] = rank.size
            }
        }
        if (rank.isEmpty()) return

        val indexed = outbounds.items.withIndex().toList()
        val sorted = indexed.sortedWith(
            compareBy<IndexedValue<JValue>> { item ->
                val tag = (item.value as? JObject)?.stringAt("tag")
                if (tag != null && tag in rank) rank.getValue(tag) else Int.MAX_VALUE
            }.thenBy { it.index },
        )
        var moved = 0
        for (index in sorted.indices) {
            if (sorted[index].value !== indexed[index].value) moved++
        }
        val known = indexed.count { item -> (item.value as? JObject)?.stringAt("tag")?.let { it in rank } == true }

        outbounds.items.clear()
        sorted.forEach { outbounds.items.add(it.value) }
        notes.add("已按 x_outbound_order 重排出站（命中 $known/${rank.size} 个，实际位移 $moved 项）")
    }
}
