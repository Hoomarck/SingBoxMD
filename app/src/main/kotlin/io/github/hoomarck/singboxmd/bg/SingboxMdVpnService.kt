package io.github.hoomarck.singboxmd.bg

import android.app.Service
import android.content.ComponentName
import android.content.Intent
import android.net.VpnService
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.service.quicksettings.TileService
import android.util.Log
import androidx.core.content.ContextCompat
import io.github.hoomarck.singboxmd.coresync.AndroidSettingsStore
import io.github.hoomarck.singboxmd.coreconfig.KernelVersion
import io.github.hoomarck.singboxmd.ipc.CoreProcessMarker
import io.github.hoomarck.singboxmd.ipc.NativeCoreRuntime
import io.nekohasekai.libbox.CommandServer
import io.nekohasekai.libbox.CommandServerHandler
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.OverrideOptions
import io.nekohasekai.libbox.SystemProxyStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executors

/**
 * Dedicated :bg-process VpnService. This class and its bg collaborators never
 * import Compose, Activity, theme or other main-process UI classes.
 */
class SingboxMdVpnService : VpnService(), CommandServerHandler {
    // A single-thread queue preserves START/STOP/RELOAD Intent arrival order.
    private val workerExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "singboxmd-vpn-worker").apply { isDaemon = true }
    }
    private val workerScope = CoroutineScope(SupervisorJob() + workerExecutor.asCoroutineDispatcher())
    private val workMutex = Mutex()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val processMarker by lazy { CoreProcessMarker(filesDir.toPath()) }

    private lateinit var monitor: DefaultInterfaceMonitor
    private lateinit var platform: PlatformInterfaceImpl
    private lateinit var notification: ServiceNotification

    @Volatile
    private var routingPolicy: AppRoutingPolicy = AppRoutingPolicy("off", emptyList(), emptyList())

    @Volatile
    private var commandServer: CommandServer? = null

    @Volatile
    private var coreStarted = false

    @Volatile
    private var destroyed = false

    private val tunLock = Any()
    private var tunDescriptor: ParcelFileDescriptor? = null

    override fun onCreate() {
        super.onCreate()
        monitor = DefaultInterfaceMonitor(applicationContext)
        platform = PlatformInterfaceImpl(this, monitor) { routingPolicy }
        notification = ServiceNotification(this)
        routingPolicy = AppRoutingPolicy.resolve(AndroidSettingsStore(filesDir.toPath()).load(false), packageName)
    }

    // Intentionally inherit VpnService.onBind(): its Callback Binder is how the
    // framework delivers IBinder.LAST_CALL_TRANSACTION -> onRevoke().
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == null) {
            // Never auto-reconnect after an abnormal system restart with no
            // explicit START/RELOAD/STOP action from the user or app.
            Log.w(TAG, "Ignoring service start without an explicit action")
            stopSelf()
            return START_NOT_STICKY
        }
        when (action) {
            ACTION_STOP -> enqueueStop()
            ACTION_RELOAD -> {
                notification.showStarting()
                enqueueStartOrReload(reload = true)
            }

            else -> {
                notification.showStarting()
                enqueueStartOrReload(reload = false)
            }
        }
        return START_NOT_STICKY
    }

    private fun enqueueStartOrReload(reload: Boolean) {
        workerScope.launch {
            workMutex.withLock {
                if (destroyed) return@withLock
                try {
                    startOrReloadLocked(reload)
                } catch (error: Throwable) {
                    val failure = error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
                    if (!destroyed) {
                        Log.e(TAG, "Unable to start/reload sing-box core", error)
                        // Keep the detailed reason available to the main process UI.
                        processMarker.recordFailure(failure)
                        notification.showFailed(failure)
                    }
                    cleanupLocked(stopService = !destroyed, clearFailure = destroyed)
                } finally {
                    if (destroyed) cleanupLocked(stopService = false)
                }
            }
        }
    }

    private fun startOrReloadLocked(reload: Boolean) {
        processMarker.clearFailure()
        if (VpnService.prepare(this) != null) throw IllegalStateException("Android VPN consent is missing or revoked")
        val kernelVersion = KernelVersion.parse(NativeCoreRuntime.version(applicationContext))
        val prepared = ServiceRuntimeLoader.prepare(filesDir.toPath(), kernelVersion, packageName)
        if (destroyed) return
        routingPolicy = prepared.routingPolicy
        monitor.start()

        val server = commandServer ?: Libbox.newCommandServer(this, platform).also { created ->
            commandServer = created
            created.start()
        }
        if (destroyed) return
        val overrides = OverrideOptions().apply {
            includePackage = ListStringIterator(prepared.routingPolicy.allowedPackages)
            excludePackage = ListStringIterator(prepared.routingPolicy.disallowedPackages)
        }
        if (reload && coreStarted) {
            Log.i(TAG, "Hot reloading core for ${prepared.profileName} (pending rule sets applied: ${prepared.appliedPendingRuleSets})")
        } else {
            Log.i(TAG, "Starting core for ${prepared.profileName} on sing-box $kernelVersion")
        }
        server.startOrReloadService(prepared.runtime.json, overrides)
        if (destroyed) return
        coreStarted = true
        processMarker.markRunning(android.os.Process.myPid())
        if (destroyed) processMarker.clear()
        requestTileRefresh()
        notification.showConnected()
        notification.startRateObservation()
    }

    private fun enqueueStop() {
        workerScope.launch {
            workMutex.withLock {
                if (!destroyed) cleanupLocked(stopService = true, clearFailure = true)
            }
        }
    }

    private fun cleanupLocked(stopService: Boolean, clearFailure: Boolean = false) {
        coreStarted = false
        if (clearFailure) processMarker.clearFailure()
        processMarker.clear()
        val server = commandServer
        commandServer = null
        if (server != null) {
            runCatching { server.closeService() }
            runCatching { server.close() }
        }
        notification.close()
        if (destroyed) runCatching { monitor.close() } else monitor.stop()
        closeTun()
        if (stopService) stopSelf()
        requestTileRefresh()
    }

    /**
     * Ask the system to re-run the main-process tile's onStartListening(). Uses
     * the class name as a string so :bg keeps zero UI/tile imports.
     */
    private fun requestTileRefresh() {
        try {
            TileService.requestListeningState(
                this,
                ComponentName(packageName, "io.github.hoomarck.singboxmd.tile.SingboxMdTileService"),
            )
        } catch (error: Throwable) {
            Log.w(TAG, "Unable to request Quick Settings tile refresh", error)
        }
    }

    private fun closeTun() {
        val descriptor = synchronized(tunLock) {
            tunDescriptor.also { tunDescriptor = null }
        }
        runCatching { descriptor?.close() }
    }

    // ---- VpnService hooks used by PlatformInterfaceImpl ----

    internal fun newVpnBuilder(): VpnService.Builder = Builder()

    internal fun protectNativeSocket(fd: Int): Boolean = protect(fd)

    internal fun attachTunInterface(descriptor: ParcelFileDescriptor) {
        val previous = synchronized(tunLock) {
            tunDescriptor.also { tunDescriptor = descriptor }
        }
        if (previous != null && previous !== descriptor) runCatching { previous.close() }
    }

    override fun onRevoke() {
        Log.i(TAG, "VPN permission revoked by system or another VPN")
        // The system may kill :bg immediately after onRevoke(); clear the
        // liveness hint and TUN synchronously before queuing worker cleanup.
        coreStarted = false
        processMarker.clear()
        closeTun()
        requestTileRefresh()
        enqueueStop()
        super.onRevoke()
    }

    override fun onDestroy() {
        destroyed = true
        processMarker.clear()
        workerScope.cancel()
        // Serialize with in-flight JNI calls. If a native call outlives our
        // bounded wait, its coroutine finally block performs cleanup on return
        // instead of closing the same objects concurrently from this thread.
        val cleaned = runCatching {
            runBlocking {
                withTimeoutOrNull(2_500L) {
                    workMutex.withLock {
                        cleanupLocked(stopService = false)
                        true
                    }
                }
            }
        }.getOrNull() == true
        if (cleaned) runCatching { monitor.close() }
        workerExecutor.shutdown()
        super.onDestroy()
    }

    // ---- CommandServerHandler (called by libbox native threads) ----

    override fun connectSSHAgent(): Int = -1

    override fun getSystemProxyStatus(): SystemProxyStatus = SystemProxyStatus().apply {
        available = false
        enabled = false
    }

    override fun serviceReload() {
        mainHandler.post {
            notification.showStarting()
            enqueueStartOrReload(reload = true)
        }
    }

    override fun serviceStop() {
        mainHandler.post { enqueueStop() }
    }

    override fun setSystemProxyEnabled(enabled: Boolean) {
        // Android VPN has no system-wide proxy toggle; the setting is intentionally ignored.
    }

    override fun triggerNativeCrash() {
        throw UnsupportedOperationException("Native crash trigger is disabled")
    }

    override fun writeDebugMessage(message: String) {
        Log.d(TAG, message)
    }

    companion object {
        private const val TAG = "SingboxMdVpnService"
        const val ACTION_START: String = "io.github.hoomarck.singboxmd.action.START_CORE"
        const val ACTION_STOP: String = "io.github.hoomarck.singboxmd.action.STOP_CORE"
        const val ACTION_RELOAD: String = "io.github.hoomarck.singboxmd.action.RELOAD_CORE"

        fun requestStart(context: android.content.Context) {
            val intent = Intent(context.applicationContext, SingboxMdVpnService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context.applicationContext, intent)
        }

        fun requestStop(context: android.content.Context) {
            val intent = Intent(context.applicationContext, SingboxMdVpnService::class.java).setAction(ACTION_STOP)
            context.applicationContext.startService(intent)
        }

        fun requestReload(context: android.content.Context) {
            val intent = Intent(context.applicationContext, SingboxMdVpnService::class.java).setAction(ACTION_RELOAD)
            context.applicationContext.startService(intent)
        }
    }
}
