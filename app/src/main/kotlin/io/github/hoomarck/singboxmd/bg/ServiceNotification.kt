package io.github.hoomarck.singboxmd.bg

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import io.github.hoomarck.singboxmd.R
import io.github.hoomarck.singboxmd.ipc.CoreStatusSnapshot
import io.github.hoomarck.singboxmd.ipc.formatRate
import io.nekohasekai.libbox.CommandClient
import io.nekohasekai.libbox.CommandClientHandler
import io.nekohasekai.libbox.CommandClientOptions
import io.nekohasekai.libbox.ConnectionEvents
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.LogIterator
import io.nekohasekai.libbox.OutboundGroupItemIterator
import io.nekohasekai.libbox.OutboundGroupIterator
import io.nekohasekai.libbox.StatusMessage
import io.nekohasekai.libbox.StringIterator
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Foreground notification owned exclusively by the :bg process. It displays
 * status and live uplink/downlink rates from a local-only CommandClient. It
 * deliberately never imports a main-process Activity or any Compose/theme classes; the
 * launcher intent is resolved through PackageManager instead.
 */
class ServiceNotification(private val service: SingboxMdVpnService) : CommandClientHandler {
    private val manager = service.getSystemService(NotificationManager::class.java)
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val observing = AtomicBoolean(false)
    private val lastContent = AtomicReference("")
    private val lastRateText = AtomicReference("")
    private var rateLoopJob: Job? = null

    @Volatile
    private var observer: CommandClient? = null

    @Volatile
    private var disconnectSignal: CompletableDeferred<Unit>? = null

    init {
        val channel = NotificationChannel(
            CHANNEL_ID,
            service.getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = service.getString(R.string.notification_channel_description)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }
        manager.createNotificationChannel(channel)
    }

    fun showStarting() {
        ensureScope()
        val text = service.getString(R.string.notification_starting)
        if (lastContent.get() == "") {
            startForegroundWith(text)
        } else {
            publish(text)
        }
    }

    fun showConnected() {
        lastRateText.set("")
        publish(service.getString(R.string.notification_connected))
    }

    fun showFailed(message: String?) {
        val prefix = service.getString(R.string.notification_failed)
        publish(if (message.isNullOrBlank()) prefix else "$prefix: $message")
    }

    private fun startForegroundWith(text: String) {
        val notification = buildNotification(text)
        lastContent.set(text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            service.startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            service.startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun publish(text: String) {
        if (lastContent.getAndSet(text) == text) return
        manager.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun buildNotification(text: String): Notification {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val launchIntent = service.packageManager.getLaunchIntentForPackage(service.packageName)
        val stopIntent = Intent(service, SingboxMdVpnService::class.java).setAction(SingboxMdVpnService.ACTION_STOP)
        val stopPending = PendingIntent.getService(service, 2, stopIntent, flags)
        val builder = Notification.Builder(service, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_vpn_notification)
            .setContentTitle(service.getString(R.string.notification_title))
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_SERVICE)
            .addAction(
                Notification.Action.Builder(
                    null,
                    service.getString(R.string.notification_disconnect),
                    stopPending,
                ).build(),
            )
        if (launchIntent != null) {
            builder.setContentIntent(PendingIntent.getActivity(service, 1, launchIntent, flags))
        }
        return builder.build()
    }

    /** Starts the local-only status stream used solely to refresh notification rates. */
    fun startRateObservation() {
        ensureScope()
        if (!observing.compareAndSet(false, true)) return
        rateLoopJob = scope.launch { observeRates() }
    }

    /**
     * The service instance can be reused for a quick STOP -> START before
     * onDestroy. close() cancels the previous scope, so each new start gets a
     * fresh child scope for its notification rate observer.
     */
    private fun ensureScope() {
        if (scope.coroutineContext[Job]?.isActive != true) {
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        }
    }

    private suspend fun observeRates() {
        while (currentCoroutineContext().isActive && observing.get()) {
            val signal = CompletableDeferred<Unit>()
            disconnectSignal = signal
            val options = CommandClientOptions().apply {
                statusInterval = STATUS_INTERVAL_NANOS
                addCommand(Libbox.CommandStatus)
            }
            val client = runCatching { Libbox.newCommandClient(this@ServiceNotification, options) }.getOrNull()
            if (client == null) {
                delay(RECONNECT_DELAY_MS)
                continue
            }
            observer = client
            try {
                client.connect()
                if (observing.get()) signal.await()
            } catch (_: Throwable) {
                // Service may still be starting its CommandServer; retry with the core.
            } finally {
                if (observer === client) observer = null
                runCatching { client.disconnect() }
            }
            if (observing.get()) delay(RECONNECT_DELAY_MS)
        }
    }

    override fun connected() = Unit

    override fun disconnected(message: String) {
        disconnectSignal?.complete(Unit)
    }

    override fun clearLogs() = Unit

    override fun setDefaultLogLevel(level: Int) = Unit

    override fun initializeClashMode(modeList: StringIterator, currentMode: String) = Unit

    override fun updateClashMode(newMode: String) = Unit

    override fun writeGroups(message: OutboundGroupIterator) = Unit

    override fun writeOutbounds(message: OutboundGroupItemIterator) = Unit

    override fun writeLogs(message: LogIterator) = Unit

    override fun writeConnectionEvents(events: ConnectionEvents) = Unit

    override fun writeStatus(status: StatusMessage) {
        if (!observing.get()) return
        val statusSnapshot = CoreStatusSnapshot(
            trafficAvailable = status.trafficAvailable,
            uplinkBytesPerSecond = status.uplink,
            downlinkBytesPerSecond = status.downlink,
        )
        val rates = "↑ ${formatRate(statusSnapshot.uplinkBytesPerSecond)}  ↓ ${formatRate(statusSnapshot.downlinkBytesPerSecond)}"
        if (lastRateText.getAndSet(rates) == rates) return
        publish("${service.getString(R.string.notification_connected)}  $rates")
    }

    fun close() {
        observing.set(false)
        disconnectSignal?.complete(Unit)
        rateLoopJob?.cancel()
        rateLoopJob = null
        val client = observer
        observer = null
        if (client != null) runCatching { client.disconnect() }
        scope.cancel()
        manager.cancel(NOTIFICATION_ID)
        service.stopForeground(Service.STOP_FOREGROUND_REMOVE)
        lastContent.set("")
        lastRateText.set("")
    }

    private companion object {
        const val CHANNEL_ID = "singboxmd_vpn_status"
        const val NOTIFICATION_ID = 4101
        const val STATUS_INTERVAL_NANOS = 1_000_000_000L
        const val RECONNECT_DELAY_MS = 500L
    }
}
