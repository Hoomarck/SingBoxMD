package io.github.hoomarck.singboxmd.ui

import io.github.hoomarck.singboxmd.ui.theme.ThemePolicy
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UiModelsTest {
    @Test
    fun themePolicy_normalizesModes_andGatesMonetAtApi31() {
        assertEquals("System", ThemePolicy.normalizeMode(null))
        assertEquals("System", ThemePolicy.normalizeMode("legacy-unknown"))
        assertEquals("System", ThemePolicy.normalizeMode("Default"))
        assertEquals("Light", ThemePolicy.normalizeMode("Light"))
        assertEquals("Dark", ThemePolicy.normalizeMode("Dark"))

        assertFalse(ThemePolicy.isDark("Light", systemDark = true))
        assertTrue(ThemePolicy.isDark("Dark", systemDark = false))
        assertTrue(ThemePolicy.isDark("System", systemDark = true))
        assertFalse(ThemePolicy.isDark("System", systemDark = false))

        assertFalse(ThemePolicy.useDynamicColor(enabled = true, sdkInt = 30))
        assertTrue(ThemePolicy.useDynamicColor(enabled = true, sdkInt = 31))
        assertFalse(ThemePolicy.useDynamicColor(enabled = false, sdkInt = 36))
    }

    @Test
    fun appLocales_normalizesSharedLanguageValues() {
        assertEquals(AppLocales.SYSTEM, AppLocales.normalize(null))
        assertEquals(AppLocales.SYSTEM, AppLocales.normalize("follow_system"))
        assertEquals(AppLocales.SYSTEM, AppLocales.normalize("follow-system"))
        assertEquals(AppLocales.SYSTEM, AppLocales.normalize("fr-FR"))
        assertEquals(AppLocales.CHINESE, AppLocales.normalize("zh-CN"))
        assertEquals(AppLocales.CHINESE, AppLocales.normalize("zh-Hans"))
        assertEquals(AppLocales.TRADITIONAL_CHINESE, AppLocales.normalize("zh-TW"))
        assertEquals(AppLocales.TRADITIONAL_CHINESE, AppLocales.normalize("zh-HK"))
        assertEquals(AppLocales.TRADITIONAL_CHINESE, AppLocales.normalize("zh-MO"))
        assertEquals(AppLocales.TRADITIONAL_CHINESE, AppLocales.normalize("zh-Hant"))
        assertEquals(AppLocales.TRADITIONAL_CHINESE, AppLocales.normalize("zh_TW"))
        assertEquals(AppLocales.TRADITIONAL_CHINESE, AppLocales.normalize("zh_hant_tw"))
        assertEquals(AppLocales.ENGLISH, AppLocales.normalize("en-US"))
        assertEquals(AppLocales.ENGLISH, AppLocales.normalize("EN"))

        assertNull(AppLocales.languageTag(AppLocales.SYSTEM))
        assertEquals("zh-CN", AppLocales.languageTag("zh-CN"))
        assertEquals("zh-TW", AppLocales.languageTag("zh-TW"))
        assertEquals("zh-TW", AppLocales.languageTag("zh-HK"))
        assertEquals("zh-TW", AppLocales.languageTag("zh_Hant"))
        assertEquals("en-US", AppLocales.languageTag("en-GB"))

        assertTrue(AppLocales.toLocaleList(AppLocales.SYSTEM).isEmpty)
        assertEquals("zh-CN", AppLocales.toLocaleList("zh-CN").toLanguageTags())
        assertEquals("zh-TW", AppLocales.toLocaleList("zh-HK").toLanguageTags())
        assertEquals("zh-TW", AppLocales.toLocaleList("zh_Hant").toLanguageTags())
        assertEquals("en-US", AppLocales.toLocaleList("en-GB").toLanguageTags())
    }

    @Test
    fun sharedSettings_parseOnlyOwnedFields_andUseSafeDefaults() {
        val parsed = parseSharedUiSettings(
            JsonObject(
                mapOf(
                    "Language" to JsonPrimitive("en-US"),
                    "AppTheme" to JsonPrimitive("Dark"),
                    "EnableIpv6" to JsonPrimitive(true),
                    "EnablePostMixin" to JsonPrimitive(true),
                    "ClashMode" to JsonPrimitive("Global"),
                    "WebDavUrl" to JsonPrimitive("https://dav.example.test/root"),
                    "WebDavUsername" to JsonPrimitive("alice"),
                    "WebDavPassword" to JsonPrimitive("synthetic-secret"),
                    "WindowsOnlyNested" to JsonObject(mapOf("keptByAstStore" to JsonPrimitive(true))),
                ),
            ),
        )
        assertEquals(AppLocales.ENGLISH, parsed.language)
        assertTrue(parsed.enableIpv6)
        assertFalse(parsed.enablePreMixin)
        assertTrue(parsed.enablePostMixin)
        assertEquals("Global", parsed.clashMode)

        val defaults = parseSharedUiSettings(JsonObject(emptyMap()))
        assertEquals(AppLocales.SYSTEM, defaults.language)
        assertEquals("Rule", defaults.clashMode)
        assertFalse(defaults.enableIpv6)
        assertTrue(defaults.autoUpdateRuleSets)
        assertEquals(24, defaults.ruleSetUpdateIntervalHours)
        val custom = parseSharedUiSettings(
            JsonObject(mapOf("AutoUpdateRuleSets" to JsonPrimitive(false), "RuleSetUpdateIntervalHours" to JsonPrimitive(48))),
        )
        assertFalse(custom.autoUpdateRuleSets)
        assertEquals(48, custom.ruleSetUpdateIntervalHours)
    }
}
