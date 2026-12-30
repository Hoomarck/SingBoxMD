package io.github.hoomarck.singboxmd.coresync

import io.github.hoomarck.singboxmd.coreconfig.AppSettings
import io.github.hoomarck.singboxmd.coreconfig.ProfileStore
import io.github.hoomarck.singboxmd.coreconfig.SharedHash
import io.github.hoomarck.singboxmd.coreconfig.SharedJson
import io.github.hoomarck.singboxmd.coreconfig.SyncManifest
import io.github.hoomarck.singboxmd.coreconfig.SyncState
import io.github.hoomarck.singboxmd.coreconfig.parseJsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.StringReader
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.util.Base64
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Local zip restore/backup and cross-device WebDAV sync.
 *
 * Contract: same zip as Windows, AST-preserving shared settings patching,
 * local-only sync_state.json, ETag-tolerant compare-before-push, safe extraction,
 * and computed sharedHash baselines.
 */
class BackupRestoreManager(
    val coreDirectory: Path,
    private val client: OkHttpClient? = null,
    private val clock: Clock = Clock.systemUTC(),
    private val defaultRuleSetBaseUrl: String = RuleSetManager.DEFAULT_BASE_URL,
) {
    // Local-only operations (zip export/restore, loadSyncState) must not
    // construct an HTTP client; only WebDAV calls materialize it.
    private val httpClientDelegate = lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        client ?: HttpClients.defaultClient()
    }
    private val httpClient: OkHttpClient get() = httpClientDelegate.value

    /** Test/diagnostic hook: whether the lazy network client has been materialized. */
    internal val isHttpClientInitialized: Boolean get() = httpClientDelegate.isInitialized()

    val androidSettingsStore: AndroidSettingsStore = AndroidSettingsStore(coreDirectory)
    val appSettingsStore: AppSettingsAstStore = AppSettingsAstStore(coreDirectory)
    val syncStatePath: Path = coreDirectory.resolve(SYNC_STATE_FILE_NAME)

    fun loadAndroidSettings(persistDefault: Boolean = false): AndroidSettings =
        androidSettingsStore.load(persistDefault)

    fun saveAndroidSettings(settings: AndroidSettings): String = androidSettingsStore.save(settings)

    fun ensureAndroidSettingsFile(): AndroidSettings = androidSettingsStore.load(persistDefault = true)

    fun readSharedSettings(): JsonObject = appSettingsStore.readSharedSettings()

    /** Patches only supplied shared keys into the original AST; unknown Windows fields survive. */
    fun updateSharedSettings(patch: JsonObject): JsonObject = appSettingsStore.patchSharedSettings(patch)

    fun updateSharedSettings(settings: AppSettings): JsonObject =
        appSettingsStore.patchSharedSettings(AppSettingsAst.sharedPatch(settings))

    // ---------------------------------------------------------------------
    // Manifest / hash / local baseline
    // ---------------------------------------------------------------------
    fun computeSharedHash(): String = SharedHash.compute(coreDirectory)

    fun buildManifest(revision: Int? = null): SyncManifest {
        val resolvedRevision = if (revision != null && revision > 0) revision
        else (loadSyncState()?.lastSyncedRevision ?: 0).coerceAtLeast(0) + 1
        return SyncManifest(
            schemaVersion = 1,
            revision = resolvedRevision,
            updatedAt = nowUtc(),
            sourceDevice = DEVICE_NAME,
            sharedHash = computeSharedHash(),
        )
    }

    /** Creates a local backup, ensuring Android settings exist so they are carried in the archive. */
    @JvmOverloads
    fun createBackup(revision: Int? = null, sanitizeCredentials: Boolean = false): ByteArray {
        ensureAndroidSettingsFile()
        return createBackup(buildManifest(revision), sanitizeCredentials)
    }

    /**
     * Packages only contract entries and appends sync_manifest.json; never includes sync_state.json.
     * With [sanitizeCredentials] the archive copy of android_settings.json has an empty
     * webDavPassword; the on-disk file and SharedHash inputs are left untouched.
     */
    fun createBackup(manifest: SyncManifest, sanitizeCredentials: Boolean = false): ByteArray {
        val buffer = ByteArrayOutputStream()
        ZipOutputStream(buffer, FileSupport.UTF8).use { zip ->
            for (relative in enumerateBackupFiles()) {
                val file = coreDirectory.resolve(relative)
                zip.putNextEntry(ZipEntry(relative.replace('\\', '/')))
                if (sanitizeCredentials && relative == ANDROID_SETTINGS_FILE_NAME) {
                    val settings = SharedJson.decodeFromString(
                        AndroidSettings.serializer(),
                        FileSupport.readText(file),
                    )
                    val sanitized = settings.copy(webDavPassword = "")
                    zip.write(
                        SharedJson.encodeToString(AndroidSettings.serializer(), sanitized)
                            .toByteArray(FileSupport.UTF8),
                    )
                } else {
                    Files.copy(file, zip)
                }
                zip.closeEntry()
            }
            zip.putNextEntry(ZipEntry(MANIFEST_FILE_NAME))
            zip.write(SharedJson.encodeToString(SyncManifest.serializer(), manifest).toByteArray(FileSupport.UTF8))
            zip.closeEntry()
        }
        return buffer.toByteArray()
    }

    fun tryReadManifest(zipBytes: ByteArray): SyncManifest? {
        return try {
            ZipInputStream(ByteArrayInputStream(zipBytes), FileSupport.UTF8).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val name = entry.name.replace('\\', '/')
                    if (name.equals(MANIFEST_FILE_NAME, ignoreCase = true)) {
                        val bytes = try {
                            BoundedIo.read(zip, MAX_MANIFEST_BYTES, "同步清单")
                        } catch (error: BoundedReadException) {
                            throw UnsafeArchiveException(error.message ?: "同步清单超过安全上限", error)
                        }
                        return SharedJson.decodeFromString(SyncManifest.serializer(), bytes.toString(FileSupport.UTF8))
                    }
                }
                null
            }
        } catch (error: UnsafeArchiveException) {
            throw error
        } catch (_: Exception) {
            null
        }
    }

    fun loadSyncState(): SyncState? {
        if (!Files.isRegularFile(syncStatePath)) return null
        return try {
            SharedJson.decodeFromString(SyncState.serializer(), FileSupport.readText(syncStatePath))
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Persists the raw (trimmed only) ETag and a hash baseline. Unlike the zip
     * entry manifest hash, the local baseline can be forced to a freshly
     * recomputed hash after restore.
     */
    fun recordSyncedState(
        etag: String?,
        manifest: SyncManifest?,
        overrideSharedHash: String? = null,
        overrideRevision: Int? = null,
    ): SyncState {
        val hash = overrideSharedHash?.takeIf { it.isNotBlank() }
            ?: manifest?.sharedHash?.takeIf { it.isNotBlank() }
            ?: computeSharedHash()
        val revision = overrideRevision ?: (manifest?.revision?.takeIf { it > 0 } ?: 0)
        val state = SyncState(
            lastSyncedEtag = etag?.trim()?.takeIf { it.isNotEmpty() },
            lastSyncedRevision = revision,
            lastSyncedSharedHash = hash,
            lastSyncedAt = nowUtc(),
        )
        writeSyncState(state)
        return state
    }

    private fun writeSyncState(state: SyncState) {
        FileSupport.writeTextAtomically(
            syncStatePath,
            SharedJson.encodeToString(SyncState.serializer(), state),
        )
    }

    private fun nowUtc(): String = Instant.now(clock).toString()

    private fun enumerateBackupFiles(): List<String> {
        val files = ArrayList<String>()
        for (name in ROOT_BACKUP_FILES) {
            if (Files.isRegularFile(coreDirectory.resolve(name))) files.add(name)
        }
        val profilesDirectory = coreDirectory.resolve("profiles")
        if (Files.isDirectory(profilesDirectory)) {
            val profileFiles = try {
                Files.newDirectoryStream(profilesDirectory).use { stream ->
                    stream.filter { Files.isRegularFile(it) && it.fileName.toString().endsWith(".json", ignoreCase = true) }
                }.map { it.fileName.toString() }.sorted()
            } catch (_: IOException) {
                emptyList()
            }
            for (fileName in profileFiles) files.add("profiles/$fileName")
        }
        return files
    }

    // ---------------------------------------------------------------------
    // Safe local zip restore
    // ---------------------------------------------------------------------
    /**
     * Validates every archive path before writing any entry. Restores ordinary
     * entries atomically, ignores archive sync_manifest/sync_state metadata,
     * recomputes sharedHash, writes local sync_state, and optionally repairs
     * missing rule sets via [RuleSetManager].
     */
    @JvmOverloads
    fun restore(
        zipBytes: ByteArray,
        responseEtag: String? = null,
        repairMissingRuleSets: Boolean = false,
        ruleSetManager: RuleSetManager? = null,
        coreRunning: Boolean = false,
        /**
         * True only for a WebDAV download. Local zip imports are not a cloud
         * baseline: they clear sync_state so the next backup cannot silently
         * skip uploading imported data.
         */
        fromCloud: Boolean = responseEtag != null,
        includeRunningConfigForRepair: Boolean = true,
    ): BackupRestoreResult {
        val entries = preserveWebDavPasswordIfNeeded(readAndValidateArchive(zipBytes))
        val manifest = tryReadManifest(zipBytes)
        val root = coreDirectory.toAbsolutePath().normalize()
        Files.createDirectories(root)
        val restored = commitStagedEntries(root, entries)

        val newHash = computeSharedHash()
        val computedState: SyncState?
        if (fromCloud) {
            computedState = SyncState(
                lastSyncedEtag = responseEtag?.trim()?.takeIf { it.isNotEmpty() },
                lastSyncedRevision = manifest?.revision?.takeIf { it > 0 } ?: 0,
                lastSyncedSharedHash = newHash,
                lastSyncedAt = nowUtc(),
            )
            writeSyncState(computedState)
        } else {
            // A local archive is authoritative for local data only. Keeping the
            // old cloud ETag/revision here would pair a stale ETag with the new
            // hash and make autoBackup believe the imported state is uploaded.
            computedState = null
            Files.deleteIfExists(syncStatePath)
        }

        val missing = ArrayList<String>()
        val missingCustom = ArrayList<String>()
        val repairs = ArrayList<RuleSetAcquireResult>()
        if (repairMissingRuleSets) {
            val manager = ruleSetManager ?: RuleSetManager(coreDirectory, defaultBaseUrl = defaultRuleSetBaseUrl)
            val shared = AppSettingsAstStore(coreDirectory).readSharedSettings()
            val preMixin = (shared["EnablePreMixin"] as? JsonPrimitive)?.booleanOrNull ?: true
            val postMixin = (shared["EnablePostMixin"] as? JsonPrimitive)?.booleanOrNull ?: true
            val configuredBase = (shared["RuleSetBaseUrl"] as? JsonPrimitive)
                ?.takeIf { it.isString }?.contentOrNull?.trim()
            val baseUrl = configuredBase?.takeIf { it.isNotEmpty() } ?: defaultRuleSetBaseUrl
            val infos = manager.scan(
                activeConfigPath = resolveActiveProfilePath(),
                enablePreMixin = preMixin,
                enablePostMixin = postMixin,
                includeRunningConfig = includeRunningConfigForRepair,
                baseUrl = baseUrl,
            )
            val missingInfos = infos.filter { it.status == RuleSetStatus.MISSING }
            for (info in missingInfos) {
                if (info.isUpdatable) missing.add(info.fileName) else missingCustom.add(info.fileName)
            }
            if (missing.isNotEmpty()) {
                val acquired = manager.updateAll(
                    coreRunning = coreRunning,
                    baseUrl = baseUrl,
                    activeConfigPath = resolveActiveProfilePath(),
                    enablePreMixin = preMixin,
                    enablePostMixin = postMixin,
                    force = false,
                    onlyMissing = true,
                    onlyUpdatable = true,
                )
                val byStem = missing.associateWith { target ->
                    val cat = RuleSetManager.getCategory(target)
                    val bare = target.substringBeforeLast('.', target)
                    if (cat.isNotEmpty()) "managed:" + bare.lowercase(Locale.ROOT) else "file:" + target.lowercase(Locale.ROOT)
                }
                for ((target, key) in byStem) {
                    acquired.firstOrNull {
                        val ic = RuleSetManager.getCategory(it.fileName)
                        val ib = it.fileName.substringBeforeLast('.', it.fileName)
                        val ik = if (ic.isNotEmpty()) "managed:" + ib.lowercase(Locale.ROOT) else "file:" + it.fileName.lowercase(Locale.ROOT)
                        ik == key
                    }?.let { repairs.add(it) }
                }
            }
        }
        return BackupRestoreResult(restored, manifest, newHash, computedState, missing, repairs, missingCustom)
    }

    private data class RestoreEntry(
        val originalName: String,
        val normalizedPath: String,
        val isDirectory: Boolean,
        val bytes: ByteArray,
    )

    /**
     * A sanitized local export intentionally blanks webDavPassword. When the
     * archive targets the same WebDAV account already configured on this device,
     * keep the locally saved password instead of wiping it during restore.
     */
    private fun preserveWebDavPasswordIfNeeded(entries: List<RestoreEntry>): List<RestoreEntry> {
        val index = entries.indexOfFirst {
            !it.isDirectory && it.normalizedPath == ANDROID_SETTINGS_FILE_NAME
        }
        if (index < 0) return entries
        val entry = entries[index]
        val incoming = try {
            SharedJson.decodeFromString(AndroidSettings.serializer(), entry.bytes.toString(FileSupport.UTF8))
        } catch (_: Exception) {
            return entries
        }
        if (incoming.webDavPassword.isNotEmpty()) return entries
        val local = runCatching { androidSettingsStore.load(persistDefault = false) }.getOrNull()
            ?: return entries
        if (local.webDavPassword.isEmpty() ||
            local.webDavUrl != incoming.webDavUrl ||
            local.webDavUsername != incoming.webDavUsername
        ) {
            return entries
        }
        val merged = incoming.copy(webDavPassword = local.webDavPassword)
        val updated = entries.toMutableList()
        updated[index] = entry.copy(
            bytes = SharedJson.encodeToString(AndroidSettings.serializer(), merged).toByteArray(FileSupport.UTF8),
        )
        return updated
    }

    private fun readAndValidateArchive(zipBytes: ByteArray): List<RestoreEntry> {
        val entries = ArrayList<RestoreEntry>()
        val seenPayloadPaths = HashSet<String>()
        var totalUncompressedBytes = 0L
        try {
            ZipInputStream(ByteArrayInputStream(zipBytes), FileSupport.UTF8).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entries.size >= MAX_ARCHIVE_ENTRIES) {
                        throw UnsafeArchiveException("备份包条目数超过 $MAX_ARCHIVE_ENTRIES 上限")
                    }
                    val original = entry.name
                    val normalized = normalizeArchivePath(original)
                    val directory = original.endsWith("/") || original.endsWith("\\")
                    val data = if (directory) {
                        ByteArray(0)
                    } else {
                        val bytes = try {
                            BoundedIo.read(zip, MAX_ARCHIVE_ENTRY_BYTES, "备份包条目 $original")
                        } catch (error: BoundedReadException) {
                            throw UnsafeArchiveException(error.message ?: "备份包条目超过安全上限", error)
                        }
                        totalUncompressedBytes += bytes.size.toLong()
                        if (totalUncompressedBytes > MAX_ARCHIVE_TOTAL_BYTES) {
                            throw UnsafeArchiveException("备份包解压总大小超过 $MAX_ARCHIVE_TOTAL_BYTES 字节上限")
                        }
                        bytes
                    }
                    val restoreEntry = RestoreEntry(original, normalized, directory, data)
                    if (!directory && !isMetadataEntry(normalized)) {
                        validateAllowedPayloadPath(restoreEntry)
                        if (!seenPayloadPaths.add(normalized.lowercase(Locale.ROOT))) {
                            throw UnsafeArchiveException("备份包包含重复条目：$original")
                        }
                        validatePayloadContent(restoreEntry)
                    }
                    entries.add(restoreEntry)
                    zip.closeEntry()
                }
            }
        } catch (error: UnsafeArchiveException) {
            throw error
        } catch (error: BoundedReadException) {
            throw UnsafeArchiveException(error.message ?: "备份包解压超过安全上限", error)
        } catch (error: IOException) {
            throw UnsafeArchiveException("备份包不是可读取的 zip：${error.message}", error)
        } catch (error: IllegalArgumentException) {
            throw UnsafeArchiveException("备份包条目非法：${error.message}", error)
        }
        if (entries.isEmpty()) throw UnsafeArchiveException("备份包为空或不是合法 zip")
        if (entries.none { !it.isDirectory && !isMetadataEntry(it.normalizedPath) }) {
            throw UnsafeArchiveException("备份包不包含可恢复的配置")
        }
        return entries
    }

    private fun isMetadataEntry(path: String): Boolean =
        path.equals(MANIFEST_FILE_NAME, ignoreCase = true) ||
            path.equals(SYNC_STATE_FILE_NAME, ignoreCase = true)

    /**
     * Restore is a config/profile contract, not a general filesystem unzip.
     * In particular rulesets, .pending, running_config and the process marker
     * are never payload entries: rulesets must go through RuleSetManager so a
     * running core can queue them in .pending, and the marker is owned by :bg.
     */
    private fun validateAllowedPayloadPath(entry: RestoreEntry) {
        val path = entry.normalizedPath
        if (path in ROOT_BACKUP_FILES) return
        if (path.startsWith("profiles/")) {
            val name = path.removePrefix("profiles/")
            if (name.isNotEmpty() &&
                '/' !in name &&
                '\\' !in name &&
                name != "." &&
                name != ".." &&
                !name.startsWith(".") &&
                name.endsWith(".json", ignoreCase = true)
            ) {
                return
            }
        }
        throw UnsafeArchiveException("备份包包含不在恢复契约中的条目：${entry.originalName}")
    }

    private fun validatePayloadContent(entry: RestoreEntry) {
        val path = entry.normalizedPath
        val text = entry.bytes.toString(FileSupport.UTF8)
        try {
            when (path) {
                "app_settings.json" -> SharedJson.decodeFromString(AppSettings.serializer(), text)
                "android_settings.json" -> SharedJson.decodeFromString(AndroidSettings.serializer(), text)
                "profiles.json" -> {
                    val store = SharedJson.decodeFromString(ProfileStore.serializer(), text)
                    for (profile in store.profiles) {
                        val fileName = profile.fileName
                        if (fileName.isEmpty() ||
                            fileName == "." ||
                            fileName == ".." ||
                            fileName.startsWith(".") ||
                            '/' in fileName ||
                            '\\' in fileName ||
                            ':' in fileName
                        ) {
                            throw UnsafeArchiveException("profiles.json 包含非法配置文件名：$fileName")
                        }
                    }
                }
                else -> parseJsonObject(text, path, allowEmpty = false)
            }
        } catch (error: Exception) {
            throw UnsafeArchiveException("备份包条目 $path 内容无效：${error.message}", error)
        }
    }

    /**
     * Stage every payload file outside the live tree, then commit with
     * per-file originals moved aside. Any commit failure rolls back all files
     * touched so callers never observe a half-restored configuration set.
     */
    private fun commitStagedEntries(root: Path, entries: List<RestoreEntry>): Int {
        val payload = entries.filter { !it.isDirectory && !isMetadataEntry(it.normalizedPath) }
        val nonce = UUID.randomUUID().toString()
        val staging = root.resolve(".restore-staging-$nonce")
        val backup = root.resolve(".restore-backup-$nonce")
        val committed = ArrayList<RestoreEntry>()
        try {
            for (entry in payload) {
                val staged = staging.resolve(entry.normalizedPath)
                Files.createDirectories(staged.parent)
                Files.write(staged, entry.bytes)
            }
            for (entry in payload) {
                val relative = entry.normalizedPath
                ensureNoSymlinkParents(root, relative)
                val target = root.resolve(relative).normalize()
                if (!target.startsWith(root) || target == root) {
                    throw UnsafeArchiveException("备份包包含非法路径：${entry.originalName}")
                }
                val staged = staging.resolve(relative)
                val backupPath = backup.resolve(relative)
                Files.createDirectories(target.parent)
                var hadExisting = false
                if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                    Files.createDirectories(backupPath.parent)
                    Files.move(target, backupPath, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
                    hadExisting = true
                }
                try {
                    Files.move(staged, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
                } catch (error: Exception) {
                    if (hadExisting) {
                        runCatching {
                            Files.move(backupPath, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
                        }
                    }
                    throw error
                }
                committed.add(entry)
            }
            return committed.size
        } catch (error: UnsafeArchiveException) {
            rollbackCommitted(root, backup, committed)
            throw error
        } catch (error: Exception) {
            rollbackCommitted(root, backup, committed)
            throw IOException("恢复提交失败，已回滚：${error.message}", error)
        } finally {
            runCatching { deleteTree(staging) }
            runCatching { deleteTree(backup) }
        }
    }

    private fun rollbackCommitted(root: Path, backup: Path, committed: List<RestoreEntry>) {
        for (entry in committed.asReversed()) {
            val target = root.resolve(entry.normalizedPath)
            val backupPath = backup.resolve(entry.normalizedPath)
            runCatching { Files.deleteIfExists(target) }
            if (Files.exists(backupPath, LinkOption.NOFOLLOW_LINKS)) {
                runCatching {
                    Files.createDirectories(target.parent)
                    Files.move(backupPath, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
                }
            }
        }
    }

    private fun deleteTree(path: Path) {
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return
        if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            Files.newDirectoryStream(path).use { stream ->
                for (child in stream) deleteTree(child)
            }
        }
        Files.deleteIfExists(path)
    }

    /** Resolve the restored active profile without letting ProfileManager create defaults. */
    private fun resolveActiveProfilePath(): Path? {
        val profilesFile = coreDirectory.resolve("profiles.json")
        if (Files.isRegularFile(profilesFile)) {
            try {
                val store = SharedJson.decodeFromString(
                    ProfileStore.serializer(),
                    FileSupport.readText(profilesFile),
                )
                val shared = AppSettingsAstStore(coreDirectory).readSharedSettings()
                val activeId = (shared["ActiveProfileId"] as? JsonPrimitive)
                    ?.takeIf { it.isString }?.contentOrNull
                val item = store.profiles.firstOrNull { it.id == activeId } ?: store.profiles.firstOrNull()
                val fileName = item?.fileName.orEmpty()
                if (fileName.isNotBlank() &&
                    !fileName.startsWith(".") &&
                    '/' !in fileName &&
                    '\\' !in fileName &&
                    fileName != ".."
                ) {
                    val base = coreDirectory.resolve("profiles").toAbsolutePath().normalize()
                    val candidate = base.resolve(fileName).normalize()
                    if (candidate.startsWith(base) && Files.isRegularFile(candidate)) return candidate
                }
            } catch (_: Exception) {
                // Fall back to the legacy root config below.
            }
        }
        return coreDirectory.resolve("config.json").takeIf { Files.isRegularFile(it) }
    }

    private fun normalizeArchivePath(rawName: String): String {
        if (rawName.isEmpty() || '\u0000' in rawName) throw UnsafeArchiveException("备份包包含非法空路径或 NUL")
        val slashed = rawName.replace('\\', '/')
        if (slashed.startsWith('/')) throw UnsafeArchiveException("备份包包含绝对路径：$rawName")
        if (DRIVE_PREFIX.containsMatchIn(slashed)) throw UnsafeArchiveException("备份包包含盘符路径：$rawName")
        if (':' in slashed) throw UnsafeArchiveException("备份包路径包含不允许的冒号：$rawName")
        val segments = slashed.trimEnd('/').split('/')
        if (segments.any { it == ".." }) throw UnsafeArchiveException("备份包包含路径穿越：$rawName")
        val cleaned = segments.filter { it.isNotEmpty() && it != "." }
        if (cleaned.isEmpty()) throw UnsafeArchiveException("备份包条目没有有效目标：$rawName")
        return cleaned.joinToString("/")
    }

    private fun ensureNoSymlinkParents(root: Path, relative: String) {
        var current = root
        val segments = relative.split('/')
        for (segment in segments.dropLast(1)) {
            current = current.resolve(segment)
            if (Files.isSymbolicLink(current)) throw UnsafeArchiveException("备份包目标经过符号链接：$relative")
        }
    }

    fun isValidZip(bytes: ByteArray): Boolean = try {
        ZipInputStream(ByteArrayInputStream(bytes), FileSupport.UTF8).use { it.nextEntry != null }
    } catch (_: Exception) {
        false
    }

    // ---------------------------------------------------------------------
    // WebDAV probe / ETag / conflict logic
    // ---------------------------------------------------------------------
    fun probeRemote(endpoint: WebDavEndpoint): WebDavRemoteProbeResult {
        val base = normalizeBaseUrl(endpoint)
        val targetUrl = "$base/$LATEST_FILE_NAME"
        var headSucceeded = false
        var etag: String? = null
        var lastModified: String? = null
        var contentLength: Long? = null

        val headRequest = authorized(endpoint, targetUrl).head().build()
        httpClient.newCall(headRequest).execute().use { response ->
            when {
                response.code == 404 -> return WebDavRemoteProbeResult(exists = false)
                response.isSuccessful -> {
                    headSucceeded = true
                    etag = extractEtag(response)
                    lastModified = response.header("Last-Modified")
                    contentLength = response.header("Content-Length")?.toLongOrNull()
                    if (!etag.isNullOrBlank()) {
                        return WebDavRemoteProbeResult(true, etag, lastModified, contentLength)
                    }
                }

                response.code != 405 && response.code != 501 ->
                    throw IOException("WebDAV HEAD 失败：HTTP ${response.code}")
            }
        }

        val propRequest = authorized(endpoint, targetUrl)
            .method("PROPFIND", PROP_FIND_BODY.toRequestBody("application/xml; charset=utf-8".toMediaType()))
            .header("Depth", "0")
            .build()
        httpClient.newCall(propRequest).execute().use { response ->
            if (response.code == 404) return WebDavRemoteProbeResult(exists = false)
            if (!response.isSuccessful) {
                if (headSucceeded) return WebDavRemoteProbeResult(true, etag, lastModified, contentLength)
                throw IOException("WebDAV PROPFIND 失败：HTTP ${response.code}")
            }
            val parsed = parsePropFind(response.body?.string().orEmpty())
            return WebDavRemoteProbeResult(
                exists = true,
                etag = parsed.etag?.takeIf { it.isNotBlank() } ?: etag,
                lastModified = parsed.lastModified ?: lastModified,
                contentLength = parsed.contentLength ?: contentLength,
            )
        }
    }

    /**
     * Compare-before-push conflict check aligned with Windows. With no local
     * baseline or a different remote ETag, never treat remote as safe to replace.
     */
    fun checkRemoteConflict(endpoint: WebDavEndpoint): WebDavConflictCheckResult {
        val probe = probeRemote(endpoint)
        val state = loadSyncState()
        val localRevision = (state?.lastSyncedRevision ?: 0).coerceAtLeast(0)
        if (!probe.exists) {
            return WebDavConflictCheckResult(false, false, localRevision + 1)
        }
        if (state == null) {
            val peeked = tryPeekRemoteManifest(endpoint)
            return WebDavConflictCheckResult(
                hasConflict = true,
                remoteExists = true,
                suggestedNextRevision = maxOf(localRevision, peeked?.revision ?: 0) + 1,
                remoteSourceDevice = peeked?.sourceDevice,
                remoteUpdatedAt = peeked?.updatedAt,
                remoteLastModified = probe.lastModified,
            )
        }
        if (!probe.etag.isNullOrBlank() && !state.lastSyncedEtag.isNullOrBlank()) {
            if (etagsEqual(probe.etag, state.lastSyncedEtag)) {
                return WebDavConflictCheckResult(
                    hasConflict = false,
                    remoteExists = true,
                    suggestedNextRevision = localRevision + 1,
                    remoteLastModified = probe.lastModified,
                )
            }
            val peeked = tryPeekRemoteManifest(endpoint)
            return WebDavConflictCheckResult(
                hasConflict = true,
                remoteExists = true,
                suggestedNextRevision = maxOf(localRevision, peeked?.revision ?: 0) + 1,
                remoteSourceDevice = peeked?.sourceDevice,
                remoteUpdatedAt = peeked?.updatedAt,
                remoteLastModified = probe.lastModified,
            )
        }
        val remoteManifest = tryPeekRemoteManifest(endpoint)
        val changed = remoteManifest == null ||
            remoteManifest.revision > state.lastSyncedRevision ||
            !remoteManifest.sharedHash.equals(state.lastSyncedSharedHash, ignoreCase = true)
        return WebDavConflictCheckResult(
            hasConflict = changed,
            remoteExists = true,
            suggestedNextRevision = maxOf(localRevision, remoteManifest?.revision ?: 0) + 1,
            remoteSourceDevice = remoteManifest?.sourceDevice,
            remoteUpdatedAt = remoteManifest?.updatedAt,
            remoteLastModified = probe.lastModified,
        )
    }

    /**
     * Automatic upload. Returns SKIPPED_REMOTE_NEWER without writing cloud when
     * there is no baseline or the remote changed. Returns SKIPPED_NO_CHANGES
     * when local shared content matches the baseline. Exceptions become FAILED.
     */
    fun autoBackup(endpoint: WebDavEndpoint): AutoBackupResult {
        return try {
            ensureAndroidSettingsFile()
            val localHash = computeSharedHash()
            val state = loadSyncState()
            val probe = probeRemote(endpoint)
            if (!probe.exists) {
                val manifest = SyncManifest(1, 1, nowUtc(), DEVICE_NAME, localHash)
                val payload = createBackup(manifest)
                val uploaded = putBackup(endpoint, payload)
                val saved = recordSyncedState(uploaded.etag, manifest, localHash)
                return AutoBackupResult(
                    status = AutoBackupStatus.UPLOADED,
                    revision = manifest.revision,
                    payloadBytes = payload.size,
                    targetUrl = uploaded.targetUrl,
                    etag = uploaded.etag,
                    syncState = saved,
                )
            }
            if (state == null) {
                val remote = tryPeekRemoteManifest(endpoint)
                return AutoBackupResult(
                    status = AutoBackupStatus.SKIPPED_REMOTE_NEWER,
                    revision = remote?.revision ?: 0,
                    remoteSourceDevice = remote?.sourceDevice,
                    remoteUpdatedAt = remote?.updatedAt,
                    remoteLastModified = probe.lastModified,
                )
            }

            var nextRevision = state.lastSyncedRevision.coerceAtLeast(0) + 1
            if (!probe.etag.isNullOrBlank() && !state.lastSyncedEtag.isNullOrBlank()) {
                if (!etagsEqual(probe.etag, state.lastSyncedEtag)) {
                    val remote = tryPeekRemoteManifest(endpoint)
                    return AutoBackupResult(
                        status = AutoBackupStatus.SKIPPED_REMOTE_NEWER,
                        revision = remote?.revision ?: 0,
                        remoteSourceDevice = remote?.sourceDevice,
                        remoteUpdatedAt = remote?.updatedAt,
                        remoteLastModified = probe.lastModified,
                    )
                }
            } else {
                val remote = tryPeekRemoteManifest(endpoint)
                if (remote == null || remote.revision > state.lastSyncedRevision ||
                    !remote.sharedHash.equals(state.lastSyncedSharedHash, ignoreCase = true)
                ) {
                    return AutoBackupResult(
                        status = AutoBackupStatus.SKIPPED_REMOTE_NEWER,
                        revision = remote?.revision ?: 0,
                        remoteSourceDevice = remote?.sourceDevice,
                        remoteUpdatedAt = remote?.updatedAt,
                        remoteLastModified = probe.lastModified,
                    )
                }
                nextRevision = maxOf(state.lastSyncedRevision, remote.revision) + 1
            }

            if (localHash.equals(state.lastSyncedSharedHash, ignoreCase = true)) {
                return AutoBackupResult(
                    status = AutoBackupStatus.SKIPPED_NO_CHANGES,
                    revision = state.lastSyncedRevision,
                )
            }

            val manifest = SyncManifest(1, nextRevision, nowUtc(), DEVICE_NAME, localHash)
            val payload = createBackup(manifest)
            val uploaded = putBackup(endpoint, payload)
            val saved = recordSyncedState(uploaded.etag, manifest, localHash)
            AutoBackupResult(
                status = AutoBackupStatus.UPLOADED,
                revision = nextRevision,
                payloadBytes = payload.size,
                targetUrl = uploaded.targetUrl,
                etag = uploaded.etag,
                syncState = saved,
            )
        } catch (error: Exception) {
            AutoBackupResult(status = AutoBackupStatus.FAILED, errorMessage = error.message ?: error.javaClass.simpleName)
        }
    }

    /**
     * Explicit user-forced upload: conflicts are ignored by design, but the new
     * revision is monotonic: max(local baseline revision, readable remote revision)+1.
     */
    fun forceBackup(endpoint: WebDavEndpoint): WebDavUploadResult {
        ensureAndroidSettingsFile()
        val conflict = checkRemoteConflict(endpoint)
        val manifest = SyncManifest(
            schemaVersion = 1,
            revision = conflict.suggestedNextRevision,
            updatedAt = nowUtc(),
            sourceDevice = DEVICE_NAME,
            sharedHash = computeSharedHash(),
        )
        val payload = createBackup(manifest)
        return uploadRawBackup(endpoint, payload, manifest)
    }

    /** Uploads an already-built backup and records the raw response ETag on success. */
    fun uploadRawBackup(
        endpoint: WebDavEndpoint,
        payload: ByteArray,
        manifest: SyncManifest? = tryReadManifest(payload),
    ): WebDavUploadResult {
        val uploaded = putBackup(endpoint, payload)
        val saved = recordSyncedState(uploaded.etag, manifest)
        return WebDavUploadResult(uploaded.targetUrl, uploaded.etag, payload.size, manifest, saved)
    }

    /** Downloads the remote zip, extracting its raw ETag and optional manifest. */
    fun downloadFromWebDav(endpoint: WebDavEndpoint): WebDavDownloadResult {
        val base = normalizeBaseUrl(endpoint)
        val request = authorized(endpoint, "$base/$LATEST_FILE_NAME").get().build()
        val payload: ByteArray
        var etag: String?
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("WebDAV 下载失败：HTTP ${response.code}")
            etag = extractEtag(response)
            payload = BoundedIo.readResponse(response, MAX_WEBDAV_DOWNLOAD_BYTES, "WebDAV 下载响应")
            if (payload.isEmpty()) throw IOException("WebDAV 下载响应为空")
        }
        if (!isValidZip(payload)) throw IOException("云端文件不是合法的 zip 备份包")
        if (etag.isNullOrBlank()) {
            try {
                etag = probeRemote(endpoint).etag
            } catch (_: Exception) {
                // ETag recovery is best effort and must not block restore.
            }
        }
        return WebDavDownloadResult(payload, etag, tryReadManifest(payload))
    }

    /** Pulls cloud backup, safely restores it and recomputes the local baseline. */
    @JvmOverloads
    fun restoreFromWebDav(
        endpoint: WebDavEndpoint,
        repairMissingRuleSets: Boolean = false,
        ruleSetManager: RuleSetManager? = null,
        coreRunning: Boolean = false,
    ): BackupRestoreResult {
        val downloaded = downloadFromWebDav(endpoint)
        return restore(
            zipBytes = downloaded.payload,
            responseEtag = downloaded.etag,
            repairMissingRuleSets = repairMissingRuleSets,
            ruleSetManager = ruleSetManager,
            coreRunning = coreRunning,
            fromCloud = true,
        )
    }

    private data class PutResult(val targetUrl: String, val etag: String?)

    private fun putBackup(endpoint: WebDavEndpoint, payload: ByteArray): PutResult {
        val base = normalizeBaseUrl(endpoint)
        try {
            val mkcol = authorized(endpoint, "$base/").method("MKCOL", ByteArray(0).toRequestBody(null)).build()
            httpClient.newCall(mkcol).execute().close()
        } catch (_: Exception) {
            // Directory may already exist or server may forbid MKCOL; still attempt PUT.
        }
        val targetUrl = "$base/$LATEST_FILE_NAME"
        val request = authorized(endpoint, targetUrl)
            .put(payload.toRequestBody("application/zip".toMediaType()))
            .build()
        var etag: String?
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("WebDAV 上传失败：HTTP ${response.code}")
            etag = extractEtag(response)
        }
        if (etag.isNullOrBlank()) {
            try {
                etag = probeRemote(endpoint).etag
            } catch (_: Exception) {
                // Some servers omit ETag on PUT; best-effort follow-up probe.
            }
        }
        return PutResult(targetUrl, etag)
    }

    private fun tryPeekRemoteManifest(endpoint: WebDavEndpoint): SyncManifest? {
        val base = try {
            normalizeBaseUrl(endpoint)
        } catch (_: Exception) {
            return null
        }
        return try {
            val request = authorized(endpoint, "$base/$LATEST_FILE_NAME").get().build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                tryReadManifest(response.body?.bytes() ?: return null)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun normalizeBaseUrl(endpoint: WebDavEndpoint): String {
        var url = endpoint.url.trim()
        if (url.isEmpty()) throw IllegalStateException("尚未配置 WebDAV 地址")
        if (!url.startsWith("http", ignoreCase = true)) url = "https://$url"
        return url.trimEnd('/')
    }

    private fun authorized(endpoint: WebDavEndpoint, url: String): Request.Builder {
        val builder = Request.Builder().url(url)
        if (endpoint.username.isNotEmpty()) {
            val token = Base64.getEncoder().encodeToString(
                "${endpoint.username}:${endpoint.password}".toByteArray(FileSupport.UTF8),
            )
            return builder.header("Authorization", "Basic $token")
        }
        return builder
    }

    private fun extractEtag(response: Response): String? =
        response.headers("ETag").firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }

    private data class PropFindData(
        val etag: String? = null,
        val lastModified: String? = null,
        val contentLength: Long? = null,
    )

    private fun parsePropFind(xml: String): PropFindData {
        if (xml.isBlank()) return PropFindData()
        return try {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                isXIncludeAware = false
                isExpandEntityReferences = false
                setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
                setFeature("http://xml.org/sax/features/external-general-entities", false)
                setFeature("http://xml.org/sax/features/external-parameter-entities", false)
                setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
            }
            val document = factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
            val nodes = document.getElementsByTagName("*")
            var etag: String? = null
            var modified: String? = null
            var length: Long? = null
            for (index in 0 until nodes.length) {
                val element = nodes.item(index) as? Element ?: continue
                val local = element.localName ?: element.nodeName.substringAfter(':')
                val text = element.textContent?.trim().orEmpty()
                if (text.isEmpty()) continue
                when {
                    etag == null && local.equals("getetag", ignoreCase = true) -> etag = text
                    modified == null && local.equals("getlastmodified", ignoreCase = true) -> modified = text
                    length == null && local.equals("getcontentlength", ignoreCase = true) -> length = text.toLongOrNull()
                }
            }
            PropFindData(etag, modified, length)
        } catch (_: Exception) {
            PropFindData()
        }
    }

    companion object {
        const val LATEST_FILE_NAME: String = "singbox-backup-latest.zip"
        const val MANIFEST_FILE_NAME: String = "sync_manifest.json"
        const val SYNC_STATE_FILE_NAME: String = "sync_state.json"
        const val ANDROID_SETTINGS_FILE_NAME: String = "android_settings.json"
        const val MAX_ARCHIVE_ENTRIES: Int = 256
        const val MAX_ARCHIVE_ENTRY_BYTES: Int = 16 * 1024 * 1024
        const val MAX_ARCHIVE_TOTAL_BYTES: Int = 64 * 1024 * 1024
        const val MAX_MANIFEST_BYTES: Int = 256 * 1024
        const val MAX_WEBDAV_DOWNLOAD_BYTES: Int = 64 * 1024 * 1024
        const val SHARED_SETTINGS_LOGICAL_PATH: String = SharedHash.SHARED_SETTINGS_LOGICAL_PATH
        const val DEVICE_NAME: String = "android"

        private const val PROP_FIND_BODY: String =
            "<?xml version=\"1.0\" encoding=\"utf-8\"?>" +
                "<D:propfind xmlns:D=\"DAV:\"><D:prop>" +
                "<D:getetag/><D:getlastmodified/><D:getcontentlength/>" +
                "</D:prop></D:propfind>"

        private val ROOT_BACKUP_FILES = listOf(
            "app_settings.json",
            "android_settings.json",
            "profiles.json",
            "mixin_pre.json",
            "mixin_post.json",
            "config.json",
        )
        private val DRIVE_PREFIX = Regex("^[A-Za-z]:")

        /** Ignores surrounding whitespace, W/ (case-insensitive) and outer quotes for comparison only. */
        @JvmStatic
        fun etagsEqual(left: String?, right: String?): Boolean {
            val a = normalizeEtagForComparison(left)
            val b = normalizeEtagForComparison(right)
            return a.isNotEmpty() && a == b
        }

        private fun normalizeEtagForComparison(etag: String?): String {
            if (etag.isNullOrBlank()) return ""
            var value = etag.trim()
            if (value.startsWith("W/", ignoreCase = true)) value = value.substring(2).trim()
            return value.trim('"')
        }
    }
}
