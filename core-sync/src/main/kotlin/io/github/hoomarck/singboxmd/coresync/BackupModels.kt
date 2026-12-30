package io.github.hoomarck.singboxmd.coresync

import io.github.hoomarck.singboxmd.coreconfig.SyncManifest
import io.github.hoomarck.singboxmd.coreconfig.SyncState
import java.io.IOException

/** WebDAV endpoint credentials for one backup operation. */
data class WebDavEndpoint(
    val url: String,
    val username: String = "",
    val password: String = "",
)

data class WebDavRemoteProbeResult(
    val exists: Boolean,
    val etag: String? = null,
    val lastModified: String? = null,
    val contentLength: Long? = null,
)

data class WebDavConflictCheckResult(
    val hasConflict: Boolean,
    val remoteExists: Boolean,
    val suggestedNextRevision: Int,
    val remoteSourceDevice: String? = null,
    val remoteUpdatedAt: String? = null,
    val remoteLastModified: String? = null,
)

enum class AutoBackupStatus {
    UPLOADED,
    SKIPPED_NO_CHANGES,
    SKIPPED_REMOTE_NEWER,
    FAILED,
}

data class AutoBackupResult(
    val status: AutoBackupStatus,
    val revision: Int = 0,
    val payloadBytes: Int = 0,
    val targetUrl: String? = null,
    val remoteSourceDevice: String? = null,
    val remoteUpdatedAt: String? = null,
    val remoteLastModified: String? = null,
    val etag: String? = null,
    val syncState: SyncState? = null,
    val errorMessage: String? = null,
)

data class WebDavDownloadResult(
    val payload: ByteArray,
    val etag: String?,
    val manifest: SyncManifest?,
)

data class WebDavUploadResult(
    val targetUrl: String,
    val etag: String?,
    val payloadBytes: Int,
    val manifest: SyncManifest?,
    val syncState: SyncState?,
)

/** Result of a successful backup extraction plus baseline update. */
data class BackupRestoreResult(
    val filesRestored: Int,
    val manifest: SyncManifest?,
    val sharedHash: String,
    /** Cloud baseline after a WebDAV pull; null after a local archive import. */
    val syncState: SyncState?,
    val missingRuleSets: List<String> = emptyList(),
    val ruleSetResults: List<RuleSetAcquireResult> = emptyList(),
    /** Local non-managed rule sets referenced by config that must be imported manually (never downloaded). */
    val missingCustomRuleSets: List<String> = emptyList(),
)

/** Raised when a backup archive has an unsafe path or is not a readable zip. */
class UnsafeArchiveException(message: String, cause: Throwable? = null) : IOException(message, cause)
