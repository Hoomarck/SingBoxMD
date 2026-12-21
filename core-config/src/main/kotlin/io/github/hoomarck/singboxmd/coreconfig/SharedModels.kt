package io.github.hoomarck.singboxmd.coreconfig

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Serializer settings for Windows-compatible PascalCase models.
 * Defaults are emitted (System.Text.Json includes them), and nulls are explicit.
 */
@OptIn(ExperimentalSerializationApi::class)
val SharedJson: Json = Json {
    encodeDefaults = true
    explicitNulls = true
    ignoreUnknownKeys = true
    prettyPrint = true
    prettyPrintIndent = "  "
}

/** Shared profile model. UI-only properties from the Windows model are intentionally absent. */
@Serializable
data class ProfileItem(
    @SerialName("Id") val id: String = "",
    @SerialName("Name") val name: String = "",
    @SerialName("IsRemote") val isRemote: Boolean = false,
    @SerialName("Url") val url: String = "",
    @SerialName("FileName") val fileName: String = "",
    @SerialName("UpdateIntervalMinutes") val updateIntervalMinutes: Int = 0,
    @SerialName("LastUpdated") val lastUpdated: String? = null,
    @SerialName("NodeCount") val nodeCount: Int = 0,
    @SerialName("UploadBytes") val uploadBytes: Long? = null,
    @SerialName("DownloadBytes") val downloadBytes: Long? = null,
    @SerialName("TotalBytes") val totalBytes: Long? = null,
    @SerialName("ExpireTimestamp") val expireTimestamp: Long? = null,
    @SerialName("ParsedTrafficHint") val parsedTrafficHint: String = "",
    @SerialName("ParsedExpireHint") val parsedExpireHint: String = "",
)

@Serializable
data class ProfileStore(
    @SerialName("Profiles") val profiles: List<ProfileItem> = emptyList(),
)

@Serializable
data class ConnectionColumnState(
    @SerialName("ShowInbound") val showInbound: Boolean = true,
    @SerialName("ShowProcess") val showProcess: Boolean = true,
    @SerialName("ShowRule") val showRule: Boolean = true,
    @SerialName("ShowChains") val showChains: Boolean = true,
    @SerialName("ShowSpeed") val showSpeed: Boolean = true,
    @SerialName("ShowTraffic") val showTraffic: Boolean = true,
    @SerialName("ShowIp") val showIp: Boolean = false,
    @SerialName("ShowDuration") val showDuration: Boolean = true,
)

/**
 * Windows-compatible app_settings.json shape. Android only owns the 14 keys
 * in [SharedHash.SHARED_SETTING_KEYS]; Windows-only keys remain in this model
 * so Phase 3 can round-trip an existing JSON AST without dropping them.
 */
@Serializable
@OptIn(ExperimentalSerializationApi::class)
data class AppSettings(
    @SerialName("AutoStartApp") val autoStartApp: Boolean = false,
    @SerialName("SilentStartToTray") val silentStartToTray: Boolean = false,
    @SerialName("AutoStartCore") val autoStartCore: Boolean = false,
    @SerialName("CloseToTray") val closeToTray: Boolean = true,
    @SerialName("AutoCheckAppUpdate") val autoCheckAppUpdate: Boolean = true,
    @SerialName("Language") val language: String = "zh-CN",
    @SerialName("AppTheme") val appTheme: String = "Default",
    @SerialName("SpeedTestUrl") val speedTestUrl: String = "https://www.gstatic.com/generate_204",
    @SerialName("UnifiedDelay") val unifiedDelay: Boolean = true,
    @SerialName("EnableIpv6") val enableIpv6: Boolean = false,
    @SerialName("LastCoreRunning") val lastCoreRunning: Boolean = false,
    @SerialName("IsSystemProxyEnabled") val isSystemProxyEnabled: Boolean = false,
    @SerialName("AlwaysRunAsAdmin") val alwaysRunAsAdmin: Boolean = false,
    @SerialName("AutoTestDelay") val autoTestDelay: Boolean = false,
    @SerialName("AutoTestDelayIntervalMinutes") val autoTestDelayIntervalMinutes: Int = 15,
    @SerialName("EnableLightweightMode") val enableLightweightMode: Boolean = true,
    @SerialName("LightweightDelayMinutes") val lightweightDelayMinutes: Int = 5,
    @SerialName("RuleSetBaseUrl") val ruleSetBaseUrl: String = "https://raw.githubusercontent.com/MetaCubeX/meta-rules-dat/sing/geo/{category}/{short}.json",
    @SerialName("AutoUpdateRuleSets") val autoUpdateRuleSets: Boolean = true,
    @SerialName("RuleSetUpdateIntervalHours") val ruleSetUpdateIntervalHours: Int = 24,
    @SerialName("LastRuleSetUpdate") val lastRuleSetUpdate: String? = null,
    @SerialName("WebDavUrl") val webDavUrl: String = "",
    @SerialName("WebDavUsername") val webDavUsername: String = "",
    @SerialName("WebDavPassword") val webDavPassword: String = "",
    @SerialName("AutoWebDavBackupOnStartup") val autoWebDavBackupOnStartup: Boolean = true,
    @SerialName("EnablePreMixin") val enablePreMixin: Boolean = false,
    @SerialName("EnablePostMixin") val enablePostMixin: Boolean = false,
    @SerialName("LastSelectedNodes") val lastSelectedNodes: Map<String, String> = emptyMap(),
    @SerialName("ConfigPath") val configPath: String = "",
    @SerialName("IsTunEnabled") val isTunEnabled: Boolean = false,
    @SerialName("LastProxyServer") val lastProxyServer: String = "",
    @SerialName("ActiveProfileId") val activeProfileId: String = "",
    @SerialName("ConnectionColumns") val connectionColumns: ConnectionColumnState = ConnectionColumnState(),
    @SerialName("ClashMode") val clashMode: String = "Rule",
    @SerialName("TunInterfaceName") val tunInterfaceName: String = "singbox-tun",
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    @SerialName("TunStack")
    val tunStack: String = "",
    @SerialName("TunMtu") val tunMtu: Int = 9000,
    @SerialName("TunAutoRoute") val tunAutoRoute: Boolean = true,
    @SerialName("TunStrictRoute") val tunStrictRoute: Boolean = true,
)

/** Cross-device manifest stored inside singbox-backup-latest.zip. */
@Serializable
data class SyncManifest(
    @SerialName("schemaVersion") val schemaVersion: Int = 1,
    @SerialName("revision") val revision: Int = 1,
    @SerialName("updatedAt") val updatedAt: String = "",
    @SerialName("sourceDevice") val sourceDevice: String = "windows",
    @SerialName("sharedHash") val sharedHash: String = "",
)

/** Local-only sync baseline. Never packaged into a backup zip. */
@Serializable
data class SyncState(
    @SerialName("lastSyncedEtag") val lastSyncedEtag: String? = null,
    @SerialName("lastSyncedRevision") val lastSyncedRevision: Int = 0,
    @SerialName("lastSyncedSharedHash") val lastSyncedSharedHash: String = "",
    @SerialName("lastSyncedAt") val lastSyncedAt: String = "",
)
