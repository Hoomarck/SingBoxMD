package io.github.hoomarck.singboxmd.bg

import io.github.hoomarck.singboxmd.coresync.AndroidSettings
import io.github.hoomarck.singboxmd.coresync.PerAppProxyMode

/**
 * Pure Android per-app routing decision.
 *
 * The calling package is never put in the allow list. In deny/off modes it is
 * explicitly disallowed so client sockets cannot be captured by our own VPN.
 */
data class AppRoutingPolicy(
    val mode: String,
    val allowedPackages: List<String>,
    val disallowedPackages: List<String>,
) {
    companion object {
        fun resolve(settings: AndroidSettings, selfPackage: String): AppRoutingPolicy {
            val own = selfPackage.trim()
            val configured = settings.perAppProxyPackages
                .asSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() && it != own }
                .distinct()
                .sorted()
                .toList()
            return when (settings.perAppProxyMode) {
                PerAppProxyMode.ALLOW -> {
                    if (configured.isEmpty()) {
                        // VpnService cannot express "allow zero installed packages";
                        // equivalent safe fallback is deny only ourselves.
                        AppRoutingPolicy(PerAppProxyMode.ALLOW, emptyList(), listOf(own))
                    } else {
                        AppRoutingPolicy(PerAppProxyMode.ALLOW, configured, emptyList())
                    }
                }

                PerAppProxyMode.DISALLOW ->
                    AppRoutingPolicy(PerAppProxyMode.DISALLOW, emptyList(), listOf(own) + configured)

                else -> AppRoutingPolicy(PerAppProxyMode.OFF, emptyList(), listOf(own))
            }
        }
    }
}
