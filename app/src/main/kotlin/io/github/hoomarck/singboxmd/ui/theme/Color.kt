package io.github.hoomarck.singboxmd.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import kotlin.math.roundToInt

/**
 * The only file in the app allowed to declare literal colors.
 * Static light/dark schemes are used when Monet dynamic color is disabled or
 * unavailable (API < 31). All product UI reads MaterialTheme.colorScheme roles.
 */
internal val StaticLightColorScheme = lightColorScheme(
    primary = Color(0xFF6750A4),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFEADDFF),
    onPrimaryContainer = Color(0xFF21005D),
    inversePrimary = Color(0xFFD0BCFF),
    secondary = Color(0xFF625B71),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE8DEF8),
    onSecondaryContainer = Color(0xFF1D192B),
    tertiary = Color(0xFF7D5260),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFD8E4),
    onTertiaryContainer = Color(0xFF31111D),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
    background = Color(0xFFFFFBFE),
    onBackground = Color(0xFF1C1B1F),
    surface = Color(0xFFFFFBFE),
    onSurface = Color(0xFF1C1B1F),
    surfaceVariant = Color(0xFFE7E0EC),
    onSurfaceVariant = Color(0xFF49454F),
    outline = Color(0xFF79747E),
    outlineVariant = Color(0xFFCAC4D0),
    scrim = Color(0xFF000000),
    inverseSurface = Color(0xFF313033),
    inverseOnSurface = Color(0xFFF4EFF4),
    surfaceDim = Color(0xFFDED8E1),
    surfaceBright = Color(0xFFFFFBFE),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF7F2FA),
    surfaceContainer = Color(0xFFF3EDF7),
    surfaceContainerHigh = Color(0xFFECE6F0),
    surfaceContainerHighest = Color(0xFFE6E0E9),
)

internal val StaticDarkColorScheme = darkColorScheme(
    primary = Color(0xFFD0BCFF),
    onPrimary = Color(0xFF381E72),
    primaryContainer = Color(0xFF4F378B),
    onPrimaryContainer = Color(0xFFEADDFF),
    inversePrimary = Color(0xFF6750A4),
    secondary = Color(0xFFCCC2DC),
    onSecondary = Color(0xFF332D41),
    secondaryContainer = Color(0xFF4A4458),
    onSecondaryContainer = Color(0xFFE8DEF8),
    tertiary = Color(0xFFEFB8C8),
    onTertiary = Color(0xFF492532),
    tertiaryContainer = Color(0xFF633B48),
    onTertiaryContainer = Color(0xFFFFD8E4),
    error = Color(0xFFF2B8B5),
    onError = Color(0xFF601410),
    errorContainer = Color(0xFF8C1D18),
    onErrorContainer = Color(0xFFF9DEDC),
    background = Color(0xFF141218),
    onBackground = Color(0xFFE6E0E9),
    surface = Color(0xFF141218),
    onSurface = Color(0xFFE6E0E9),
    surfaceVariant = Color(0xFF49454F),
    onSurfaceVariant = Color(0xFFCAC4D0),
    outline = Color(0xFF938F99),
    outlineVariant = Color(0xFF49454F),
    scrim = Color(0xFF000000),
    inverseSurface = Color(0xFFE6E0E9),
    inverseOnSurface = Color(0xFF313033),
    surfaceDim = Color(0xFF141218),
    surfaceBright = Color(0xFF3B383E),
    surfaceContainerLowest = Color(0xFF0F0D13),
    surfaceContainerLow = Color(0xFF1D1B20),
    surfaceContainer = Color(0xFF211F26),
    surfaceContainerHigh = Color(0xFF2B2930),
    surfaceContainerHighest = Color(0xFF36343B),
)

// ---------------------------------------------------------------------------
// Seed-derived Material 3 color schemes (pure Kotlin, no external libraries).
// ---------------------------------------------------------------------------

/** Preset preview seeds kept alongside scheme derivation for UI swatches. */
internal fun presetSeedHex(seed: String, customHex: String): String =
    io.github.hoomarck.singboxmd.coresync.ThemeSeedPreset.seedHex(seed, customHex)

private fun srgbToLinear(channel: Float): Float =
    if (channel <= 0.04045f) channel / 12.92f else Math.pow(((channel + 0.055f) / 1.055f).toDouble(), 2.4).toFloat()

internal fun Color.relativeLuminance(): Float =
    0.2126f * srgbToLinear(red) + 0.7152f * srgbToLinear(green) + 0.0722f * srgbToLinear(blue)

internal fun contrastRatio(foreground: Color, background: Color): Float {
    val l1 = foreground.relativeLuminance()
    val l2 = background.relativeLuminance()
    val lighter = maxOf(l1, l2)
    val darker = minOf(l1, l2)
    return (lighter + 0.05f) / (darker + 0.05f)
}

