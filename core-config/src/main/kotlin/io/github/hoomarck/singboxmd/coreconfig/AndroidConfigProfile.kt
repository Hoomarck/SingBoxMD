package io.github.hoomarck.singboxmd.coreconfig

import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale

/**
 * Android-specific runtime profile rules layered on the shared Windows pipeline.
 *
 * TUN emits the configured stack only for sing-box < 1.15, never emits
 * interface_name, mixed is opt-in, clash_api keeps only default_mode semantics
 * without injecting external_controller, cache.db is absolute, and managed rule
 * sets transparently prefer an active .srs file.
 */
internal object AndroidConfigProfile {
    const val TUN_TAG: String = "tun-in"
    const val DEFAULT_MIXED_PORT: Int = 7890
    const val RUNTIME_CONFIG_FILE_NAME: String = "running_config.json"
    private const val DEFAULT_TUN_MTU = 9000

    data class ClashApiState(
        val defaultMode: String,
        val externalController: String?,
        val secret: String?,
    )

    internal fun normalizeFilesystemPath(path: Path): String =
        path.toAbsolutePath().normalize().toString().replace('\\', '/')

    internal fun ensureRouteBase(root: JObject, notes: MutableList<String>) {
        val route = root.getOrCreateObject("route")
        if (route.boolAt("auto_detect_interface") != true) {
            route["auto_detect_interface"] = JBool(true)
            notes.add("route.auto_detect_interface 已设为 true")
        }
    }

    internal fun applyTun(root: JObject, options: RuntimeConfigOptions, notes: MutableList<String>) {
        // Android has no functional non-TUN runtime mode: the VPN service and
        // activity IPC only work when sing-box opens a tun-in inbound. Ignore
        // the Windows-side IsTunEnabled flag and always own the inbound here.
        val inbounds = root.getOrCreateArray("inbounds")
        val removedTags = mutableListOf<String>()
        var firstIndex = -1
        for (index in inbounds.items.indices.reversed()) {
            val node = inbounds.items[index]
            if (node !is JObject || !node.stringAt("type").equals("tun", ignoreCase = true)) continue
            removedTags.add(node.stringAt("tag")?.takeIf { it.isNotEmpty() } ?: "")
            inbounds.items.removeAt(index)
            firstIndex = index
        }
        val insertAt = if (firstIndex < 0) inbounds.items.size else firstIndex
        inbounds.items.add(insertAt, createTunInbound(options))
        rewriteTunTagReferences(root, removedTags, notes)
        notes.add(
            if (removedTags.isNotEmpty()) "已用设置页参数替换现有 TUN 入站（移除 ${removedTags.size} 个）"
            else "已注入 TUN 入站（$TUN_TAG）",
        )
        if (!options.tunEnabled || !options.tun.autoRoute) {
            notes.add("Android 运行时强制启用 TUN 与 auto_route=true")
        }
    }

    private fun createTunInbound(options: RuntimeConfigOptions): JObject {
        val address = JArray()
        address.items.add(JString("172.19.0.1/30"))
        if (options.enableIpv6) address.items.add(JString("fdfe:dcba:9876::1/126"))
        val mtu = if (options.tun.mtu <= 0) DEFAULT_TUN_MTU else options.tun.mtu
        return JObject().apply {
            this["type"] = JString("tun")
            this["tag"] = JString(TUN_TAG)
            this["address"] = address
            this["mtu"] = JNumber(mtu.toString())
            // Android VpnService must install routes; never honor a false
            // auto_route from a Windows profile or a stale local toggle.
            this["auto_route"] = JBool(true)
            this["strict_route"] = JBool(options.tun.strictRoute)
            // sing-box 1.15+ deprecated `stack`; older kernels still need the
            // selected stack (gVisor by default on Android). VpnService supplies
            // the descriptor, so interface_name is never emitted.
            val stack = options.tun.stack
            if (options.kernelVersion < KernelVersion(1, 15, 0) && stack.isNotBlank()) {
                this["stack"] = JString(stack)
            }
        }
    }

