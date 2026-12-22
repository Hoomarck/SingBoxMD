package io.github.hoomarck.singboxmd.coreconfig

import kotlinx.serialization.json.JsonObject
import java.math.BigDecimal
import java.util.Locale

/**
 * Kernel-version-aware compatibility migration.
 *
 * 1.12-1.14 behavior is ported from Windows RuntimeConfigBuilder. Windows uses
 * executable probes where older and newer kernels coexist; Android receives a
 * semantic kernelVersion and applies the same thresholds deterministically.
 * 1.15 forward migrations are strictly gated by kernelVersion >= 1.15.0.
 */
object KernelCompatMigrator {
    private val LEGACY_INBOUND_FIELDS = listOf(
        "sniff",
        "sniff_override_destination",
        "sniff_timeout",
        "domain_strategy",
        "udp_disable_domain_unmapping",
    )

    private val LEGACY_114_DNS_KEYS = setOf("server", "action", "invert")
    private val NO_DOMAIN_RESOLVER_TYPES = setOf("fakeip", "predefined")
    // Explicit Unicode classes have identical semantics on the JVM and Android ICU.
    private const val UNICODE_SPACE = """[\s\p{Z}]"""
    private const val UNICODE_DIGIT = """[\d\p{Nd}]"""
    private val WINDOW_UNIT = Regex(
        """^${UNICODE_SPACE}*(${UNICODE_DIGIT}+(?:\.${UNICODE_DIGIT}+)?)${UNICODE_SPACE}*([KMGTPE]?i?B)?${UNICODE_SPACE}*$""",
    )

    @JvmStatic
    fun migrate(root: JsonObject, kernelVersion: KernelVersion): ConfigTransformResult {
        val tree = root.toJValue() as JObject
        val notes = mutableListOf<String>()
        apply(tree, kernelVersion, notes)
        return ConfigTransformResult(tree.toJsonElement() as JsonObject, notes.toList())
    }

    internal fun apply(root: JObject, version: KernelVersion, notes: MutableList<String>) {
        migrateLegacyDnsServers(root, version, notes)
        migrateOutboundDnsRules(root, version, notes)
        stripLegacyInboundFields(root, version, notes)
        migrateLegacy114Fields(root, version, notes)
        ensureModernDns(root, version, notes)
        applyForward115(root, version, notes)
    }

    // ---------------------------------------------------------------------
    // 1.14: legacy DNS servers -> typed servers
    // ---------------------------------------------------------------------
    private fun migrateLegacyDnsServers(root: JObject, version: KernelVersion, notes: MutableList<String>) {
        val dns = root.objectAt("dns") ?: return
        val servers = dns.arrayAt("servers") ?: return
        if (servers.items.isEmpty()) return
        val hasLegacy = servers.items.any { node ->
            (node is JString && node.value.isNotBlank()) ||
                (node is JObject && node["type"].isAbsentOrNull() && node.stringAt("address") != null)
        }
        if (!hasLegacy || !version.atLeast(1, 14)) return

        val tagOf = LinkedHashMap<String, String>()
        val rejectTags = LinkedHashSet<String>()
        val migrated = JArray()
        var auto = 0

        for (node in servers.items) {
            if (node is JString && node.value.isNotBlank()) {
                auto++
                val text = node.value
                val tag = if (text.equals("local", ignoreCase = true)) "local" else "dns-$auto"
                tagOf[text] = tag
                if (text.startsWith("rcode://", ignoreCase = true)) {
                    rejectTags.add(tag)
                    continue
                }
                migrated.items.add(buildDnsServer(text, tag))
                continue
            }
            if (node !is JObject) continue

            if (!node["type"].isAbsentOrNull()) {
                migrated.items.add(node.deepCopy())
                continue
            }
            val address = node.stringAt("address")
            if (address == null || address.isBlank()) {
                migrated.items.add(node.deepCopy())
                continue
            }

            auto++
            val oldTag = node.stringAt("tag")?.takeIf { it.isNotBlank() }
            val newTag = oldTag ?: "dns-$auto"
            tagOf[address] = newTag
            if (oldTag != null) tagOf[oldTag] = newTag

            if (address.startsWith("rcode://", ignoreCase = true)) {
                rejectTags.add(newTag)
                continue
            }

            val built = buildDnsServer(address, newTag)
            node.stringAt("detour")?.let { built["detour"] = JString(it) }
            node.stringAt("strategy")?.let { built["strategy"] = JString(it) }
            node.stringAt("address_resolver")?.let { built["domain_resolver"] = JString(it) }
            migrated.items.add(built)
        }

        if (migrated.items.isEmpty()) {
            migrated.items.add(JObject().apply {
                this["type"] = JString("local")
                this["tag"] = JString("local")
            })
            tagOf["local"] = "local"
        }
        dns["servers"] = migrated

        val rules = dns.arrayAt("rules") ?: return
        for (rule in rules.items) {
            if (rule !is JObject) continue
            val reference = rule.stringAt("server") ?: continue
            val mapped = tagOf[reference] ?: continue
            if (mapped in rejectTags) {
                rule.remove("server")
                rule["action"] = JString("reject")
            } else {
                rule["server"] = JString(mapped)
            }
        }
        notes.add("已把 ${migrated.items.size} 个旧版 DNS 服务器迁移为 sing-box 1.12+ 新格式")
    }