/** Converts HSL (hue in degrees 0..360, saturation/lightness 0..1) to an opaque sRGB Color. */
private fun hslToColor(hue: Float, saturation: Float, lightness: Float): Color {
    val h = ((hue % 360f) + 360f) % 360f
    val s = saturation.coerceIn(0f, 1f)
    val l = lightness.coerceIn(0f, 1f)
    val c = (1f - kotlin.math.abs(2f * l - 1f)) * s
    val hp = h / 60f
    val x = c * (1f - kotlin.math.abs((hp % 2f) - 1f))
    val m = l - c / 2f
    val (r1, g1, b1) = when {
        hp < 1f -> Triple(c, x, 0f)
        hp < 2f -> Triple(x, c, 0f)
        hp < 3f -> Triple(0f, c, x)
        hp < 4f -> Triple(0f, x, c)
        hp < 5f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    return Color((r1 + m).coerceIn(0f, 1f), (g1 + m).coerceIn(0f, 1f), (b1 + m).coerceIn(0f, 1f), 1f)
}

private fun colorToHsl(color: Color): Triple<Float, Float, Float> {
    val r = color.red
    val g = color.green
    val b = color.blue
    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val delta = max - min
    val lightness = (max + min) / 2f
    val saturation = if (delta == 0f) 0f else delta / (1f - kotlin.math.abs(2f * lightness - 1f))
    val hue = when {
        delta == 0f -> 0f
        max == r -> 60f * (((g - b) / delta) % 6f)
        max == g -> 60f * ((b - r) / delta + 2f)
        else -> 60f * ((r - g) / delta + 4f)
    }
    return Triple(((hue % 360f) + 360f) % 360f, saturation.coerceIn(0f, 1f), lightness.coerceIn(0f, 1f))
}

internal fun parseHexColorOrNull(text: String?): Color? {
    if (!io.github.hoomarck.singboxmd.coresync.ThemeSeedPreset.isValidCustomHex(text)) return null
    val value = text!!.trim().substring(1).toLong(16)
    val r = ((value shr 16) and 0xFF).toInt() / 255f
    val g = ((value shr 8) and 0xFF).toInt() / 255f
    val b = (value and 0xFF).toInt() / 255f
    return Color(r, g, b, 1f)
}

internal fun formatHexColor(color: Color): String {
    fun channel(v: Float): String {
        val n = (v.coerceIn(0f, 1f) * 255f + 0.5f).toInt().coerceIn(0, 255)
        return n.toString(16).padStart(2, '0').uppercase(java.util.Locale.ROOT)
    }
    return "#" + channel(color.red) + channel(color.green) + channel(color.blue)
}

/** Display-space sRGB channels, rounded and clamped to 0..255. */
internal data class RgbColor(val red: Int, val green: Int, val blue: Int)

internal enum class RgbChannel { RED, GREEN, BLUE }

internal data class RgbChannelEndpoints(val start: Color, val end: Color)

internal fun colorToRgb(color: Color): RgbColor {
    fun channel(value: Float): Int = (value.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
    return RgbColor(channel(color.red), channel(color.green), channel(color.blue))
}

internal fun rgbToColor(red: Int, green: Int, blue: Int): Color = Color(
    red = red.coerceIn(0, 255) / 255f,
    green = green.coerceIn(0, 255) / 255f,
    blue = blue.coerceIn(0, 255) / 255f,
    alpha = 1f,
)

/** Gradient endpoints while holding the other two channels fixed for an intuitive RGB slider. */
internal fun rgbChannelEndpoints(
    red: Int,
    green: Int,
    blue: Int,
    channel: RgbChannel,
): RgbChannelEndpoints {
    val r = red.coerceIn(0, 255)
    val g = green.coerceIn(0, 255)
    val b = blue.coerceIn(0, 255)
    return when (channel) {
        RgbChannel.RED -> RgbChannelEndpoints(rgbToColor(0, g, b), rgbToColor(255, g, b))
        RgbChannel.GREEN -> RgbChannelEndpoints(rgbToColor(r, 0, b), rgbToColor(r, 255, b))
        RgbChannel.BLUE -> RgbChannelEndpoints(rgbToColor(r, g, 0), rgbToColor(r, g, 255))
    }
}

/**
 * Derives a coordinated light or dark Material 3 [ColorScheme] from [seedHex] using
 * HSL tonal steps modeled on MD3 palette tones. Role pairs are nudged in lightness
 * until their contrast reaches at least 4.6:1 (text-safe), keeping near-white/black
 * surfaces clean. Special blue preset keeps exact #3964FE as light primary.
 */
internal fun deriveSeedColorScheme(seedHex: String, darkTheme: Boolean): ColorScheme {
    val seed = parseHexColorOrNull(seedHex) ?: parseHexColorOrNull("#6750A4")!!
    val (h, s) = colorToHsl(seed)
    val sat = s.coerceIn(0.35f, 1f)
    val sSec = (sat * 0.42f).coerceIn(0.16f, 0.38f)
    val hTert = (h + 60f) % 360f
    val sTert = (sat * 0.55f).coerceIn(0.22f, 0.52f)
    val sN = (sat * 0.10f).coerceIn(0.04f, 0.10f)

    fun tone(hue: Float, sTone: Float, l: Float): Color = hslToColor(hue, sTone, l)

    fun readableOn(bg: Color, hue: Float, sTone: Float, initialLightness: Float, minContrast: Float = 4.6f): Color {
        val initial = tone(hue, sTone, initialLightness)
        if (contrastRatio(initial, bg) >= minContrast) return initial
        // Binary-search lightness so the result is the closest tonal step that reaches minContrast.
        var lo = 0f
        var hi = 1f
        val darken = bg.relativeLuminance() >= initial.relativeLuminance()
        repeat(24) {
            val mid = (lo + hi) / 2f
            val cr = contrastRatio(tone(hue, sTone, mid), bg)
            if (darken) {
                if (cr >= minContrast) lo = mid else hi = mid
            } else {
                if (cr >= minContrast) hi = mid else lo = mid
            }
        }
        val loTone = tone(hue, sTone, lo)
        val hiTone = tone(hue, sTone, hi)
        return if (darken) {
            if (contrastRatio(loTone, bg) >= minContrast) loTone else hiTone
        } else {
            if (contrastRatio(hiTone, bg) >= minContrast) hiTone else loTone
        }
    }

    fun readableContainerOn(bg: Color, hue: Float, sTone: Float, startLightness: Float): Color {
        val start = tone(hue, sTone, startLightness)
        if (contrastRatio(start, bg) >= 3.0f) return start
        var lo = 0f
        var hi = startLightness
        repeat(22) {
            val mid = (lo + hi) / 2f
            if (contrastRatio(tone(hue, sTone, mid), bg) >= 3.0f) lo = mid else hi = mid
        }
        return tone(hue, sTone, lo)
    }

    val white = Color(0xFFFFFFFF)
    val black = Color(0xFF000000)

    if (!darkTheme) {
        // Faithful preset seed for light primary when contrast with white allows it (blue #3964FE is 4.74:1).
        val exactPrimary = seed
        // Use the exact seed when it already has >=4.5:1 on white (e.g. blue #3964FE is 4.74:1).
        val useExactPrimary = contrastRatio(white, exactPrimary) >= 4.5f
        val primary = if (useExactPrimary) exactPrimary else readableOn(white, h, sat, 0.42f)
        val onPrimary = if (contrastRatio(white, primary) >= 4.6f) white else black
        val primaryContainer = tone(h, (sat * 0.85f).coerceAtMost(1f), 0.90f)
        val onPrimaryContainer = tone(h, sat, 0.24f)

        val secondary = readableOn(white, h, sSec, 0.40f)
        val onSecondary = white
        val secondaryContainer = tone(h, sSec, 0.90f)
        val onSecondaryContainer = readableOn(secondaryContainer, h, sSec * 1.1f, 0.22f)

        val tertiary = readableOn(white, hTert, sTert, 0.40f)
        val onTertiary = white
        val tertiaryContainer = tone(hTert, sTert, 0.90f)
        val onTertiaryContainer = readableOn(tertiaryContainer, hTert, sTert * 1.1f, 0.22f)

        return lightColorScheme(
            primary = primary,
            onPrimary = onPrimary,
            primaryContainer = primaryContainer,
            onPrimaryContainer = onPrimaryContainer,
            secondary = secondary,
            onSecondary = onSecondary,
            secondaryContainer = secondaryContainer,
            onSecondaryContainer = onSecondaryContainer,
            tertiary = tertiary,
            onTertiary = onTertiary,
            tertiaryContainer = tertiaryContainer,
            onTertiaryContainer = onTertiaryContainer,
            error = StaticLightColorScheme.error,
            onError = StaticLightColorScheme.onError,
            errorContainer = StaticLightColorScheme.errorContainer,
            onErrorContainer = StaticLightColorScheme.onErrorContainer,
            background = tone(h, sN, 0.985f),
            onBackground = tone(h, sN, 0.12f),
            surface = tone(h, sN, 0.985f),
            onSurface = tone(h, sN, 0.12f),
            surfaceVariant = tone(h, sN, 0.90f),
            onSurfaceVariant = readableOn(tone(h, sN, 0.905f), h, sN * 1.4f, 0.32f),
            outline = tone(h, sN * 1.3f, 0.50f),
            outlineVariant = tone(h, sN * 1.1f, 0.78f),
            scrim = black,
            inverseSurface = tone(h, sN, 0.20f),
            inverseOnSurface = tone(h, sN, 0.95f),
            inversePrimary = tone(h, sat, 0.80f),
            surfaceDim = tone(h, sN, 0.87f),
            surfaceBright = tone(h, sN, 0.985f),
            surfaceContainerLowest = white,
            surfaceContainerLow = tone(h, sN, 0.965f),
            surfaceContainer = tone(h, sN, 0.945f),
            surfaceContainerHigh = tone(h, sN, 0.925f),
            surfaceContainerHighest = tone(h, sN, 0.905f),
        )
    }

    val primary = tone(h, sat.coerceIn(0.5f, 1f), 0.80f)
    val onPrimary = readableOn(primary, h, sat, 0.18f)
    val primaryContainer = tone(h, sat * 0.85f, 0.28f)
    val onPrimaryContainer = readableOn(primaryContainer, h, sat * 0.85f, 0.90f)

    val secondary = tone(h, sSec, 0.80f)
    val onSecondary = readableOn(secondary, h, sSec, 0.20f)
    val secondaryContainer = tone(h, sSec * 0.85f, 0.30f)
    val onSecondaryContainer = readableOn(secondaryContainer, h, sSec, 0.90f)

    val tertiary = tone(hTert, sTert, 0.80f)
    val onTertiary = readableOn(tertiary, hTert, sTert, 0.20f)
    val tertiaryContainer = tone(hTert, sTert * 0.85f, 0.30f)
    val onTertiaryContainer = readableOn(tertiaryContainer, hTert, sTert, 0.90f)

    return darkColorScheme(
        primary = primary,
        onPrimary = onPrimary,
        primaryContainer = primaryContainer,
        onPrimaryContainer = onPrimaryContainer,
        secondary = secondary,
        onSecondary = onSecondary,
        secondaryContainer = secondaryContainer,
        onSecondaryContainer = onSecondaryContainer,
        tertiary = tertiary,
        onTertiary = onTertiary,
        tertiaryContainer = tertiaryContainer,
        onTertiaryContainer = onTertiaryContainer,
        error = StaticDarkColorScheme.error,
        onError = StaticDarkColorScheme.onError,
        errorContainer = StaticDarkColorScheme.errorContainer,
        onErrorContainer = StaticDarkColorScheme.onErrorContainer,
        background = tone(h, sN, 0.07f),
        onBackground = tone(h, sN, 0.90f),
        surface = tone(h, sN, 0.07f),
        onSurface = tone(h, sN, 0.90f),
        surfaceVariant = tone(h, sN, 0.26f),
        onSurfaceVariant = readableOn(tone(h, sN, 0.18f), h, sN, 0.78f),
        outline = tone(h, sN, 0.60f),
        outlineVariant = tone(h, sN, 0.32f),
        scrim = black,
        inverseSurface = tone(h, sN, 0.90f),
        inverseOnSurface = tone(h, sN, 0.20f),
        inversePrimary = tone(h, sat, 0.40f),
        surfaceDim = tone(h, sN, 0.07f),
        surfaceBright = tone(h, sN, 0.24f),
        surfaceContainerLowest = tone(h, sN, 0.045f),
        surfaceContainerLow = tone(h, sN, 0.095f),
        surfaceContainer = tone(h, sN, 0.12f),
        surfaceContainerHigh = tone(h, sN, 0.15f),
        surfaceContainerHighest = tone(h, sN, 0.18f),
    )
}

/** Static scheme for [ThemeSeedPreset.PURPLE] stays byte-identical to the classic purple scheme. */
internal fun staticColorSchemeForSeed(themeSeed: String?, customThemeColor: String?, darkTheme: Boolean): ColorScheme {
    val seed = io.github.hoomarck.singboxmd.coresync.ThemeSeedPreset.normalize(themeSeed)
    if (seed == io.github.hoomarck.singboxmd.coresync.ThemeSeedPreset.PURPLE) {
        return if (darkTheme) StaticDarkColorScheme else StaticLightColorScheme
    }
    return deriveSeedColorScheme(
        io.github.hoomarck.singboxmd.coresync.ThemeSeedPreset.seedHex(seed, customThemeColor),
        darkTheme,
    )
}


// Semantic latency colors. The Light content tones are dark enough for colored text
// on light surfaces and primaryContainer; indicator tones stay vivid on outer cards.
internal val LatencyLowLight = Color(0xFF116B47)
internal val LatencyMediumLight = Color(0xFF8B4F00)
internal val LatencyLowLightIndicator = Color(0xFF15925A)
internal val LatencyMediumLightIndicator = Color(0xFFC06D00)
internal val LatencyLowDark = Color(0xFF7DDC9E)
internal val LatencyMediumDark = Color(0xFFFFBF72)
internal val LatencySelectedCore = Color(0xFFFFFFFF)
