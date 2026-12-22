package io.github.hoomarck.singboxmd.ui.screens

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.hoomarck.singboxmd.R
import io.github.hoomarck.singboxmd.coreconfig.ProfileItem
import io.github.hoomarck.singboxmd.ipc.CoreConnectionState
import io.github.hoomarck.singboxmd.ipc.formatRate
import io.github.hoomarck.singboxmd.ipc.normalizeClashMode
import io.github.hoomarck.singboxmd.ui.AppController
import io.github.hoomarck.singboxmd.ui.components.AppCard
import io.github.hoomarck.singboxmd.ui.components.ConnectedButtonGroup
import io.github.hoomarck.singboxmd.ui.components.PageHeading
import io.github.hoomarck.singboxmd.ui.components.ReloadBanner
import io.github.hoomarck.singboxmd.ui.components.SectionHeader
import io.github.hoomarck.singboxmd.ui.components.SegmentOption
import io.github.hoomarck.singboxmd.ui.components.SmallStatusPill
import io.github.hoomarck.singboxmd.ui.format.formatBytes
import io.github.hoomarck.singboxmd.ui.format.formatDateTime
import io.github.hoomarck.singboxmd.ui.format.formatExpiry
import io.github.hoomarck.singboxmd.ui.format.trafficSummary
import io.github.hoomarck.singboxmd.ui.theme.Spacing

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun OverviewScreen(
    controller: AppController,
    contentBottomPadding: Dp,
    onOpenSubscriptions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val connection by controller.client.connection.collectAsStateWithLifecycle()
    val status by controller.client.status.collectAsStateWithLifecycle()
    val clashModes by controller.client.clashModes.collectAsStateWithLifecycle()
    val activeConnections by controller.client.connections.collectAsStateWithLifecycle()
    val profiles by controller.profiles.collectAsStateWithLifecycle()
    val activeId by controller.activeProfileId.collectAsStateWithLifecycle()
    val shared by controller.shared.collectAsStateWithLifecycle()
    val running by controller.running.collectAsStateWithLifecycle()
    val reloadNeeded by controller.reloadNeeded.collectAsStateWithLifecycle()
    val lastError by controller.client.lastError.collectAsStateWithLifecycle()

    val vpnLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            controller.startCore()
        } else {
            controller.notify(R.string.notice_vpn_denied)
        }
    }
    val launchVpn: () -> Unit = {
        val consent = controller.client.vpnConsentIntent()
        if (consent != null) vpnLauncher.launch(consent) else controller.startCore()
    }
    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        // A denied notification permission on Android 13+ does not block the VPN.
        launchVpn()
    }
    val requestToggle: () -> Unit = {
        if (running) {
            controller.stopCore()
        } else if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            launchVpn()
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = Spacing.md,
            end = Spacing.md,
            top = Spacing.md,
            bottom = contentBottomPadding,
        ),
        verticalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        item(key = "heading") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PageHeading(
                    title = stringResource(R.string.overview_title),
                    supporting = stringResource(R.string.overview_subtitle),
                    modifier = Modifier.weight(1f),
                )
                val statusText = when {
                    running && connection == CoreConnectionState.CONNECTED -> stringResource(R.string.status_connected)
                    running -> stringResource(R.string.status_connecting)
                    else -> stringResource(R.string.status_disconnected)
                }
                SmallStatusPill(
                    text = statusText,
                    containerColor = if (running) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = if (running) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (reloadNeeded) {
            item(key = "reload_banner") {
                ReloadBanner(onReload = controller::reloadCore)
            }
        }
        item(key = "power") {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                MorphingPowerButton(
                    running = running,
                    connected = connection == CoreConnectionState.CONNECTED,
                    onClick = requestToggle,
                )
                val lastErrorMessage = lastError
                if (!lastErrorMessage.isNullOrBlank()) {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    ) {
                        Text(
                            text = if (lastErrorMessage == io.github.hoomarck.singboxmd.ipc.LibboxClient.VPN_PERMISSION_REQUIRED) {
                                stringResource(R.string.notice_vpn_denied)
                            } else {
                                lastErrorMessage
                            },
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.sm),
                        )
                    }
                }
            }
        }
        item(key = "clash_mode") {
            val modeSource = if (running && connection == CoreConnectionState.CONNECTED && clashModes.currentMode.isNotBlank()) {
                clashModes.currentMode
            } else {
                shared.clashMode
            }
            val current = normalizeClashMode(
                modeSource,
                clashModes.modes,
            )
            AppCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(Spacing.md),
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    SectionHeader(
                        title = stringResource(R.string.overview_mode_title),
                        supporting = stringResource(R.string.overview_mode_supporting),
                    )
                    ConnectedButtonGroup(
                        options = listOf(
                            SegmentOption("rule", stringResource(R.string.mode_rule)),
                            SegmentOption("global", stringResource(R.string.mode_global)),
                            SegmentOption("direct", stringResource(R.string.mode_direct)),
                        ),
                        selected = current,
                        onSelected = controller::setClashMode,
                    )
                }
            }
        }
        item(key = "active_profile") {
            val active = profiles.firstOrNull { it.id == activeId }
            ActiveSubscriptionCard(active = active, onManage = onOpenSubscriptions)
        }
        item(key = "metrics") {
            RealtimeMetricsCard(
                running = running,
                connected = connection == CoreConnectionState.CONNECTED,
                downRate = status.downlinkBytesPerSecond,
                upRate = status.uplinkBytesPerSecond,
                totalDown = status.downlinkTotalBytes,
                totalUp = status.uplinkTotalBytes,
                memoryBytes = status.memoryBytes,
                connectionCount = activeConnections.size,
                goroutines = status.goroutines,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun MorphingPowerButton(
    running: Boolean,
    connected: Boolean,
    onClick: () -> Unit,
) {
    val motion = MaterialTheme.motionScheme
    val connecting = running && !connected
    // Minimum sizes morph with the state; content is allowed to grow at larger
    // font scales instead of being clipped by a fixed width/height.
    val targetMinWidth = if (connecting) 144.dp else 200.dp
    val targetMinHeight = if (connecting) 112.dp else 88.dp
    val targetCorner = when {
        connecting -> 36.dp
        running -> 36.dp
        else -> 44.dp
    }
    val minWidth by animateDpAsState(targetMinWidth, motion.defaultSpatialSpec(), label = "power-min-width")
    val minHeight by animateDpAsState(targetMinHeight, motion.defaultSpatialSpec(), label = "power-min-height")
    val corner by animateDpAsState(targetCorner, motion.defaultSpatialSpec(), label = "power-shape")
    val container by animateColorAsState(
        targetValue = when {
            connecting -> MaterialTheme.colorScheme.tertiaryContainer
            running -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.primaryContainer
        },
        animationSpec = motion.defaultEffectsSpec(),
        label = "power-container",
    )
    val content by animateColorAsState(
        targetValue = when {
            connecting -> MaterialTheme.colorScheme.onTertiaryContainer
            running -> MaterialTheme.colorScheme.onPrimary
            else -> MaterialTheme.colorScheme.onPrimaryContainer
        },
        animationSpec = motion.defaultEffectsSpec(),
        label = "power-content",
    )
    val iconRotation by animateFloatAsState(
        targetValue = if (running) 180f else 0f,
        animationSpec = motion.defaultSpatialSpec(),
        label = "power-icon",
    )
    val shape = RoundedCornerShape(corner)
    val label = when {
        connecting -> stringResource(R.string.power_connecting)
        running -> stringResource(R.string.action_disconnect)
        else -> stringResource(R.string.action_connect_vpn)
    }
    Surface(
        modifier = Modifier
            .widthIn(min = minWidth)
            .heightIn(min = minHeight)
            .animateContentSize(motion.defaultSpatialSpec(), alignment = Alignment.Center)
            .clip(shape)
            // Connecting is cancellable: a slow/stuck service start must never
            // trap the user in an unclickable "Connecting…" state.
            .clickable(role = Role.Button, onClick = onClick),
        shape = shape,
        color = container,
        contentColor = content,
        tonalElevation = 3.dp,
        shadowElevation = 4.dp,
    ) {
        if (connecting) {
            Column(
                modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.md),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.xxs),
            ) {
                LoadingIndicator(
                    modifier = Modifier.size(28.dp),
                    color = content,
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                )
            }
        } else {
            Row(
                modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.md),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_power),
                    contentDescription = null,
                    tint = content,
                    modifier = Modifier.size(28.dp).graphicsLayer(rotationZ = iconRotation),
                )
                Spacer(Modifier.width(Spacing.sm))
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun ActiveSubscriptionCard(
    active: ProfileItem?,
    onManage: () -> Unit,
) {
    AppCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionHeader(
                    title = stringResource(R.string.overview_profile_title),
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onManage) {
                    Text(stringResource(R.string.overview_manage_profiles))
                }
            }
            if (active == null) {
                Text(
                    text = stringResource(R.string.no_active_profile),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                val traffic = remember(active) { trafficSummary(active) }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    Text(
                        text = active.name,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    SmallStatusPill(
                        text = stringResource(
                            if (active.isRemote) R.string.profile_remote else R.string.profile_local,
                        ),
                    )
                }
                val remaining = traffic.remainingBytes
                if (traffic.totalBytes != null && remaining != null) {
                    val percent = traffic.percentUsed ?: 0
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = stringResource(R.string.overview_remaining_traffic),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.width(Spacing.xs))
                        Text(
                            text = formatBytes(remaining),
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    LinearProgressIndicator(
                        progress = { percent / 100f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(MaterialTheme.shapes.small),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.secondaryContainer,
                    )
                    Text(
                        text = stringResource(
                            R.string.overview_used_of_total,
                            formatBytes(traffic.usedBytes),
                            formatBytes(traffic.totalBytes),
                            percent,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Text(
                        text = active.parsedTrafficHint.ifBlank { stringResource(R.string.traffic_unknown) },
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val expiry = formatExpiry(active.expireTimestamp) ?: active.parsedExpireHint.takeIf { it.isNotBlank() }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.md),
                ) {
                    MetaItem(
                        label = stringResource(R.string.overview_expiry),
                        value = expiry ?: stringResource(R.string.unknown_value),
                        modifier = Modifier.weight(1f),
                    )
                    MetaItem(
                        label = stringResource(R.string.overview_nodes),
                        value = stringResource(R.string.node_count_value, active.nodeCount),
                        modifier = Modifier.weight(1f),
                    )
                }
                val updated = formatDateTime(active.lastUpdated)
                if (updated != null) {
                    Text(
                        text = stringResource(R.string.overview_last_updated, updated),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun MetaItem(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(Spacing.xxs))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun RealtimeMetricsCard(
    running: Boolean,
    connected: Boolean,
    downRate: Long,
    upRate: Long,
    totalDown: Long,
    totalUp: Long,
    memoryBytes: Long,
    connectionCount: Int,
    goroutines: Int,
) {
    AppCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            SectionHeader(
                title = stringResource(R.string.overview_metrics_title),
                supporting = stringResource(
                    if (running && connected) R.string.overview_metrics_live else R.string.overview_metrics_idle,
                ),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                MetricTile(
                    label = stringResource(R.string.metric_downlink),
                    value = if (running && connected) formatRate(downRate) else "—",
                    modifier = Modifier.weight(1f),
                )
                MetricTile(
                    label = stringResource(R.string.metric_uplink),
                    value = if (running && connected) formatRate(upRate) else "—",
                    modifier = Modifier.weight(1f),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                MetricTile(
                    label = stringResource(R.string.metric_memory),
                    value = if (running) formatBytes(memoryBytes) else "—",
                    modifier = Modifier.weight(1f),
                )
                MetricTile(
                    label = stringResource(R.string.metric_connections),
                    value = if (running) connectionCount.toString() else "—",
                    modifier = Modifier.weight(1f),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                MetricTile(
                    label = stringResource(R.string.metric_total_traffic),
                    value = if (running) formatBytes(totalUp + totalDown) else "—",
                    modifier = Modifier.weight(1f),
                )
                MetricTile(
                    label = stringResource(R.string.metric_goroutines),
                    value = if (running) goroutines.toString() else "—",
                    modifier = Modifier.weight(0.5f),
                )
            }
        }
    }
}

@Composable
private fun MetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.heightIn(min = 76.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.sm),
            verticalArrangement = Arrangement.spacedBy(Spacing.xxs),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
        }
    }
}
