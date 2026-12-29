package io.github.hoomarck.singboxmd.coresync

import io.github.hoomarck.singboxmd.coreconfig.ConfigSyntaxException
import io.github.hoomarck.singboxmd.coreconfig.ProfileItem
import io.github.hoomarck.singboxmd.coreconfig.ProfileStore
import io.github.hoomarck.singboxmd.coreconfig.SharedJson
import io.github.hoomarck.singboxmd.coreconfig.parseJsonObject
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

/** Subscription-Userinfo fields; each component is optional and missing components keep prior values. */
data class SubscriptionUserInfo(
    val uploadBytes: Long? = null,
    val downloadBytes: Long? = null,
    val totalBytes: Long? = null,
    val expireTimestamp: Long? = null,
)

/** Node count and the first tag-based traffic/expiry fallback hints. */
data class ProfileSummary(
    val nodeCount: Int = 0,
    val trafficHint: String = "",
    val expireHint: String = "",
) {
    companion object {
        @JvmField
        val EMPTY: ProfileSummary = ProfileSummary()
    }
}

/**
 * Profile store, transport and summary parsing ported from Windows
 * ProfileManagerService. Methods are synchronous; Android callers run them on
 * an IO dispatcher. The HTTP client is injected so MockWebServer can be used.
 */
