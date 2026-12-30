package io.github.hoomarck.singboxmd.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.hoomarck.singboxmd.R
import io.github.hoomarck.singboxmd.coresync.RuleSetFileInfo
import io.github.hoomarck.singboxmd.coresync.RuleSetStatus
import io.github.hoomarck.singboxmd.ui.AppController
import io.github.hoomarck.singboxmd.ui.components.AppCard
import io.github.hoomarck.singboxmd.ui.components.EmptyState
import io.github.hoomarck.singboxmd.ui.components.ReloadBanner
import io.github.hoomarck.singboxmd.ui.components.SectionHeader
import io.github.hoomarck.singboxmd.ui.components.SmallStatusPill
import io.github.hoomarck.singboxmd.ui.components.SettingSwitchRow
import io.github.hoomarck.singboxmd.ui.format.formatBytes
import io.github.hoomarck.singboxmd.ui.format.formatDateTime
import io.github.hoomarck.singboxmd.ui.theme.Spacing

@Composable
fun RuleSetsScreen(
    controller: AppController,
    modifier: Modifier = Modifier,
) {
    val ruleSets by controller.ruleSets.collectAsStateWithLifecycle()
    val pending by controller.pendingRuleCount.collectAsStateWithLifecycle()
    val busy by controller.ruleBusy.collectAsStateWithLifecycle()
    val progress by controller.ruleProgress.collectAsStateWithLifecycle()
    val shared by controller.shared.collectAsStateWithLifecycle()
    val running by controller.running.collectAsStateWithLifecycle()
    val reloadNeeded by controller.reloadNeeded.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) { controller.refreshRuleSets() }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = Spacing.md,
            end = Spacing.md,
            top = Spacing.xs,
            bottom = Spacing.xl,
        ),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        item(key = "intro") {
            Text(
                text = stringResource(R.string.rule_sets_supporting),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        item(key = "actions") {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                ) {
                    FilledTonalButton(
                        onClick = controller::repairMissingRuleSets,
                        enabled = !busy,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) {
                        if (busy) {
                            LoadingIndicator(modifier = Modifier.size(18.dp))
                        } else {
                            Icon(
                                painter = painterResource(R.drawable.ic_add),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Spacer(Modifier.width(Spacing.xs))
                        Text(stringResource(R.string.action_repair_missing), maxLines = 1)
                    }
                    Button(
                        onClick = controller::updateAllRuleSets,
                        enabled = !busy,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) {
                        if (busy) {
                            LoadingIndicator(modifier = Modifier.size(18.dp))
                        } else {
                            Icon(
                                painter = painterResource(R.drawable.ic_refresh),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Spacer(Modifier.width(Spacing.xs))
                        Text(stringResource(R.string.action_update_all_rules), maxLines = 1)
                    }
                }
                if (busy) {
                    LinearProgressIndicator(
                        progress = {
                            val p = progress
                            if (p != null && p.total > 0) (p.completed.toFloat() / p.total).coerceIn(0f, 1f) else 0f
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        val p = progress
                        Text(
                            text = if (p != null && p.total > 0) stringResource(R.string.rules_progress_label, p.completed, p.total) else stringResource(R.string.backup_working),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(onClick = controller::cancelRuleSetTask) {
                            Text(stringResource(R.string.action_cancel_rules_task))
                        }
                    }
                }
            }
        }
        item(key = "auto_update_switch") {
            AppCard(modifier = Modifier.fillMaxWidth()) {
                SettingSwitchRow(
                    title = stringResource(R.string.rules_auto_update_title),
                    supporting = stringResource(R.string.rules_auto_update_supporting),
                    checked = shared.autoUpdateRuleSets,
                    onCheckedChange = controller::setAutoUpdateRuleSets,
                    iconRes = R.drawable.ic_refresh,
                )
            }
        }
        if (pending > 0) {
            item(key = "pending") {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    AppCard(
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                    ) {
                        Text(
                            text = pluralStringResource(R.plurals.rules_pending_notice, pending, pending),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(Spacing.md),
                        )
                    }
                    if (running) {
                        ReloadBanner(onReload = controller::reloadCore)
                    }
                }
            }
        } else if (reloadNeeded) {
            item(key = "reload") { ReloadBanner(onReload = controller::reloadCore) }
        }
        item(key = "header") {
            SectionHeader(
                title = stringResource(R.string.rules_scanned_title),
                supporting = pluralStringResource(R.plurals.rules_scanned_count, ruleSets.size, ruleSets.size),
            )
        }
        if (ruleSets.isEmpty()) {
            item(key = "empty") {
                AppCard(modifier = Modifier.fillMaxWidth()) {
                    EmptyState(
                        iconRes = R.drawable.ic_rule,
                        title = stringResource(R.string.rules_empty_title),
                        supporting = stringResource(R.string.rules_empty_supporting),
                    )
                }
            }
        } else {
            items(ruleSets, key = { it.fullPath.toString() }) { info ->
                RuleSetCard(info)
            }
        }
    }
}

@Composable
private fun RuleSetCard(info: RuleSetFileInfo) {
    val isSrs = info.fileName.endsWith(".srs", ignoreCase = true)
    val formatLabel = when {
        isSrs -> stringResource(R.string.rules_format_srs)
        info.isUpdatable -> stringResource(R.string.rules_format_json_managed)
        else -> stringResource(R.string.rules_format_custom)
    }
    val statusContainer = when (info.status) {
        RuleSetStatus.PENDING -> MaterialTheme.colorScheme.tertiaryContainer
        RuleSetStatus.MISSING -> MaterialTheme.colorScheme.errorContainer
        RuleSetStatus.READY -> MaterialTheme.colorScheme.secondaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainerHighest
    }
    val statusContent = when (info.status) {
        RuleSetStatus.PENDING -> MaterialTheme.colorScheme.onTertiaryContainer
        RuleSetStatus.MISSING -> MaterialTheme.colorScheme.onErrorContainer
        RuleSetStatus.READY -> MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val statusLabel = when (info.status) {
        RuleSetStatus.PENDING -> stringResource(R.string.rules_status_pending)
        RuleSetStatus.MISSING -> stringResource(R.string.rules_status_missing)
        RuleSetStatus.READY -> stringResource(R.string.rules_status_ready)
        RuleSetStatus.CUSTOM -> stringResource(R.string.rules_status_custom)
        else -> info.status
    }
    val updated = formatDateTime(info.lastWriteTime?.toString())
    AppCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                Text(
                    text = info.fileName,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                SmallStatusPill(
                    text = statusLabel,
                    containerColor = statusContainer,
                    contentColor = statusContent,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                SmallStatusPill(text = formatLabel)
                SmallStatusPill(
                    text = info.category,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val details = if (info.status == RuleSetStatus.MISSING) {
                stringResource(R.string.rules_missing_detail)
            } else {
                stringResource(
                    R.string.rules_file_detail,
                    formatBytes(info.sizeBytes),
                    updated ?: "—",
                )
            }
            Text(
                text = details,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (info.isUpdatable) {
                Text(
                    text = info.remoteUrl,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