    private fun rewriteTunTagReferences(root: JObject, removedTags: List<String>, notes: MutableList<String>) {
        val legacyTags = removedTags.filter { it.isNotEmpty() && it != TUN_TAG }.toHashSet()
        if (legacyTags.isEmpty()) return
        var rewritten = 0
        for (sectionName in listOf("dns", "route")) {
            val rules = root.objectAt(sectionName)?.arrayAt("rules") ?: continue
            for (rule in rules.items) {
                if (rule !is JObject) continue
                when (val inbound = rule["inbound"]) {
                    is JString -> if (inbound.value in legacyTags) {
                        rule["inbound"] = JString(TUN_TAG)
                        rewritten++
                    }

                    is JArray -> {
                        var changed = false
                        val seen = HashSet<String>()
                        val updated = JArray()
                        for (item in inbound.items) {
                            if (item !is JString) {
                                updated.items.add(item.deepCopy())
                                continue
                            }
                            val mapped = if (item.value in legacyTags) TUN_TAG else item.value
                            if (mapped != item.value) changed = true
                            if (seen.add(mapped)) updated.items.add(JString(mapped))
                        }
                        if (changed) {
                            rule["inbound"] = updated
                            rewritten++
                        }
                    }

                    else -> Unit
                }
            }
        }
        if (rewritten > 0) notes.add("已将 $rewritten 条规则的 inbound 引用由旧 TUN tag 迁移为 $TUN_TAG")
    }

    internal fun ensureRouteRules(root: JObject, notes: MutableList<String>) {
        val route = root.getOrCreateObject("route")
        val rules = route.getOrCreateArray("rules")
        var hasSniff = rules.items.any { it is JObject && it.stringAt("action") == "sniff" }
        var hasHijackDns = rules.items.any { it is JObject && it.stringAt("action") == "hijack-dns" }

        if (!hasSniff) {
            rules.items.add(0, JObject().apply { this["action"] = JString("sniff") })
            hasSniff = true
            notes.add("route.rules 头部已补 sniff")
        }
        if (!hasHijackDns) {
            rules.items.add(
                if (hasSniff) 1 else 0,
                JObject().apply {
                    this["protocol"] = JString("dns")
                    this["action"] = JString("hijack-dns")
                },
            )
            notes.add("route.rules 头部已补 hijack-dns")
        }

        val sniff = takeFirstAction(rules, "sniff")
        val hijackDns = takeFirstAction(rules, "hijack-dns")
        var insertAt = 0
        if (sniff != null) rules.items.add(insertAt++, sniff)
        if (hijackDns != null) rules.items.add(insertAt, hijackDns)

        ensureClashModeRules(root, route, rules, notes)
    }

    private fun takeFirstAction(rules: JArray, action: String): JValue? {
        val index = rules.items.indexOfFirst { it is JObject && it.stringAt("action") == action }
        if (index < 0) return null
        return rules.items.removeAt(index)
    }

    private fun ensureClashModeRules(root: JObject, route: JObject, rules: JArray, notes: MutableList<String>) {
        val hasDirect = rules.items.any {
            it is JObject && it.stringAt("clash_mode").equals("direct", ignoreCase = true)
        }
        val hasGlobal = rules.items.any {
            it is JObject && it.stringAt("clash_mode").equals("global", ignoreCase = true)
        }
        if (hasDirect && hasGlobal) return

        val outbounds = root.arrayAt("outbounds")
        val directTag = findFirstOutboundTag(outbounds, "direct") ?: "direct"
        val globalTag = findFirstOutboundTag(outbounds, "selector")
            ?: route.stringAt("final")
            ?: "GLOBAL"
        val firstHijack = rules.items.indexOfFirst { it is JObject && it.stringAt("action") == "hijack-dns" }
        var insertAt = if (firstHijack >= 0) firstHijack + 1 else 0

        if (!hasDirect) {
            rules.items.add(
                insertAt,
                JObject().apply {
                    this["clash_mode"] = JString("direct")
                    this["outbound"] = JString(directTag)
                },
            )
            insertAt++
            notes.add("route.rules 已补 clash_mode=direct -> $directTag")
        }
        if (!hasGlobal) {
            rules.items.add(
                insertAt,
                JObject().apply {
                    this["clash_mode"] = JString("global")
                    this["outbound"] = JString(globalTag)
                },
            )
            notes.add("route.rules 已补 clash_mode=global -> $globalTag")
        }
    }

