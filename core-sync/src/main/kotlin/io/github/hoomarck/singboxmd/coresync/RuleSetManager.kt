package io.github.hoomarck.singboxmd.coresync

import io.github.hoomarck.singboxmd.coreconfig.RelaxedJson
import io.github.hoomarck.singboxmd.coreconfig.parseJsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.time.Instant
import java.util.Locale
import java.util.UUID

object RuleSetStatus {
    const val READY = "ready"
    const val MISSING = "missing"
    const val CUSTOM = "custom"
    const val PENDING = "pending"
    const val UPDATED = "updated"
    const val FAILED = "fail:"
}

enum class RuleSetFormat { SOURCE, BINARY }

enum class RuleSetOutcome { PRESENT, DOWNLOADED, PENDING, CUSTOM, FAILED }

/** Result for one logical managed rule set (or a custom JSON file retained as-is). */
data class RuleSetAcquireResult(
    val fileName: String,
    val outcome: RuleSetOutcome,
    val destination: Path? = null,
    val format: RuleSetFormat? = null,
    val fallbackToJson: Boolean = false,
    val error: String? = null,
) {
    val succeeded: Boolean get() = outcome in setOf(RuleSetOutcome.PRESENT, RuleSetOutcome.DOWNLOADED, RuleSetOutcome.PENDING, RuleSetOutcome.CUSTOM)
}

data class RuleSetFileInfo(
    val fileName: String,
    val fullPath: Path,
    val sizeBytes: Long,
    val lastWriteTime: Instant?,
    val remoteUrl: String,
    val isUpdatable: Boolean,
    val category: String,
    var status: String = if (isUpdatable) RuleSetStatus.READY else RuleSetStatus.CUSTOM,
)

/**
 * Android rule-set manager. Managed geosite_/geoip_ sets try binary .srs first
 * and fall back to source .json. While the core runs, writes only go to
 * .pending/. applyPending() atomically promotes them before a stopped/reloaded core.
 */
