package io.github.hoomarck.singboxmd.bg

import android.net.ConnectivityManager
import android.net.IpPrefix
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Process
import android.system.OsConstants
import android.util.Log
import io.github.hoomarck.singboxmd.R
import io.nekohasekai.libbox.BridgeOptions
import io.nekohasekai.libbox.BridgeSession
import io.nekohasekai.libbox.ConnectionOwner
import io.nekohasekai.libbox.InterfaceUpdateListener
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.LocalDNSTransport
import io.nekohasekai.libbox.NeighborEntryIterator
import io.nekohasekai.libbox.NeighborUpdateListener
import io.nekohasekai.libbox.NetworkInterface as LibboxNetworkInterface
import io.nekohasekai.libbox.NetworkInterfaceIterator
import io.nekohasekai.libbox.Notification
import io.nekohasekai.libbox.PlatformInterface
import io.nekohasekai.libbox.PlatformUser
import io.nekohasekai.libbox.ShellSession
import io.nekohasekai.libbox.StringIterator
import io.nekohasekai.libbox.TunOptions
import io.nekohasekai.libbox.WIFIState
import java.io.IOException
import java.net.Inet6Address
import java.net.InetSocketAddress
import java.net.InterfaceAddress
import java.net.NetworkInterface as JavaNetworkInterface

/**
 * Android implementation of the gomobile-generated PlatformInterface for the
 * :bg process. It binds VpnService.Builder, socket protection, connectivity
 * ownership/default-network callbacks and Android 10+ DnsResolver raw queries.
 */