    private fun findFirstOutboundTag(outbounds: JArray?, type: String): String? {
        if (outbounds == null) return null
        for (node in outbounds.items) {
            if (node !is JObject) continue
            if (!node.stringAt("type").equals(type, ignoreCase = true)) continue
            val tag = node.stringAt("tag")
            if (!tag.isNullOrEmpty()) return tag
        }
        return null
    }

    internal fun ensureClashApi(root: JObject, clashMode: String, notes: MutableList<String>): ClashApiState {
        val experimental = root.getOrCreateObject("experimental")
        val clashApi = experimental.getOrCreateObject("clash_api")
        val normalized = when (clashMode.trim().lowercase(Locale.ROOT)) {
            "global" -> "global"
            "direct" -> "direct"
            else -> "rule"
        }
        if (clashApi.stringAt("default_mode") != normalized) {
            clashApi["default_mode"] = JString(normalized)
            notes.add("clash_api.default_mode 已设为 $normalized")
        }
        // Android IPC uses libbox CommandServer over UDS. Never synthesize an HTTP controller.
        return ClashApiState(
            defaultMode = normalized,
            externalController = clashApi.stringAt("external_controller"),
            secret = clashApi.stringAt("secret") ?: "",
        )
    }

    internal fun applySelectorDefaults(root: JObject, saved: Map<String, String>?, notes: MutableList<String>) {
        if (saved.isNullOrEmpty()) return
        val outbounds = root.arrayAt("outbounds") ?: return
        var applied = 0
        for (group in outbounds.items) {
            if (group !is JObject || !group.stringAt("type").equals("selector", ignoreCase = true)) continue
            val tag = group.stringAt("tag")
            if (tag.isNullOrEmpty()) continue
            val savedNode = saved[tag] ?: continue
            if (savedNode.isBlank()) continue
            val candidates = group.arrayAt("outbounds") ?: continue
            val exists = candidates.items.any { it is JString && it.value == savedNode }
            if (!exists) {
                notes.add("$tag 记忆的节点「$savedNode」在当前订阅中已不存在，沿用配置默认值")
                continue
            }
            if (group.stringAt("default") == savedNode) continue
            group["default"] = JString(savedNode)
            applied++
        }
        if (applied > 0) notes.add("已恢复 $applied 个策略组的上次选择")
    }

    internal fun ensureCacheFile(root: JObject, options: RuntimeConfigOptions, notes: MutableList<String>) {
        val experimental = root.getOrCreateObject("experimental")
        val cacheFile = experimental.getOrCreateObject("cache_file")
        var changed = false
        if (cacheFile.boolAt("enabled") != true) {
            cacheFile["enabled"] = JBool(true)
            changed = true
        }
        val expectedPath = normalizeFilesystemPath(options.filesDir) + "/cache.db"
        val existingPath = cacheFile.stringAt("path")
        if (existingPath == null || !existingPath.equals(expectedPath, ignoreCase = true)) {
            cacheFile["path"] = JString(expectedPath)
            changed = true
        }
        if (options.kernelVersion < KernelVersion(1, 12, 0)) {
            if (cacheFile.boolAt("store_selected") != true) {
                cacheFile["store_selected"] = JBool(true)
                changed = true
            }
        } else if (cacheFile.remove("store_selected") != null) {
            changed = true
        }
        if (changed) notes.add("已启用 cache_file（节点选择随 cache.db 持久化）")
    }

    internal fun ensureDnsStrategy(root: JObject, enableIpv6: Boolean, notes: MutableList<String>) {
        val dns = root.getOrCreateObject("dns")
        val strategy = dns.stringAt("strategy")
        if (!enableIpv6) {
            if (strategy == null || !strategy.equals("ipv4_only", ignoreCase = true)) {
                dns["strategy"] = JString("ipv4_only")
                notes.add("已禁用 IPv6（dns.strategy = ipv4_only）")
            }
            return
        }
        if (strategy.isNullOrEmpty() || strategy.equals("ipv4_only", ignoreCase = true)) {
            dns["strategy"] = JString("prefer_ipv4")
            notes.add("已启用 IPv6（dns.strategy = prefer_ipv4）")
        }
    }