    private fun buildDnsServer(address: String, tag: String): JObject {
        val server = JObject()
        server["tag"] = JString(tag)
        var scheme: String? = null
        var rest = address
        val schemeIndex = address.indexOf("://")
        if (schemeIndex > 0) {
            scheme = address.substring(0, schemeIndex).lowercase(Locale.ROOT)
            rest = address.substring(schemeIndex + 3)
        }

        if (scheme == null) {
            if (address.equals("local", ignoreCase = true)) {
                server["type"] = JString("local")
                return server
            }
            server["type"] = JString("udp")
            splitHostPort(address, server)
            return server
        }

        when (scheme) {
            "https", "h3" -> {
                server["type"] = JString(if (scheme == "h3") "http3" else "https")
                val slash = rest.indexOf('/')
                val hostPart = if (slash >= 0) rest.substring(0, slash) else rest
                if (slash >= 0) server["path"] = JString(rest.substring(slash))
                splitHostPort(hostPart, server)
            }

            "dhcp" -> {
                server["type"] = JString("dhcp")
                if (rest.isNotBlank() && !rest.equals("auto", ignoreCase = true)) {
                    server["server"] = JString(rest)
                }
            }

            "fakeip" -> server["type"] = JString("fakeip")
            "tls", "quic", "tcp", "udp" -> {
                server["type"] = JString(scheme)
                splitHostPort(rest, server)
            }

            else -> {
                // Unknown protocols degrade to UDP, matching Windows.
                server["type"] = JString("udp")
                splitHostPort(rest, server)
            }
        }
        return server
    }

    private fun splitHostPort(value: String, target: JObject) {
        val text = value.trim()
        if (text.startsWith('[')) {
            val end = text.indexOf(']')
            if (end > 0) {
                target["server"] = JString(text.substring(1, end))
                val tail = text.substring(end + 1)
                if (tail.startsWith(':')) {
                    tail.substring(1).toIntOrNull()?.let { target["server_port"] = JNumber(it.toString()) }
                }
                return
            }
        }
        if (text.count { it == ':' } > 1) {
            target["server"] = JString(text)
            return
        }
        val colon = text.lastIndexOf(':')
        if (colon > 0) {
            val port = text.substring(colon + 1).toIntOrNull()
            if (port != null) {
                target["server"] = JString(text.substring(0, colon))
                target["server_port"] = JNumber(port.toString())
                return
            }
        }
        target["server"] = JString(text)
    }

