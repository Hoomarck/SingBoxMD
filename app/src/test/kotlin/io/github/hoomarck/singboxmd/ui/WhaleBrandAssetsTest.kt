package io.github.hoomarck.singboxmd.ui

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.security.MessageDigest
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the single-source whale brand geometry across launcher, themed,
 * notification and Quick Settings surfaces, including their optical sizes.
 */
class WhaleBrandAssetsTest {
    private val sourcePathSha256 = "d724070be63b84a92b3bea9d82e6d1d5a378e3985825435b49fccce095800197"
    private val launcherForeground = "app/src/main/res/drawable/ic_launcher_foreground.xml"
    private val launcherMonochrome = "app/src/main/res/drawable/ic_whale_monochrome.xml"
    private val brandMark = "app/src/main/res/drawable/ic_whale_brand.xml"
    private val quickSettingsMask = "app/src/main/res/drawable/ic_qs_tile.xml"
    private val notificationMask = "app/src/main/res/drawable/ic_vpn_notification.xml"
    private val vectorFiles = listOf(launcherForeground, launcherMonochrome, brandMark, quickSettingsMask, notificationMask)

    @Test
    fun everyWhaleVector_preservesTheSourceSvgPathByteForByte() {
        for (file in vectorFiles) {
            val path = pathData(read(file))
            val digest = MessageDigest.getInstance("SHA-256").digest(path.toByteArray(Charsets.UTF_8))
            val hex = digest.joinToString("") { b -> "%02x".format(b.toInt() and 0xff) }
            assertEquals(file, sourcePathSha256, hex)
        }
    }

    @Test
    fun launcherForeground_fits66dpSafeZoneAt80PercentOfVisibleMask() {
        val foreground = read(launcherForeground)
        assertTrue(foreground.contains("android:width=\"108dp\""))
        assertTrue(foreground.contains("android:height=\"108dp\""))
        assertEquals("1920", attr(foreground, "viewportWidth"))
        assertEquals("1920", attr(foreground, "viewportHeight"))
        assertEquals("448", attr(foreground, "translateX"))
        assertEquals("452.6", attr(foreground, "translateY"))
        assertEquals("@color/ic_whale_brand", attr(foreground, "fillColor"))
        val widthDp = 1024f / 1920f * 108f
        val heightDp = 1015f / 1920f * 108f
        assertEquals(57.6f, widthDp, 0.001f)
        assertTrue("foreground art width must stay inside the 66dp adaptive safe zone", widthDp <= 66f)
        assertTrue("foreground art height must stay inside the 66dp adaptive safe zone", heightDp <= 66f)
        assertEquals("80% of the 72dp visible adaptive mask", 0.8f, widthDp / 72f, 0.001f)
        val mono = read(launcherMonochrome)
        assertEquals("1920", attr(mono, "viewportWidth"))
        assertEquals("1920", attr(mono, "viewportHeight"))
        assertEquals("448", attr(mono, "translateX"))
        assertEquals("452.6", attr(mono, "translateY"))
        assertEquals("@android:color/white", attr(mono, "fillColor"))
    }

    @Test
    fun launcherBackground_isOpaquePureWhiteWithAccessibleBrandContrast() {
        val colors = read("app/src/main/res/values/colors.xml")
        assertTrue(colors.contains("<color name=\"ic_whale_brand\">#FF3964FE</color>"))
        assertTrue(colors.contains("<color name=\"ic_launcher_background\">#FFFFFFFF</color>"))
        assertFalse("launcher background must be opaque white, not the earlier tonal blue", colors.contains("#FFD0D9FB"))
        val contrast = contrastRatio(57, 100, 254, 255, 255, 255)
        assertTrue("brand blue on white must reach WCAG AA large/graphical contrast: $contrast", contrast >= 4.5f)
        assertEquals(4.74f, contrast, 0.01f)
    }

    @Test
    fun adaptiveLauncher_usesSingleAnyDpiIconWithAllThreeLayers() {
        val icon = read("app/src/main/res/mipmap-anydpi/ic_launcher.xml")
        assertTrue(icon.contains("<background android:drawable=\"@color/ic_launcher_background\" />"))
        assertTrue(icon.contains("<foreground android:drawable=\"@drawable/ic_launcher_foreground\" />"))
        assertTrue(icon.contains("<monochrome android:drawable=\"@drawable/ic_whale_monochrome\" />"))
        assertFalse(existsAtRepoPath("app/src/main/res/mipmap-anydpi-v26"))
        assertFalse(existsAtRepoPath("app/src/main/res/mipmap-anydpi-v33"))
        val manifest = read("app/src/main/AndroidManifest.xml")
        assertTrue(manifest.contains("android:icon=\"@mipmap/ic_launcher\""))
        assertTrue(manifest.contains("android:roundIcon=\"@mipmap/ic_launcher\""))
    }

