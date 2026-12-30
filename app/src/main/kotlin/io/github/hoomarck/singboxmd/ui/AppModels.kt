package io.github.hoomarck.singboxmd.ui

import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

enum class AppTab { OVERVIEW, SUBSCRIPTIONS, ACTIVITY, SETTINGS }

enum class ActivitySection { CONNECTIONS, LOGS }

enum class SettingsDetail { PER_APP, ADVANCED, RULE_SETS, BACKUP, ABOUT }

enum class MixinKind(val fileName: String, val sharedKey: String) {
    PRE("mixin_pre.json", "EnablePreMixin"),
    POST("mixin_post.json", "EnablePostMixin"),
}

/** Persisted language preference values shared with the Windows AST. */
object AppLocales {
    const val SYSTEM: String = "system"
    const val CHINESE: String = "zh-CN"
    const val TRADITIONAL_CHINESE: String = "zh-TW"
    const val ENGLISH: String = "en-US"

    fun normalize(raw: String?): String {
        val value = raw?.trim()?.lowercase(java.util.Locale.ROOT).orEmpty()
        if (value == SYSTEM || value == "follow_system" || value == "follow-system") return SYSTEM
        val tag = value.replace('_', '-')
        return when {
            tag.startsWith("zh") -> if (isTraditionalChineseTag(tag)) TRADITIONAL_CHINESE else CHINESE
            tag.startsWith("en") -> ENGLISH
            else -> SYSTEM
        }
    }

    private fun isTraditionalChineseTag(tag: String): Boolean =
        tag == "zh-tw" || tag == "zh-hk" || tag == "zh-mo" || tag == "zh-hant" ||
            tag.startsWith("zh-hant-") || tag.startsWith("zh-tw-") ||
            tag.startsWith("zh-hk-") || tag.startsWith("zh-mo-")

    /** null means follow the device language (empty AppCompat locale list). */
    fun languageTag(mode: String): String? = when (normalize(mode)) {
        CHINESE -> CHINESE
        TRADITIONAL_CHINESE -> TRADITIONAL_CHINESE
        ENGLISH -> ENGLISH
        else -> null
    }

    fun toLocaleList(mode: String): LocaleListCompat =
        languageTag(mode)?.let(LocaleListCompat::forLanguageTags) ?: LocaleListCompat.getEmptyLocaleList()

    fun apply(mode: String) {
        val desired = toLocaleList(mode)
        if (AppCompatDelegate.getApplicationLocales() != desired) {
            AppCompatDelegate.setApplicationLocales(desired)
        }
    }
}

/** Only the shared fields the Android UI owns; unknown Windows AST keys never enter this model. */
data class SharedUiSettings(
    val language: String = AppLocales.SYSTEM,
    val enableIpv6: Boolean = false,
    val enablePreMixin: Boolean = false,
    val enablePostMixin: Boolean = false,
    val clashMode: String = "Rule",
    val ruleSetBaseUrl: String = "",
    val autoUpdateRuleSets: Boolean = true,
    val ruleSetUpdateIntervalHours: Int = 24,
    val lastSelectedNodes: Map<String, String> = emptyMap(),
)

fun parseSharedUiSettings(root: JsonObject): SharedUiSettings {
    fun string(key: String, default: String = ""): String =
        (root[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull ?: default

    fun bool(key: String, default: Boolean = false): Boolean =
        (root[key] as? JsonPrimitive)?.booleanOrNull ?: default

    return SharedUiSettings(
        language = AppLocales.normalize(string("Language").ifEmpty { null }),
        enableIpv6 = bool("EnableIpv6"),
        enablePreMixin = bool("EnablePreMixin"),
        enablePostMixin = bool("EnablePostMixin"),
        clashMode = string("ClashMode", "Rule").ifBlank { "Rule" },
        ruleSetBaseUrl = string("RuleSetBaseUrl"),
        autoUpdateRuleSets = bool("AutoUpdateRuleSets", true),
        ruleSetUpdateIntervalHours = (root["RuleSetUpdateIntervalHours"] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toInt()?.coerceIn(1, 8760) ?: 24,
        lastSelectedNodes = (root["LastSelectedNodes"] as? JsonObject)?.entries
            ?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }
            ?.toMap()
            .orEmpty(),
    )
}

data class RuleProgressUi(
    val completed: Int,
    val total: Int,
)

/** User-facing transient message. [detail] is technical/raw text supplied at runtime. */
data class UiNotice(
    @param:StringRes val messageRes: Int,
    val args: List<Any> = emptyList(),
    val detail: String? = null,
)

data class InstalledApp(
    val packageName: String,
    val label: String,
    val isSystem: Boolean,
)

data class BackupConflictUi(
    val remoteSourceDevice: String?,
    val remoteUpdatedAt: String?,
    val remoteLastModified: String?,
    val suggestedRevision: Int,
)

data class TrafficSummary(
    val usedBytes: Long,
    val totalBytes: Long?,
    val remainingBytes: Long?,
    val percentUsed: Int?,
)
