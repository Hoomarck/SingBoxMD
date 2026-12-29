package io.github.hoomarck.singboxmd.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/** Guards the step-4 packaging/dependency cleanup against regressions. */
class PackagingGuardTest {
    @Test
    fun dependencies_noLongerIncludeMaterialIconsExtendedOrNavigationCompose() {
        val gradle = read("app/build.gradle.kts")
        val versions = read("gradle/libs.versions.toml")
        assertFalse(gradle.contains("material.icons.extended"))
        assertFalse(gradle.contains("material-icons-extended"))
        assertFalse(gradle.contains("navigation.compose"))
        assertFalse(gradle.contains("navigation-compose"))
        assertFalse(versions.contains("material-icons-extended"))
        assertFalse(versions.contains("navigation-compose"))
        assertFalse(versions.contains("navigationCompose"))
    }

    @Test
    fun appScreens_useLocalVectorDrawablesOnly() {
        val perApp = read("app/src/main/kotlin/io/github/hoomarck/singboxmd/ui/screens/PerAppProxyScreen.kt")
        val subscriptions = read("app/src/main/kotlin/io/github/hoomarck/singboxmd/ui/screens/SubscriptionsScreen.kt")
        for (source in listOf(perApp, subscriptions)) {
            assertFalse(source.contains("androidx.compose.material.icons"))
            assertFalse(source.contains("Icons."))
        }
        val required = listOf(
            "ic_lock", "ic_settings_applications", "ic_swap_horiz",
            "ic_edit", "ic_file_download", "ic_more_vert", "ic_speed",
            "ic_unfold_less", "ic_unfold_more",
        )
        for (name in required) {
            val xml = read("app/src/main/res/drawable/$name.xml")
            assertTrue("$name must be a 24dp vector", xml.contains("android:width=\"24dp\"") && xml.contains("android:height=\"24dp\""))
            assertTrue("$name must draw a path", xml.contains("<path") && xml.contains("android:pathData="))
        }
    }

    @Test
    fun packaging_keepsUniversalVariant_andDoesNotHardcodeSigningConfig() {
        val gradle = read("app/build.gradle.kts")
        assertTrue(gradle.contains("singboxmd.abiVariant"))
        assertTrue(gradle.contains("\"universal\""))
        assertTrue(gradle.contains("\"arm64-v8a\""))
        assertFalse(gradle.contains("signingConfig"))
        assertTrue(gradle.contains("isMinifyEnabled = true"))
        assertTrue(gradle.contains("isShrinkResources = true"))
        assertTrue(gradle.contains("useLegacyPackaging = true"))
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
}
