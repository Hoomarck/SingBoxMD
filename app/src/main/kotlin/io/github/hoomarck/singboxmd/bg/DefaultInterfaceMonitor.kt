package io.github.hoomarck.singboxmd.bg

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import io.nekohasekai.libbox.InterfaceUpdateListener
import java.net.NetworkInterface

/**
 * Observes the system default network through
 * ConnectivityManager.registerDefaultNetworkCallback and forwards interface
 * name/index changes to libbox's InterfaceUpdateListener.
 */
class DefaultInterfaceMonitor(context: Context) : AutoCloseable {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val callbackThread = HandlerThread("singboxmd-network").apply { start() }
    private val callbackHandler = Handler(callbackThread.looper)
    private val lock = Any()

    @Volatile
    private var listener: InterfaceUpdateListener? = null

    @Volatile
    private var observedDefault: Network? = null

    @Volatile
    private var registered = false

    private var lastInterfaceName: String? = null
    private var lastInterfaceIndex: Int = -1

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            val underlying = if (isUsableUnderlying(network)) network else underlyingNetwork()
            observedDefault = underlying
            notifyInterface(underlying)
        }

        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            if (observedDefault == network) notifyInterface(network)
        }

        override fun onLost(network: Network) {
            if (observedDefault != network) return
            observedDefault = null
            observedDefault = underlyingNetwork()
            notifyInterface(observedDefault)
        }
    }

    fun start() {
        synchronized(lock) {
            if (registered) return
            connectivity.registerDefaultNetworkCallback(callback, callbackHandler)
            registered = true
            observedDefault = connectivity.activeNetwork
        }
        notifyInterface(observedDefault)
    }

    fun stop() {
        val wasRegistered: Boolean
        synchronized(lock) {
            wasRegistered = registered
            registered = false
            listener = null
            observedDefault = null
        }
        if (wasRegistered) {
            runCatching { connectivity.unregisterNetworkCallback(callback) }
        }
    }

    /** Called by PlatformInterfaceImpl when a new core starts monitoring. */
    fun setListener(newListener: InterfaceUpdateListener?) {
        listener = newListener
        lastInterfaceName = null
        lastInterfaceIndex = -1
        if (newListener != null) notifyInterface(currentNetwork())
    }

    /**
     * Preferred underlying (non-VPN) network used by LocalDNSTransport.
     * Android may report our own VPN as default; skip that transport to avoid
     * feeding native DNS back into the VPN it serves.
     */
    fun currentNetwork(): Network? {
        observedDefault?.let { if (isUsableUnderlying(it)) return it }
        return underlyingNetwork()
    }

    @Suppress("DEPRECATION")
    private fun underlyingNetwork(): Network? {
        val observed = observedDefault
        if (observed != null && isUsableUnderlying(observed)) return observed
        val all = runCatching { connectivity.allNetworks }.getOrNull().orEmpty()
        return all.firstOrNull(::isUsableUnderlying)
            ?: connectivity.activeNetwork?.takeIf(::isUsableUnderlying)
            ?: observed
    }

    private fun isUsableUnderlying(network: Network): Boolean {
        val capabilities = connectivity.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    }

    private fun notifyInterface(network: Network?) {
        val listener = listener ?: return
        if (network == null) {
            Log.w(TAG, "notifyInterface: no usable underlying network; reporting interfaceName=\"\" index=-1")
            lastInterfaceName = null
            lastInterfaceIndex = -1
            runCatching { listener.updateDefaultInterface("", -1, false, false) }
            return
        }
        var properties: LinkProperties? = null
        var interfaceName: String? = null
        var index = -1
        for (attempt in 0 until 10) {
            properties = connectivity.getLinkProperties(network)
            interfaceName = properties?.interfaceName
            if (interfaceName != null) {
                index = runCatching { NetworkInterface.getByName(interfaceName)?.index ?: -1 }.getOrDefault(-1)
                if (index >= 0) break
            }
            if (attempt < 9) runCatching { Thread.sleep(100L) }
        }
        if (interfaceName != null && index >= 0) {
            if (interfaceName == lastInterfaceName && index == lastInterfaceIndex) return
            lastInterfaceName = interfaceName
            lastInterfaceIndex = index
            Log.i(TAG, "notifyInterface: updateDefaultInterface interfaceName=$interfaceName index=$index")
            runCatching { listener.updateDefaultInterface(interfaceName, index, false, false) }
                .onFailure { Log.w(TAG, "notifyInterface: updateDefaultInterface failed for $interfaceName", it) }
        } else {
            Log.w(
                TAG,
                "notifyInterface: unable to resolve underlying interface (interfaceName=${interfaceName ?: "null"}, index=$index)",
            )
        }
    }

    override fun close() {
        stop()
        callbackThread.quitSafely()
    }

    private companion object {
        const val TAG = "SingboxInterface"
    }
}