class ProfileManager(
    private val coreDirectory: Path,
    private val client: OkHttpClient? = null,
    private val clock: Clock = Clock.systemUTC(),
    private val userAgent: String = WINDOWS_USER_AGENT,
    private val settingsStore: AppSettingsAstStore = AppSettingsAstStore(coreDirectory),
) {
    // Local-only operations must never construct an HTTP client (and its
    // dispatcher threads/connection pool): only downloads materialize it.
    private val httpClientDelegate = lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        client ?: HttpClients.defaultClient()
    }
    private val httpClient: OkHttpClient get() = httpClientDelegate.value

    /** Test/diagnostic hook: whether the lazy network client has been materialized. */
    internal val isHttpClientInitialized: Boolean get() = httpClientDelegate.isInitialized()

    private val profilesDirectory: Path = coreDirectory.resolve("profiles")
    private val storePath: Path = coreDirectory.resolve("profiles.json")
    private val mutableProfiles: MutableList<ProfileItem> = ArrayList()

    /** Snapshot of metadata in profiles.json. Active state is exposed separately as activeProfileId. */
    val profiles: List<ProfileItem> get() = mutableProfiles.toList()

    var activeProfileId: String = ""
        private set

    val activeProfile: ProfileItem?
        get() = mutableProfiles.firstOrNull { it.id == activeProfileId }

    fun activeProfilePath(): Path? = activeProfile?.let(::getProfilePath)

    fun getProfilePath(item: ProfileItem): Path {
        val base = profilesDirectory.toAbsolutePath().normalize()
        val target = base.resolve(item.fileName).normalize()
        require(item.fileName.isNotEmpty() && target != base && target.startsWith(base)) {
            "Invalid profile fileName: ${item.fileName}"
        }
        return target
    }

    /** Loads profiles.json, migrates legacy config.json when empty, and backfills old tag hints. */
    fun load() {
        Files.createDirectories(profilesDirectory)
        activeProfileId = try {
            (settingsStore.readSharedSettings()["ActiveProfileId"] as? JsonPrimitive)
                ?.takeIf { it.isString }?.content ?: ""
        } catch (_: Exception) {
            ""
        }
        mutableProfiles.clear()
        if (Files.isRegularFile(storePath)) {
            try {
                val decoded = SharedJson.decodeFromString(
                    ProfileStore.serializer(),
                    FileSupport.readText(storePath),
                )
                mutableProfiles.addAll(decoded.profiles)
            } catch (_: Exception) {
                mutableProfiles.clear()
            }
        }
        if (mutableProfiles.isEmpty()) {
            // Migrate legacy config.json only on a truly fresh store. An existing
            // profiles.json with an empty Profiles list (for example after deleting
            // the last subscription) must never resurrect a ghost default entry.
            val legacyConfig = coreDirectory.resolve("config.json")
            if (!Files.exists(storePath) && Files.isRegularFile(legacyConfig)) {
                migrateDefaultConfig()
            } else if (activeProfileId.isNotEmpty()) {
                activeProfileId = ""
                settingsStore.patchActiveProfileId("")
            }
            return
        }
        if (activeProfileId.isEmpty() || mutableProfiles.none { it.id == activeProfileId }) {
            activeProfileId = mutableProfiles.first().id
            settingsStore.patchActiveProfileId(activeProfileId)
        }
        backfillTagHints()
    }

    /** Saves the PascalCase profiles.json atomically. ActiveProfileId lives in app_settings.json. */
    fun save() {
        val store = ProfileStore(mutableProfiles.toList())
        Files.createDirectories(coreDirectory)
        FileSupport.writeTextAtomically(storePath, SharedJson.encodeToString(ProfileStore.serializer(), store))
    }

    fun findById(id: String): ProfileItem? = mutableProfiles.firstOrNull { it.id == id }

    fun importOnline(name: String, url: String, intervalMinutes: Int): ProfileItem {
        val id = newId()
        val fileName = "$id.json"
        val path = profilesDirectory.resolve(fileName)
        val downloaded = download(url.trim())
        val item = ProfileItem(
            id = id,
            name = if (name.isBlank()) "订阅 ${mutableProfiles.size + 1}" else name.trim(),
            isRemote = true,
            url = url.trim(),
            fileName = fileName,
            updateIntervalMinutes = intervalMinutes,
            lastUpdated = nowText(),
        ).let { applyUserInfo(it, downloaded.userInfo) }
            .let { applySummary(it, parseSummaryText(downloaded.text)) }
        Files.createDirectories(profilesDirectory)
        FileSupport.writeAtomically(path, downloaded.text.toByteArray(FileSupport.UTF8))
        mutableProfiles.add(item)
        save()
        return item
    }

    /** Validates and copies a local JSON config into profiles/<generated-id>.json. */
    fun importLocal(sourcePath: Path, name: String? = null): ProfileItem {
        val text = FileSupport.readText(sourcePath)
        val resolvedName = if (name.isNullOrBlank()) {
            sourcePath.fileName.toString().substringBeforeLast('.')
        } else {
            name.trim()
        }
        return storeLocalProfile(text, resolvedName, sourcePath.toString())
    }

    /**
     * Validates JSON text pasted from the clipboard or received through a QR code
     * and stores it as a local profile. Invalid or non-object JSON throws IOException
     * without touching profiles.json or profiles/.
     */
    fun importLocalText(text: String, name: String? = null): ProfileItem =
        storeLocalProfile(text, name, "本地配置文本")

    private fun storeLocalProfile(text: String, name: String?, sourceLabel: String): ProfileItem {
        validateProfileText(text, sourceLabel)
        val id = newId()
        val fileName = "$id.json"
        val target = profilesDirectory.resolve(fileName)
        Files.createDirectories(profilesDirectory)
        FileSupport.writeTextAtomically(target, text)
        val item = ProfileItem(
            id = id,
            name = if (name.isNullOrBlank()) "本地配置 ${mutableProfiles.size + 1}" else name.trim(),
            isRemote = false,
            fileName = fileName,
            lastUpdated = nowText(),
        ).let { applySummary(it, parseSummaryText(text)) }
        mutableProfiles.add(item)
        save()
        return item
    }

    /** Downloads and validates a remote update before replacing its profile file. */
    fun updateProfile(item: ProfileItem): ProfileItem? {
        if (!item.isRemote || item.url.isBlank()) return null
        val target = getProfilePath(item)
        val downloaded = download(item.url.trim())
        val updated = applySummary(
            applyUserInfo(item.copy(lastUpdated = nowText()), downloaded.userInfo),
            parseSummaryText(downloaded.text),
        )
        FileSupport.writeAtomically(target, downloaded.text.toByteArray(FileSupport.UTF8))
        val index = mutableProfiles.indexOfFirst { it.id == item.id }
        if (index >= 0) mutableProfiles[index] = updated
        save()
        return updated
    }

    fun isDue(item: ProfileItem, now: Instant = clock.instant()): Boolean {
        if (!item.isRemote || item.updateIntervalMinutes <= 0) return false
        val last = item.lastUpdated?.let { value ->
            try {
                OffsetDateTime.parse(value).toInstant()
            } catch (_: Exception) {
                null
            }
        } ?: return true
        return now.toEpochMilli() - last.toEpochMilli() >= item.updateIntervalMinutes * 60_000L
    }

    fun setActive(item: ProfileItem): Boolean {
        if (item.id == activeProfileId) return false
        val found = findById(item.id) ?: return false
        mutableProfiles.replaceAll { current -> if (current.id == found.id) found else current }
        activeProfileId = found.id
        settingsStore.patchActiveProfileId(activeProfileId)
        save()
        return true
    }

    fun delete(item: ProfileItem): Boolean {
        val index = mutableProfiles.indexOfFirst { it.id == item.id }
        if (index < 0) return false
        val stored = mutableProfiles[index]
        try {
            Files.deleteIfExists(getProfilePath(stored))
        } catch (_: Exception) {
            // Windows ignores file deletion failures and still removes the metadata entry.
        }
        mutableProfiles.removeAt(index)
        if (mutableProfiles.isEmpty()) {
            if (activeProfileId.isNotEmpty() || item.id == activeProfileId) {
                activeProfileId = ""
                settingsStore.patchActiveProfileId("")
            }
        } else if (item.id == activeProfileId || mutableProfiles.none { it.id == activeProfileId }) {
            activeProfileId = mutableProfiles.first().id
            settingsStore.patchActiveProfileId(activeProfileId)
        }
        save()
        return true
    }

    /** Reads the stored JSON (or JSONC) configuration body for copy/export/QR sharing. */
    fun readProfileConfig(item: ProfileItem): String = FileSupport.readText(getProfilePath(item))

    /**
     * Creates a subscription from the unified manual editor: a URL imports online
     * with the same download/validation path as Windows; a blank URL creates a
     * local profile containing a valid minimal sing-box configuration.
     */
    fun addProfile(name: String, url: String, intervalMinutes: Int): ProfileItem {
        val normalizedName = name.trim()
        require(normalizedName.isNotEmpty()) { "Subscription name is required" }
        require(intervalMinutes >= 0) { "Update interval must not be negative" }
        val normalizedUrl = url.trim()
        return if (normalizedUrl.isEmpty()) {
            createLocal(normalizedName)
        } else {
            requireSupportedSubscriptionUrl(normalizedUrl)
            importOnline(normalizedName, normalizedUrl, intervalMinutes)
        }
    }

    /** Creates a validated local profile without going through a SAF file picker. */
    fun createLocal(name: String, configText: String = DEFAULT_LOCAL_CONFIG): ProfileItem {
        val normalizedName = name.trim()
        require(normalizedName.isNotEmpty()) { "Subscription name is required" }
        validateProfileText(configText, "manual")
        val id = newId()
        val fileName = "$id.json"
        val target = profilesDirectory.resolve(fileName)
        Files.createDirectories(profilesDirectory)
        FileSupport.writeAtomically(target, configText.toByteArray(FileSupport.UTF8))
        val item = ProfileItem(
            id = id,
            name = normalizedName,
            isRemote = false,
            url = "",
            fileName = fileName,
            updateIntervalMinutes = 0,
            lastUpdated = nowText(),
        ).let { applySummary(it, parseSummaryText(configText)) }
        mutableProfiles.add(item)
        save()
        return item
    }

    /**
     * Metadata-only edit, matching Windows ProfileManagerService.UpdateMetadata:
     * Name, IsRemote/Url and UpdateIntervalMinutes are persisted in profiles.json.
     * A remote URL is required; a local profile stays local when URL is blank and
     * becomes online when a supported URL is supplied. Local auto-update is always 0.
     */
    fun updateProfileMetadata(item: ProfileItem, name: String, url: String, intervalMinutes: Int): ProfileItem {
        val index = mutableProfiles.indexOfFirst { it.id == item.id }
        require(index >= 0) { "Profile not found: ${item.id}" }
        val stored = mutableProfiles[index]
        val normalizedName = name.trim()
        require(normalizedName.isNotEmpty()) { "Subscription name is required" }
        require(intervalMinutes >= 0) { "Update interval must not be negative" }
        val normalizedUrl = url.trim()
        val remote = stored.isRemote || normalizedUrl.isNotEmpty()
        if (remote) requireSupportedSubscriptionUrl(normalizedUrl)
        val updated = stored.copy(
            name = normalizedName,
            isRemote = remote,
            url = if (remote) normalizedUrl else "",
            updateIntervalMinutes = if (remote) intervalMinutes else 0,
        )
        mutableProfiles[index] = updated
        save()
        return updated
    }

    private fun migrateDefaultConfig() {
        val source = coreDirectory.resolve("config.json")
        val id = newId()
        val fileName = "$id.json"
        val target = profilesDirectory.resolve(fileName)
        val text = try {
            if (Files.isRegularFile(source)) {
                val copied = FileSupport.readText(source)
                FileSupport.writeTextAtomically(target, copied)
                copied
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
        var item = ProfileItem(
            id = id,
            name = "默认配置",
            isRemote = false,
            fileName = fileName,
            lastUpdated = nowText(),
        )
        if (text != null) item = applySummary(item, parseSummaryText(text))
        mutableProfiles.add(item)
        activeProfileId = item.id
        settingsStore.patchActiveProfileId(activeProfileId)
        save()
    }

    private fun backfillTagHints() {
        var changed = false
        for (index in mutableProfiles.indices) {
            val profile = mutableProfiles[index]
            if (profile.parsedTrafficHint.isNotEmpty() ||
                profile.parsedExpireHint.isNotEmpty() ||
                profile.totalBytes != null
            ) {
                continue
            }
            val path = getProfilePath(profile)
            if (!Files.isRegularFile(path)) continue
            mutableProfiles[index] = applySummary(profile, parseSummary(path))
            changed = true
        }
        if (changed) save()
    }

    private fun nowText(): String =
        OffsetDateTime.now(clock.withZone(ZoneId.systemDefault())).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)

    private fun newId(): String = UUID.randomUUID().toString().replace("-", "")

    private fun download(url: String): DownloadedProfile {
        val request = Request.Builder().url(url).header("User-Agent", userAgent).get().build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("订阅下载失败：HTTP ${response.code} ($url)")
            val userInfo = parseSubscriptionUserInfo(response.headers("Subscription-Userinfo").firstOrNull())
            val bytes = BoundedIo.readResponse(response, MAX_PROFILE_RESPONSE_BYTES, "订阅响应")
            if (bytes.isEmpty()) throw IOException("订阅响应为空：$url")
            val text = bytes.toString(FileSupport.UTF8)
            validateProfileText(text, url)
            return DownloadedProfile(text, userInfo)
        }
    }

    private data class DownloadedProfile(val text: String, val userInfo: SubscriptionUserInfo?)

    companion object {
        const val WINDOWS_USER_AGENT: String = "sing-box/1.13.7"
        const val MAX_PROFILE_RESPONSE_BYTES: Int = 16 * 1024 * 1024
        const val DEFAULT_LOCAL_CONFIG: String = "{\"outbounds\":[{\"type\":\"direct\",\"tag\":\"direct\"}]}"

        /** Same scheme rule as Windows import / Android controller URL validation. */
        @JvmStatic
        fun isSupportedSubscriptionUrl(url: String): Boolean {
            val trimmed = url.trim()
            return trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true)
        }

        private fun requireSupportedSubscriptionUrl(url: String) {
            require(isSupportedSubscriptionUrl(url)) { "Subscription URL must start with http:// or https://" }
        }

        private val NON_NODE_TYPES = setOf("direct", "block", "dns", "selector", "urltest")
        // Explicit Unicode classes work unchanged in both the JVM Pattern engine
        // and Android's ICU-backed PatternNative. Do not use JVM-only inline
        // UNICODE flags here: Android ICU rejects them while initializing the
        // companion object. \p{Z} covers U+3000/NBSP; \p{Nd} covers fullwidth digits.
        private const val UNICODE_SPACE = """[\s\p{Z}]"""
        private const val UNICODE_DIGIT = """[\d\p{Nd}]"""
        private const val UNICODE_NUMBER = """[\d\p{Nd}.]"""
        private val REMAINING_TRAFFIC = Regex(
            """(剩余流量|剩余)[:：]${UNICODE_SPACE}*(${UNICODE_NUMBER}+${UNICODE_SPACE}*[KMGT]B)""",
            RegexOption.IGNORE_CASE,
        )
        private val USED_TRAFFIC = Regex(
            """(已用|已使用)[:：]${UNICODE_SPACE}*(${UNICODE_NUMBER}+${UNICODE_SPACE}*[KMGT]B)""",
            RegexOption.IGNORE_CASE,
        )
        private val EXPIRE_DATE = Regex(
            """(套餐到期|到期|过期|Expire)[:：]?${UNICODE_SPACE}*(${UNICODE_DIGIT}{4}[-/.]${UNICODE_DIGIT}{1,2}[-/.]${UNICODE_DIGIT}{1,2})""",
            RegexOption.IGNORE_CASE,
        )

        /** Parses the first Subscription-Userinfo header; malformed parts are ignored. */
        @JvmStatic
        fun parseSubscriptionUserInfo(raw: String?): SubscriptionUserInfo? {
            if (raw.isNullOrBlank()) return null
            var upload: Long? = null
            var download: Long? = null
            var total: Long? = null
            var expire: Long? = null
            for (part in raw.split(';').map { it.trim() }.filter { it.isNotEmpty() }) {
                val pair = part.split('=', limit = 2).map { it.trim() }
                if (pair.size != 2) continue
                val number = pair[1].toLongOrNull() ?: continue
                when (pair[0].lowercase(Locale.ROOT)) {
                    "upload" -> upload = number
                    "download" -> download = number
                    "total" -> total = number
                    "expire" -> expire = number.takeIf { it > 0 }
                }
            }
            if (upload == null && download == null && total == null && expire == null) return null
            return SubscriptionUserInfo(upload, download, total, expire)
        }

        /** Parses valid relaxed JSON, returns empty summary for missing/invalid files. */
        @JvmStatic
        fun parseSummary(configPath: Path): ProfileSummary = try {
            if (!Files.isRegularFile(configPath)) ProfileSummary.EMPTY
            else parseSummaryText(FileSupport.readText(configPath))
        } catch (_: Exception) {
            ProfileSummary.EMPTY
        }

        @JvmStatic
        fun parseSummaryText(text: String): ProfileSummary {
            val root: JsonObject = try {
                parseJsonObject(text, "subscription", allowEmpty = true)
            } catch (_: Exception) {
                return ProfileSummary.EMPTY
            }
            val outbounds = root["outbounds"] as? JsonArray ?: return ProfileSummary.EMPTY
            var nodeCount = 0
            var traffic: String? = null
            var expire: String? = null
            for (node in outbounds.filterIsInstance<JsonObject>()) {
                val type = (node["type"] as? JsonPrimitive)?.contentOrNull ?: ""
                if (type.lowercase(Locale.ROOT) !in NON_NODE_TYPES) nodeCount++
                val tag = (node["tag"] as? JsonPrimitive)?.contentOrNull ?: ""
                if (tag.isEmpty()) continue
                if (traffic == null) {
                    val remaining = REMAINING_TRAFFIC.find(tag)
                    if (remaining != null) {
                        traffic = "剩余 ${remaining.groupValues[2].trim()}"
                    } else {
                        val used = USED_TRAFFIC.find(tag)
                        if (used != null) traffic = "已用 ${used.groupValues[2].trim()}"
                    }
                }
                if (expire == null) {
                    val date = EXPIRE_DATE.find(tag)
                    if (date != null) expire = date.groupValues[2].replace('/', '-').replace('.', '-')
                }
            }
            return ProfileSummary(nodeCount, traffic ?: "", expire ?: "")
        }

        private fun validateProfileText(text: String, source: String) {
            if (text.isBlank()) throw IOException("内容为空：$source")
            try {
                parseJsonObject(text, source)
            } catch (error: ConfigSyntaxException) {
                throw IOException("不是合法的 JSON 对象（$source）：${error.message}", error)
            }
        }

        private fun applyUserInfo(item: ProfileItem, info: SubscriptionUserInfo?): ProfileItem {
            if (info == null) return item
            return item.copy(
                uploadBytes = info.uploadBytes ?: item.uploadBytes,
                downloadBytes = info.downloadBytes ?: item.downloadBytes,
                totalBytes = info.totalBytes ?: item.totalBytes,
                expireTimestamp = info.expireTimestamp ?: item.expireTimestamp,
            )
        }

        private fun applySummary(item: ProfileItem, summary: ProfileSummary): ProfileItem = item.copy(
            nodeCount = summary.nodeCount,
            parsedTrafficHint = summary.trafficHint,
            parsedExpireHint = summary.expireHint,
        )
    }
}
