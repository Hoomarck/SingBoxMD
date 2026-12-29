package io.github.hoomarck.singboxmd.ui.screens

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.hoomarck.singboxmd.R
import io.github.hoomarck.singboxmd.coresync.PerAppProxyMode
import io.github.hoomarck.singboxmd.coresync.ThemeSeedPreset
import io.github.hoomarck.singboxmd.coresync.TunStackMode
import io.github.hoomarck.singboxmd.ui.AppController
import io.github.hoomarck.singboxmd.ui.AppLocales
import io.github.hoomarck.singboxmd.ui.SettingsDetail
import io.github.hoomarck.singboxmd.ui.SettingsHomeNavOrder
import io.github.hoomarck.singboxmd.ui.components.AppCard
import io.github.hoomarck.singboxmd.ui.components.AppDivider
import io.github.hoomarck.singboxmd.ui.components.ConnectedButtonGroup
import io.github.hoomarck.singboxmd.ui.components.ExpressiveBackTopBar
import io.github.hoomarck.singboxmd.ui.components.PageHeading
import io.github.hoomarck.singboxmd.ui.components.ReloadBanner
import io.github.hoomarck.singboxmd.ui.components.SectionHeader
import io.github.hoomarck.singboxmd.ui.components.SegmentOption
import io.github.hoomarck.singboxmd.ui.components.SettingIcon
import io.github.hoomarck.singboxmd.ui.components.SettingNavRow
import io.github.hoomarck.singboxmd.ui.components.SettingSwitchRow
import io.github.hoomarck.singboxmd.ui.format.formatDateTime
import io.github.hoomarck.singboxmd.ui.settingsDetailIconRes
import io.github.hoomarck.singboxmd.ui.settingsDetailTitleRes
import io.github.hoomarck.singboxmd.ui.theme.Spacing
import io.github.hoomarck.singboxmd.ui.theme.ThemePolicy
import io.github.hoomarck.singboxmd.ui.theme.RgbChannel
import io.github.hoomarck.singboxmd.ui.theme.RgbChannelEndpoints
import io.github.hoomarck.singboxmd.ui.theme.colorToRgb
import io.github.hoomarck.singboxmd.ui.theme.deriveSeedColorScheme
import io.github.hoomarck.singboxmd.ui.theme.formatHexColor
import io.github.hoomarck.singboxmd.ui.theme.parseHexColorOrNull
import io.github.hoomarck.singboxmd.ui.theme.rgbChannelEndpoints
import io.github.hoomarck.singboxmd.ui.theme.rgbToColor
import io.github.hoomarck.singboxmd.ui.theme.staticColorSchemeForSeed
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    controller: AppController,
    contentBottomPadding: Dp,
    onOpenDetail: (SettingsDetail) -> Unit,
    modifier: Modifier = Modifier,
) {
    val android by controller.android.collectAsStateWithLifecycle()
    val shared by controller.shared.collectAsStateWithLifecycle()
    val reloadNeeded by controller.reloadNeeded.collectAsStateWithLifecycle()
    val ruleSets by controller.ruleSets.collectAsStateWithLifecycle()
    val pendingRules by controller.pendingRuleCount.collectAsStateWithLifecycle()
    val syncState by controller.syncState.collectAsStateWithLifecycle()
    val dynamicSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    var customColorDialog by remember { mutableStateOf(false) }

    val appModeSummary = when (android.perAppProxyMode) {
        PerAppProxyMode.ALLOW -> stringResource(R.string.per_app_mode_allow)
        PerAppProxyMode.DISALLOW -> stringResource(R.string.per_app_mode_disallow)
        else -> stringResource(R.string.per_app_mode_off)
    }
    val perAppSummary = stringResource(R.string.per_app_nav_summary, appModeSummary, android.perAppProxyPackages.size)
    val rulesSummary = stringResource(R.string.rule_sets_nav_summary, ruleSets.size, pendingRules)
    val syncTime = formatDateTime(syncState?.lastSyncedAt)
    val backupSummary = if (syncTime != null) {
        stringResource(R.string.backup_nav_last_sync, syncTime)
    } else {
        stringResource(R.string.backup_nav_never_synced)
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = Spacing.md,
            end = Spacing.md,
            top = Spacing.md,
            bottom = contentBottomPadding,
        ),
        verticalArrangement = Arrangement.spacedBy(Spacing.lg),
    ) {
        item(key = "heading", contentType = "heading") {
            PageHeading(title = stringResource(R.string.settings_title))
        }
        if (reloadNeeded) {
            item(key = "reload_banner", contentType = "banner") {
                ReloadBanner(onReload = controller::reloadCore)
            }
        }
        item(key = "appearance", contentType = "section") {
            AppCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(Spacing.md)) {
                    Text(
                        text = stringResource(R.string.settings_theme_label),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(Spacing.xs))
                    ConnectedButtonGroup(
                        options = listOf(
                            SegmentOption(ThemePolicy.MODE_SYSTEM, stringResource(R.string.theme_system)),
                            SegmentOption(ThemePolicy.MODE_LIGHT, stringResource(R.string.theme_light)),
                            SegmentOption(ThemePolicy.MODE_DARK, stringResource(R.string.theme_dark)),
                        ),
                        selected = android.themeMode,
                        onSelected = controller::setAppTheme,
                        modifier = Modifier.fillMaxWidth(),
                        role = Role.RadioButton,
                    )
                    Spacer(Modifier.height(Spacing.sm))
                    SettingSwitchRow(
                        title = stringResource(R.string.settings_dynamic_color_title),
                        supporting = stringResource(
                            if (dynamicSupported) R.string.settings_dynamic_color_supporting
                            else R.string.settings_dynamic_color_unavailable,
                        ),
                        checked = android.dynamicColor,
                        onCheckedChange = controller::setDynamicColor,
                        enabled = dynamicSupported,
                        iconRes = R.drawable.ic_palette,
                    )
                    val motion = MaterialTheme.motionScheme
                    AnimatedVisibility(
                        visible = !android.dynamicColor,
                        enter = expandVertically(animationSpec = motion.defaultSpatialSpec()) +
                            fadeIn(animationSpec = motion.defaultEffectsSpec()),
                        exit = shrinkVertically(animationSpec = motion.defaultSpatialSpec()) +
                            fadeOut(animationSpec = motion.fastEffectsSpec()),
                        label = "theme-seed-swatches",
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Spacer(Modifier.height(Spacing.sm))
                            ThemeSeedPaletteRow(
                                selectedSeed = android.themeSeed,
                                customHex = android.customThemeColor,
                                onSelectSeed = { preset ->
                                    if (preset == ThemeSeedPreset.CUSTOM) {
                                        // Opening the editor is side-effect free; the
                                        // seed only changes after explicit confirmation.
                                        customColorDialog = true
                                    } else {
                                        controller.setThemeSeed(preset)
                                    }
                                },
                            )
                        }
                    }
                    Spacer(Modifier.height(Spacing.md))
                    LanguageMenu(
                        selectedMode = shared.language,
                        onSelect = controller::setLanguage,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            if (customColorDialog) {
                CustomThemeColorDialog(
                    initialHex = android.customThemeColor,
                    onConfirm = { hex ->
                        controller.setCustomThemeColor(hex)
                        controller.setThemeSeed(ThemeSeedPreset.CUSTOM)
                        customColorDialog = false
                    },
                    onCancel = { customColorDialog = false },
                )
            }
        }
        item(key = "nav_entries", contentType = "section") {
            AppCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(vertical = Spacing.xs)) {
                    SettingsHomeNavOrder.forEachIndexed { index, detail ->
                        if (index > 0) {
                            AppDivider(modifier = Modifier.padding(horizontal = Spacing.md))
                        }
                        val supporting = when (detail) {
                            SettingsDetail.PER_APP -> perAppSummary
                            SettingsDetail.ADVANCED -> stringResource(R.string.advanced_nav_summary)
                            SettingsDetail.BACKUP -> backupSummary
                            SettingsDetail.ABOUT -> stringResource(R.string.about_nav_summary)
                            SettingsDetail.RULE_SETS -> rulesSummary
                        }
                        SettingNavRow(
                            title = stringResource(settingsDetailTitleRes(detail)),
                            supporting = supporting,
                            iconRes = settingsDetailIconRes(detail),
                            onClick = { onOpenDetail(detail) },
                        )
                    }
                }
            }
        }
    }
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LanguageMenu(
    selectedMode: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    val selected = AppLocales.normalize(selectedMode)
    val options = listOf(
        AppLocales.SYSTEM to stringResource(R.string.language_system),
        AppLocales.CHINESE to stringResource(R.string.language_chinese),
        AppLocales.TRADITIONAL_CHINESE to stringResource(R.string.language_traditional_chinese),
        AppLocales.ENGLISH to stringResource(R.string.language_english),
    )
    val selectedLabel = options.firstOrNull { it.first == selected }?.second ?: options.first().second
    val arrowRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "language-arrow-rotation",
    )
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = !expanded },
        modifier = modifier,
    ) {
        OutlinedTextField(
            value = selectedLabel,
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            shape = MaterialTheme.shapes.large,
            label = { Text(stringResource(R.string.settings_language_label)) },
            trailingIcon = {
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_down),
                    contentDescription = null,
                    modifier = Modifier.graphicsLayer { rotationZ = arrowRotation },
                )
            },
            modifier = Modifier
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                .fillMaxWidth(),
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.exposedDropdownSize(matchAnchorWidth = true),
            shape = MaterialTheme.shapes.extraLarge,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 0.dp,
            shadowElevation = 3.dp,
        ) {
            for ((value, label) in options) {
                val isSelected = value == selected
                val transparent = MaterialTheme.colorScheme.surface.copy(alpha = 0f)
                val highlight = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else transparent
                val contentColor = if (isSelected) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
                DropdownMenuItem(
                    text = {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.bodyLarge,
                            color = contentColor,
                        )
                    },
                    onClick = {
                        expanded = false
                        if (!isSelected) onSelect(value)
                    },
                    modifier = Modifier
                        .padding(horizontal = Spacing.xs, vertical = 2.dp)
                        .clip(MaterialTheme.shapes.large)
                        .background(highlight),
                    trailingIcon = if (isSelected) {
                        {
                            Icon(
                                painter = painterResource(R.drawable.ic_check),
                                contentDescription = null,
                                tint = contentColor,
                            )
                        }
                    } else {
                        null
                    },
                    colors = MenuDefaults.itemColors(
                        textColor = contentColor,
                        trailingIconColor = contentColor,
                    ),
                )
            }
        }
    }
}