    // ---------------------------------------------------------------------
    // 1.14: DNS rule outbound condition -> domain_resolver
    // ---------------------------------------------------------------------
    private fun migrateOutboundDnsRules(root: JObject, version: KernelVersion, notes: MutableList<String>) {
        val dns = root.objectAt("dns") ?: return
        val rules = dns.arrayAt("rules") ?: return
        val hasOutboundArray = rules.items.any { rule -> rule is JObject && rule["outbound"] is JArray }
        if (!hasOutboundArray || !version.atLeast(1, 14)) return

        val route = root.getOrCreateObject("route")
        val outbounds = root.arrayAt("outbounds")
        val kept = JArray()
        var moved = 0

        for (original in rules.items) {
            if (original !is JObject) continue
            val targets = original.arrayAt("outbound")
            if (targets == null) {
                kept.items.add(original.deepCopy())
                continue
            }

            val rule = original.deepCopy() as JObject
            val targetArray = rule.remove("outbound") as JArray
            val resolver = rule.stringAt("server")
            moved++

            if (!resolver.isNullOrBlank()) {
                for (item in targetArray.items) {
                    val tag = (item as? JString)?.value
                    if (tag.isNullOrEmpty()) continue
                    if (tag.equals("any", ignoreCase = true)) {
                        if (route["default_domain_resolver"].isAbsentOrNull()) {
                            route["default_domain_resolver"] = JString(resolver)
                        }
                        continue
                    }
                    val target = outbounds?.items?.filterIsInstance<JObject>()?.firstOrNull { it.stringAt("tag") == tag }
                    if (target != null && target["domain_resolver"].isAbsentOrNull()) {
                        target["domain_resolver"] = JString(resolver)
                    }
                }
            }

            val hasMatcher = rule.entries.keys.any { it !in LEGACY_114_DNS_KEYS }
            if (hasMatcher) kept.items.add(rule)
        }

        dns["rules"] = kept
        notes.add("已把 $moved 条 DNS 规则的 outbound 条件迁移为 domain_resolver")
    }

    // ---------------------------------------------------------------------
    // 1.13 inbound legacy fields
    // ---------------------------------------------------------------------
    private fun stripLegacyInboundFields(root: JObject, version: KernelVersion, notes: MutableList<String>) {
        val inbounds = root.arrayAt("inbounds") ?: return
        val hasLegacy = inbounds.items.any { inbound ->
            inbound is JObject && LEGACY_INBOUND_FIELDS.any { inbound.containsKey(it) }
        }
        if (!hasLegacy || !version.atLeast(1, 13)) return
        var stripped = 0
        for (inbound in inbounds.items) {
            if (inbound !is JObject) continue
            for (field in LEGACY_INBOUND_FIELDS) {
                if (inbound.remove(field) != null) stripped++
            }
        }
        if (stripped > 0) {
            notes.add("已移除 $stripped 个入站旧字段（sniff / domain_strategy），改由 route.rules 的 sniff 动作接管")
        }
    }

    // ---------------------------------------------------------------------
    // 1.14 deprecated cache flags
    // ---------------------------------------------------------------------
    private fun migrateLegacy114Fields(root: JObject, version: KernelVersion, notes: MutableList<String>) {
        val dns = root.objectAt("dns")
        val experimental = root.objectAt("experimental")
        val cache = experimental?.objectAt("cache_file")
        val hasIndependentCache = dns?.containsKey("independent_cache") == true
        val hasStoreRdrc = cache?.containsKey("store_rdrc") == true
        if (!hasIndependentCache && !hasStoreRdrc) return
        if (!version.atLeast(1, 14)) return

        if (dns != null && dns.remove("independent_cache") != null) {
            notes.add("已移除废弃字段 dns.independent_cache（sing-box 1.14+）")
        }
        if (cache != null && cache.containsKey("store_rdrc")) {
            val hadRdrc = cache.boolAt("store_rdrc") == true
            cache.remove("store_rdrc")
            if (hadRdrc && cache["store_dns"].isAbsentOrNull()) {
                cache["store_dns"] = JBool(true)
                notes.add("已将废弃字段 cache_file.store_rdrc 迁移为 store_dns（sing-box 1.14+）")
            } else {
                notes.add("已移除废弃字段 cache_file.store_rdrc（sing-box 1.14+）")
            }
        }
    }

