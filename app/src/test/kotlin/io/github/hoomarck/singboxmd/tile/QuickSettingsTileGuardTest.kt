package io.github.hoomarck.singboxmd.tile

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/**
 * Source-level guards for the Quick Settings tile: manifest wiring, no VPN
 * consent probe on state refresh, and :bg keeping zero tile/UI imports.
 */
class QuickSettingsTileGuardTest {
    @Test
    fun manifestRegistersTileInMainProcessWithRequiredContract() {
        val manifest = read("app/src/main/AndroidManifest.xml")
        val block = Regex("""<service\s+[^>]*android:name="\.tile\.SingboxMdTileService"[\s\S]*?</service>""")
            .find(manifest)?.value
            ?: error("SingboxMdTileService is not registered in AndroidManifest.xml")

        assertTrue(block.contains("""android:exported="true""""))
        assertTrue(block.contains("""android:permission="android.permission.BIND_QUICK_SETTINGS_TILE""""))
        assertTrue(block.contains("""android:icon="@drawable/ic_qs_tile""""))
        assertTrue(block.contains("""android:label="@string/qs_tile_label""""))
        assertTrue(block.contains("""android.service.quicksettings.action.QS_TILE"""))
        assertFalse("Tile must stay in the main process", block.contains("""android:process=":bg""""))
    }

    @Test
    fun longPressTileOpensMainActivityViaQsTilePreferencesFilter() {
        val manifest = read("app/src/main/AndroidManifest.xml")
        val activityBlock = Regex("""<activity\s+[^>]*android:name="\.MainActivity"[\s\S]*?</activity>""")
            .find(manifest)?.value
            ?: error("MainActivity is not registered in AndroidManifest.xml")

        assertTrue("MainActivity must handle QS_TILE_PREFERENCES so tile long-press opens the main app screen", activityBlock.contains("android.service.quicksettings.action.QS_TILE_PREFERENCES"))
        val tileBlock = Regex("""<service\s+[^>]*android:name="\.tile\.SingboxMdTileService"[\s\S]*?</service>""")
            .find(manifest)?.value
            ?: error("SingboxMdTileService is not registered")
        assertFalse("TileService itself must not intercept QS_TILE_PREFERENCES", tileBlock.contains("QS_TILE_PREFERENCES"))
    }

    @Test
    fun onStartListeningNeverProbesVpnConsent() {
        val source = read("app/src/main/kotlin/io/github/hoomarck/singboxmd/tile/SingboxMdTileService.kt")
        val listening = source.substringAfter("override fun onStartListening()")
            .substringBefore("override fun onClick()")

        assertFalse("onStartListening must never call VpnService.prepare()", listening.contains("prepare("))
        assertTrue("onClick must defer work through unlockAndRun", source.contains("unlockAndRun"))
        assertTrue("Tile must read only the process marker", source.contains("CoreProcessMarker"))
        assertTrue("Tile must collapse via PendingIntent on API 34+", source.contains("startActivityAndCollapse(pendingIntent)"))
        assertTrue("PendingIntent must be immutable", source.contains("PendingIntent.FLAG_IMMUTABLE"))
    }

    @Test
    fun bgServiceRefreshesTileByStringClassNameWithoutUiImports() {
        val source = read("app/src/main/kotlin/io/github/hoomarck/singboxmd/bg/SingboxMdVpnService.kt")

        assertFalse(source.contains("import io.github.hoomarck.singboxmd.tile."))
        assertFalse(source.contains("MainActivity"))
        assertFalse(source.contains("SingboxMdTileService::class"))
        assertTrue(source.contains("TileService.requestListeningState("))
        assertTrue(source.contains("io.github.hoomarck.singboxmd.tile.SingboxMdTileService"))
        assertTrue("startup must request a tile refresh", source.contains("requestTileRefresh()"))
    }

    private fun read(relative: String): String {
        var current: Path? = Paths.get("").toAbsolutePath().normalize()
        while (current != null) {
            val candidate = current.resolve(relative)
            if (Files.isRegularFile(candidate)) {
                return Files.readAllBytes(candidate).toString(Charsets.UTF_8)
            }
            current = current.parent
        }
        error("Cannot locate $relative from ${Paths.get("").toAbsolutePath()}")
    }
}
