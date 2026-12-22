package io.github.hoomarck.singboxmd.bg

import io.github.hoomarck.singboxmd.coreconfig.KernelVersion
import io.github.hoomarck.singboxmd.coreconfig.RuntimeConfigBuilder
import io.github.hoomarck.singboxmd.coreconfig.RuntimeConfigOptions
import io.github.hoomarck.singboxmd.coreconfig.RuntimeConfigResult
import io.github.hoomarck.singboxmd.coreconfig.TunOptions as CoreTunOptions
import io.github.hoomarck.singboxmd.coresync.AndroidSettings
import io.github.hoomarck.singboxmd.coresync.AndroidSettingsStore
import io.github.hoomarck.singboxmd.coresync.AppSettingsAstStore
import io.github.hoomarck.singboxmd.coresync.ProfileManager
import io.github.hoomarck.singboxmd.coresync.RuleSetManager
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

data class PreparedCoreRuntime(
    val runtime: RuntimeConfigResult,
    val androidSettings: AndroidSettings,
    val routingPolicy: AppRoutingPolicy,
    val appliedPendingRuleSets: Int,
    val profileName: String,
)

/**
 * Bridges persisted Android settings and downloads to the pure runtime builder.
 * Exact order is intentional: promote .pending rule sets while the core is
 * stopped, update shared settings/policy, then build running_config.json.
 */
object ServiceRuntimeLoader {
    fun prepare(
        coreDirectory: Path,
        kernelVersion: KernelVersion,
        selfPackage: String,
    ): PreparedCoreRuntime {
        val profiles = ProfileManager(coreDirectory)
        var profileName = "config.json"
        var sourceProfile: Path? = null
        try {
            profiles.load()
            profiles.activeProfile?.let {
                profileName = it.name
                sourceProfile = profiles.activeProfilePath()
            }
        } catch (error: Exception) {
            if (Files.isRegularFile(coreDirectory.resolve("config.json"))) {
                profileName = "config.json"
                sourceProfile = coreDirectory.resolve("config.json")
            } else {
                throw error
            }
        }
        val profilePath = sourceProfile?.takeIf { Files.isRegularFile(it) }
            ?: coreDirectory.resolve("config.json").takeIf { Files.isRegularFile(it) }
            ?: throw IllegalStateException("没有可用的订阅配置，请先导入订阅或 config.json")

        val ruleSets = RuleSetManager(coreDirectory)
        val appliedPending = ruleSets.applyPending()
        val androidSettings = AndroidSettingsStore(coreDirectory).load(persistDefault = false)
        val shared = AppSettingsAstStore(coreDirectory).readSharedSettings()
        val selected = (shared["LastSelectedNodes"] as? JsonObject)?.mapNotNull { (group, value) ->
            val node = (value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return@mapNotNull null
            group to node
        }?.toMap() ?: emptyMap()

        val options = RuntimeConfigOptions(
            filesDir = coreDirectory,
            kernelVersion = kernelVersion,
            tunEnabled = true,
            enableIpv6 = shared.boolean("EnableIpv6", false),
            enablePreMixin = shared.boolean("EnablePreMixin", false),
            enablePostMixin = shared.boolean("EnablePostMixin", false),
            clashMode = shared.string("ClashMode") ?: "Rule",
            localProxyEnabled = androidSettings.localProxyEnabled,
            localProxyPort = androidSettings.localProxyPort,
            tun = CoreTunOptions(
                mtu = androidSettings.tunMtu,
                // Android cannot run without the VPN TUN route. The Windows
                // IsTunEnabled and the legacy local auto-route toggle may not
                // disable it.
                autoRoute = true,
                strictRoute = androidSettings.tunStrictRoute,
                stack = androidSettings.tunStack,
            ),
            lastSelectedNodes = selected,
            rulesetsDirectory = coreDirectory.resolve("rulesets"),
        )
        val runtime = RuntimeConfigBuilder().buildFromFile(profilePath, options)
        val missingRuleSets = missingLocalRuleSetNames(runtime.config, coreDirectory)
        if (missingRuleSets.isNotEmpty()) {
            throw IllegalStateException(
                "缺少 ${missingRuleSets.size} 个本地规则集：${missingRuleSets.joinToString("、")}。" +
                    "请前往「设置 → 规则集管理」补齐后重试。",
            )
        }
        val policy = AppRoutingPolicy.resolve(androidSettings, selfPackage)
        return PreparedCoreRuntime(runtime, androidSettings, policy, appliedPending, profileName)
    }

    /** Local rule-set paths are checked after composition so users see actionable file names. */
    private fun missingLocalRuleSetNames(root: JsonObject, coreDirectory: Path): List<String> {
        val ruleSets = (root["route"] as? JsonObject)?.get("rule_set") as? JsonArray ?: return emptyList()
        val missing = LinkedHashSet<String>()
        for (element in ruleSets) {
            val entry = element as? JsonObject ?: continue
            val type = stringValue(entry["type"]) ?: continue
            if (!type.equals("local", ignoreCase = true)) continue
            val rawPath = stringValue(entry["path"])?.takeIf { it.isNotBlank() } ?: continue
            val normalized = rawPath.replace('\\', '/')
            val resolved = runCatching {
                val path = Paths.get(normalized)
                (if (path.isAbsolute) path else coreDirectory.resolve(path)).normalize()
            }.getOrNull()
            if (resolved == null || !Files.isRegularFile(resolved)) {
                missing.add(normalized.substringAfterLast('/').ifBlank { normalized })
            }
        }
        return missing.toList()
    }

    private fun stringValue(element: kotlinx.serialization.json.JsonElement?): String? =
        (element as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.boolean(key: String, default: Boolean): Boolean =
        (this[key] as? JsonPrimitive)?.booleanOrNull ?: default

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
}
