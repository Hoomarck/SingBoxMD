package io.github.hoomarck.singboxmd.ipc

import android.content.Context
import android.content.Intent
import android.net.VpnService
import io.github.hoomarck.singboxmd.bg.SingboxMdVpnService

/**
 * Process-runtime boundary used by LibboxClient. Android's implementation
 * prepares native setup and controls the foreground :bg service via explicit
 * intents. A fake implementation can drive LibboxClient without Android/native.
 */
interface BoxRuntimeBridge {
    fun ensureNativeReady()
    fun nativeVersion(): String
    fun vpnConsentIntent(): Intent?
    fun startCoreService()
    fun stopCoreService()
    fun reloadCoreService()
}

class AndroidBoxRuntimeBridge(context: Context) : BoxRuntimeBridge {
    private val appContext: Context = context.applicationContext

    override fun ensureNativeReady() = NativeCoreRuntime.ensureSetup(appContext)

    override fun nativeVersion(): String = NativeCoreRuntime.version(appContext)

    override fun vpnConsentIntent(): Intent? = VpnService.prepare(appContext)

    override fun startCoreService() = SingboxMdVpnService.requestStart(appContext)

    override fun stopCoreService() = SingboxMdVpnService.requestStop(appContext)

    override fun reloadCoreService() = SingboxMdVpnService.requestReload(appContext)
}
