package io.github.hoomarck.singboxmd

import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyStoredLocale()
        enableEdgeToEdge()
        controller = AppController(application)
        setContent {
            SingboxMdApp(controller)
        }
    }

    override fun onStart() {
        super.onStart()
        controller.onForeground()
    }

    override fun onStop() {
        controller.onBackground()
        super.onStop()
    }

    override fun onDestroy() {
        if (::controller.isInitialized) controller.close()
        super.onDestroy()
    }

    private fun applyStoredLocale() {
        val root = runCatching {
            AppSettingsAstStore(filesDir.toPath()).readSharedSettings()
        }.getOrNull()
        val raw = (root?.get("Language") as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        runCatching { AppLocales.apply(AppLocales.normalize(raw)) }
    }
}
