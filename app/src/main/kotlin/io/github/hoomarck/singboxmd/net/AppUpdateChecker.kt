package io.github.hoomarck.singboxmd.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.math.BigInteger
import java.util.concurrent.TimeUnit

const val GITHUB_REPOSITORY_URL: String = "https://github.com/Hoomarck/SingBoxMD"
const val UPDATE_RELEASE_FALLBACK_URL: String = "$GITHUB_REPOSITORY_URL/releases/latest"
const val LATEST_RELEASE_API_URL: String = "https://api.github.com/repos/Hoomarck/SingBoxMD/releases/latest"

internal const val UPDATE_CONNECT_TIMEOUT_SECONDS: Long = 5L
internal const val UPDATE_CALL_TIMEOUT_SECONDS: Long = 8L

/** Metadata of a newer stable GitHub Release. [latestVersion] never carries a leading v/V. */
data class AppUpdateInfo(
    val latestVersion: String,
    val releaseUrl: String,
    val releaseNotes: String,
    val publishedAt: String,
)

sealed interface AppUpdateCheckResult {
    data class UpdateAvailable(val info: AppUpdateInfo) : AppUpdateCheckResult
    data object UpToDate : AppUpdateCheckResult
}

data class UpdateHttpResponse(val code: Int, val body: String)

fun interface AppUpdateHttpTransport {
    suspend fun execute(request: Request): UpdateHttpResponse
}

/**
 * One-shot GitHub latest-release lookup used only by the main process. It has no
 * scheduler or polling loop: callers decide when a single foreground check runs.
 */
class AppUpdateChecker(
    private val transport: AppUpdateHttpTransport = OkHttpAppUpdateTransport,
) {
    suspend fun checkForUpdate(currentVersion: String): AppUpdateCheckResult {
        val request = Request.Builder()
            .url(LATEST_RELEASE_API_URL)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "SingboxMD/$currentVersion")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .get()
            .build()
        val response = transport.execute(request)
        return evaluateReleaseResponse(response.code, response.body, currentVersion)
    }
}

/**
 * Pure semantic-version comparison for `major.minor.patch[-prerelease]`.
 * Missing or malformed versions never report an update.
 */
fun isNewerVersion(currentVersion: String, latestTag: String): Boolean {
    val current = parseSemanticVersion(currentVersion) ?: return false
    val latest = parseSemanticVersion(latestTag) ?: return false
    return compareSemanticVersions(latest, current) > 0
}

internal fun evaluateReleaseResponse(
    statusCode: Int,
    body: String,
    currentVersion: String,
): AppUpdateCheckResult {
    if (statusCode == 404) return AppUpdateCheckResult.UpToDate
    if (statusCode !in 200..299) throw IOException("GitHub Releases request failed with HTTP $statusCode")
    val root = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull()
        ?: throw IOException("Invalid GitHub release payload")
    if (root.booleanFlag("draft") || root.booleanFlag("prerelease")) {
        return AppUpdateCheckResult.UpToDate
    }
    val tag = root.stringField("tag_name")?.trim()?.takeIf { it.isNotEmpty() }
        ?: throw IOException("GitHub release is missing tag_name")
    if (!isNewerVersion(currentVersion, tag)) return AppUpdateCheckResult.UpToDate
    val releaseUrl = root.stringField("html_url")?.trim()?.takeIf { it.isNotEmpty() }
        ?: UPDATE_RELEASE_FALLBACK_URL
    return AppUpdateCheckResult.UpdateAvailable(
        AppUpdateInfo(
            latestVersion = stripVersionPrefix(tag),
            releaseUrl = releaseUrl,
            releaseNotes = root.stringField("body").orEmpty(),
            publishedAt = root.stringField("published_at").orEmpty(),
        ),
    )
}

