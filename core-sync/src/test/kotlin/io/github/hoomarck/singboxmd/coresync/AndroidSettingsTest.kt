package io.github.hoomarck.singboxmd.coresync

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files

class AndroidSettingsTest {
    @get:Rule
    val temporaryFolder: TemporaryFolder = TemporaryFolder()

    @Test
    fun newSettings_defaultToSystemTheme_andPersistCanonicalThemeMode() {
        val files = temporaryFolder.newFolder("theme-default").toPath()
        val store = AndroidSettingsStore(files)

        assertEquals(ThemeMode.SYSTEM, AndroidSettings().themeMode)
        assertEquals(ThemeMode.SYSTEM, store.load().themeMode)
        assertFalse("read-only load must not create the file", Files.exists(store.file))

        store.save(AndroidSettings())
        val json = Files.readAllBytes(store.file).toString(Charsets.UTF_8)
        assertTrue(json.contains("\"themeMode\": \"System\""))
        assertEquals(ThemeMode.SYSTEM, store.load().themeMode)
    }

    @Test
    fun themeMode_updatesAcrossReloads_andNormalizesUnsupportedValues() {
        val files = temporaryFolder.newFolder("theme-update").toPath()
        val store = AndroidSettingsStore(files)

        store.save(AndroidSettings(themeMode = ThemeMode.DARK))
        assertEquals(ThemeMode.DARK, store.load().themeMode)

        val fromDisk = store.load()
        store.save(fromDisk.copy(themeMode = ThemeMode.LIGHT))
        assertEquals(ThemeMode.LIGHT, AndroidSettingsStore(files).load().themeMode)

        store.save(fromDisk.copy(themeMode = ThemeMode.SYSTEM))
        assertEquals(ThemeMode.SYSTEM, AndroidSettingsStore(files).load().themeMode)

        val raw = """{"themeMode":"dark"}""".toByteArray(Charsets.UTF_8)
        Files.write(store.file, raw)
        val normalized = store.load()
        assertEquals(ThemeMode.DARK, normalized.themeMode)
        val persisted = kotlinx.serialization.json.Json.parseToJsonElement(
            Files.readAllBytes(store.file).toString(Charsets.UTF_8),
        ) as JsonObject
        assertEquals("\"Dark\"", persisted.getValue("themeMode").jsonPrimitive.toString())

        store.save(AndroidSettings(themeMode = "sepia"))
        assertEquals(ThemeMode.SYSTEM, store.load().themeMode)
    }

    @Test
    fun tunStack_defaultsToGvisor_supportsAllModes_andNormalizesInvalidValues() {
        val files = temporaryFolder.newFolder("tun-stack").toPath()
        val store = AndroidSettingsStore(files)

        assertEquals(TunStackMode.GVISOR, AndroidSettings().tunStack)
        assertEquals(TunStackMode.GVISOR, store.load().tunStack)
        for (mode in listOf(TunStackMode.GVISOR, TunStackMode.MIXED, TunStackMode.SYSTEM)) {
            store.save(AndroidSettings(tunStack = mode))
            assertEquals(mode, AndroidSettingsStore(files).load().tunStack)
        }

        Files.write(store.file, """{"tunStack":"MIXED"}""".toByteArray(Charsets.UTF_8))
        assertEquals(TunStackMode.MIXED, store.load().tunStack)
        val persisted = kotlinx.serialization.json.Json.parseToJsonElement(
            Files.readAllBytes(store.file).toString(Charsets.UTF_8),
        ) as JsonObject
        assertEquals(TunStackMode.MIXED, persisted.getValue("tunStack").jsonPrimitive.content)

        store.save(AndroidSettings(tunStack = "lwip"))
        assertEquals(TunStackMode.GVISOR, store.load().tunStack)
    }

    @Test
    fun webDavEndpoint_defaultsToEmpty_persistsAndSurvivesUpdatesAndFreshStore() {
        val files = temporaryFolder.newFolder("webdav-local").toPath()
        val store = AndroidSettingsStore(files)
        val defaults = store.load()
        assertEquals("", defaults.webDavUrl)
        assertEquals("", defaults.webDavUsername)
        assertEquals("", defaults.webDavPassword)

        val saved = defaults.copy(
            webDavUrl = "https://dav.example.test/backups/",
            webDavUsername = "alice@example.test",
            webDavPassword = "synthetic-webdav-secret",
        )
        store.save(saved)
        val reloaded = AndroidSettingsStore(files).load()
        assertEquals(saved.webDavUrl, reloaded.webDavUrl)
        assertEquals(saved.webDavUsername, reloaded.webDavUsername)
        assertEquals(saved.webDavPassword, reloaded.webDavPassword)

        val raw = kotlinx.serialization.json.Json.parseToJsonElement(
            Files.readAllBytes(store.file).toString(Charsets.UTF_8),
        ) as JsonObject
        assertEquals(saved.webDavUrl, raw.getValue("webDavUrl").jsonPrimitive.content)
        assertEquals(saved.webDavUsername, raw.getValue("webDavUsername").jsonPrimitive.content)
        assertEquals(saved.webDavPassword, raw.getValue("webDavPassword").jsonPrimitive.content)
        assertFalse("Android-local endpoint must not write Windows app_settings.json", Files.exists(files.resolve("app_settings.json")))

        store.save(reloaded.copy(tunMtu = 1400, themeMode = ThemeMode.DARK))
        val afterOtherUpdate = AndroidSettingsStore(files).load()
        assertEquals(saved.webDavUrl, afterOtherUpdate.webDavUrl)
        assertEquals(saved.webDavUsername, afterOtherUpdate.webDavUsername)
        assertEquals(saved.webDavPassword, afterOtherUpdate.webDavPassword)
    }
}
