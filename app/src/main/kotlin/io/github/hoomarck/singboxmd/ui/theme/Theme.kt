package io.github.hoomarck.singboxmd.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.hoomarck.singboxmd.coresync.ThemeMode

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

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SingboxMdTheme(
    darkTheme: Boolean,
    dynamicColor: Boolean,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = if (dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        if (darkTheme) StaticDarkColorScheme else StaticLightColorScheme
    }
    MaterialExpressiveTheme(
        colorScheme = colorScheme,
        motionScheme = MotionScheme.expressive(),
        shapes = AppShapes,
        typography = AppTypography,
        content = content,
    )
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