internal fun createUpdateHttpClient(): OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(UPDATE_CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    .callTimeout(UPDATE_CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    .readTimeout(UPDATE_CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    .writeTimeout(UPDATE_CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    .retryOnConnectionFailure(false)
    .followRedirects(true)
    .build()

private object OkHttpAppUpdateTransport : AppUpdateHttpTransport {
    override suspend fun execute(request: Request): UpdateHttpResponse = withContext(Dispatchers.IO) {
        val client = createUpdateHttpClient()
        try {
            client.newCall(request).execute().use { response ->
                UpdateHttpResponse(
                    code = response.code,
                    body = response.body?.string().orEmpty(),
                )
            }
        } finally {
            runCatching { client.dispatcher.cancelAll() }
            runCatching { client.connectionPool.evictAll() }
            runCatching { client.dispatcher.executorService.shutdown() }
        }
    }
}

private data class SemanticVersion(
    val major: BigInteger,
    val minor: BigInteger,
    val patch: BigInteger,
    val prerelease: List<String>?,
)

private fun parseSemanticVersion(raw: String): SemanticVersion? {
    val stripped = stripVersionPrefix(raw)
    if (stripped.isEmpty()) return null
    val withoutBuild = stripped.substringBefore('+')
    val dashIndex = withoutBuild.indexOf('-')
    val core = if (dashIndex >= 0) withoutBuild.substring(0, dashIndex) else withoutBuild
    val prereleaseRaw = if (dashIndex >= 0) withoutBuild.substring(dashIndex + 1) else null
    if (prereleaseRaw != null && prereleaseRaw.isEmpty()) return null
    val coreParts = core.split('.')
    if (coreParts.size != 3) return null
    val numbers = ArrayList<BigInteger>(3)
    for (part in coreParts) {
        if (part.isEmpty() || part.any { it !in '0'..'9' }) return null
        numbers += BigInteger(part)
    }
    val prerelease = if (prereleaseRaw == null) {
        null
    } else {
        val identifiers = prereleaseRaw.split('.')
        for (identifier in identifiers) {
            if (identifier.isEmpty() || identifier.any { !isSemverIdentifierChar(it) }) return null
        }
        identifiers
    }
    return SemanticVersion(numbers[0], numbers[1], numbers[2], prerelease)
}

private fun isSemverIdentifierChar(char: Char): Boolean =
    char in '0'..'9' || char in 'A'..'Z' || char in 'a'..'z' || char == '-'

private fun compareSemanticVersions(left: SemanticVersion, right: SemanticVersion): Int {
    left.major.compareTo(right.major).let { if (it != 0) return it }
    left.minor.compareTo(right.minor).let { if (it != 0) return it }
    left.patch.compareTo(right.patch).let { if (it != 0) return it }
    val leftPre = left.prerelease
    val rightPre = right.prerelease
    if (leftPre == null && rightPre == null) return 0
    if (leftPre == null) return 1
    if (rightPre == null) return -1
    val shared = minOf(leftPre.size, rightPre.size)
    for (index in 0 until shared) {
        val comparison = comparePrereleaseIdentifier(leftPre[index], rightPre[index])
        if (comparison != 0) return comparison
    }
    return leftPre.size.compareTo(rightPre.size)
}

private fun comparePrereleaseIdentifier(left: String, right: String): Int {
    val leftNumeric = left.all { it in '0'..'9' }
    val rightNumeric = right.all { it in '0'..'9' }
    return when {
        leftNumeric && rightNumeric -> BigInteger(left).compareTo(BigInteger(right))
        leftNumeric -> -1
        rightNumeric -> 1
        else -> left.compareTo(right)
    }
}

private fun stripVersionPrefix(raw: String): String {
    val value = raw.trim()
    return if (value.startsWith("v") || value.startsWith("V")) value.drop(1) else value
}

private fun JsonObject.stringField(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

private fun JsonObject.booleanFlag(key: String): Boolean =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull ?: false

private val MULTIPLE_BLANK_LINES = Regex("\\n{3,}")

/** Compact release notes for the scrollable dialog body without changing their wording. */
fun summarizeReleaseNotes(raw: String, maxChars: Int = 1200): String {
    if (maxChars <= 0) return ""
    val normalized = raw.replace("\r\n", "\n").replace('\r', '\n').trim()
    val compact = normalized.replace(MULTIPLE_BLANK_LINES, "\n\n")
    if (compact.length <= maxChars) return compact
    return compact.take(maxChars).trimEnd() + "…"
}
