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
        private const val UNICODE_DIGIT = """[\d\p{Nd}]"""
        private val VERSION_PATTERN = Regex("""(${UNICODE_DIGIT}+)\.(${UNICODE_DIGIT}+)(?:\.(${UNICODE_DIGIT}+))?""")

        /**
         * Accepts a plain semantic version or a sing-box "version x.y.z" line.
         * Throws IllegalArgumentException when no numeric version is present.
         */
        @JvmStatic
        fun parse(value: String): KernelVersion {
            val match = VERSION_PATTERN.find(value)
                ?: throw IllegalArgumentException("无法识别内核版本：$value")
            return KernelVersion(
                major = parseDigits(match.groupValues[1]),
                minor = parseDigits(match.groupValues[2]),
                patch = match.groupValues[3].takeIf { it.isNotEmpty() }?.let(::parseDigits) ?: 0,
            )
        }

        private fun parseDigits(value: String): Int = value.fold(0) { result, ch ->
            val digit = Character.digit(ch, 10)
            Math.addExact(Math.multiplyExact(result, 10), digit)
        }
    }
}

/** Android TUN settings. [stack] is only emitted for sing-box versions before 1.15. */
data class TunOptions(
    val mtu: Int = 9000,
    val autoRoute: Boolean = true,
    val strictRoute: Boolean = true,
    val stack: String = "gvisor",
)

/** Inputs for one Android runtime-config build. */
data class RuntimeConfigOptions(
    val filesDir: Path,
    val kernelVersion: KernelVersion,
    /** Retained for fixture/API compatibility; Android always injects TUN. */
    val tunEnabled: Boolean = true,
    val enableIpv6: Boolean = false,
    val enablePreMixin: Boolean = false,
    val enablePostMixin: Boolean = false,
    val clashMode: String = "Rule",
    val localProxyEnabled: Boolean = false,
    /** null preserves an existing mixed/http inbound port; Android settings pass an explicit value. */
    val localProxyPort: Int? = null,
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
