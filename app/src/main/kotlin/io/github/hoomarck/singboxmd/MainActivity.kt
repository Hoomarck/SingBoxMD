package io.github.hoomarck.singboxmd

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import io.github.hoomarck.singboxmd.coresync.AppSettingsAstStore
import io.github.hoomarck.singboxmd.ui.AppController
import io.github.hoomarck.singboxmd.ui.AppLocales
import io.github.hoomarck.singboxmd.ui.SingboxMdApp
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Single-Activity host. It extends AppCompatActivity so AppCompat can apply
 * per-app locales immediately and persist them on Android 10-12 through the
 * autoStoreLocales metadata service registered in the manifest.
 *
 * The activity owns only main-process UI state. The VPN runs in the isolated
 * :bg process and keeps running when this activity stops.
 */
class MainActivity : AppCompatActivity() {
    private lateinit var controller: AppController
    private val localeVersion = mutableIntStateOf(0)
    private var started = false
    private var autoConnectPending = false

    private val vpnLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            controller.startCore()
        } else {
            controller.notify(R.string.notice_vpn_denied)
        }
    }

    private val notificationLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        // A denied notification permission on Android 13+ does not block the VPN.
        launchVpnConsentFlow()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        android.util.Log.d(TAG, "MainActivity onCreate")
        applyStoredLocale()
        enableEdgeToEdge()
        controller = ViewModelProvider(this)[AppControllerViewModel::class.java].controller
        // Consume the tile trigger even on recreation so a configuration change
        // cannot replay an old auto-connect request.
        consumeAutoConnectExtra(intent, allowTrigger = savedInstanceState == null)
        setContent {
            val version = localeVersion.intValue
            val configuration = remember(version) { Configuration(resources.configuration) }
            CompositionLocalProvider(
                LocalConfiguration provides configuration,
                LocalResources provides resources,
            ) {
                SingboxMdApp(controller)
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        android.util.Log.d(TAG, "MainActivity onConfigurationChanged locales=" + newConfig.locales.toLanguageTags())
        localeVersion.intValue += 1
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeAutoConnectExtra(intent, allowTrigger = true)
        maybeAutoConnect()
    }

    override fun onStart() {
        super.onStart()
        controller.onForeground()
        started = true
        maybeAutoConnect()
    }

    override fun onStop() {
        started = false
        controller.onBackground()
        super.onStop()
    }

    private fun consumeAutoConnectExtra(intent: Intent?, allowTrigger: Boolean) {
        if (intent == null) return
        val requested = intent.getBooleanExtra(EXTRA_AUTO_CONNECT_VPN, false)
        intent.removeExtra(EXTRA_AUTO_CONNECT_VPN)
        if (requested && allowTrigger) autoConnectPending = true
    }

    /** Mirrors the Overview screen's "Connect VPN" flow after a tile consent hand-off. */
    private fun maybeAutoConnect() {
        if (!autoConnectPending || !started) return
        autoConnectPending = false
        if (controller.running.value) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            launchVpnConsentFlow()
        }
    }

    private fun launchVpnConsentFlow() {
        val consent = controller.client.vpnConsentIntent()
        if (consent != null) vpnLauncher.launch(consent) else controller.startCore()
    }

    private fun applyStoredLocale() {
        val root = runCatching {
            AppSettingsAstStore(filesDir.toPath()).readSharedSettings()
        }.getOrNull()
        val raw = (root?.get("Language") as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        runCatching { AppLocales.apply(AppLocales.normalize(raw)) }
    }

    companion object {
        private const val TAG: String = "SingboxMDMain"
        const val EXTRA_AUTO_CONNECT_VPN: String =
            "io.github.hoomarck.singboxmd.extra.AUTO_CONNECT_VPN"
    }
}

/**
 * Owns the main-process controller for the lifetime of the Activity's
 * ViewModelStore. Configuration changes (rotation, multi-window, dark mode or
 * font size changes) reuse the same controller, so downloads, syncs and dialog
 * state survive; only leaving the Activity for good clears the store.
 */
internal class AppControllerViewModel(application: Application) : AndroidViewModel(application) {
    val controller: AppController = AppController(application)

    override fun onCleared() {
        controller.close()
    }
}
