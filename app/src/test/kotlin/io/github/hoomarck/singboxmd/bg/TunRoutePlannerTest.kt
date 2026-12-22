package io.github.hoomarck.singboxmd.bg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TunRoutePlannerTest {
    private val v4Default = RoutePrefixValue("0.0.0.0", 0)
    private val v6Default = RoutePrefixValue("::", 0)

    @Test
    fun api33_emptyRouteAddresses_addsExplicitIpv4AndIpv6Defaults() {
        val plan = TunRoutePlanner.plan(
            sdkInt = 34,
            autoRoute = true,
            hasIpv6Address = true,
            inet4RouteAddresses = emptyList(),
            inet6RouteAddresses = emptyList(),
        )

        assertTrue(plan.ipv4DefaultFallback)
        assertTrue(plan.ipv6DefaultFallback)
        assertEquals(listOf(v4Default, v6Default), plan.routes)
        assertTrue(v4Default in plan.routes)
        assertTrue(v6Default in plan.routes)
    }

    @Test
    fun api33_configuredRoutes_arePreserved_andIpv6FallbackNeedsAnIpv6Address() {
        val configuredV4 = RoutePrefixValue("10.0.0.0", 8)
        val configuredV6 = RoutePrefixValue("fd00::", 64)
        val noIpv6 = routePlan(
            sdk = 33,
            hasIpv6 = false,
            v4Routes = listOf(configuredV4),
            v6Routes = emptyList(),
        )
        assertEquals(listOf(configuredV4), noIpv6.routes)
        assertFalse(noIpv6.ipv4DefaultFallback)
        assertFalse(noIpv6.ipv6DefaultFallback)

        val ipv6OnlyRoutes = routePlan(
            sdk = 35,
            hasIpv6 = true,
            v4Routes = listOf(configuredV4),
            v6Routes = listOf(configuredV6),
        )
        assertEquals(listOf(configuredV4, configuredV6), ipv6OnlyRoutes.routes)
        assertFalse(ipv6OnlyRoutes.ipv4DefaultFallback)
        assertFalse(ipv6OnlyRoutes.ipv6DefaultFallback)

        val missingIpv6Route = routePlan(
            sdk = 33,
            hasIpv6 = true,
            v4Routes = listOf(configuredV4),
            v6Routes = emptyList(),
        )
        assertEquals(listOf(configuredV4, v6Default), missingIpv6Route.routes)
        assertFalse(missingIpv6Route.ipv4DefaultFallback)
        assertTrue(missingIpv6Route.ipv6DefaultFallback)
    }

    @Test
    fun legacyApi_emptyRouteInputs_stillAddsBothExplicitDefaults() {
        val plan = TunRoutePlanner.plan(
            sdkInt = 32,
            autoRoute = true,
            hasIpv6Address = true,
            inet4RouteAddresses = emptyList(),
            inet6RouteAddresses = emptyList(),
        )

        assertTrue(plan.ipv4DefaultFallback)
        assertTrue(plan.ipv6DefaultFallback)
        assertEquals(listOf(v4Default, v6Default), plan.routes)
    }

    @Test
    fun legacyApi_prefersExpandedRanges_butRouteAddressEmptyStillTriggersDefaultFallback() {
        val rangeV4 = RoutePrefixValue("0.0.0.0", 1)
        val rangeV6 = RoutePrefixValue("::", 1)
        val plan = TunRoutePlanner.plan(
            sdkInt = 31,
            autoRoute = true,
            hasIpv6Address = true,
            inet4RouteAddresses = emptyList(),
            inet6RouteAddresses = emptyList(),
            inet4RouteRanges = listOf(rangeV4),
            inet6RouteRanges = listOf(rangeV6),
        )

        assertTrue(plan.ipv4DefaultFallback)
        assertTrue(plan.ipv6DefaultFallback)
        assertEquals(listOf(rangeV4, rangeV6, v4Default, v6Default), plan.routes)
    }

    @Test
    fun legacyApi_usesRangesWhenRouteAddressesExist_andNeverDuplicatesDefaults() {
        val rangeV4 = RoutePrefixValue("10.0.0.0", 8)
        val rangeV6 = RoutePrefixValue("fd00::", 64)
        val routeV4 = RoutePrefixValue("172.16.0.0", 12)
        val plan = TunRoutePlanner.plan(
            sdkInt = 29,
            autoRoute = true,
            hasIpv6Address = true,
            inet4RouteAddresses = listOf(routeV4),
            inet6RouteAddresses = listOf(rangeV6),
            inet4RouteRanges = listOf(rangeV4),
            inet6RouteRanges = listOf(rangeV6),
        )
        assertEquals(listOf(rangeV4, rangeV6), plan.routes)
        assertFalse(plan.ipv4DefaultFallback)
        assertFalse(plan.ipv6DefaultFallback)

        val overlap = TunRoutePlanner.plan(
            sdkInt = 30,
            autoRoute = true,
            hasIpv6Address = true,
            inet4RouteAddresses = emptyList(),
            inet6RouteAddresses = emptyList(),
            inet4RouteRanges = listOf(v4Default),
            inet6RouteRanges = listOf(v6Default),
        )
        assertTrue(overlap.ipv4DefaultFallback)
        assertTrue(overlap.ipv6DefaultFallback)
        assertEquals(listOf(v4Default, v6Default), overlap.routes)
    }

    @Test
    fun autoRouteDisabled_neverInstallsRoutesOrFallbackDefaults() {
        val plan = TunRoutePlanner.plan(
            sdkInt = 34,
            autoRoute = false,
            hasIpv6Address = true,
            inet4RouteAddresses = emptyList(),
            inet6RouteAddresses = emptyList(),
        )
        assertFalse(plan.ipv4DefaultFallback)
        assertFalse(plan.ipv6DefaultFallback)
        assertTrue(plan.routes.isEmpty())
    }

    private fun routePlan(
        sdk: Int,
        hasIpv6: Boolean,
        v4Routes: List<RoutePrefixValue>,
        v6Routes: List<RoutePrefixValue>,
    ): TunRoutePlan = TunRoutePlanner.plan(
        sdkInt = sdk,
        autoRoute = true,
        hasIpv6Address = hasIpv6,
        inet4RouteAddresses = v4Routes,
        inet6RouteAddresses = v6Routes,
    )
}