    @Test
    fun quickSettingsTile_usesDedicatedLargerOpticalMaskInManifest() {
        val mask = read(quickSettingsMask)
        assertTrue(mask.contains("android:width=\"24dp\""))
        assertTrue(mask.contains("android:height=\"24dp\""))
        assertEquals("1068", attr(mask, "viewportWidth"))
        assertEquals("1068", attr(mask, "viewportHeight"))
        assertEquals("22", attr(mask, "translateX"))
        assertEquals("26.6", attr(mask, "translateY"))
        assertEquals("@android:color/white", attr(mask, "fillColor"))
        val diameterDp = 1024f / 1068f * 24f
        assertEquals(23.01f, diameterDp, 0.01f)
        assertTrue("QS medallion keeps 0.5dp antialias clearance per edge", 24f - diameterDp >= 0.98f)
        val manifest = read("app/src/main/AndroidManifest.xml")
        val tileBlock = Regex("<service\\s+[^>]*android:name=\"\\.tile\\.SingboxMdTileService\"[\\s\\S]*?</service>").find(manifest)?.value
        assertTrue("SingboxMdTileService must be present", tileBlock != null)
        assertTrue(tileBlock!!.contains("android:icon=\"@drawable/ic_qs_tile\""))
        assertFalse(tileBlock.contains("@drawable/ic_vpn_notification"))
        val tile = read("app/src/main/kotlin/io/github/hoomarck/singboxmd/tile/SingboxMdTileService.kt")
        assertTrue("manifest supplies the QS icon; tile code stays unchanged", tile.contains("qsTile"))
    }

    @Test
    fun notificationSmallIcon_usesBalancedOpticalMaskAndRemainsBoundToBackgroundService() {
        val mask = read(notificationMask)
        assertTrue(mask.contains("android:width=\"24dp\""))
        assertTrue(mask.contains("android:height=\"24dp\""))
        assertEquals("1120", attr(mask, "viewportWidth"))
        assertEquals("1120", attr(mask, "viewportHeight"))
        assertEquals("48", attr(mask, "translateX"))
        assertEquals("52.6", attr(mask, "translateY"))
        assertEquals("@android:color/white", attr(mask, "fillColor"))
        val diameterDp = 1024f / 1120f * 24f
        assertEquals(21.94f, diameterDp, 0.01f)
        assertTrue("notification glyph must not clip the 24dp status-bar bounds", diameterDp <= 24f)
        val qsDiameterDp = 1024f / 1068f * 24f
        assertTrue("QS medallion is intentionally fuller than the status-bar glyph", qsDiameterDp > diameterDp)
        val manifest = read("app/src/main/AndroidManifest.xml")
        assertFalse("tile has its own qs icon; notification mask is not the tile icon", manifest.contains("android:icon=\"@drawable/ic_vpn_notification\""))
        val service = read("app/src/main/kotlin/io/github/hoomarck/singboxmd/bg/ServiceNotification.kt")
        assertTrue(service.contains(".setSmallIcon(R.drawable.ic_vpn_notification)"))
    }

    @Test
    fun inAppBrandMarks_useWhale_andOldShieldStaysOnlyForSemanticIpv6Setting() {
        val app = read("app/src/main/kotlin/io/github/hoomarck/singboxmd/ui/SingboxMdApp.kt")
        val about = read("app/src/main/kotlin/io/github/hoomarck/singboxmd/ui/screens/AboutScreen.kt")
        val settings = read("app/src/main/kotlin/io/github/hoomarck/singboxmd/ui/screens/SettingsScreen.kt")
        assertTrue(app.contains("R.drawable.ic_whale_brand"))
        assertTrue(about.contains("R.drawable.ic_whale_brand"))
        assertFalse(app.contains("R.drawable.ic_shield"))
        assertFalse(about.contains("R.drawable.ic_shield"))
        assertEquals(1, Regex("R\\.drawable\\.ic_shield").findAll(settings).count())
    }

    private fun pathData(vectorXml: String): String =
        requireNotNull(Regex("android:pathData=\"([^\"]+)\"").find(vectorXml)?.groupValues?.get(1)) { "Missing pathData" }

    private fun attr(xml: String, name: String): String? =
        Regex("android:" + name + "=\"([^\"]+)\"").find(xml)?.groupValues?.get(1)

    private fun contrastRatio(r1: Int, g1: Int, b1: Int, r2: Int, g2: Int, b2: Int): Float {
        fun linear(channel: Int): Double {
            val c = channel / 255.0
            return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        fun luminance(r: Int, g: Int, b: Int): Double = 0.2126 * linear(r) + 0.7152 * linear(g) + 0.0722 * linear(b)
        val a = luminance(r1, g1, b1)
        val b = luminance(r2, g2, b2)
        return ((maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)).toFloat()
    }

    private fun read(relative: String): String {
        var current: Path? = Paths.get("").toAbsolutePath().normalize()
        while (current != null) {
            val candidate = current.resolve(relative)
            if (Files.isRegularFile(candidate)) return String(Files.readAllBytes(candidate), Charsets.UTF_8)
            current = current.parent
        }
        error("Cannot locate $relative from ${Paths.get("").toAbsolutePath()}")
    }

    private fun existsAtRepoPath(relative: String): Boolean {
        var current: Path? = Paths.get("").toAbsolutePath().normalize()
        while (current != null) {
            if (Files.exists(current.resolve(relative))) return true
            current = current.parent
        }
        return false
    }
}
