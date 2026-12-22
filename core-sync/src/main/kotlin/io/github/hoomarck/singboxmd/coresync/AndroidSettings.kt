package io.github.hoomarck.singboxmd.coresync

import io.github.hoomarck.singboxmd.coreconfig.SharedJson
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale

/** Android-only appearance mode stored in [AndroidSettings.themeMode]. */
object ThemeMode {
    const val SYSTEM: String = "System"
    const val LIGHT: String = "Light"
    const val DARK: String = "Dark"

    fun normalize(raw: String?): String = when (raw?.trim()?.lowercase(Locale.ROOT)) {
        "light" -> LIGHT
        "dark" -> DARK
        else -> SYSTEM
    }
}

/** Android-only TUN stack selection stored in [AndroidSettings.tunStack]. */
object TunStackMode {
    const val GVISOR: String = "gvisor"
    const val MIXED: String = "mixed"
    const val SYSTEM: String = "system"

    fun normalize(raw: String?): String = when (raw?.trim()?.lowercase(Locale.ROOT)) {
        MIXED -> MIXED
        SYSTEM -> SYSTEM
        else -> GVISOR
    }
}

/**
 * Android-only settings stored separately from Windows app_settings.json.
 *
 * [tunStack] is Android-local and never shared with Windows. The runtime emits
 * it only for sing-box < 1.15; newer kernels omit the deprecated field.
 * WebDAV credentials are also Android-local; they never enter the shared-key
 * canonical settings object or its sharedHash.
 */
@Serializable
data class AndroidSettings(
    /** One of [PerAppProxyMode.OFF], [PerAppProxyMode.ALLOW] or [PerAppProxyMode.DISALLOW]. */
    @SerialName("perAppProxyMode") val perAppProxyMode: String = PerAppProxyMode.OFF,
    @SerialName("perAppProxyPackages") val perAppProxyPackages: Set<String> = emptySet(),
    @SerialName("dynamicColor") val dynamicColor: Boolean = true,
    @SerialName("tunMtu") val tunMtu: Int = 9000,
    /** One of [TunStackMode.GVISOR], [TunStackMode.MIXED] or [TunStackMode.SYSTEM]. */
    @SerialName("tunStack") val tunStack: String = TunStackMode.GVISOR,
    /** Retained for UI/backup compatibility; the Android runtime always uses auto_route=true. */
    @SerialName("tunAutoRoute") val tunAutoRoute: Boolean = true,
    @SerialName("tunStrictRoute") val tunStrictRoute: Boolean = true,
    @SerialName("localProxyEnabled") val localProxyEnabled: Boolean = false,
    @SerialName("localProxyPort") val localProxyPort: Int = 7890,
    /** One of [ThemeMode.SYSTEM], [ThemeMode.LIGHT] or [ThemeMode.DARK]. */
    @SerialName("themeMode") val themeMode: String = ThemeMode.SYSTEM,
    @SerialName("webDavUrl") val webDavUrl: String = "",
    @SerialName("webDavUsername") val webDavUsername: String = "",
    @SerialName("webDavPassword") val webDavPassword: String = "",
) {
    /**
     * Restored/imported JSON is untrusted input. Keep every persisted value in
     * the range the runtime and UI actually support instead of writing a port
     * the VPN process cannot bind or a value the settings screen cannot show.
     */
    fun normalized(): AndroidSettings = copy(
        perAppProxyMode = perAppProxyMode.takeIf {
            it == PerAppProxyMode.OFF || it == PerAppProxyMode.ALLOW || it == PerAppProxyMode.DISALLOW
        } ?: PerAppProxyMode.OFF,
        perAppProxyPackages = perAppProxyPackages.filter { it.isNotBlank() }.toSet(),
        tunMtu = tunMtu.takeIf { it in 576..65535 } ?: 9000,
        tunStack = TunStackMode.normalize(tunStack),
        localProxyPort = localProxyPort.takeIf { it in 1024..65535 } ?: 7890,
        themeMode = ThemeMode.normalize(themeMode),
    )
}

object PerAppProxyMode {
    const val OFF: String = "off"
    const val ALLOW: String = "allow"
    const val DISALLOW: String = "disallow"
}

/** Typed Android file I/O; Windows sync readers keep this file as an opaque entry. */
class AndroidSettingsStore(private val filesDir: Path) {
    val file: Path = filesDir.resolve(FILE_NAME)

    /** Missing file yields defaults in memory; pass persistDefault=true to create it. */
    fun load(persistDefault: Boolean = false): AndroidSettings {
        if (!Files.isRegularFile(file)) {
            val defaults = AndroidSettings()
            if (persistDefault) save(defaults)
            return defaults
        }
        val decoded = SharedJson.decodeFromString(AndroidSettings.serializer(), FileSupport.readText(file))
        val normalized = decoded.normalized()
        if (normalized != decoded) save(normalized)
        return normalized
    }

    fun save(settings: AndroidSettings): String {
        val encoded = SharedJson.encodeToString(AndroidSettings.serializer(), settings.normalized())
        FileSupport.writeTextAtomically(file, encoded)
        return encoded
    }

    companion object {
        const val FILE_NAME: String = "android_settings.json"
    }
}
