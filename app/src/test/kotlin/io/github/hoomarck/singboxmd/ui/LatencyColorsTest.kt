package io.github.hoomarck.singboxmd.ui

import io.github.hoomarck.singboxmd.ui.theme.LatencyLowDark
import io.github.hoomarck.singboxmd.ui.theme.LatencyLowLight
import io.github.hoomarck.singboxmd.ui.theme.LatencyLowLightIndicator
import io.github.hoomarck.singboxmd.ui.theme.LatencyLevel
import io.github.hoomarck.singboxmd.ui.theme.LatencySelectedCore
import io.github.hoomarck.singboxmd.ui.theme.StaticDarkColorScheme
import io.github.hoomarck.singboxmd.ui.theme.StaticLightColorScheme
import io.github.hoomarck.singboxmd.ui.theme.contentFor
import io.github.hoomarck.singboxmd.ui.theme.indicatorFor
import io.github.hoomarck.singboxmd.ui.theme.latencyColorsFor
import io.github.hoomarck.singboxmd.ui.theme.latencyLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class LatencyColorsTest {
    @Test
    fun latencyLevels_followSemanticBoundaries() {
        assertEquals(LatencyLevel.UNKNOWN, latencyLevel(-1))
        assertEquals(LatencyLevel.UNKNOWN, latencyLevel(0))
        assertEquals(LatencyLevel.LOW, latencyLevel(1))
        assertEquals(LatencyLevel.LOW, latencyLevel(799))
        assertEquals(LatencyLevel.MEDIUM, latencyLevel(800))
        assertEquals(LatencyLevel.MEDIUM, latencyLevel(1500))
        assertEquals(LatencyLevel.HIGH, latencyLevel(1501))
        assertEquals(LatencyLevel.HIGH, latencyLevel(5000))
    }

    @Test
    fun latencyPalette_usesThemeErrorAndUnknownTokens() {
        val light = latencyColorsFor(StaticLightColorScheme, darkTheme = false)
        assertEquals(StaticLightColorScheme.error, light.highIndicator)
        assertEquals(StaticLightColorScheme.error, light.highContent)
        assertEquals(StaticLightColorScheme.surfaceContainerHighest, light.unknownContainer)
        assertEquals(StaticLightColorScheme.onSurfaceVariant, light.unknownContent)
        assertEquals(LatencySelectedCore, light.selectedCore)

        val dark = latencyColorsFor(StaticDarkColorScheme, darkTheme = true)
        assertEquals(StaticDarkColorScheme.error, dark.highIndicator)
        assertEquals(StaticDarkColorScheme.error, dark.highContent)
        assertEquals(StaticDarkColorScheme.surfaceContainerHighest, dark.unknownContainer)
        assertEquals(StaticDarkColorScheme.onSurfaceVariant, dark.unknownContent)
    }

    @Test
    fun latencyPalette_adaptsIndicatorsAndTextToLightAndDark() {
        val light = latencyColorsFor(StaticLightColorScheme, darkTheme = false)
        val dark = latencyColorsFor(StaticDarkColorScheme, darkTheme = true)
        assertEquals(LatencyLowLightIndicator, light.lowIndicator)
        assertEquals(LatencyLowLight, light.lowContent)
        assertEquals(LatencyLowDark, dark.lowIndicator)
        assertEquals(LatencyLowDark, dark.lowContent)
        assertNotEquals(light.lowIndicator, dark.lowIndicator)
        assertNotEquals(light.mediumIndicator, dark.mediumIndicator)
        assertNotEquals(light.mediumContent, dark.mediumContent)
    }

    @Test
    fun latencyPalette_mapsEachLevelToItsSemanticRoleInBothThemes() {
        val palettes = listOf(
            latencyColorsFor(StaticLightColorScheme, darkTheme = false) to StaticLightColorScheme,
            latencyColorsFor(StaticDarkColorScheme, darkTheme = true) to StaticDarkColorScheme,
        )
        for ((colors, scheme) in palettes) {
            assertEquals(colors.lowIndicator, colors.indicatorFor(LatencyLevel.LOW))
            assertEquals(colors.mediumIndicator, colors.indicatorFor(LatencyLevel.MEDIUM))
            assertEquals(scheme.error, colors.indicatorFor(LatencyLevel.HIGH))
            assertEquals(scheme.surfaceContainerHighest, colors.indicatorFor(LatencyLevel.UNKNOWN))

            assertEquals(colors.lowContent, colors.contentFor(LatencyLevel.LOW))
            assertEquals(colors.mediumContent, colors.contentFor(LatencyLevel.MEDIUM))
            assertEquals(scheme.error, colors.contentFor(LatencyLevel.HIGH))
            assertEquals(scheme.onSurfaceVariant, colors.contentFor(LatencyLevel.UNKNOWN))
        }
    }
}
