package io.github.hoomarck.singboxmd.ui.screens

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.hoomarck.singboxmd.R
import io.github.hoomarck.singboxmd.coreconfig.ProfileItem
import io.github.hoomarck.singboxmd.ipc.CoreConnectionState
import io.github.hoomarck.singboxmd.ipc.formatRate
import io.github.hoomarck.singboxmd.ipc.normalizeClashMode
import io.github.hoomarck.singboxmd.net.ChannelIpResult
import io.github.hoomarck.singboxmd.net.ConnectivityParser
import io.github.hoomarck.singboxmd.net.ConnectivityResult
import io.github.hoomarck.singboxmd.net.ExitIpInfo
import io.github.hoomarck.singboxmd.net.ProxyProbeStatus
import io.github.hoomarck.singboxmd.ui.AppController
import io.github.hoomarck.singboxmd.ui.components.AppCard
import io.github.hoomarck.singboxmd.ui.components.AppDivider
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
    val connectivityResult by controller.connectivityResult.collectAsStateWithLifecycle()
    val connectivityChecking by controller.connectivityChecking.collectAsStateWithLifecycle()
    val connectivityIpMasked by controller.connectivityIpMasked.collectAsStateWithLifecycle()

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
        item(key = "connectivity") {
            ConnectivityCard(
                result = connectivityResult,
                checking = connectivityChecking,
                ipMasked = connectivityIpMasked,
                running = running,
                onRefresh = controller::checkConnectivity,
                onToggleMask = controller::toggleConnectivityIpMasked,
                onEnableLocalProxy = controller::enableLocalProxyAndReload,
                onCopyIp = { ip ->
                    copyIpToClipboard(context, ip)
                    controller.notify(R.string.notice_ip_copied)
                },
            )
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

private fun copyIpToClipboard(context: Context, ip: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText("SingboxMD exit IP", ip))
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ConnectivityCard(
    result: ConnectivityResult?,
    checking: Boolean,
    ipMasked: Boolean,
    running: Boolean,
    onRefresh: () -> Unit,
    onToggleMask: () -> Unit,
    onEnableLocalProxy: () -> Unit,
    onCopyIp: (String) -> Unit,
) {
    val motion = MaterialTheme.motionScheme
    var expanded by rememberSaveable { mutableStateOf(false) }
    val arrowRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = motion.fastSpatialSpec(),
        label = "connectivity-arrow",
    )
    LaunchedEffect(expanded) {
        if (expanded && result == null && !checking) onRefresh()
    }

    AppCard(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(animationSpec = motion.defaultSpatialSpec()),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    role = Role.Button,
                    onClickLabel = stringResource(if (expanded) R.string.conn_collapse else R.string.conn_expand),
                    onClick = { expanded = !expanded },
                )
                .padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                Text(
                    text = stringResource(R.string.conn_card_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_down),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .size(24.dp)
                        .graphicsLayer(rotationZ = arrowRotation),
                )
                IconButton(
                    onClick = onRefresh,
                    enabled = !checking,
                    modifier = Modifier.size(48.dp),
                ) {
                    if (checking) {
                        LoadingIndicator(
                            modifier = Modifier.size(22.dp),
                            color = MaterialTheme.colorScheme.primary,
                        )
                    } else {
                        Icon(
                            painter = painterResource(R.drawable.ic_refresh),
                            contentDescription = stringResource(R.string.conn_check),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            }

            ConnectivitySummary(result = result, checking = checking)

            if (running && result?.proxyStatus == ProxyProbeStatus.LOCAL_PROXY_DISABLED) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                ) {
                    Text(
                        text = stringResource(R.string.conn_local_proxy_disabled),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = onEnableLocalProxy,
                        contentPadding = PaddingValues(horizontal = Spacing.sm, vertical = Spacing.xxs),
                    ) {
                        Text(
                            text = stringResource(R.string.conn_enable_proxy_reload),
                            maxLines = 1,
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(animationSpec = motion.defaultSpatialSpec()) +
                    fadeIn(animationSpec = motion.fastEffectsSpec()),
                exit = shrinkVertically(animationSpec = motion.defaultSpatialSpec()) +
                    fadeOut(animationSpec = motion.fastEffectsSpec()),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = onToggleMask,
                            contentPadding = PaddingValues(horizontal = Spacing.sm, vertical = Spacing.xxs),
                        ) {
                            Icon(
                                painter = painterResource(
                                    if (ipMasked) R.drawable.ic_visibility_off else R.drawable.ic_visibility,
                                ),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(Spacing.xs))
                            Text(
                                text = stringResource(
                                    if (ipMasked) R.string.conn_show_plain else R.string.conn_mask_ips,
                                ),
                            )
                        }
                    }
                    DirectExitSection(
                        direct = result?.direct,
                        ipMasked = ipMasked,
                        onCopyIp = onCopyIp,
                    )
                    AppDivider()
                    ProxyExitSection(
                        result = result,
                        ipMasked = ipMasked,
                        checking = checking,
                        onCopyIp = onCopyIp,
                        onEnableLocalProxy = onEnableLocalProxy,
                        onRetry = onRefresh,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ConnectivitySummary(
    result: ConnectivityResult?,
    checking: Boolean,
) {
    val viaProxy = result?.proxyStatus == ProxyProbeStatus.AVAILABLE
    val statusText = when {
        result == null -> stringResource(if (checking) R.string.conn_checking else R.string.conn_not_checked)
        result.proxyStatus == ProxyProbeStatus.AVAILABLE -> when {
            result.direct.hasIp && result.proxy.hasIp -> stringResource(R.string.conn_updated)
            result.direct.hasIp || result.proxy.hasIp -> stringResource(R.string.conn_partial)
            else -> stringResource(R.string.conn_failed)
        }
        result.proxyStatus == ProxyProbeStatus.CORE_STOPPED -> {
            if (result.direct.hasIp) stringResource(R.string.conn_core_stopped) else stringResource(R.string.conn_failed)
        }
        result.proxyStatus == ProxyProbeStatus.LOCAL_PROXY_DISABLED -> stringResource(R.string.conn_local_proxy_disabled)
        else -> stringResource(R.string.conn_port_unreachable)
    }
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            SmallStatusPill(
                text = stringResource(if (viaProxy) R.string.conn_via_proxy else R.string.conn_via_direct),
                containerColor = if (viaProxy) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.secondaryContainer
                },
                contentColor = if (viaProxy) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSecondaryContainer
                },
            )
            Text(
                text = statusText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            LatencyPill(
                label = stringResource(R.string.conn_google),
                latencyMs = result?.googleMs,
                pending = result == null && checking,
                modifier = Modifier.weight(1f),
            )
            LatencyPill(
                label = stringResource(R.string.conn_github),
                latencyMs = result?.githubMs,
                pending = result == null && checking,
                modifier = Modifier.weight(1f),
            )
            LatencyPill(
                label = stringResource(R.string.conn_cloudflare),
                latencyMs = result?.cloudflareMs,
                pending = result == null && checking,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun LatencyPill(
    label: String,
    latencyMs: Long?,
    pending: Boolean,
    modifier: Modifier = Modifier,
) {
    val valueText = when {
        latencyMs == null -> if (pending) "…" else stringResource(R.string.conn_no_ip)
        latencyMs < 0 -> stringResource(R.string.conn_timeout)
        else -> stringResource(R.string.conn_latency_ms, latencyMs)
    }
    val valueColor = when {
        latencyMs == null -> MaterialTheme.colorScheme.onSurfaceVariant
        latencyMs < 0 -> MaterialTheme.colorScheme.error
        latencyMs < 250 -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.tertiary
    }
    Surface(
        modifier = modifier.heightIn(min = 52.dp),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = Spacing.xs, vertical = Spacing.xs),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.xxs),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelLarge,
                color = valueColor,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun DirectExitSection(
    direct: ChannelIpResult?,
    ipMasked: Boolean,
    onCopyIp: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            Text(
                text = stringResource(R.string.conn_direct_title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            SmallStatusPill(text = stringResource(R.string.conn_direct_tag))
        }
        ExitIpRow(
            label = stringResource(R.string.conn_ipv4),
            info = direct?.ipv4,
            ipMasked = ipMasked,
            onCopyIp = onCopyIp,
        )
        ExitIpRow(
            label = stringResource(R.string.conn_ipv6),
            info = direct?.ipv6,
            ipMasked = ipMasked,
            onCopyIp = onCopyIp,
        )
    }
}

@Composable
private fun ProxyExitSection(
    result: ConnectivityResult?,
    ipMasked: Boolean,
    checking: Boolean,
    onCopyIp: (String) -> Unit,
    onEnableLocalProxy: () -> Unit,
    onRetry: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            Text(
                text = stringResource(R.string.conn_proxy_title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            SmallStatusPill(text = stringResource(R.string.conn_proxy_tag))
        }
        when (result?.proxyStatus) {
            ProxyProbeStatus.AVAILABLE -> {
                ExitIpRow(
                    label = stringResource(R.string.conn_ipv4),
                    info = result.proxy.ipv4,
                    ipMasked = ipMasked,
                    onCopyIp = onCopyIp,
                )
                ExitIpRow(
                    label = stringResource(R.string.conn_ipv6),
                    info = result.proxy.ipv6,
                    ipMasked = ipMasked,
                    onCopyIp = onCopyIp,
                )
            }

            ProxyProbeStatus.CORE_STOPPED -> {
                ProxyStatusMessage(text = stringResource(R.string.conn_proxy_core_stopped))
                TextButton(
                    onClick = onRetry,
                    enabled = !checking,
                    contentPadding = PaddingValues(horizontal = Spacing.sm, vertical = Spacing.xxs),
                ) {
                    Text(stringResource(R.string.conn_retry))
                }
            }

            ProxyProbeStatus.LOCAL_PROXY_DISABLED -> {
                ProxyStatusMessage(text = stringResource(R.string.conn_proxy_local_disabled_desc))
                TextButton(
                    onClick = onEnableLocalProxy,
                    contentPadding = PaddingValues(horizontal = Spacing.sm, vertical = Spacing.xxs),
                ) {
                    Text(stringResource(R.string.conn_enable_proxy_reload))
                }
            }

            ProxyProbeStatus.PORT_UNREACHABLE -> {
                ProxyStatusMessage(text = stringResource(R.string.conn_proxy_port_unreachable_desc))
                TextButton(
                    onClick = onRetry,
                    enabled = !checking,
                    contentPadding = PaddingValues(horizontal = Spacing.sm, vertical = Spacing.xxs),
                ) {
                    Text(stringResource(R.string.conn_retry))
                }
            }

            null -> ProxyStatusMessage(
                text = stringResource(if (checking) R.string.conn_checking else R.string.conn_proxy_not_checked_desc),
            )
        }
    }
}

@Composable
private fun ProxyStatusMessage(text: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.sm),
        )
    }
}

@Composable
private fun ExitIpRow(
    label: String,
    info: ExitIpInfo?,
    ipMasked: Boolean,
    onCopyIp: (String) -> Unit,
) {
    val rawIp = info?.ip?.takeIf { it.isNotBlank() }
    val hasIp = rawIp != null
    val ipText = if (hasIp) ConnectivityParser.formatIp(rawIp, ipMasked) else stringResource(R.string.conn_no_ip)
    val detailText = if (hasIp) {
        val region = info?.region.orEmpty().trim()
        val isp = info?.isp.orEmpty().trim()
        when {
            region.isNotEmpty() && isp.isNotEmpty() -> "$region · $isp"
            region.isNotEmpty() -> region
            isp.isNotEmpty() -> isp
            else -> stringResource(R.string.conn_unknown_region)
        }
    } else {
        stringResource(R.string.conn_not_fetched)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(MaterialTheme.shapes.large)
            .clickable(
                enabled = hasIp,
                role = Role.Button,
                onClickLabel = stringResource(R.string.conn_copy_ip),
                onClick = { if (rawIp != null) onCopyIp(rawIp) },
            )
            .padding(horizontal = Spacing.xs, vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(36.dp),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(Spacing.xxs),
        ) {
            Text(
                text = ipText,
                style = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                color = if (hasIp) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = detailText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (hasIp) {
            Icon(
                painter = painterResource(R.drawable.ic_clipboard),
                contentDescription = stringResource(R.string.conn_copy_ip),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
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