/**
 * Five equal-width preset color cards (Violet / Sakura / Cobalt / Pine / Custom).
 * Switches to a compact 3+2 grid on very narrow screens or large system fonts so
 * labels never clip.
 */
@Composable
private fun ThemeSeedPaletteRow(
    selectedSeed: String,
    customHex: String,
    onSelectSeed: (String) -> Unit,
) {
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
    val compactTwoRows = maxWidth < 300.dp || fontScale > 1.25f
    val presets = listOf(
        ThemeSeedPreset.PURPLE to R.string.theme_seed_purple,
        ThemeSeedPreset.PINK to R.string.theme_seed_pink,
        ThemeSeedPreset.BLUE to R.string.theme_seed_blue,
        ThemeSeedPreset.PINE to R.string.theme_seed_pine,
        ThemeSeedPreset.CUSTOM to R.string.theme_seed_custom,
    )
        if (compactTwoRows) {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs), modifier = Modifier.selectableGroup()) {
            for (chunk in presets.chunked(3)) {
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs), modifier = Modifier.fillMaxWidth()) {
                    for ((key, labelRes) in chunk) {
                        Box(modifier = Modifier.weight(1f)) {
                            ThemeSeedSwatchCard(
                                label = stringResource(labelRes),
                                seed = key,
                                customHex = customHex,
                                selected = selectedSeed == key,
                                onClick = { onSelectSeed(key) },
                            )
                        }
                    }
                    if (chunk.size < 3) {
                        repeat(3 - chunk.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            for ((key, labelRes) in presets) {
                Box(modifier = Modifier.weight(1f)) {
                    ThemeSeedSwatchCard(
                        label = stringResource(labelRes),
                        seed = key,
                        customHex = customHex,
                        selected = selectedSeed == key,
                        onClick = { onSelectSeed(key) },
                    )
                }
            }
        }
        }
    }
}

