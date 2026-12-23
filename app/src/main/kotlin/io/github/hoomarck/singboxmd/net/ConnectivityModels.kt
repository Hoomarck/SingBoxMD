package io.github.hoomarck.singboxmd.net

/** Exit IP with loose region and ISP text, e.g. "中国 山东 济南" / "电信". */
data class ExitIpInfo(
    val ip: String,
    val region: String,
    val isp: String,
)

/** Dual-stack exit information for one channel; null means no address for that family. */
data class ChannelIpResult(
    val ipv4: ExitIpInfo? = null,
    val ipv6: ExitIpInfo? = null,
) {
    val hasIp: Boolean get() = ipv4 != null || ipv6 != null

    companion object {
        @JvmField
        val EMPTY: ChannelIpResult = ChannelIpResult()
    }
}

enum class ProxyProbeStatus {
    /** Local mixed/http inbound was discovered, the TCP port is reachable, and proxy probes ran. */
    AVAILABLE,

    /** VPN/core is not running; proxy exit was not probed. */
    CORE_STOPPED,

    /** VPN is running but no usable local mixed/http inbound is configured. */
    LOCAL_PROXY_DISABLED,

    /** A local inbound port is configured but the 700ms TCP handshake failed. */
    PORT_UNREACHABLE,
}

/**
 * One connectivity snapshot. Latency values of -1 mean failure or timeout.
 * Direct is the domestic no-proxy channel; Proxy goes through the local mixed port.
 */
data class ConnectivityResult(
    val direct: ChannelIpResult,
    val proxy: ChannelIpResult,
    val googleMs: Long,
    val githubMs: Long,
    val cloudflareMs: Long,
    val proxyStatus: ProxyProbeStatus,
)

/** Injectable seam for AppController state/lifecycle tests. */
fun interface ConnectivityChecker {
    suspend fun check(coreRunning: Boolean): ConnectivityResult
}
