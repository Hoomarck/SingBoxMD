package io.github.hoomarck.singboxmd.tile

import io.github.hoomarck.singboxmd.coreconfig.ProfileItem
import io.github.hoomarck.singboxmd.coreconfig.ProfileStore
import io.github.hoomarck.singboxmd.coreconfig.SharedJson
import io.github.hoomarck.singboxmd.coresync.AppSettingsAstStore
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/**
 * Read-only snapshot of the on-disk profile configuration for the QS tile.
 * [hasActiveProfile] is true only when a usable config exists (profiles.json
 * entry with an existing file, or the legacy config.json fallback used by
 * ServiceRuntimeLoader).
 */
data class TileProfileSnapshot(
    val activeProfileId: String = "",
    val activeProfileName: String? = null,
    val hasActiveProfile: Boolean = false,
)

/** Pure tile presentation state derived from the process marker and profile snapshot. */
data class TileState(
    val active: Boolean,
    val activeProfileName: String?,
    val hasActiveProfile: Boolean,
)

/** Routing result for a single user tap on the tile. */
enum class TileClickAction {
    STOP,
    START,
    OPEN_FOR_CONSENT,
    OPEN_FOR_SETUP,
}

/**
 * Android-free decision logic for [SingboxMdTileService]. Keeping this pure
 * makes every state and click route testable on the JVM without touching
 * VpnService.prepare() or the Android framework.
 */
object TileStateResolver {
    const val TILE_SERVICE_CLASS_NAME: String =
        "io.github.hoomarck.singboxmd.tile.SingboxMdTileService"

    fun resolve(running: Boolean, snapshot: TileProfileSnapshot): TileState = TileState(
        active = running,
        activeProfileName = snapshot.activeProfileName?.trim()?.takeIf { it.isNotEmpty() },
        hasActiveProfile = snapshot.hasActiveProfile,
    )

    fun resolve(running: Boolean, activeProfileId: String, profiles: List<ProfileItem>): TileState =
        resolve(running, snapshotOf(activeProfileId, profiles))

    /** Mirrors ProfileManager.load(): use ActiveProfileId, else fall back to the first profile. */
    fun snapshotOf(activeProfileId: String, profiles: List<ProfileItem>): TileProfileSnapshot {
        val active = profiles.firstOrNull { it.id.isNotBlank() && it.id == activeProfileId }
            ?: profiles.firstOrNull()
        return TileProfileSnapshot(
            activeProfileId = active?.id.orEmpty(),
            activeProfileName = active?.name?.trim()?.takeIf { it.isNotEmpty() },
            hasActiveProfile = active != null,
        )
    }

    /**
     * Subtitle text selection. A running VPN shows the active profile name,
     * falling back to the connected label when it cannot be read; a stopped
     * VPN always shows the disconnected label.
     */
    fun subtitle(state: TileState, connectedFallback: String, disconnectedLabel: String): String =
        if (!state.active) {
            disconnectedLabel
        } else {
            state.activeProfileName ?: connectedFallback
        }

    /**
     * Route a tap. [vpnConsentGranted] is only consulted for an explicit start
     * with a usable profile; callers must not probe VPN consent to compute it
     * outside the user-triggered start path.
     */
    fun clickAction(
        running: Boolean,
        hasActiveProfile: Boolean,
        vpnConsentGranted: Boolean,
    ): TileClickAction = when {
        running -> TileClickAction.STOP
        !hasActiveProfile -> TileClickAction.OPEN_FOR_SETUP
        vpnConsentGranted -> TileClickAction.START
        else -> TileClickAction.OPEN_FOR_CONSENT
    }

    /**
     * Reads app_settings.json + profiles.json without mutating either file.
     * Corrupt or missing files degrade to "no usable profile" rather than
     * throwing into TileService callbacks.
     */
    fun readProfiles(coreDirectory: Path): TileProfileSnapshot {
        val activeId = runCatching {
            val shared = AppSettingsAstStore(coreDirectory).readSharedSettings()
            ((shared["ActiveProfileId"] as? JsonPrimitive)
                ?.takeIf { it.isString }?.contentOrNull).orEmpty()
        }.getOrDefault("")
        val profiles = runCatching {
            val file = coreDirectory.resolve("profiles.json")
            if (!Files.isRegularFile(file)) return@runCatching emptyList<ProfileItem>()
            val text = String(Files.readAllBytes(file), StandardCharsets.UTF_8)
            SharedJson.decodeFromString(ProfileStore.serializer(), text).profiles
        }.getOrDefault(emptyList())
        val candidate = profiles.firstOrNull { it.id.isNotBlank() && it.id == activeId }
            ?: profiles.firstOrNull()
        val candidateFile = candidate?.let { profileFile(coreDirectory, it) }
        val candidateUsable = candidateFile != null &&
            runCatching { Files.isRegularFile(candidateFile) }.getOrDefault(false)
        val legacyUsable = runCatching {
            Files.isRegularFile(coreDirectory.resolve("config.json"))
        }.getOrDefault(false)
        return TileProfileSnapshot(
            activeProfileId = candidate?.id.orEmpty(),
            activeProfileName = if (candidateUsable) {
                candidate?.name?.trim()?.takeIf { it.isNotEmpty() }
            } else {
                null
            },
            hasActiveProfile = candidateUsable || legacyUsable,
        )
    }

    private fun profileFile(coreDirectory: Path, profile: ProfileItem): Path? {
        if (profile.fileName.isBlank()) return null
        return runCatching {
            val base = coreDirectory.resolve("profiles").toAbsolutePath().normalize()
            val target = base.resolve(profile.fileName).normalize()
            if (target == base || !target.startsWith(base)) null else target
        }.getOrNull()
    }
}