@Composable
private fun ThemeSeedSwatchCard(
    label: String,
    seed: String,
    customHex: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val motion = MaterialTheme.motionScheme
    val previewScheme = remember(seed, customHex, MaterialTheme.colorScheme) {
        staticColorSchemeForSeed(seed, customHex, darkTheme = false)
    }
    val checkScale by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = motion.fastSpatialSpec(),
        label = "theme-swatch-check-scale",
    )
    val alphaScale = (checkScale.coerceIn(0f, 1.2f)).coerceIn(0f, 1f)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = Spacing.xxs),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        Surface(
            modifier = Modifier.size(52.dp),
            shape = RoundedCornerShape(16.dp),
            color = previewScheme.surfaceContainerHigh,
        ) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                TriColorDisc(
                    primary = previewScheme.primary,
                    tertiary = previewScheme.tertiary,
                    primaryContainer = previewScheme.primaryContainer,
                    modifier = Modifier.size(40.dp),
                )
                if (checkScale > 0.01f) {
                    Surface(
                        modifier = Modifier
                            .size(22.dp)
                            .graphicsLayer {
                                scaleX = checkScale
                                scaleY = checkScale
                                alpha = alphaScale
                            },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                painter = painterResource(R.drawable.ic_check),
                                contentDescription = null,
                                modifier = Modifier.size(15.dp),
                                tint = MaterialTheme.colorScheme.onPrimary,
                            )
                        }
                    }
                }
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** Upper semicircle primary, bottom-left quarter tertiary, bottom-right quarter primaryContainer. */
@Composable
private fun TriColorDisc(
    primary: Color,
    tertiary: Color,
    primaryContainer: Color,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
) {
    Canvas(modifier = modifier) {
        val diameter = size.minDimension
        val left = (size.width - diameter) / 2f
        val top = (size.height - diameter) / 2f
        val topLeft = Offset(left, top)
        val arcSize = Size(diameter, diameter)
        drawArc(color = primary, startAngle = 180f, sweepAngle = 180f, useCenter = true, topLeft = topLeft, size = arcSize)
        drawArc(color = tertiary, startAngle = 90f, sweepAngle = 90f, useCenter = true, topLeft = topLeft, size = arcSize)
        drawArc(color = primaryContainer, startAngle = 0f, sweepAngle = 90f, useCenter = true, topLeft = topLeft, size = arcSize)
    }
}