    // ---------------------------------------------------------------------
    // >= 1.12 modern DNS completion
    // ---------------------------------------------------------------------
    private fun ensureModernDns(root: JObject, version: KernelVersion, notes: MutableList<String>) {
        if (!version.atLeast(1, 12)) return
        val route = root.getOrCreateObject("route")
        if (route["default_domain_resolver"].isAbsentOrNull()) {
            val tag = pickResolverTag(root)
            if (tag != null) {
                route["default_domain_resolver"] = JString(tag)
                notes.add("已补 route.default_domain_resolver = $tag（sing-box 1.14 起必需）")
            }
        }
        ensureDnsDetourResolvers(root, notes)
    }

    private fun pickResolverTag(root: JObject): String? {
        val servers = root.objectAt("dns")?.arrayAt("servers") ?: return null
        val candidates = servers.items.filterIsInstance<JObject>().mapNotNull { server ->
            val tag = server.stringAt("tag")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val type = server.stringAt("type")
            if (type == "fakeip" || type == "predefined") null else tag
        }
        if (candidates.isEmpty()) return null
        return candidates.firstOrNull { it.equals("local", ignoreCase = true) }
            ?: candidates.firstOrNull { it.equals("direct", ignoreCase = true) }
            ?: candidates.first()
    }

    private fun pickBootstrapResolverTag(servers: JArray): String? {
        for (node in servers.items) {
            if (node !is JObject) continue
            val tag = node.stringAt("tag")?.takeIf { it.isNotEmpty() } ?: continue
            if (node.stringAt("detour") != null) continue
            val type = node.stringAt("type")
            if (type == "fakeip" || type == "predefined") continue
            return tag
        }
        return null
    }

    private fun ensureDnsDetourResolvers(root: JObject, notes: MutableList<String>) {
        val servers = root.objectAt("dns")?.arrayAt("servers") ?: return
        val outbounds = root.arrayAt("outbounds") ?: return
        val detourTags = LinkedHashSet<String>()
        for (server in servers.items) {
            if (server is JObject) server.stringAt("detour")?.takeIf { it.isNotEmpty() }?.let { detourTags.add(it) }
        }
        if (detourTags.isEmpty()) return

        val pending = mutableListOf<JObject>()
        for (detourTag in detourTags) {
            val target = outbounds.items.filterIsInstance<JObject>().firstOrNull { it.stringAt("tag") == detourTag }
                ?: continue
            if (!target.stringAt("type").equals("direct", ignoreCase = true)) continue
            if (!target["domain_resolver"].isAbsentOrNull()) continue
            pending.add(target)
        }
        if (pending.isEmpty()) return

        var bootstrap = pickBootstrapResolverTag(servers)
        if (bootstrap == null) {
            bootstrap = "dns-bootstrap"
            servers.items.add(JObject().apply {
                this["type"] = JString("local")
                this["tag"] = JString(bootstrap)
            })
        }
        for (target in pending) target["domain_resolver"] = JString(bootstrap)
        notes.add("已为 ${pending.size} 个 direct 出口补 domain_resolver = $bootstrap（1.14 起 DNS detour 必须有解析器）")
    }

