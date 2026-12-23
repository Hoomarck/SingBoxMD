package io.github.hoomarck.singboxmd.tile

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import androidx.core.content.ContextCompat
import io.github.hoomarck.singboxmd.MainActivity
import io.github.hoomarck.singboxmd.R
import io.github.hoomarck.singboxmd.bg.SingboxMdVpnService
import io.github.hoomarck.singboxmd.ipc.CoreProcessMarker

/**
 * Quick Settings tile living in the default (main) process. It only reads the
 * same read-only CoreProcessMarker the UI uses; it never calls
 * VpnService.prepare() while listening or refreshing state.
 */
class SingboxMdTileService : TileService() {
    private val marker by lazy { CoreProcessMarker(filesDir.toPath()) }

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        // While the device is locked, defer the action until the user unlocks.
        unlockAndRun { handleClick() }
    }

    private fun refreshTile() {
        val state = TileStateResolver.resolve(
            running = isCoreRunning(),
            snapshot = TileStateResolver.readProfiles(filesDir.toPath()),
        )
        applyState(state)
    }

    private fun handleClick() {
        val running = isCoreRunning()
        val snapshot = TileStateResolver.readProfiles(filesDir.toPath())
        val action = if (running) {
            TileClickAction.STOP
        } else if (!snapshot.hasActiveProfile) {
            TileClickAction.OPEN_FOR_SETUP
        } else {
            // The only VpnService.prepare() call in this class: an explicit user
            // tap that wants to turn the VPN on. Never invoked from refresh paths.
            val consentGranted = runCatching { VpnService.prepare(this) }.fold(
                onSuccess = { it == null },
                onFailure = { false },
            )
            TileStateResolver.clickAction(
                running = false,
                hasActiveProfile = snapshot.hasActiveProfile,
                vpnConsentGranted = consentGranted,
            )
        }
        when (action) {
            TileClickAction.STOP -> stopVpn(snapshot)
            TileClickAction.START -> startVpn(snapshot)
            TileClickAction.OPEN_FOR_CONSENT -> openMainActivity(autoConnect = true)
            TileClickAction.OPEN_FOR_SETUP -> openMainActivity(autoConnect = false)
        }
    }

    private fun stopVpn(snapshot: TileProfileSnapshot) {
        val intent = Intent(this, SingboxMdVpnService::class.java)
            .setAction(SingboxMdVpnService.ACTION_STOP)
        runCatching { startService(intent) }
            .onFailure { Log.w(TAG, "Unable to send VPN stop request", it) }
        // Optimistic update; :bg also requests a refresh once cleanup completes.
        applyState(TileStateResolver.resolve(running = false, snapshot = snapshot))
    }

    private fun startVpn(snapshot: TileProfileSnapshot) {
        val intent = Intent(this, SingboxMdVpnService::class.java)
            .setAction(SingboxMdVpnService.ACTION_START)
        runCatching {
            ContextCompat.startForegroundService(this, intent)
            // Optimistic active state; :bg refreshes the tile after start/failure.
            applyState(TileStateResolver.resolve(running = true, snapshot = snapshot))
        }.onFailure { Log.w(TAG, "Unable to start VPN service", it) }
    }

    // The Intent overload is required on API 29-33 and only runs below API 34.
    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openMainActivity(autoConnect: Boolean) {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (autoConnect) putExtra(MainActivity.EXTRA_AUTO_CONNECT_VPN, true)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pendingIntent = PendingIntent.getActivity(
                this,
                if (autoConnect) REQUEST_AUTO_CONNECT else REQUEST_OPEN_APP,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            startActivityAndCollapse(pendingIntent)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun applyState(state: TileState) {
        val tile = qsTile ?: return
        tile.state = if (state.active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.subtitle = TileStateResolver.subtitle(
            state = state,
            connectedFallback = getString(R.string.qs_tile_subtitle_connected),
            disconnectedLabel = getString(R.string.qs_tile_subtitle_disconnected),
        )
        tile.updateTile()
    }

    private fun isCoreRunning(): Boolean =
        runCatching { marker.isRunning() }.getOrDefault(false)

    private companion object {
        const val TAG = "SingboxMdTileService"
        const val REQUEST_OPEN_APP = 4101
        const val REQUEST_AUTO_CONNECT = 4102
    }
}