    internal fun ensureMixedInbound(
        root: JObject,
        enabled: Boolean,
        requestedPort: Int? = null,
        notes: MutableList<String>,
    ): Int? {
        if (!enabled) return null
        val port = if (requestedPort != null && requestedPort in 1024..65535) requestedPort else DEFAULT_MIXED_PORT
        val inbounds = root.getOrCreateArray("inbounds")
        for (node in inbounds.items) {
            if (node !is JObject) continue
            val type = node.stringAt("type")?.lowercase(Locale.ROOT)
            if (type != "mixed" && type != "http") continue
            if (requestedPort == null) {
                val existing = node.intAt("listen_port")
                if (existing != null && existing in 1..65535) return existing
                continue
            }
            val changed = node.intAt("listen_port") != port || node.stringAt("listen") != "127.0.0.1"
            if (changed) {
                node["listen"] = JString("127.0.0.1")
                node["listen_port"] = JNumber(port.toString())
                notes.add("本地混合代理入站已设为 127.0.0.1:$port")
            }
            return port
        }
        inbounds.items.add(JObject().apply {
            this["type"] = JString("mixed")
            this["tag"] = JString("mixed-in")
            this["listen"] = JString("127.0.0.1")
            this["listen_port"] = JNumber(port.toString())
        })
        notes.add("配置中没有 mixed/http 入站，已注入 127.0.0.1:$port")
        return port
    }

    /**
     * Maps local rule-set references to Android filesDir/rulesets. Missing
     * Windows-style ../rulesets/<name> references are still relocated so libbox
     * never resolves them against the parent of filesDir. Only managed
     * geosite_/geoip_ names with an already-active .srs become binary. Custom
     * JSON, JSON fallback and unapplied .pending files never do.
     */
    internal fun applyRuleSetPaths(root: JObject, options: RuntimeConfigOptions, notes: MutableList<String>): Int {
        val ruleSets = root.objectAt("route")?.arrayAt("rule_set") ?: return 0
        val activeDirectory = options.rulesetsDirectory.toAbsolutePath().normalize()
        var changed = 0
        for (entry in ruleSets.items) {
            if (entry !is JObject || !entry.stringAt("type").equals("local", ignoreCase = true)) continue
            val rawPath = entry.stringAt("path")
            if (rawPath.isNullOrEmpty() || "://" in rawPath) continue
            val normalizedRaw = rawPath.replace('\\', '/')
            val fileName = normalizedRaw.substringAfterLast('/')
            if (fileName.isEmpty()) continue
            val lower = fileName.lowercase(Locale.ROOT)
            val siblingRulesetReference = isWindowsRulesetRelativePath(normalizedRaw)
            var resolved: Path? = null
            var binary = false
            when {
                lower.endsWith(".json") -> {
                    val managed = lower.startsWith("geosite_") || lower.startsWith("geoip_")
                    val srsName = fileName.dropLast(5) + ".srs"
                    val activeSrs = activeDirectory.resolve(srsName)
                    val activeJson = activeDirectory.resolve(fileName)
                    if (managed && Files.isRegularFile(activeSrs)) {
                        resolved = activeSrs
                        binary = true
                    } else if (Files.isRegularFile(activeJson)) {
                        resolved = activeJson
                    } else if (siblingRulesetReference) {
                        resolved = activeJson
                    }
                }

                lower.endsWith(".srs") -> {
                    val activeSrs = activeDirectory.resolve(fileName)
                    if (Files.isRegularFile(activeSrs) || siblingRulesetReference) resolved = activeSrs
                }
            }
            val target = resolved ?: continue
            val targetString = normalizeFilesystemPath(target)
            val pathChanged = entry.stringAt("path") != targetString
            val formatChanged = binary && entry.stringAt("format") != "binary"
            if (!pathChanged && !formatChanged) continue
            entry["path"] = JString(targetString)
            if (binary) entry["format"] = JString("binary")
            changed++
        }
        if (changed > 0) notes.add("已将 $changed 个 rule_set 路径映射到 Android filesDir/rulesets")
        return changed
    }

    /** Matches the Windows relative form ../rulesets/<name>, also after backslash normalization. */
    private fun isWindowsRulesetRelativePath(normalizedPath: String): Boolean =
        normalizedPath.trimStart('/').startsWith("../rulesets/", ignoreCase = true)
}