    // ---------------------------------------------------------------------
    // >= 1.15.0 forward migrations (never run on 1.14.x)
    // ---------------------------------------------------------------------
    private fun applyForward115(root: JObject, version: KernelVersion, notes: MutableList<String>) {
        if (!version.atLeast(1, 15, 0)) return

        // 1) Residual TUN stack. Android's canonical rewrite also omits it at every version.
        root.arrayAt("inbounds")?.items?.filterIsInstance<JObject>()?.forEach { inbound ->
            if (inbound.stringAt("type").equals("tun", ignoreCase = true) && inbound.remove("stack") != null) {
                notes.add("已清理 tun.stack（sing-box 1.15+）")
            }
        }

        // 2) TLS fragmentation and route-options fields anywhere in the tree.
        migrateTlsFragmentation(root, notes)

        // 3) NaiveProxy receive windows.
        val outbounds = root.arrayAt("outbounds") ?: return
        for (node in outbounds.items) {
            if (node !is JObject || !node.stringAt("type").equals("naive", ignoreCase = true)) continue
            if (node.boolAt("quic") == true) {
                if (node.containsKey("quic_session_receive_window")) {
                    val value = node.remove("quic_session_receive_window")!!
                    node["connection_receive_window"] = value
                    notes.add("已将 naive.quic_session_receive_window 重命名为 connection_receive_window（sing-box 1.15+）")
                }
            } else if (node.containsKey("stream_receive_window")) {
                val value = node["stream_receive_window"]!!
                node["connection_receive_window"] = value.deepCopy()
                node["stream_receive_window"] = halveMemoryValue(value)
                notes.add("已为 naive HTTP/2 补 connection_receive_window 并将 stream_receive_window 减半（sing-box 1.15+）")
            }
        }
    }

    private fun migrateTlsFragmentation(node: JValue, notes: MutableList<String>) {
        when (node) {
            is JObject -> {
                node.objectAt("tls")?.let { tls ->
                    if (tls.boolAt("record_fragment") == true) {
                        tls["fragment"] = JString("record")
                        tls.remove("record_fragment")
                        notes.add("已将 tls.record_fragment=true 迁移为 tls.fragment=\"record\"（sing-box 1.15+）")
                    } else if (tls.boolAt("fragment") == true) {
                        tls["fragment"] = JString("segment")
                        notes.add("已将 tls.fragment=true 迁移为 tls.fragment=\"segment\"（sing-box 1.15+）")
                    }
                }
                if (node.stringAt("action") == "route-options") {
                    if (node.boolAt("tls_record_fragment") == true) {
                        node["tls_fragment"] = JString("record")
                        node.remove("tls_record_fragment")
                        notes.add("已将 route-options.tls_record_fragment=true 迁移为 tls_fragment=\"record\"（sing-box 1.15+）")
                    } else if (node.boolAt("tls_fragment") == true) {
                        node["tls_fragment"] = JString("segment")
                        notes.add("已将 route-options.tls_fragment=true 迁移为 tls_fragment=\"segment\"（sing-box 1.15+）")
                    }
                }
                for (value in node.entries.values.toList()) migrateTlsFragmentation(value, notes)
            }

            is JArray -> for (item in node.items) migrateTlsFragmentation(item, notes)
            else -> Unit
        }
    }

    private fun halveMemoryValue(value: JValue): JValue {
        val divisor = BigDecimal("2")
        return when (value) {
            is JNumber -> {
                val halved = BigDecimal(value.raw).divide(divisor).stripTrailingZeros().toPlainString()
                JNumber(halved)
            }

            is JString -> {
                val match = WINDOW_UNIT.matchEntire(value.value)
                    ?: throw ConfigSyntaxException("无法将 stream_receive_window 减半：${value.value}")
                val halved = BigDecimal(toAsciiDigits(match.groupValues[1]))
                    .divide(divisor)
                    .stripTrailingZeros()
                    .toPlainString()
                JString(halved + match.groupValues[2])
            }

            else -> throw ConfigSyntaxException("无法将 stream_receive_window 减半：$value")
        }
    }

    /** BigDecimal only parses ASCII digits; normalize any \p{Nd} match first. */
    private fun toAsciiDigits(value: String): String = buildString(value.length) {
        for (ch in value) {
            val digit = Character.digit(ch, 10)
            append(if (digit in 0..9) ('0' + digit) else ch)
        }
    }
}
