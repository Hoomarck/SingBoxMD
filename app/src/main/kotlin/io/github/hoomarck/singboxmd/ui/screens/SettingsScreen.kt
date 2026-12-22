package io.github.hoomarck.singboxmd.ui.screens

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.hoomarck.singboxmd.R
import io.github.hoomarck.singboxmd.coresync.PerAppProxyMode
import io.github.hoomarck.singboxmd.coresync.TunStackMode
import io.github.hoomarck.singboxmd.ui.AppController
import io.github.hoomarck.singboxmd.ui.AppLocales
import io.github.hoomarck.singboxmd.ui.SettingsDetail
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
import io.github.hoomarck.singboxmd.ui.theme.Spacing
import io.github.hoomarck.singboxmd.ui.theme.ThemePolicy

@Composable
fun SettingsScreen(
    controller: AppController,
    contentBottomPadding: Dp,
    onOpenDetail: (SettingsDetail) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shared by controller.shared.collectAsStateWithLifecycle()
    val android by controller.android.collectAsStateWithLifecycle()
    val reloadNeeded by controller.reloadNeeded.collectAsStateWithLifecycle()
    val ruleSets by controller.ruleSets.collectAsStateWithLifecycle()
    val pendingRules by controller.pendingRuleCount.collectAsStateWithLifecycle()
    val syncState by controller.syncState.collectAsStateWithLifecycle()
    val dynamicSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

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
        item(key = "heading") {
            PageHeading(
                title = stringResource(R.string.settings_title),
                supporting = stringResource(R.string.settings_subtitle),
            )
        }
        if (reloadNeeded) {
            item(key = "reload_banner") {
                ReloadBanner(onReload = controller::reloadCore)
            }
        }
        item(key = "appearance") {
            SettingsSection(
                title = stringResource(R.string.settings_section_appearance),
                supporting = stringResource(R.string.settings_appearance_supporting),
            ) {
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
                    }
                }
                AppCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(Spacing.md)) {
                        Text(
                            text = stringResource(R.string.settings_language_label),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.height(Spacing.xxs))
                        Text(
                            text = stringResource(R.string.settings_language_supporting),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(Spacing.xs))
                        ConnectedButtonGroup(
                            options = listOf(
                                SegmentOption(AppLocales.SYSTEM, stringResource(R.string.language_system)),
                                SegmentOption(AppLocales.CHINESE, stringResource(R.string.language_chinese)),
                                SegmentOption(AppLocales.ENGLISH, stringResource(R.string.language_english)),
                            ),
                            selected = shared.language,
                            onSelected = controller::setLanguage,
                            modifier = Modifier.fillMaxWidth(),
                            role = Role.RadioButton,
                        )
                    }
                }
            }
        }
        item(key = "network") {
            SettingsSection(
                title = stringResource(R.string.settings_section_network),
                supporting = stringResource(R.string.settings_network_supporting),
            ) {
                AppCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(vertical = Spacing.xs)) {
                        SettingSwitchRow(
                            title = stringResource(R.string.settings_ipv6_title),
                            supporting = stringResource(R.string.settings_ipv6_supporting),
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
                            title = stringResource(R.string.settings_auto_route_title),
                            supporting = stringResource(R.string.settings_auto_route_supporting),
                            checked = android.tunAutoRoute,
                            onCheckedChange = controller::setTunAutoRoute,
                        )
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
        item(key = "advanced") {
            val appModeSummary = when (android.perAppProxyMode) {
                PerAppProxyMode.ALLOW -> stringResource(R.string.per_app_mode_allow)
                PerAppProxyMode.DISALLOW -> stringResource(R.string.per_app_mode_disallow)
                else -> stringResource(R.string.per_app_mode_off)
            }
            val perAppSummary = stringResource(
                R.string.per_app_nav_summary,
                appModeSummary,
                android.perAppProxyPackages.size,
            )
            val rulesSummary = stringResource(
                R.string.rule_sets_nav_summary,
                ruleSets.size,
                pendingRules,
            )
            val syncTime = formatDateTime(syncState?.lastSyncedAt)
            val backupSummary = if (syncTime != null) {
                stringResource(R.string.backup_nav_last_sync, syncTime)
            } else {
                stringResource(R.string.backup_nav_never_synced)
            }
            AppCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(vertical = Spacing.xs)) {
                    SettingNavRow(
                        title = stringResource(R.string.per_app_title),
                        supporting = perAppSummary,
                        iconRes = R.drawable.ic_apps,
                        onClick = { onOpenDetail(SettingsDetail.PER_APP) },
                    )
                    AppDivider(modifier = Modifier.padding(horizontal = Spacing.md))
                    SettingNavRow(
                        title = stringResource(R.string.rule_sets_title),
                        supporting = rulesSummary,
                        iconRes = R.drawable.ic_rule,
                        onClick = { onOpenDetail(SettingsDetail.RULE_SETS) },
                    )
                    AppDivider(modifier = Modifier.padding(horizontal = Spacing.md))
                    SettingNavRow(
                        title = stringResource(R.string.backup_title),
                        supporting = backupSummary,
                        iconRes = R.drawable.ic_cloud,
                        onClick = { onOpenDetail(SettingsDetail.BACKUP) },
                    )
                    AppDivider(modifier = Modifier.padding(horizontal = Spacing.md))
                    SettingNavRow(
                        title = stringResource(R.string.about_title),
                        supporting = stringResource(R.string.about_nav_summary),
                        iconRes = R.drawable.ic_info,
                        onClick = { onOpenDetail(SettingsDetail.ABOUT) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsSection(
    title: String,
    supporting: String?,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        SectionHeader(title = title, supporting = supporting)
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
    var text by remember(value) { mutableStateOf(value.toString()) }
    val parsed = text.toIntOrNull()
    val valid = parsed != null && parsed in range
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
                val digits = raw.filter { it.isDigit() }.take(5)
                text = digits
                val number = digits.toIntOrNull()
                if (number != null && number in range) onCommit(number)
            },
            modifier = Modifier.width(144.dp),
            enabled = enabled,
            singleLine = true,
            isError = text.isNotEmpty() && !valid,
            textStyle = MaterialTheme.typography.bodyLarge.copy(textAlign = TextAlign.Center),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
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
    modifier: Modifier = Modifier,
) {
    val titleRes = when (detail) {
        SettingsDetail.PER_APP -> R.string.per_app_title
        SettingsDetail.RULE_SETS -> R.string.rule_sets_title
        SettingsDetail.BACKUP -> R.string.backup_title
        SettingsDetail.ABOUT -> R.string.about_title
    }
    Column(modifier = modifier.fillMaxSize()) {
        ExpressiveBackTopBar(
            title = stringResource(titleRes),
            onBack = onBack,
        )
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (detail) {
                SettingsDetail.PER_APP -> PerAppProxyScreen(controller)
                SettingsDetail.RULE_SETS -> RuleSetsScreen(controller)
                SettingsDetail.BACKUP -> BackupScreen(controller)
                SettingsDetail.ABOUT -> AboutScreen(controller)
            }
        }
    }
}
