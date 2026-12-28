package io.github.hoomarck.singboxmd.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.hoomarck.singboxmd.coresync.ThemeMode
import io.github.hoomarck.singboxmd.coresync.ThemeSeedPreset

/** MD3 Expressive shape scale, including the increased corner tokens. */
internal val AppShapes: Shapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    largeIncreased = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
    extraLargeIncreased = RoundedCornerShape(32.dp),
    extraExtraLarge = RoundedCornerShape(48.dp),
)

private val BaseTypography: Typography = Typography()

/** Prefer the M3 role tokens; only strengthen the two roles used for controls and headers. */
internal val AppTypography: Typography = BaseTypography.copy(
    headlineMedium = BaseTypography.headlineMedium.copy(fontWeight = FontWeight.SemiBold),
    titleLarge = BaseTypography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
    titleMedium = BaseTypography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    labelLarge = BaseTypography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
)

/** Pure policy shared by theme previews and tests. */
object ThemePolicy {
    const val MODE_SYSTEM: String = ThemeMode.SYSTEM
    const val MODE_LIGHT: String = ThemeMode.LIGHT
    const val MODE_DARK: String = ThemeMode.DARK

    fun normalizeMode(raw: String?): String = ThemeMode.normalize(raw)

    fun isDark(mode: String?, systemDark: Boolean): Boolean = when (normalizeMode(mode)) {
        MODE_LIGHT -> false
        MODE_DARK -> true
        else -> systemDark
    }

    fun useDynamicColor(enabled: Boolean, sdkInt: Int): Boolean =
        enabled && sdkInt >= Build.VERSION_CODES.S
}

/** Semantic latency tiers shared by collapsed dot matrices and expanded text results. */
enum class LatencyLevel { LOW, MEDIUM, HIGH, UNKNOWN }

fun latencyLevel(delayMs: Int): LatencyLevel = when {
    delayMs <= 0 -> LatencyLevel.UNKNOWN
    delayMs < 800 -> LatencyLevel.LOW
    delayMs <= 1500 -> LatencyLevel.MEDIUM
    else -> LatencyLevel.HIGH
}

/** Coordinated semantic latency colors supplied by [SingboxMdTheme]. */
@Immutable
data class LatencyColors(
    val lowIndicator: Color,
    val mediumIndicator: Color,
    val highIndicator: Color,
    val lowContent: Color,
    val mediumContent: Color,
    val highContent: Color,
    val unknownContainer: Color,
    val unknownContent: Color,
    val selectedCore: Color,
)

internal fun latencyColorsFor(colorScheme: ColorScheme, darkTheme: Boolean): LatencyColors =
    LatencyColors(
        lowIndicator = if (darkTheme) LatencyLowDark else LatencyLowLightIndicator,
        mediumIndicator = if (darkTheme) LatencyMediumDark else LatencyMediumLightIndicator,
        highIndicator = colorScheme.error,
        lowContent = if (darkTheme) LatencyLowDark else LatencyLowLight,
        mediumContent = if (darkTheme) LatencyMediumDark else LatencyMediumLight,
        highContent = colorScheme.error,
        unknownContainer = colorScheme.surfaceContainerHighest,
        unknownContent = colorScheme.onSurfaceVariant,
        selectedCore = LatencySelectedCore,
    )

/** Pure mapping shared by dot indicators, latency text, and palette tests. */
fun LatencyColors.indicatorFor(level: LatencyLevel): Color = when (level) {
    LatencyLevel.LOW -> lowIndicator
    LatencyLevel.MEDIUM -> mediumIndicator
    LatencyLevel.HIGH -> highIndicator
    LatencyLevel.UNKNOWN -> unknownContainer
}

fun LatencyColors.contentFor(level: LatencyLevel): Color = when (level) {
    LatencyLevel.LOW -> lowContent
    LatencyLevel.MEDIUM -> mediumContent
    LatencyLevel.HIGH -> highContent
    LatencyLevel.UNKNOWN -> unknownContent
}

/** Fallback mirrors the static light palette for previews outside the app theme. */
val LocalLatencyColors = staticCompositionLocalOf {
    LatencyColors(
        lowIndicator = LatencyLowLightIndicator,
        mediumIndicator = LatencyMediumLightIndicator,
        highIndicator = StaticLightColorScheme.error,
        lowContent = LatencyLowLight,
        mediumContent = LatencyMediumLight,
        highContent = StaticLightColorScheme.error,
        unknownContainer = StaticLightColorScheme.surfaceContainerHighest,
        unknownContent = StaticLightColorScheme.onSurfaceVariant,
        selectedCore = LatencySelectedCore,
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SingboxMdTheme(
    darkTheme: Boolean,
    dynamicColor: Boolean,
    themeSeed: String = ThemeSeedPreset.PURPLE,
    customThemeColor: String = ThemeSeedPreset.DEFAULT_CUSTOM_HEX,
    content: @Composable (ColorScheme) -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = if (dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        staticColorSchemeForSeed(themeSeed, customThemeColor, darkTheme)
    }
    CompositionLocalProvider(LocalLatencyColors provides latencyColorsFor(colorScheme, darkTheme)) {
        MaterialExpressiveTheme(
            colorScheme = colorScheme,
            motionScheme = MotionScheme.expressive(),
            shapes = AppShapes,
            typography = AppTypography,
        ) {
            content(colorScheme)
        }
    }
}

/** Consistent 8dp spacing scale used by every screen. */
object Spacing {
    val xxs = 4.dp
    val xs = 8.dp
    val sm = 12.dp
    val md = 16.dp
    val lg = 24.dp
    val xl = 32.dp
    val xxl = 48.dp
}