class PlatformInterfaceImpl(
    private val service: SingboxMdVpnService,
    private val monitor: DefaultInterfaceMonitor,
    private val routingPolicyProvider: () -> AppRoutingPolicy,
) : PlatformInterface {
    private val connectivity: ConnectivityManager = service.getSystemService(ConnectivityManager::class.java)
    private val packageManager = service.packageManager
    private val dnsTransport = LocalDnsTransportImpl(monitor)

    // ------------------------------------------------------------------
    // TUN + socket protection
    // ------------------------------------------------------------------
    override fun openTun(options: TunOptions): Int {
        if (android.net.VpnService.prepare(service) != null) {
            throw IOException("Android VPN permission is missing or revoked")
        }
        val mtu = options.mtu.takeIf { it > 0 } ?: DEFAULT_TUN_MTU
        val builder = service.newVpnBuilder()
            .setSession(SESSION_NAME)
            .setMtu(mtu)
        // minSdk 29: always advertise a non-metered VPN to the kernel/network stack.
        builder.setMetered(false)

        val configuredIpv4 = options.inet4Address.readRoutePrefixes()
        val configuredIpv6 = options.inet6Address.readRoutePrefixes()
        // Keep the historical safety net for a profile that supplied no
        // address at all; normally the runtime config supplies 172.19.0.1/30.
        val inet4Addresses = if (configuredIpv4.isEmpty() && configuredIpv6.isEmpty()) {
            listOf(RoutePrefixValue(DEFAULT_IPV4_ADDRESS, DEFAULT_IPV4_PREFIX))
        } else {
            configuredIpv4
        }
        val inet6Addresses = configuredIpv6
        for (prefix in inet4Addresses) builder.addAddress(prefix.address, prefix.prefix)
        for (prefix in inet6Addresses) builder.addAddress(prefix.address, prefix.prefix)

        val configuredDns = options.dnsServerAddress.readStringValues()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        val dnsServers = configuredDns.ifEmpty { listOf(DEFAULT_DNS_ADDRESS) }
        for (server in dnsServers) builder.addDnsServer(server)

        val routePlan = if (options.autoRoute) {
            val sdkInt = Build.VERSION.SDK_INT
            val routeV4 = options.inet4RouteAddress.readRoutePrefixes()
            val routeV6 = options.inet6RouteAddress.readRoutePrefixes()
            val plan = if (sdkInt >= TunRoutePlanner.API_TIRAMISU) {
                TunRoutePlanner.plan(
                    sdkInt = sdkInt,
                    autoRoute = true,
                    hasIpv6Address = inet6Addresses.isNotEmpty(),
                    inet4RouteAddresses = routeV4,
                    inet6RouteAddresses = routeV6,
                )
            } else {
                // API 29-32: sing-tun supplies expanded route ranges for older Builder APIs.
                TunRoutePlanner.plan(
                    sdkInt = sdkInt,
                    autoRoute = true,
                    hasIpv6Address = inet6Addresses.isNotEmpty(),
                    inet4RouteAddresses = routeV4,
                    inet6RouteAddresses = routeV6,
                    inet4RouteRanges = options.inet4RouteRange.readRoutePrefixes(),
                    inet6RouteRanges = options.inet6RouteRange.readRoutePrefixes(),
                )
            }
            for (route in plan.routes) builder.addRoute(route.address, route.prefix)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                for (route in options.inet4RouteExcludeAddress.readRoutePrefixes()) {
                    builder.excludeRoute(IpPrefix(java.net.InetAddress.getByName(route.address), route.prefix))
                }
                for (route in options.inet6RouteExcludeAddress.readRoutePrefixes()) {
                    builder.excludeRoute(IpPrefix(java.net.InetAddress.getByName(route.address), route.prefix))
                }
            }
            plan
        } else {
            TunRoutePlan(emptyList(), ipv4DefaultFallback = false, ipv6DefaultFallback = false)
        }

        Log.i(
            TAG,
            "openTun options: session=$SESSION_NAME mtu=$mtu autoRoute=${options.autoRoute} " +
                "ipv4=${inet4Addresses.joinToString { "${it.address}/${it.prefix}" }} " +
                "ipv6=${inet6Addresses.joinToString { "${it.address}/${it.prefix}" }} " +
                "routes=${routePlan.routes.size} " +
                "v4DefaultFallback=${routePlan.ipv4DefaultFallback} " +
                "v6DefaultFallback=${routePlan.ipv6DefaultFallback} " +
                "dns=$dnsServers",
        )

        if (options.autoRoute) {
            val policy = routingPolicyProvider()
            var addedAllowed = 0
            for (packageName in policy.allowedPackages) {
                try {
                    builder.addAllowedApplication(packageName)
                    addedAllowed++
                } catch (error: android.content.pm.PackageManager.NameNotFoundException) {
                    Log.w(TAG, "Allowed package is not installed: $packageName")
                }
            }
            val disallowed = LinkedHashSet<String>()
            disallowed.addAll(policy.disallowedPackages)
            if (addedAllowed == 0) {
                // No allow list was successfully installed, so Builder would
                // route every app (including ourselves). Explicitly exclude
                // our own package to prevent a VPN routing loop.
                disallowed.add(service.packageName)
            }
            for (packageName in disallowed) {
                try {
                    builder.addDisallowedApplication(packageName)
                } catch (error: android.content.pm.PackageManager.NameNotFoundException) {
                    if (packageName == service.packageName) {
                        Log.e(TAG, "Unable to exclude own package from VPN", error)
                    } else {
                        Log.w(TAG, "Disallowed package is not installed: $packageName")
                    }
                }
            }
        }

        val descriptor = builder.establish()
        if (descriptor == null) {
            Log.e(
                TAG,
                "openTun failed: VpnService.Builder.establish() returned null " +
                    "(session=$SESSION_NAME mtu=$mtu routes=${routePlan.routes.size} dns=$dnsServers)",
            )
            throw IllegalStateException("VpnService.Builder.establish() returned null")
        }
        val fd = descriptor.fd
        Log.i(
            TAG,
            "openTun established fd=$fd session=$SESSION_NAME mtu=$mtu " +
                "routes=${routePlan.routes.size} " +
                "v4DefaultFallback=${routePlan.ipv4DefaultFallback} " +
                "v6DefaultFallback=${routePlan.ipv6DefaultFallback} dns=$dnsServers",
        )
        service.attachTunInterface(descriptor)
        return fd
    }

    /** libbox calls this to keep native outbound sockets outside the VPN table. */
    override fun autoDetectInterfaceControl(fd: Int) {
        if (!service.protectNativeSocket(fd)) throw IOException("VpnService.protect($fd) failed")
    }

    override fun usePlatformAutoDetectInterfaceControl(): Boolean = true

    override fun underNetworkExtension(): Boolean = false

    override fun underAppStore(): Boolean = false

    override fun includeAllNetworks(): Boolean = false

    override fun usePlatformBridge(): Boolean = false

    override fun usePlatformShell(): Boolean = false

    // ------------------------------------------------------------------
    // Connectivity / ownership / default interface
    // ------------------------------------------------------------------
    override fun findConnectionOwner(
        ipProtocol: Int,
        sourceAddress: String,
        sourcePort: Int,
        destinationAddress: String,
        destinationPort: Int,
    ): ConnectionOwner {
        val uid = connectivity.getConnectionOwnerUid(
            ipProtocol,
            InetSocketAddress(sourceAddress, sourcePort),
            InetSocketAddress(destinationAddress, destinationPort),
        )
        if (uid == Process.INVALID_UID) throw IllegalStateException("Connection owner not found")
        val packages = packageManager.getPackagesForUid(uid)?.toList()?.distinct().orEmpty()
        return ConnectionOwner().apply {
            userId = uid
            userName = packages.firstOrNull() ?: ""
            processPath = ""
            setAndroidPackageNames(ListStringIterator(packages))
        }
    }

    override fun startDefaultInterfaceMonitor(listener: InterfaceUpdateListener) {
        monitor.setListener(listener)
    }

    override fun closeDefaultInterfaceMonitor(listener: InterfaceUpdateListener) {
        monitor.setListener(null)
    }

    @Suppress("DEPRECATION")
    override fun getInterfaces(): NetworkInterfaceIterator {
        val networks = runCatching { connectivity.allNetworks }.getOrNull().orEmpty()
        val javaInterfaces = JavaNetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        val result = ArrayList<LibboxNetworkInterface>()
        for (network in networks) {
            val link = connectivity.getLinkProperties(network) ?: continue
            val capabilities = connectivity.getNetworkCapabilities(network) ?: continue
            val name = link.interfaceName ?: continue
            val javaInterface = javaInterfaces.firstOrNull { it.name == name } ?: continue
            val box = LibboxNetworkInterface()
            box.name = name
            box.index = javaInterface.index
            box.mtu = runCatching { javaInterface.mtu }.getOrDefault(0)
            box.addresses = ListStringIterator(javaInterface.interfaceAddresses.map { it.toPrefix() })
            box.dnsServer = ListStringIterator(link.dnsServers.mapNotNull { it.hostAddress })
            box.gateway = ListStringIterator(
                link.routes
                    .filter { it.destination.prefixLength == 0 }
                    .mapNotNull { it.gateway }
                    .filterNot { it.isAnyLocalAddress }
                    .mapNotNull { it.hostAddress },
            )
            box.type = when {
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> Libbox.InterfaceTypeWIFI
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> Libbox.InterfaceTypeCellular
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> Libbox.InterfaceTypeEthernet
                else -> Libbox.InterfaceTypeOther
            }
            var flags = 0
            if (capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                flags = flags or OsConstants.IFF_UP or OsConstants.IFF_RUNNING
            }
            if (javaInterface.isLoopback) flags = flags or OsConstants.IFF_LOOPBACK
            if (javaInterface.isPointToPoint) flags = flags or OsConstants.IFF_POINTOPOINT
            if (javaInterface.supportsMulticast()) flags = flags or OsConstants.IFF_MULTICAST
            box.flags = flags
            box.metered = !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            result.add(box)
        }
        return object : NetworkInterfaceIterator {
            private val iterator = result.iterator()
            override fun hasNext(): Boolean = iterator.hasNext()
            override fun next(): LibboxNetworkInterface = iterator.next()
        }
    }

    override fun clearDNSCache() = Unit

    override fun registerMyInterface(name: String) {
        Log.d(TAG, "Registered VPN interface: $name")
    }

    /** Releases the shared DNS query pool; called from SingboxMdVpnService.onDestroy. */
    fun close() {
        dnsTransport.close()
    }

    override fun localDNSTransport(): LocalDNSTransport = dnsTransport

    override fun readWIFIState(): WIFIState {
        return try {
            val wifi = service.applicationContext.getSystemService(WifiManager::class.java)
            @Suppress("DEPRECATION")
            val info = wifi?.connectionInfo
            if (info == null || info.ssid.isNullOrEmpty() || info.ssid == "<unknown ssid>") {
                WIFIState("", "")
            } else {
                WIFIState(info.ssid.trim('"'), info.bssid ?: "")
            }
        } catch (_: SecurityException) {
            WIFIState("", "")
        }
    }

    override fun sendNotification(notification: Notification) {
        Log.d(TAG, "Core notification: ${notification.identifier}/${notification.title}")
    }

    override fun cancelNotification(identifier: String, typeId: Int) = Unit

    override fun checkPlatformShell() = Unit

    override fun startNeighborMonitor(listener: NeighborUpdateListener) {
        listener.updateNeighborTable(emptyNeighborIterator())
    }

    override fun closeNeighborMonitor(listener: NeighborUpdateListener) = Unit

    override fun createBridge(options: BridgeOptions): BridgeSession =
        throw UnsupportedOperationException("sing-box platform bridge is not used on this Android build")

    override fun lookupSFTPServer(): String = throw UnsupportedOperationException("SFTP is not supported")

    override fun lookupUser(username: String): PlatformUser =
        throw UnsupportedOperationException("Platform user lookup is not supported on Android")

    override fun openShellSession(
        user: PlatformUser,
        command: String,
        arguments: StringIterator,
        workingDirectory: String,
        rows: Int,
        columns: Int,
    ): ShellSession = throw UnsupportedOperationException("Shell sessions are disabled")

    override fun readSystemSSHHostKey(): String = throw UnsupportedOperationException("SSH host key is unavailable")

    override fun tailscaleHostname(): String = "singboxmd-android"

    private fun emptyNeighborIterator() = object : NeighborEntryIterator {
        override fun hasNext(): Boolean = false
        override fun next(): io.nekohasekai.libbox.NeighborEntry = throw NoSuchElementException()
    }

    private fun InterfaceAddress.toPrefix(): String = if (address is Inet6Address) {
        "${Inet6Address.getByAddress(address.address).hostAddress}/$networkPrefixLength"
    } else {
        "${address.hostAddress}/$networkPrefixLength"
    }

    private companion object {
        const val TAG = "SingboxPlatform"
        const val SESSION_NAME = "SingboxMD"
        const val DEFAULT_TUN_MTU = 9000
        const val DEFAULT_IPV4_ADDRESS = "172.19.0.1"
        const val DEFAULT_IPV4_PREFIX = 30
        const val DEFAULT_DNS_ADDRESS = "172.19.0.2"
    }
}