@Composable
private fun CustomThemeColorDialog(
    initialHex: String,
    onConfirm: (String) -> Unit,
    onCancel: () -> Unit,
) {
    val fallbackColor = parseHexColorOrNull(ThemeSeedPreset.DEFAULT_CUSTOM_HEX) ?: rgbToColor(0, 0, 0)
    val initialColor = parseHexColorOrNull(initialHex) ?: fallbackColor
    val initialRgb = colorToRgb(initialColor)
    var red by rememberSaveable { mutableIntStateOf(initialRgb.red) }
    var green by rememberSaveable { mutableIntStateOf(initialRgb.green) }
    var blue by rememberSaveable { mutableIntStateOf(initialRgb.blue) }
    var hexText by rememberSaveable { mutableStateOf(formatHexColor(initialColor)) }

    val currentColor = rgbToColor(red, green, blue)
    val currentHex = formatHexColor(currentColor)
    val previewDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val previewScheme = remember(currentHex, previewDark) {
        deriveSeedColorScheme(currentHex, darkTheme = previewDark)
    }
    val hexParsed = parseHexColorOrNull(hexText)

    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.custom_color_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.md),
                ) {
                    Surface(
                        modifier = Modifier.size(72.dp),
                        shape = RoundedCornerShape(20.dp),
                        color = previewScheme.surfaceContainerHigh,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            TriColorDisc(
                                primary = previewScheme.primary,
                                tertiary = previewScheme.tertiary,
                                primaryContainer = previewScheme.primaryContainer,
                                modifier = Modifier.size(56.dp),
                            )
                        }
                    }
                    OutlinedTextField(
                        value = hexText,
                        onValueChange = { value ->
                            hexText = value
                            parseHexColorOrNull(value)?.let { parsed ->
                                val rgb = colorToRgb(parsed)
                                red = rgb.red
                                green = rgb.green
                                blue = rgb.blue
                            }
                        },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        label = { Text(stringResource(R.string.custom_color_hex_label)) },
                        trailingIcon = {
                            Box(
                                modifier = Modifier
                                    .size(24.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(currentColor)
                                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp)),
                            )
                        },
                        isError = hexParsed == null,
                        supportingText = if (hexParsed == null) {
                            { Text(stringResource(R.string.custom_color_hex_error)) }
                        } else {
                            null
                        },
                    )
                }
                Spacer(Modifier.height(Spacing.xs))
                RgbChannelSlider(
                    label = stringResource(R.string.custom_color_red),
                    value = red,
                    endpoints = rgbChannelEndpoints(red, green, blue, RgbChannel.RED),
                    onValueChange = { value ->
                        red = value
                        hexText = formatHexColor(rgbToColor(value, green, blue))
                    },
                )
                RgbChannelSlider(
                    label = stringResource(R.string.custom_color_green),
                    value = green,
                    endpoints = rgbChannelEndpoints(red, green, blue, RgbChannel.GREEN),
                    onValueChange = { value ->
                        green = value
                        hexText = formatHexColor(rgbToColor(red, value, blue))
                    },
                )
                RgbChannelSlider(
                    label = stringResource(R.string.custom_color_blue),
                    value = blue,
                    endpoints = rgbChannelEndpoints(red, green, blue, RgbChannel.BLUE),
                    onValueChange = { value ->
                        blue = value
                        hexText = formatHexColor(rgbToColor(red, green, value))
                    },
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { hexParsed?.let { onConfirm(formatHexColor(it)) } },
                enabled = hexParsed != null,
            ) {
                Text(stringResource(R.string.per_app_save_compact))
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

@Composable
private fun RgbChannelSlider(
    label: String,
    value: Int,
    endpoints: RgbChannelEndpoints,
    onValueChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = value.toString(),
                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        Box(
            modifier = Modifier.fillMaxWidth().height(48.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp)
                    .height(10.dp)
                    .clip(CircleShape)
                    .background(Brush.horizontalGradient(listOf(endpoints.start, endpoints.end))),
            )
            val transparentTrack = MaterialTheme.colorScheme.surface.copy(alpha = 0f)
            Slider(
                value = value.toFloat(),
                onValueChange = { onValueChange(it.roundToInt().coerceIn(0, 255)) },
                valueRange = 0f..255f,
                steps = 254,
                modifier = Modifier.fillMaxWidth(),
                colors = SliderDefaults.colors(
                    thumbColor = MaterialTheme.colorScheme.onSurface,
                    activeTrackColor = transparentTrack,
                    inactiveTrackColor = transparentTrack,
                    activeTickColor = transparentTrack,
                    inactiveTickColor = transparentTrack,
                ),
            )
        }
    }
}

