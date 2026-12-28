package io.github.hoomarck.singboxmd.coreconfig

import kotlinx.serialization.json.JsonObject
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest

/**
 * Byte-for-byte Kotlin port of Windows BackupRestoreService.ComputeSharedHash
 * and its canonical __shared_settings__ writer.
 */
object SharedHash {
    const val SHARED_SETTINGS_LOGICAL_PATH: String = "__shared_settings__"

    /** Fixed Ordinal-ascending list from Windows BackupRestoreService.SharedSettingKeys. */
    val SHARED_SETTING_KEYS: List<String> = listOf(
        "ActiveProfileId",
        "AutoTestDelay",
        "AutoTestDelayIntervalMinutes",
        "AutoUpdateRuleSets",
        "ClashMode",
        "EnableIpv6",
        "EnablePostMixin",
        "EnablePreMixin",
        "Language",
        "LastSelectedNodes",
        "RuleSetBaseUrl",
        "RuleSetUpdateIntervalHours",
        "SpeedTestUrl",
        "UnifiedDelay",
    )

    private val SHARED_HASH_ROOT_FILES: List<String> = listOf(
        "android_settings.json",
        "config.json",
        "mixin_post.json",
        "mixin_pre.json",
        "profiles.json",
    )

    /**
     * Android-local WebDAV secrets and appearance palette fields never influence
     * the cross-device sharedHash. The 14-key shared whitelist is unchanged.
     */
    private val ANDROID_LOCAL_ONLY_KEYS: Set<String> = setOf(
        "webDavUrl",
        "webDavUsername",
        "webDavPassword",
        "themeSeed",
        "customThemeColor",
    )

    private val NEWLINE = byteArrayOf(0x0A)
    private val UTF8 = StandardCharsets.UTF_8

    /**
     * Canonical compact JSON for only the shared keys actually present in the
     * supplied settings object. Missing keys are never defaulted. Nested object
     * names are sorted recursively with UTF-16 code-unit (Ordinal) ordering.
     */
    @JvmStatic
    fun canonicalSharedSettingsBytes(settings: JsonObject): ByteArray =
        canonicalizeSharedSettings(settings.toJValue() as JObject)

    private fun canonicalizeSharedSettings(tree: JObject): ByteArray {
        val output = StringBuilder()
        output.append('{')
        var first = true
        for (key in SHARED_SETTING_KEYS) {
            val value = tree[key] ?: continue
            if (!first) output.append(',')
            first = false
            appendRelaxedJsonString(output, key)
            output.append(':')
            appendCanonicalValue(output, value)
        }
        output.append('}')
        return output.toString().toByteArray(UTF8)
    }

    /**
     * Relaxed JSON (comments/trailing commas allowed, as in Windows) overload.
     * Returns null when the text is not a JSON object, mirroring the catch in
     * BuildCanonicalSharedSettingsBytes.
     */
    @JvmStatic
    fun canonicalSharedSettingsBytes(settingsJson: String): ByteArray? = try {
        val root = parseJsonObject(settingsJson, "app_settings.json").toJValue() as JObject
        canonicalizeSharedSettings(root)
    } catch (_: Exception) {
        null
    }

    /**
     * Computes the 64-character lowercase SHA-256 shared hash of a core/files
     * directory. Only contract entries participate; sync_state.json,
     * running_config.json, cache.db, non-JSON files and nested profile folders
     * are ignored. Raw bytes of file entries are hashed verbatim.
     */
    @JvmStatic
    fun compute(rootDirectory: Path): String {
        val entries = ArrayList<Pair<String, ByteArray>>()

        val settingsPath = rootDirectory.resolve("app_settings.json")
        if (Files.isRegularFile(settingsPath)) {
            val canonical = try {
                val raw = JvmFileCompat.readText(settingsPath, UTF8)
                val root = parseJsonObject(raw, settingsPath.toString()).toJValue() as JObject
                canonicalizeSharedSettings(root)
            } catch (_: Exception) {
                null
            }
            if (canonical != null) {
                entries.add(SHARED_SETTINGS_LOGICAL_PATH to canonical)
            }
        }

        for (fileName in SHARED_HASH_ROOT_FILES) {
            val path = rootDirectory.resolve(fileName)
            if (Files.isRegularFile(path)) {
                val raw = JvmFileCompat.readBytes(path)
                val bytes = if (fileName == "android_settings.json") {
                    stripAndroidWebDavCredentials(raw) ?: raw
                } else {
                    raw
                }
                entries.add(fileName to bytes)
            }
        }

        val profilesDirectory = rootDirectory.resolve("profiles")
        if (Files.isDirectory(profilesDirectory)) {
            val profileFiles = Files.newDirectoryStream(profilesDirectory).use { stream ->
                stream.filter { path ->
                    Files.isRegularFile(path) && path.fileName.toString().endsWith(".json", ignoreCase = true)
                }
            }
            for (path in profileFiles) {
                entries.add("profiles/${path.fileName}" to JvmFileCompat.readBytes(path))
            }
        }

        entries.sortWith { left, right -> left.first.compareTo(right.first) }

        val digest = MessageDigest.getInstance("SHA-256")
        for ((logicalPath, bytes) in entries) {
            val header = "$logicalPath\n${bytes.size}\n".toByteArray(UTF8)
            digest.update(header)
            digest.update(bytes)
            digest.update(NEWLINE)
        }
        return toLowerHex(digest.digest())
    }

    private fun appendCanonicalValue(output: StringBuilder, value: JValue) {
        when (value) {
            is JObject -> {
                output.append('{')
                val keys = value.entries.keys.sortedWith { left, right -> left.compareTo(right) }
                keys.forEachIndexed { index, key ->
                    if (index > 0) output.append(',')
                    appendRelaxedJsonString(output, key)
                    output.append(':')
                    appendCanonicalValue(output, value.entries.getValue(key))
                }
                output.append('}')
            }

            is JArray -> {
                output.append('[')
                value.items.forEachIndexed { index, item ->
                    if (index > 0) output.append(',')
                    appendCanonicalValue(output, item)
                }
                output.append(']')
            }

            is JString -> appendRelaxedJsonString(output, value.value)
            is JNumber -> output.append(value.raw)
            is JBool -> output.append(if (value.value) "true" else "false")
            JNull -> output.append("null")
        }
    }

    private fun toLowerHex(bytes: ByteArray): String {
        val alphabet = "0123456789abcdef"
        val output = CharArray(bytes.size * 2)
        bytes.forEachIndexed { index, byte ->
            val value = byte.toInt() and 0xFF
            output[index * 2] = alphabet[value ushr 4]
            output[index * 2 + 1] = alphabet[value and 0x0F]
        }
        return String(output)
    }

    private fun stripAndroidWebDavCredentials(raw: ByteArray): ByteArray? {
        val root = runCatching { parseJsonObject(raw.toString(UTF8), "android_settings.json") }.getOrNull()
            ?: return null
        if (ANDROID_LOCAL_ONLY_KEYS.none { it in root }) return null
        val filtered = JsonObject(root.filterKeys { it !in ANDROID_LOCAL_ONLY_KEYS })
        return filtered.toString().toByteArray(UTF8)
    }
}
