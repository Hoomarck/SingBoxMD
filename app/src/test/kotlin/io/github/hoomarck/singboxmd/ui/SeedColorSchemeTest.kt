package io.github.hoomarck.singboxmd.ui.theme

import androidx.compose.ui.graphics.Color
import io.github.hoomarck.singboxmd.coresync.ThemeSeedPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SeedColorSchemeTest {
    private val purplePairs: (ColorSchemePair) -> List<Pair<Color, Color>> = { list ->
        listOf(
            list.scheme.primary to list.scheme.onPrimary,
            list.scheme.primaryContainer to list.scheme.onPrimaryContainer,
            list.scheme.secondary to list.scheme.onSecondary,
            list.scheme.secondaryContainer to list.scheme.onSecondaryContainer,
            list.scheme.tertiary to list.scheme.onTertiary,
            list.scheme.tertiaryContainer to list.scheme.onTertiaryContainer,
            list.scheme.surface to list.scheme.onSurface,
            list.scheme.surfaceContainerLow to list.scheme.onSurfaceVariant,
            list.scheme.surfaceContainerHigh to list.scheme.onSurfaceVariant,
            list.scheme.surfaceContainerHighest to list.scheme.onSurface,
        )
    }

    private data class ColorSchemePair(val scheme: androidx.compose.material3.ColorScheme, val label: String)

    @Test
    fun purple_seedKeepsStaticSchemesByteIdentical() {
        assertEquals(StaticLightColorScheme, staticColorSchemeForSeed(ThemeSeedPreset.PURPLE, "#000000", darkTheme = false))
        assertEquals(StaticDarkColorScheme, staticColorSchemeForSeed(ThemeSeedPreset.PURPLE, "#000000", darkTheme = true))
        assertEquals(StaticLightColorScheme, staticColorSchemeForSeed("unknown", "#000000", darkTheme = false))
    }

    @Test
    fun blue_seedKeepsExactLightPrimary_andBrightReadableDarkPrimary() {
        val light = staticColorSchemeForSeed(ThemeSeedPreset.BLUE, "#000000", darkTheme = false)
        assertEquals(Color(0xFF3964FE), light.primary)
        assertTrue(contrastRatio(light.onPrimary, light.primary) >= 4.6f)
        val dark = staticColorSchemeForSeed(ThemeSeedPreset.BLUE, "#000000", darkTheme = true)
        assertTrue("dark blue primary should be lifted soft blue", dark.primary != light.primary)
        assertTrue(dark.primary.relativeLuminance() > light.primary.relativeLuminance())
        assertTrue(contrastRatio(dark.onPrimary, dark.primary) >= 4.6f)
    }

    @Test
    fun allPresetAndCustomSeeds_meetReadableContrastInLightAndDark() {
        val seeds = listOf("#D85C8A", "#3964FE", "#2B6E4F", "#C21D3C", "#008080", "#123456")
        for (hex in seeds) {
            for (dark in listOf(false, true)) {
                val s = deriveSeedColorScheme(hex, dark)
                val pair = ColorSchemePair(s, hex + if (dark) "-dark" else "-light")
                for ((a, b) in purplePairs(pair)) {
                    val ratio = contrastRatio(b, a)
                    assertTrue("$hex dark=$dark pair ($b on $a) contrast=$ratio", ratio >= 4.5f)
                }
                assertTrue("primary visible on surface for $hex dark=$dark", contrastRatio(s.primary, s.surface) >= 3.0f)
                assertTrue(contrastRatio(s.onSurfaceVariant, s.surfaceContainerHighest) >= 4.5f)
            }
        }
    }

    @Test
    fun rgbHelpers_roundTripAndEndpointsKeepOtherChannelsFixed() {
        val samples = listOf(
            RgbColor(0, 0, 0) to "#000000",
            RgbColor(255, 255, 255) to "#FFFFFF",
            RgbColor(128, 128, 128) to "#808080",
            RgbColor(57, 100, 254) to "#3964FE",
        )
        for ((rgb, hex) in samples) {
            val color = rgbToColor(rgb.red, rgb.green, rgb.blue)
            assertEquals(rgb, colorToRgb(color))
            assertEquals(hex, formatHexColor(color))
            assertEquals(rgb, colorToRgb(parseHexColorOrNull(hex)!!))
        }

        val redEndpoints = rgbChannelEndpoints(57, 100, 254, RgbChannel.RED)
        assertEquals(RgbColor(0, 100, 254), colorToRgb(redEndpoints.start))
        assertEquals(RgbColor(255, 100, 254), colorToRgb(redEndpoints.end))

        val greenEndpoints = rgbChannelEndpoints(57, 100, 254, RgbChannel.GREEN)
        assertEquals(RgbColor(57, 0, 254), colorToRgb(greenEndpoints.start))
        assertEquals(RgbColor(57, 255, 254), colorToRgb(greenEndpoints.end))

        val blueEndpoints = rgbChannelEndpoints(57, 100, 254, RgbChannel.BLUE)
        assertEquals(RgbColor(57, 100, 0), colorToRgb(blueEndpoints.start))
        assertEquals(RgbColor(57, 100, 255), colorToRgb(blueEndpoints.end))
    }

    @Test
    fun boundaryRgbSeeds_deriveReadableLightAndDarkSchemes() {
        val seeds = listOf("#000000", "#FFFFFF", "#808080", "#3964FE")
        for (hex in seeds) {
            for (dark in listOf(false, true)) {
                val s = deriveSeedColorScheme(hex, dark)
                val pair = ColorSchemePair(s, hex + if (dark) "-dark" else "-light")
                for ((a, b) in purplePairs(pair)) {
                    val ratio = contrastRatio(b, a)
                    assertTrue("$hex dark=$dark pair ($b on $a) contrast=$ratio", ratio >= 4.5f)
                }
                assertTrue("primary visible on surface for $hex dark=$dark", contrastRatio(s.primary, s.surface) >= 3.0f)
            }
        }
    }

    @Test
    fun hexHelpers_roundTripAndRejectInvalidInput() {
        val hex = "#3964FE"
        val parsed = parseHexColorOrNull(hex)!!
        assertEquals(hex, formatHexColor(parsed))
        assertEquals(null, parseHexColorOrNull("bad"))
    }
}