class RuleSetManager(
    private val coreDirectory: Path,
    val rulesetsDirectory: Path = coreDirectory.resolve("rulesets"),
    private val client: OkHttpClient? = null,
    private val defaultBaseUrl: String = DEFAULT_BASE_URL,
    private val userAgent: String = RULE_SET_USER_AGENT,
) {
    // Local-only operations (scan/count) must not construct an HTTP client.
    private val httpClientDelegate = lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        client ?: HttpClients.defaultClient()
    }
    private val httpClient: OkHttpClient get() = httpClientDelegate.value

    /** Test/diagnostic hook: whether the lazy network client has been materialized. */
    internal val isHttpClientInitialized: Boolean get() = httpClientDelegate.isInitialized()

    val pendingDirectory: Path get() = rulesetsDirectory.resolve(PENDING_DIRECTORY_NAME)

    /**
     * Active files plus referenced-but-missing files from a subscription and
     * optional pre/post Mixins / running_config. File names are de-duplicated
     * case-insensitively just like Windows.
     */
    @JvmOverloads
    fun scan(
        activeConfigPath: Path? = coreDirectory.resolve("config.json").takeIf { Files.isRegularFile(it) },
        enablePreMixin: Boolean = true,
        enablePostMixin: Boolean = true,
        includeRunningConfig: Boolean = true,
        baseUrl: String = defaultBaseUrl,
    ): List<RuleSetFileInfo> {
        val result = ArrayList<RuleSetFileInfo>()
        val existingKeys = HashSet<String>()
        if (Files.isDirectory(rulesetsDirectory)) {
            val active = Files.newDirectoryStream(rulesetsDirectory).use { stream ->
                stream.filter { path ->
                    Files.isRegularFile(path) &&
                        (path.fileName.toString().endsWith(".json", ignoreCase = true) ||
                            path.fileName.toString().endsWith(".srs", ignoreCase = true))
                }
            }.sortedWith(
                // Managed SRS is canonical when both representations are visible;
                // never list an older fallback JSON ahead of it.
                compareBy<Path> { path ->
                    val name = path.fileName.toString()
                    if (getCategory(name).isNotEmpty() && name.endsWith(".srs", ignoreCase = true)) 0 else 1
                }.thenBy { it.fileName.toString().lowercase(Locale.ROOT) }.thenBy { it.fileName.toString() },
            )
            for (path in active) {
                val fileName = path.fileName.toString()
                val category = getCategory(fileName)
                if (!existingKeys.add(logicalKey(fileName))) continue
                result.add(
                    RuleSetFileInfo(
                        fileName = fileName,
                        fullPath = path.toAbsolutePath().normalize(),
                        sizeBytes = Files.size(path),
                        lastWriteTime = Files.getLastModifiedTime(path).toInstant(),
                        remoteUrl = buildUrl(baseUrl, fileName),
                        isUpdatable = category.isNotEmpty(),
                        category = if (category.isNotEmpty()) category else RuleSetStatus.CUSTOM,
                    ),
                )
            }
        }

        val sources = ArrayList<Path>()
        activeConfigPath?.let(sources::add)
        if (enablePreMixin) sources.add(coreDirectory.resolve("mixin_pre.json"))
        if (enablePostMixin) sources.add(coreDirectory.resolve("mixin_post.json"))
        if (includeRunningConfig) sources.add(coreDirectory.resolve("running_config.json"))

        for (fileName in referencedRuleSetFiles(sources)) {
            val key = logicalKey(fileName)
            if (!existingKeys.add(key)) continue
            val category = getCategory(fileName)
            result.add(
                RuleSetFileInfo(
                    fileName = fileName,
                    fullPath = rulesetsDirectory.resolve(fileName).toAbsolutePath().normalize(),
                    sizeBytes = 0L,
                    lastWriteTime = null,
                    remoteUrl = buildUrl(baseUrl, fileName),
                    isUpdatable = category.isNotEmpty(),
                    category = if (category.isNotEmpty()) category else RuleSetStatus.CUSTOM,
                    status = RuleSetStatus.MISSING,
                ),
            )
        }

        val pendingKeys = pendingLogicalKeys()
        if (pendingKeys.isNotEmpty()) {
            for (info in result) {
                if (logicalKey(info.fileName) in pendingKeys) info.status = RuleSetStatus.PENDING
            }
        }
        return result
    }

    /**
     * Extracts local rule-set file references from a config/Mixin/running config.
     * JSONC comments and trailing commas are accepted; unreadable sources are skipped.
     */
    fun referencedRuleSetFiles(configPaths: Iterable<Path>): List<String> {
        val seen = LinkedHashMap<String, String>()
        for (path in configPaths) {
            if (!Files.isRegularFile(path)) continue
            val root = try {
                parseJsonObject(FileSupport.readText(path), path.toString(), allowEmpty = true)
            } catch (_: Exception) {
                continue
            }
            val ruleSets = (root["route"] as? JsonObject)?.get("rule_set") as? JsonArray ?: continue
            for (entry in ruleSets) {
                if (entry !is JsonObject) continue
                val type = stringValue(entry["type"])
                if (type != null && !type.equals("local", ignoreCase = true)) continue
                val rawPath = stringValue(entry["path"])?.takeIf { it.isNotEmpty() } ?: continue
                val normalized = rawPath.replace('\\', '/')
                if (isInsideQueueDirectory(normalized, ".compiled") || isInsideQueueDirectory(normalized, PENDING_DIRECTORY_NAME)) continue
                val fileName = normalized.substringAfterLast('/')
                if (fileName.isEmpty()) continue
                val key = fileName.lowercase(Locale.ROOT)
                if (key !in seen) seen[key] = fileName
            }
        }
        return seen.values.toList()
    }

    /**
     * Ensures one rule set is available. Managed names try SRS then JSON;
     * custom JSON files are never downloaded and are retained as source.
     */
    @JvmOverloads
    fun acquireRuleSet(
        fileName: String,
        coreRunning: Boolean = false,
        force: Boolean = false,
        baseUrl: String = defaultBaseUrl,
    ): RuleSetAcquireResult {
        val safeName = fileName.replace('\\', '/').substringAfterLast('/')
        require(safeName.isNotEmpty() && safeName !in setOf(".", "..")) { "Invalid rule-set file name: $fileName" }
        val category = getCategory(safeName)
        if (category.isEmpty()) {
            val target = rulesetsDirectory.resolve(safeName)
            val present = try {
                Files.isRegularFile(target) && Files.size(target) > 0L
            } catch (_: Exception) {
                false
            }
            return RuleSetAcquireResult(
                fileName = safeName,
                outcome = if (present) RuleSetOutcome.PRESENT else RuleSetOutcome.CUSTOM,
                destination = if (present) target.toAbsolutePath().normalize() else null,
                format = RuleSetFormat.SOURCE,
            )
        }

        val stem = bareName(safeName)
        val srsName = "$stem.srs"
        val jsonName = "$stem.json"
        val activeSrs = rulesetsDirectory.resolve(srsName)
        val activeJson = rulesetsDirectory.resolve(jsonName)
        if (!force) {
            if (isNonEmptyFile(activeSrs)) {
                return RuleSetAcquireResult(safeName, RuleSetOutcome.PRESENT, activeSrs.toAbsolutePath().normalize(), RuleSetFormat.BINARY)
            }
            if (isNonEmptyFile(activeJson)) {
                return RuleSetAcquireResult(safeName, RuleSetOutcome.PRESENT, activeJson.toAbsolutePath().normalize(), RuleSetFormat.SOURCE)
            }
        }

        val builtJsonUrl = buildUrl(baseUrl, jsonName)
        val jsonUrl: String
        val srsUrl: String?
        if (builtJsonUrl.endsWith(".srs", ignoreCase = true)) {
            srsUrl = builtJsonUrl
            jsonUrl = builtJsonUrl.dropLast(4) + ".json"
        } else {
            jsonUrl = builtJsonUrl
            srsUrl = if (builtJsonUrl.endsWith(".json", ignoreCase = true)) builtJsonUrl.dropLast(5) + ".srs" else null
        }

        var srsError: String? = null
        if (srsUrl != null) {
            try {
                val bytes = downloadWithMirror(srsUrl)
                if (validate(srsName, bytes)) {
                    return try {
                        commitPayload(srsName, bytes, RuleSetFormat.BINARY, coreRunning, fallbackToJson = false)
                    } catch (error: IOException) {
                        failed(safeName, "写入 $srsName 失败：${error.message}")
                    }
                }
                srsError = "SRS 内容校验失败"
            } catch (error: IOException) {
                srsError = error.message ?: "SRS 不可用"
            }
        }

        return try {
            val bytes = downloadWithMirror(jsonUrl)
            if (!validate(jsonName, bytes)) {
                failed(safeName, "JSON 规则集内容校验失败（SRS: ${srsError ?: "未尝试"}）")
            } else {
                try {
                    commitPayload(
                        jsonName,
                        bytes,
                        RuleSetFormat.SOURCE,
                        coreRunning,
                        fallbackToJson = srsUrl != null,
                    )
                } catch (error: IOException) {
                    failed(safeName, "写入 $jsonName 失败：${error.message}")
                }
            }
        } catch (error: IOException) {
            failed(safeName, "规则集下载失败（SRS: ${srsError ?: "未尝试"}；JSON: ${error.message}）")
        }
    }

    /**
     * Force-updates all active/referenced managed sets. Duplicate .json/.srs
     * views of the same managed stem are coalesced. Custom sets are untouched.
     */
    @JvmOverloads
    fun updateAll(
        coreRunning: Boolean,
        baseUrl: String = defaultBaseUrl,
        activeConfigPath: Path? = coreDirectory.resolve("config.json").takeIf { Files.isRegularFile(it) },
        enablePreMixin: Boolean = true,
        enablePostMixin: Boolean = true,
    ): List<RuleSetAcquireResult> {
        val results = ArrayList<RuleSetAcquireResult>()
        val handled = HashSet<String>()
        for (info in scan(
            activeConfigPath = activeConfigPath,
            enablePreMixin = enablePreMixin,
            enablePostMixin = enablePostMixin,
            baseUrl = baseUrl,
        )) {
            if (!info.isUpdatable) continue
            val key = logicalKey(info.fileName).lowercase(Locale.ROOT)
            if (!handled.add(key)) continue
            results.add(acquireRuleSet(info.fileName, coreRunning = coreRunning, force = true, baseUrl = baseUrl))
        }
        return results
    }

    /**
     * Promotes queued .srs or .json files from .pending/ into the active directory with atomic rename.
     * Call only while the core is stopped, before a start/reload. Invalid queued
     * files are dropped; failed promotions remain queued for a later retry.
     */
    fun applyPending(): Int {
        if (!Files.isDirectory(pendingDirectory)) return 0
        var applied = 0
        val pendingFiles = try {
            Files.newDirectoryStream(pendingDirectory).use { stream ->
                stream.filter { path ->
                    Files.isRegularFile(path) &&
                        (path.fileName.toString().endsWith(".json", ignoreCase = true) ||
                            path.fileName.toString().endsWith(".srs", ignoreCase = true))
                }
            }.sortedBy { it.fileName.toString() }
        } catch (_: IOException) {
            emptyList()
        }
        // A managed stem can briefly have both representations queued (for example
        // an SRS queued earlier and a newest JSON fallback). Only the newest queued
        // representation for each logical stem may win; ties favor the source
        // fallback, which is the safest form and never worse than an older binary.
        val winners = LinkedHashMap<String, Path>()
        for (candidate in pendingFiles) {
            val key = logicalKey(candidate.fileName.toString())
            val incumbent = winners[key]
            if (incumbent == null || isNewerQueued(candidate, incumbent)) winners[key] = candidate
        }
        for (duplicate in pendingFiles) {
            val winner = winners[logicalKey(duplicate.fileName.toString())]
            if (winner != null && duplicate != winner) {
                try {
                    Files.deleteIfExists(duplicate)
                } catch (_: IOException) {
                    // The winner still commits; a stale duplicate cannot override it below.
                }
            }
        }
        for (pendingPath in winners.values) {
            val fileName = pendingPath.fileName.toString()
            try {
                val bytes = FileSupport.readBytes(pendingPath)
                if (!validate(fileName, bytes)) {
                    Files.deleteIfExists(pendingPath)
                    continue
                }
                Files.createDirectories(rulesetsDirectory)
                val target = rulesetsDirectory.resolve(fileName)
                FileSupport.moveReplacing(pendingPath, target)
                val format = if (fileName.endsWith(".srs", ignoreCase = true)) RuleSetFormat.BINARY else RuleSetFormat.SOURCE
                removeCounterpart(rulesetsDirectory, fileName, format)
                applied++
            } catch (_: Exception) {
                // Keep this item queued; other rule sets can still be committed.
            }
        }
        FileSupport.deleteEmptyDirectory(pendingDirectory)
        return applied
    }

    private fun isNewerQueued(candidate: Path, incumbent: Path): Boolean {
        val candidateTime = Files.getLastModifiedTime(candidate).toInstant()
        val incumbentTime = Files.getLastModifiedTime(incumbent).toInstant()
        if (candidateTime != incumbentTime) return candidateTime > incumbentTime
        val candidateName = candidate.fileName.toString()
        val incumbentName = incumbent.fileName.toString()
        return candidateName.endsWith(".json", ignoreCase = true) &&
            incumbentName.endsWith(".srs", ignoreCase = true)
    }

    /**
     * Keeps only the winning representation for a managed stem in the target
     * directory (active or pending). Runtime mapping prefers SRS, so a stale
     * active JSON/SRS pair must never shadow the just-committed format.
     */
    private fun removeCounterpart(directory: Path, fileName: String, format: RuleSetFormat) {
        if (getCategory(fileName).isEmpty()) return
        val otherName = bareName(fileName) + if (format == RuleSetFormat.BINARY) ".json" else ".srs"
        try {
            Files.deleteIfExists(directory.resolve(otherName))
        } catch (_: IOException) {
            // Canonical scan ordering still prefers SRS; a later update retries cleanup.
        }
    }

    fun countPendingRuleSets(): Int =
        if (!Files.isDirectory(pendingDirectory)) 0
        else try {
            Files.newDirectoryStream(pendingDirectory).use { stream ->
                stream.count { path ->
                    Files.isRegularFile(path) &&
                        (path.fileName.toString().endsWith(".json", ignoreCase = true) ||
                            path.fileName.toString().endsWith(".srs", ignoreCase = true))
                }
            }
        } catch (_: IOException) {
            0
        }

    private fun commitPayload(
        fileName: String,
        bytes: ByteArray,
        format: RuleSetFormat,
        coreRunning: Boolean,
        fallbackToJson: Boolean,
    ): RuleSetAcquireResult {
        val destination = (if (coreRunning) pendingDirectory else rulesetsDirectory).resolve(fileName)
        Files.createDirectories(destination.parent)
        val temp = destination.resolveSibling(".${destination.fileName}.${UUID.randomUUID()}.tmp")
        try {
            Files.write(temp, bytes, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
            if (!validate(fileName, FileSupport.readBytes(temp))) throw IOException("落盘后校验失败：$fileName")
            FileSupport.moveReplacing(temp, destination)
        } finally {
            Files.deleteIfExists(temp)
        }
        removeCounterpart(destination.parent, fileName, format)
        return RuleSetAcquireResult(
            fileName = fileName,
            outcome = if (coreRunning) RuleSetOutcome.PENDING else RuleSetOutcome.DOWNLOADED,
            destination = destination.toAbsolutePath().normalize(),
            format = format,
            fallbackToJson = fallbackToJson,
        )
    }

    private fun downloadWithMirror(url: String): ByteArray {
        val mirror = mirrorUrlFor(url)
        return try {
            download(url)
        } catch (error: IOException) {
            // Only a direct 404 means the managed resource is absent upstream; 429/5xx
            // and transport/empty-body failures may fall back to the jsDelivr mirror.
            if (mirror == null || (error is RuleSetHttpException && error.code == 404)) throw error
            try {
                download(mirror)
            } catch (mirrorError: IOException) {
                throw IOException(
                    "直连失败（${error.message ?: "网络错误"}）；镜像失败（${mirrorError.message ?: "网络错误"}）",
                    error,
                )
            }
        }
    }

    private fun download(url: String): ByteArray {
        val request = Request.Builder().url(url).header("User-Agent", userAgent).get().build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw RuleSetHttpException(response.code, url)
            val bytes = BoundedIo.readResponse(response, MAX_RULESET_RESPONSE_BYTES, "规则集响应")
            if (bytes.isEmpty()) throw RuleSetEmptyBodyException(url)
            return bytes
        }
    }

    /**
     * Only the stock MetaCubeX raw source gets the jsDelivr fallback. Custom
     * mirrors/templates are respected verbatim and never redirected.
     */
    private fun mirrorUrlFor(url: String): String? {
        if (!url.startsWith(DEFAULT_RAW_PREFIX)) return null
        return MIRROR_PREFIX + url.substring(DEFAULT_RAW_PREFIX.length)
    }

    private class RuleSetHttpException(val code: Int, url: String) : IOException("HTTP $code ($url)")

    private class RuleSetEmptyBodyException(url: String) : IOException("规则集响应为空：$url")

    private fun failed(fileName: String, error: String) =
        RuleSetAcquireResult(fileName, RuleSetOutcome.FAILED, error = error)

    private fun pendingLogicalKeys(): Set<String> {
        if (!Files.isDirectory(pendingDirectory)) return emptySet()
        return try {
            Files.newDirectoryStream(pendingDirectory).use { stream ->
                stream.filter { path ->
                    Files.isRegularFile(path) &&
                        (path.fileName.toString().endsWith(".json", ignoreCase = true) ||
                            path.fileName.toString().endsWith(".srs", ignoreCase = true))
                }.map { logicalKey(it.fileName.toString()) }.toHashSet()
            }
        } catch (_: IOException) {
            emptySet()
        }
    }

    private fun logicalKey(fileName: String): String {
        val category = getCategory(fileName)
        return if (category.isNotEmpty()) "managed:${bareName(fileName).lowercase(Locale.ROOT)}"
        else "file:${fileName.lowercase(Locale.ROOT)}"
    }

    private fun isNonEmptyFile(path: Path): Boolean = try {
        Files.isRegularFile(path) && Files.size(path) > 0L
    } catch (_: Exception) {
        false
    }

    private fun isInsideQueueDirectory(path: String, directoryName: String): Boolean {
        val normalized = path.replace('\\', '/').trimEnd('/')
        val index = normalized.lastIndexOf('/')
        if (index <= 0) return false
        val parent = normalized.substring(0, index).substringAfterLast('/')
        return parent.equals(directoryName, ignoreCase = true)
    }

    companion object {
        const val DEFAULT_BASE_URL: String =
            "https://raw.githubusercontent.com/MetaCubeX/meta-rules-dat/sing/geo/{category}/{short}.json"
        private const val DEFAULT_RAW_PREFIX: String =
            "https://raw.githubusercontent.com/MetaCubeX/meta-rules-dat/sing/"
        private const val MIRROR_PREFIX: String =
            "https://fastly.jsdelivr.net/gh/MetaCubeX/meta-rules-dat@sing/"
        const val RULE_SET_USER_AGENT: String = "SingBoxWinUI"
        const val PENDING_DIRECTORY_NAME: String = ".pending"
        const val MAX_RULESET_RESPONSE_BYTES: Int = 32 * 1024 * 1024

        private fun stringValue(element: Any?): String? =
            (element as? JsonPrimitive)?.takeIf { it.isString }?.content

        @JvmStatic
        fun getCategory(fileName: String): String = when {
            fileName.startsWith("geosite_", ignoreCase = true) -> "geosite"
            fileName.startsWith("geoip_", ignoreCase = true) -> "geoip"
            else -> ""
        }

        private fun bareName(fileName: String): String =
            fileName.substringBeforeLast('.', missingDelimiterValue = fileName)

        @JvmStatic
        fun getShortName(fileName: String): String {
            val bare = bareName(fileName)
            val category = getCategory(fileName)
            return if (category.isEmpty()) bare else bare.substring(category.length).trimStart('_')
        }

        @JvmStatic
        fun buildUrl(template: String, fileName: String): String {
            val category = getCategory(fileName).ifEmpty { "geosite" }
            val source = if (template.isBlank()) DEFAULT_BASE_URL else template
            return source
                .replace("{category}", category, ignoreCase = true)
                .replace("{short}", getShortName(fileName), ignoreCase = true)
                .replace("{name}", bareName(fileName), ignoreCase = true)
                .replace("{file}", fileName, ignoreCase = true)
        }

        /** SRS = at least 16 bytes with ASCII "SRS" magic; source = object with version + rules array. */
        @JvmStatic
        fun validate(fileName: String, bytes: ByteArray): Boolean {
            if (bytes.size < 16) return false
            if (fileName.endsWith(".srs", ignoreCase = true)) {
                return bytes[0] == 'S'.code.toByte() && bytes[1] == 'R'.code.toByte() && bytes[2] == 'S'.code.toByte()
            }
            return try {
                val root = RelaxedJson.parseToJsonElement(bytes.toString(FileSupport.UTF8)) as? JsonObject ?: return false
                root.containsKey("version") && root["rules"] is JsonArray
            } catch (_: Exception) {
                false
            }
        }
    }
}
