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
    fun themeSeed_defaultsToPurpleAndMonetDisabled_andNormalizesUnsupportedValues() {
        val files = temporaryFolder.newFolder("theme-seed-default").toPath()
        val store = AndroidSettingsStore(files)
        assertFalse("Monet dynamic color defaults to off for fresh installs", AndroidSettings().dynamicColor)
        assertEquals(ThemeSeedPreset.PURPLE, AndroidSettings().themeSeed)
        assertEquals(ThemeSeedPreset.DEFAULT_CUSTOM_HEX, AndroidSettings().customThemeColor)
        assertEquals(ThemeSeedPreset.PURPLE, store.load().themeSeed)
        assertFalse(store.load().dynamicColor)
        for (preset in listOf(ThemeSeedPreset.PURPLE, ThemeSeedPreset.PINK, ThemeSeedPreset.BLUE, ThemeSeedPreset.PINE, ThemeSeedPreset.CUSTOM)) {
            store.save(AndroidSettings(themeSeed = preset, customThemeColor = "#a1b2c3"))
            assertEquals(preset, AndroidSettingsStore(files).load().themeSeed)
        }
        assertEquals("#A1B2C3", AndroidSettingsStore(files).load().customThemeColor)
        Files.write(store.file, """{"themeSeed":"neon-rainbow","customThemeColor":"not-a-color"}""".toByteArray(Charsets.UTF_8))
        val normalized = store.load()
        assertEquals(ThemeSeedPreset.PURPLE, normalized.themeSeed)
        assertEquals(ThemeSeedPreset.DEFAULT_CUSTOM_HEX, normalized.customThemeColor)
        assertEquals("#6750A4", ThemeSeedPreset.normalizeCustomHex(null))
        assertEquals("#6750A4", ThemeSeedPreset.normalizeCustomHex("6750A4"))
        assertEquals("#6750A4", ThemeSeedPreset.normalizeCustomHex("#12345G"))
        assertTrue(ThemeSeedPreset.isValidCustomHex("#3964FE"))
        assertTrue(ThemeSeedPreset.isValidCustomHex(" #abcdef "))
        assertFalse(ThemeSeedPreset.isValidCustomHex("#ABC"))
        assertFalse(ThemeSeedPreset.isValidCustomHex("#12345678"))
        assertEquals("#3964FE", ThemeSeedPreset.seedHex(ThemeSeedPreset.BLUE, "#A1B2C3"))
        assertEquals("#D85C8A", ThemeSeedPreset.seedHex(ThemeSeedPreset.PINK, "#A1B2C3"))
        assertEquals("#2B6E4F", ThemeSeedPreset.seedHex(ThemeSeedPreset.PINE, "#A1B2C3"))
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

    @Test
    fun autoCheckAppUpdate_defaultsTrue_andPersistsExplicitChoice() {
        val files = temporaryFolder.newFolder("auto-update-setting").toPath()
        val store = AndroidSettingsStore(files)
        assertTrue("fresh settings enable automatic update checks", AndroidSettings().autoCheckAppUpdate)
        assertTrue("missing legacy field must deserialize to true", store.load().autoCheckAppUpdate)

        Files.write(store.file, """{"themeMode":"Dark"}""".toByteArray(Charsets.UTF_8))
        val legacy = store.load()
        assertTrue("old android_settings.json without the new key defaults to true", legacy.autoCheckAppUpdate)

        store.save(legacy.copy(autoCheckAppUpdate = false))
        val savedFalse = AndroidSettingsStore(files).load()
        assertFalse(savedFalse.autoCheckAppUpdate)
        val falseJson = kotlinx.serialization.json.Json.parseToJsonElement(
            Files.readAllBytes(store.file).toString(Charsets.UTF_8),
        ) as JsonObject
        assertEquals("false", falseJson.getValue("autoCheckAppUpdate").jsonPrimitive.content)

        store.save(savedFalse.copy(tunMtu = 1400))
        assertFalse("unrelated saves must preserve the disabled flag", AndroidSettingsStore(files).load().autoCheckAppUpdate)

        store.save(AndroidSettingsStore(files).load().copy(autoCheckAppUpdate = true))
        val savedTrue = AndroidSettingsStore(files).load()
        assertTrue(savedTrue.autoCheckAppUpdate)
        assertEquals(1400, savedTrue.tunMtu)
    }
}
