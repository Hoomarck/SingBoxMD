package io.github.hoomarck.singboxmd.coreconfig

import kotlinx.serialization.json.JsonObject
import java.nio.file.Path

/**
 * Semantic kernel version used instead of probing a Windows executable.
 *
 * Only major/minor/patch participate in compatibility gates. A suffix such as
 * "-beta.4" is accepted syntactically but does not alter the numeric tuple.
 */
data class KernelVersion(val major: Int, val minor: Int, val patch: Int = 0) : Comparable<KernelVersion> {
    init {
        require(major >= 0 && minor >= 0 && patch >= 0) { "kernel version components must be non-negative" }
    }

    override fun compareTo(other: KernelVersion): Int {
        val majorCompare = major.compareTo(other.major)
        if (majorCompare != 0) return majorCompare
        val minorCompare = minor.compareTo(other.minor)
        if (minorCompare != 0) return minorCompare
        return patch.compareTo(other.patch)
    }

    fun atLeast(major: Int, minor: Int, patch: Int = 0): Boolean =
        this >= KernelVersion(major, minor, patch)

    override fun toString(): String = "$major.$minor.$patch"

    companion object {
        private val VERSION_PATTERN = Regex("""(\d+)\.(\d+)(?:\.(\d+))?""")

        /**
         * Accepts a plain semantic version or a sing-box "version x.y.z" line.
         * Throws IllegalArgumentException when no numeric version is present.
         */
        @JvmStatic
        fun parse(value: String): KernelVersion {
            val match = VERSION_PATTERN.find(value)
                ?: throw IllegalArgumentException("无法识别内核版本：$value")
            return KernelVersion(
                major = match.groupValues[1].toInt(),
                minor = match.groupValues[2].toInt(),
                patch = match.groupValues[3].takeIf { it.isNotEmpty() }?.toInt() ?: 0,
            )
        }
    }
}

/** Android TUN settings. There is deliberately no stack or Windows interface name. */
data class TunOptions(
    val mtu: Int = 9000,
    val autoRoute: Boolean = true,
    val strictRoute: Boolean = true,
)

/** Inputs for one Android runtime-config build. */
data class RuntimeConfigOptions(
    val filesDir: Path,
    val kernelVersion: KernelVersion,
    val tunEnabled: Boolean = true,
    val enableIpv6: Boolean = false,
    val enablePreMixin: Boolean = false,
    val enablePostMixin: Boolean = false,
    val clashMode: String = "Rule",
    val localProxyEnabled: Boolean = false,
    val tun: TunOptions = TunOptions(),
    val lastSelectedNodes: Map<String, String> = emptyMap(),
    val rulesetsDirectory: Path = filesDir.resolve("rulesets"),
)

/** Result shared by the pure transforms and the full builder. */
data class ConfigTransformResult(
    val config: JsonObject,
    val notes: List<String>,
)

/** Result of composing (and optionally writing) running_config.json. */
data class RuntimeConfigResult(
    val path: Path,
    val config: JsonObject,
    val json: String,
    val notes: List<String>,
    val clashController: String?,
    val clashSecret: String?,
    val mixedPort: Int?,
)
