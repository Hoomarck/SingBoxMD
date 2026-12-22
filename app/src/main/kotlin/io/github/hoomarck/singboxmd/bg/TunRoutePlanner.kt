package io.github.hoomarck.singboxmd.bg

/** Pure route decision for [PlatformInterfaceImpl.openTun], kept free of Android/libbox types. */
internal data class TunRoutePlan(
    val routes: List<RoutePrefixValue>,
    val ipv4DefaultFallback: Boolean,
    val ipv6DefaultFallback: Boolean,
)

internal object TunRoutePlanner {
    const val API_TIRAMISU: Int = 33
    val DEFAULT_IPV4_ROUTE: RoutePrefixValue = RoutePrefixValue("0.0.0.0", 0)
    val DEFAULT_IPV6_ROUTE: RoutePrefixValue = RoutePrefixValue("::", 0)

    /**
     * Android 13+ consumes concrete route prefixes, while older sing-tun
     * versions may supply expanded ranges. If no IPv4 prefix was requested,
     * VpnService must still receive an explicit default route. IPv6 gets the
     * same fallback only when the TUN actually has an IPv6 address.
     */
    fun plan(
        sdkInt: Int,
        autoRoute: Boolean,
        hasIpv6Address: Boolean,
        inet4RouteAddresses: List<RoutePrefixValue>,
        inet6RouteAddresses: List<RoutePrefixValue>,
        inet4RouteRanges: List<RoutePrefixValue> = emptyList(),
        inet6RouteRanges: List<RoutePrefixValue> = emptyList(),
    ): TunRoutePlan {
        if (!autoRoute) return TunRoutePlan(emptyList(), false, false)

        val legacy = sdkInt < API_TIRAMISU
        val baseIpv4 = if (legacy && inet4RouteRanges.isNotEmpty()) inet4RouteRanges else inet4RouteAddresses
        val baseIpv6 = if (legacy && inet6RouteRanges.isNotEmpty()) inet6RouteRanges else inet6RouteAddresses
        // The fallback contract is based on the route-address inputs, including
        // API 29-32 where non-empty expanded ranges are still installed.
        val ipv4Fallback = inet4RouteAddresses.isEmpty()
        val ipv6Fallback = hasIpv6Address && inet6RouteAddresses.isEmpty()

        val routes = LinkedHashSet<RoutePrefixValue>()
        routes.addAll(baseIpv4)
        routes.addAll(baseIpv6)
        if (ipv4Fallback) routes.add(DEFAULT_IPV4_ROUTE)
        if (ipv6Fallback) routes.add(DEFAULT_IPV6_ROUTE)
        return TunRoutePlan(routes.toList(), ipv4Fallback, ipv6Fallback)
    }
}