/**
 * "高级" detail content: hosts all VPN & network settings plus the
 * Rule-set manager entry, and surfaces the core-restart banner inline.
 */
@Composable
fun AdvancedSettingsScreen(
    controller: AppController,
    onOpenRuleSets: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shared by controller.shared.collectAsStateWithLifecycle()
    val android by controller.android.collectAsStateWithLifecycle()
    val reloadNeeded by controller.reloadNeeded.collectAsStateWithLifecycle()
    val ruleSets by controller.ruleSets.collectAsStateWithLifecycle()
    val pendingRules by controller.pendingRuleCount.collectAsStateWithLifecycle()
    val rulesSummary = stringResource(R.string.rule_sets_nav_summary, ruleSets.size, pendingRules)

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = Spacing.md,
            end = Spacing.md,
            top = Spacing.xs,
            bottom = Spacing.xl,
        ),
        verticalArrangement = Arrangement.spacedBy(Spacing.lg),
    ) {
        if (reloadNeeded) {
            item(key = "reload_banner", contentType = "banner") {
                ReloadBanner(onReload = controller::reloadCore)
            }
        }
        item(key = "network", contentType = "section") {
            SettingsSection(title = stringResource(R.string.settings_section_network)) {
                AppCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(vertical = Spacing.xs)) {
                        SettingSwitchRow(
                            title = stringResource(R.string.settings_ipv6_title),
                            supporting = null,
                            checked = shared.enableIpv6,
                            onCheckedChange = controller::setEnableIpv6,
                            iconRes = R.drawable.ic_shield,
                        )
                        AppDivider(modifier = Modifier.padding(horizontal = Spacing.md))
                        NumberSettingField(
                            title = stringResource(R.string.settings_mtu_title),
                            supporting = stringResource(R.string.settings_mtu_supporting),
                            value = android.tunMtu,
                            range = 576..65535,
                            iconRes = R.drawable.ic_settings,
                            onCommit = controller::setTunMtu,
                        )
                        AppDivider(modifier = Modifier.padding(horizontal = Spacing.md))
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = Spacing.md, vertical = Spacing.sm),
                        ) {
                            Text(
                                text = stringResource(R.string.settings_tun_stack_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Spacer(Modifier.height(Spacing.xxs))
                            Text(
                                text = stringResource(R.string.settings_tun_stack_supporting),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(Spacing.xs))
                            ConnectedButtonGroup(
                                options = listOf(
                                    SegmentOption(TunStackMode.GVISOR, stringResource(R.string.tun_stack_gvisor)),
                                    SegmentOption(TunStackMode.MIXED, stringResource(R.string.tun_stack_mixed)),
                                    SegmentOption(TunStackMode.SYSTEM, stringResource(R.string.tun_stack_system)),
                                ),
                                selected = android.tunStack,
                                onSelected = controller::setTunStack,
                                modifier = Modifier.fillMaxWidth(),
                                role = Role.RadioButton,
                            )
                        }
                        AppDivider(modifier = Modifier.padding(horizontal = Spacing.md))
                        SettingSwitchRow(
                            title = stringResource(R.string.settings_strict_route_title),
                            supporting = stringResource(R.string.settings_strict_route_supporting),
                            checked = android.tunStrictRoute,
                            onCheckedChange = controller::setTunStrictRoute,
                        )
                    }
                }
                AppCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(vertical = Spacing.xs)) {
                        SettingSwitchRow(
                            title = stringResource(R.string.settings_local_proxy_title),
                            supporting = stringResource(R.string.settings_local_proxy_supporting),
                            checked = android.localProxyEnabled,
                            onCheckedChange = controller::setLocalProxyEnabled,
                            iconRes = R.drawable.ic_activity,
                        )
                        NumberSettingField(
                            title = stringResource(R.string.settings_local_proxy_port_title),
                            supporting = stringResource(R.string.settings_local_proxy_port_supporting),
                            value = android.localProxyPort,
                            range = 1024..65535,
                            iconRes = R.drawable.ic_link,
                            enabled = android.localProxyEnabled,
                            onCommit = controller::setLocalProxyPort,
                        )
                    }
                }
            }
        }
        item(key = "rule_sets_entry", contentType = "section") {
            AppCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(vertical = Spacing.xs)) {
                    SettingNavRow(
                        title = stringResource(R.string.rule_sets_title),
                        supporting = rulesSummary,
                        iconRes = R.drawable.ic_rule,
                        onClick = onOpenRuleSets,
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsSection(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        SectionHeader(title = title)
        content()
    }
}

/**
 * Outlined numeric field with immediate validation. Out-of-range text stays in
 * the field with isError=true and is never persisted.
 */
@Composable
fun NumberSettingField(
    title: String,
    supporting: String,
    value: Int,
    range: IntRange,
    iconRes: Int,
    onCommit: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    var text by rememberSaveable { mutableStateOf(value.toString()) }
    var focused by remember { mutableStateOf(false) }
    // Last numeric value handed to onCommit during this composition lifetime;
    // prevents a Done-triggered commit and the following focus-loss from firing twice.
    var lastSubmitted by remember { mutableIntStateOf(value) }
    val parsed = text.toIntOrNull()
    val valid = parsed != null && parsed in range
    val focusManager = LocalFocusManager.current
    val currentText by rememberUpdatedState(text)
    val currentValue by rememberUpdatedState(value)
    val currentRange by rememberUpdatedState(range)
    val currentOnCommit by rememberUpdatedState(onCommit)
    val submitIfChanged: () -> Unit = {
        val number = currentText.toIntOrNull()
        if (number != null && number in currentRange && number != currentValue && number != lastSubmitted) {
            lastSubmitted = number
            currentOnCommit(number)
        }
    }
    // External value changes flow into the field only while it is not being edited.
    LaunchedEffect(value) {
        lastSubmitted = value
        if (!focused) text = value.toString()
    }
    // Leaving the screen (or a config-change disposal) still commits a valid draft once.
    DisposableEffect(Unit) {
        onDispose {
            val number = currentText.toIntOrNull()
            if (number != null && number in currentRange && number != currentValue && number != lastSubmitted) {
                currentOnCommit(number)
            }
        }
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.md, vertical = Spacing.xs),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            SettingIcon(iconRes = iconRes, contentDescription = null)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = supporting,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        OutlinedTextField(
            value = text,
            onValueChange = { raw ->
                // Edit locally only; persistence happens on Done, focus loss or disposal.
                text = raw.filter { it.isDigit() }.take(5)
            },
            modifier = Modifier
                .width(144.dp)
                .onFocusChanged { state ->
                    val wasFocused = focused
                    focused = state.isFocused
                    if (wasFocused && !state.isFocused) {
                        val number = currentText.toIntOrNull()
                        if (number != null && number in currentRange) {
                            if (number == currentValue) {
                                text = currentValue.toString()
                            } else if (number != lastSubmitted) {
                                lastSubmitted = number
                                currentOnCommit(number)
                            }
                        }
                    }
                },
            enabled = enabled,
            singleLine = true,
            isError = text.isNotEmpty() && !valid,
            textStyle = MaterialTheme.typography.bodyLarge.copy(textAlign = TextAlign.Center),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Number,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(
                onDone = {
                    submitIfChanged()
                    focusManager.clearFocus()
                },
            ),
            supportingText = if (text.isNotEmpty() && !valid) {
                {
                    Text(
                        text = stringResource(R.string.number_range_error, range.first, range.last),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                null
            },
        )
    }
}

@Composable
fun SettingsDetailScreen(
    controller: AppController,
    detail: SettingsDetail,
    onBack: () -> Unit,
    onOpenDetail: (SettingsDetail) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (detail == SettingsDetail.PER_APP) {
        // The per-app picker owns its full Scaffold/TopAppBar so the mode, search,
        // system-app and confirm actions can collapse into the top bar on scroll.
        PerAppProxyScreen(
            controller = controller,
            onBack = onBack,
            modifier = modifier.fillMaxSize(),
        )
        return
    }
    Column(modifier = modifier.fillMaxSize()) {
        ExpressiveBackTopBar(
            title = stringResource(settingsDetailTitleRes(detail)),
            onBack = onBack,
        )
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (detail) {
                SettingsDetail.ADVANCED -> AdvancedSettingsScreen(
                    controller = controller,
                    onOpenRuleSets = { onOpenDetail(SettingsDetail.RULE_SETS) },
                )
                SettingsDetail.RULE_SETS -> RuleSetsScreen(controller)
                SettingsDetail.BACKUP -> BackupScreen(controller)
                SettingsDetail.ABOUT -> AboutScreen(controller)
                SettingsDetail.PER_APP -> Unit
            }
        }
    }
}