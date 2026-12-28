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
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.WavyProgressIndicatorDefaults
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import io.github.hoomarck.singboxmd.ui.AppLocales
import io.github.hoomarck.singboxmd.ui.components.AppCard
import io.github.hoomarck.singboxmd.ui.components.AppDivider
import io.github.hoomarck.singboxmd.ui.components.PageHeading
import io.github.hoomarck.singboxmd.ui.components.ReloadBanner
import io.github.hoomarck.singboxmd.ui.components.SectionHeader
import io.github.hoomarck.singboxmd.ui.components.SegmentOption
import io.github.hoomarck.singboxmd.ui.components.SmallStatusPill
import io.github.hoomarck.singboxmd.ui.format.formatBytes
import io.github.hoomarck.singboxmd.ui.format.formatExpiry
import io.github.hoomarck.singboxmd.ui.format.trafficSummary
import io.github.hoomarck.singboxmd.ui.theme.Spacing

/** Shared with the app shell so list padding and the floating action stay in lockstep. */
internal val OverviewFabSize: Dp = 72.dp

private val OverviewFabBottomGap: Dp = 16.dp
private val BentoGap: Dp = 3.dp
private val DashboardCardPadding: Dp = 20.dp

private val BentoOuterCorner: Dp = 24.dp
private val BentoInnerCorner: Dp = 6.dp
private val BentoTopStartShape = RoundedCornerShape(
    topStart = BentoOuterCorner,
    topEnd = BentoInnerCorner,
    bottomStart = BentoInnerCorner,
    bottomEnd = BentoInnerCorner,
)
private val BentoTopEndShape = RoundedCornerShape(
    topStart = BentoInnerCorner,
    topEnd = BentoOuterCorner,
    bottomStart = BentoInnerCorner,
    bottomEnd = BentoInnerCorner,
)
private val BentoBottomStartShape = RoundedCornerShape(
    topStart = BentoInnerCorner,
    topEnd = BentoInnerCorner,
    bottomStart = BentoOuterCorner,
    bottomEnd = BentoInnerCorner,
)
private val BentoBottomEndShape = RoundedCornerShape(
    topStart = BentoInnerCorner,
    topEnd = BentoInnerCorner,
    bottomStart = BentoInnerCorner,
    bottomEnd = BentoOuterCorner,
)

// Stable shapes: each latency block keeps one allocation for the life of the process.
private val LatencyMinHeight: Dp = 56.dp
private val LatencyStartShape = RoundedCornerShape(
    topStart = 20.dp,
    bottomStart = 20.dp,
    topEnd = 4.dp,
    bottomEnd = 4.dp,
)
private val LatencyMiddleShape = RoundedCornerShape(4.dp)
private val LatencyEndShape = RoundedCornerShape(
    topStart = 4.dp,
    bottomStart = 4.dp,
    topEnd = 20.dp,
    bottomEnd = 20.dp,
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun OverviewScreen(
    controller: AppController,
    contentBottomPadding: Dp,
    onOpenSubscriptions: () -> Unit,
    modifier: Modifier = Modifier,
    floatingActionBottomPadding: Dp = Spacing.md,
    floatingActionEndPadding: Dp = Spacing.md,
) {
    val context = LocalContext.current
    val connection by controller.client.connection.collectAsStateWithLifecycle()
    val status by controller.client.status.collectAsStateWithLifecycle()
    val clashModes by controller.client.clashModes.collectAsStateWithLifecycle()
    val groups by controller.client.groups.collectAsStateWithLifecycle()
    val profiles by controller.profiles.collectAsStateWithLifecycle()
    val activeId by controller.activeProfileId.collectAsStateWithLifecycle()
    val shared by controller.shared.collectAsStateWithLifecycle()
    val running by controller.running.collectAsStateWithLifecycle()
    val reloadNeeded by controller.reloadNeeded.collectAsStateWithLifecycle()
    val lastError by controller.client.lastError.collectAsStateWithLifecycle()
    val connectivityResult by controller.connectivityResult.collectAsStateWithLifecycle()
    val connectivityChecking by controller.connectivityChecking.collectAsStateWithLifecycle()
    val connectivityIpMasked by controller.connectivityIpMasked.collectAsStateWithLifecycle()
    val connected = running && connection == CoreConnectionState.CONNECTED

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
    val lastErrorMessage = lastError

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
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
                        modifier = Modifier.weight(1f),
                    )
                    ConnectionStatusPill(running = running, connected = connected)
                }
            }
            if (reloadNeeded) {
                item(key = "reload_banner") {
                    ReloadBanner(onReload = controller::reloadCore)
                }
            }
            if (!lastErrorMessage.isNullOrBlank()) {
                item(key = "error_notice") {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        tonalElevation = 0.dp,
                        shadowElevation = 0.dp,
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
            item(key = "clash_mode") {
                val modeSource = if (connected && clashModes.currentMode.isNotBlank()) {
                    clashModes.currentMode
                } else {
                    shared.clashMode
                }
                val current = normalizeClashMode(modeSource, clashModes.modes)
                AppCard(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(DashboardCardPadding),
                        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                    ) {
                        SectionHeader(title = stringResource(R.string.overview_mode_title))
                        ExpressiveModeSwitcher(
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
                val effectiveClashMode = if (connected && clashModes.currentMode.isNotBlank()) {
                    normalizeClashMode(clashModes.currentMode, clashModes.modes)
                } else {
                    normalizeClashMode(shared.clashMode, clashModes.modes)
                }
                val language = AppLocales.normalize(shared.language)
                val countryText = NodeCountryResolver.resolveCountryLabel(
                    clashMode = effectiveClashMode,
                    running = running,
                    groups = groups,
                    proxyRegionIpv4 = connectivityResult?.proxy?.ipv4?.region,
                    proxyRegionIpv6 = connectivityResult?.proxy?.ipv6?.region,
                    lastSelectedNodes = shared.lastSelectedNodes,
                    english = language == AppLocales.ENGLISH,
                    traditional = language == AppLocales.TRADITIONAL_CHINESE,
                )
                ActiveSubscriptionCard(
                    active = active,
                    countryText = countryText,
                    waveEnabled = connected,
                    onManage = onOpenSubscriptions,
                )
            }
            item(key = "metrics") {
                RealtimeMetrics(
                    running = running,
                    connected = connected,
                    downRate = status.downlinkBytesPerSecond,
                    upRate = status.uplinkBytesPerSecond,
                    totalDown = status.downlinkTotalBytes,
                    totalUp = status.uplinkTotalBytes,
                    memoryBytes = status.memoryBytes,
                )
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
        }
        VpnPlayStopFab(
            running = running,
            connected = connected,
            onClick = requestToggle,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = floatingActionEndPadding, bottom = floatingActionBottomPadding),
        )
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
    // Read the animated value only while drawing, not on every animation frame in composition.
    val arrowRotation = animateFloatAsState(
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
                .padding(DashboardCardPadding),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                SectionHeader(
                    title = stringResource(R.string.conn_card_title),
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_down),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .size(24.dp)
                        .graphicsLayer { rotationZ = arrowRotation.value },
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

            LatencyCheckGroup(
                googleMs = result?.googleMs,
                githubMs = result?.githubMs,
                cloudflareMs = result?.cloudflareMs,
                pending = result == null && checking,
            )

            // Collapsed summary owns the compact prompt; the expanded proxy section owns the detailed one.
            if (!expanded && running && result?.proxyStatus == ProxyProbeStatus.LOCAL_PROXY_DISABLED) {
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

@Composable
private fun LatencyCheckGroup(
    googleMs: Long?,
    githubMs: Long?,
    cloudflareMs: Long?,
    pending: Boolean,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        LatencySegment(
            label = stringResource(R.string.conn_google),
            latencyMs = googleMs,
            pending = pending,
            shape = LatencyStartShape,
            modifier = Modifier.weight(1f),
        )
        LatencySegment(
            label = stringResource(R.string.conn_github),
            latencyMs = githubMs,
            pending = pending,
            shape = LatencyMiddleShape,
            modifier = Modifier.weight(1f),
        )
        LatencySegment(
            label = stringResource(R.string.conn_cloudflare),
            latencyMs = cloudflareMs,
            pending = pending,
            shape = LatencyEndShape,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun LatencySegment(
    label: String,
    latencyMs: Long?,
    pending: Boolean,
    shape: Shape,
    modifier: Modifier = Modifier,
) {
    val valueText = when {
        latencyMs == null -> if (pending) "…" else stringResource(R.string.conn_no_ip)
        latencyMs < 0 -> stringResource(R.string.conn_timeout)
        else -> stringResource(R.string.conn_latency_ms, latencyMs)
    }
    Surface(
        modifier = modifier.heightIn(min = LatencyMinHeight),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp, vertical = Spacing.xs),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.xxs),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                autoSize = TextAutoSize.StepBased(
                    minFontSize = 7.sp,
                    maxFontSize = 12.sp,
                    stepSize = 1.sp,
                ),
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                autoSize = TextAutoSize.StepBased(
                    minFontSize = 8.sp,
                    maxFontSize = 16.sp,
                    stepSize = 1.sp,
                ),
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

@Composable
private fun ConnectionStatusPill(running: Boolean, connected: Boolean) {
    val state = when {
        connected -> ConnectionBadgeState.CONNECTED
        running -> ConnectionBadgeState.CONNECTING
        else -> ConnectionBadgeState.DISCONNECTED
    }
    val motion = MaterialTheme.motionScheme
    val container by animateColorAsState(
        targetValue = when (state) {
            ConnectionBadgeState.DISCONNECTED -> MaterialTheme.colorScheme.surfaceContainerHighest
            ConnectionBadgeState.CONNECTING -> MaterialTheme.colorScheme.tertiaryContainer
            ConnectionBadgeState.CONNECTED -> MaterialTheme.colorScheme.primary
        },
        animationSpec = motion.defaultEffectsSpec(),
        label = "connection-badge-container",
    )
    val content by animateColorAsState(
        targetValue = when (state) {
            ConnectionBadgeState.DISCONNECTED -> MaterialTheme.colorScheme.onSurfaceVariant
            ConnectionBadgeState.CONNECTING -> MaterialTheme.colorScheme.onTertiaryContainer
            ConnectionBadgeState.CONNECTED -> MaterialTheme.colorScheme.onPrimary
        },
        animationSpec = motion.defaultEffectsSpec(),
        label = "connection-badge-content",
    )
    val label = when (state) {
        ConnectionBadgeState.DISCONNECTED -> stringResource(R.string.status_disconnected)
        ConnectionBadgeState.CONNECTING -> stringResource(R.string.status_connecting)
        ConnectionBadgeState.CONNECTED -> stringResource(R.string.status_connected)
    }
    Surface(
        shape = CircleShape,
        color = container,
        contentColor = content,
        border = if (state == ConnectionBadgeState.DISCONNECTED) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        } else {
            null
        },
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 36.dp)
                .padding(horizontal = Spacing.sm, vertical = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xxs),
        ) {
            when (state) {
                ConnectionBadgeState.CONNECTED -> Icon(
                    painter = painterResource(R.drawable.ic_check),
                    contentDescription = null,
                    tint = content,
                    modifier = Modifier.size(16.dp),
                )
                ConnectionBadgeState.CONNECTING -> LoadingIndicator(
                    modifier = Modifier.size(16.dp),
                    color = content,
                )
                ConnectionBadgeState.DISCONNECTED -> Canvas(Modifier.size(8.dp)) {
                    drawCircle(color = content.copy(alpha = 0.72f), radius = size.minDimension / 2f)
                }
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = when (state) {
                        ConnectionBadgeState.DISCONNECTED -> FontWeight.Medium
                        ConnectionBadgeState.CONNECTING -> FontWeight.SemiBold
                        ConnectionBadgeState.CONNECTED -> FontWeight.Bold
                    },
                ),
                color = content,
                maxLines = 1,
            )
        }
    }
}

private enum class ConnectionBadgeState { DISCONNECTED, CONNECTING, CONNECTED }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ExpressiveModeSwitcher(
    options: List<SegmentOption<String>>,
    selected: String,
    onSelected: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val motion = MaterialTheme.motionScheme
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.xxs)
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xxs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (option in options) {
                val isSelected = option.value == selected
                val corner by animateDpAsState(
                    targetValue = if (isSelected) 26.dp else 14.dp,
                    animationSpec = motion.defaultSpatialSpec(),
                    label = "mode-corner-${option.value}",
                )
                val background by animateColorAsState(
                    targetValue = if (isSelected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    animationSpec = motion.defaultEffectsSpec(),
                    label = "mode-bg-${option.value}",
                )
                val foreground by animateColorAsState(
                    targetValue = if (isSelected) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    animationSpec = motion.defaultEffectsSpec(),
                    label = "mode-fg-${option.value}",
                )
                val shape = RoundedCornerShape(corner)
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .clip(shape)
                        .selectable(
                            selected = isSelected,
                            role = Role.RadioButton,
                            onClick = { onSelected(option.value) },
                        ),
                    shape = shape,
                    color = background,
                    contentColor = foreground,
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .padding(horizontal = Spacing.sm, vertical = Spacing.xs),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (option.iconRes != null) {
                            Icon(
                                painter = painterResource(option.iconRes),
                                contentDescription = null,
                                tint = foreground,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(Spacing.xxs))
                        }
                        Text(
                            text = option.label,
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            ),
                            color = foreground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun VpnPlayStopFab(
    running: Boolean,
    connected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val motion = MaterialTheme.motionScheme
    val connecting = running && !connected
    val corner by animateDpAsState(
        targetValue = when {
            connecting -> 24.dp
            running -> 16.dp
            else -> 36.dp
        },
        animationSpec = motion.defaultSpatialSpec(),
        label = "vpn-fab-corner",
    )
    val container by animateColorAsState(
        targetValue = when {
            connecting -> MaterialTheme.colorScheme.primaryContainer
            running -> MaterialTheme.colorScheme.tertiaryContainer
            else -> MaterialTheme.colorScheme.primary
        },
        animationSpec = motion.defaultEffectsSpec(),
        label = "vpn-fab-container",
    )
    val content by animateColorAsState(
        targetValue = when {
            connecting -> MaterialTheme.colorScheme.onPrimaryContainer
            running -> MaterialTheme.colorScheme.onTertiaryContainer
            else -> MaterialTheme.colorScheme.onPrimary
        },
        animationSpec = motion.defaultEffectsSpec(),
        label = "vpn-fab-content",
    )
    val shape = RoundedCornerShape(corner)
    val description = stringResource(
        if (running) R.string.action_disconnect else R.string.action_connect_vpn,
    )
    Surface(
        modifier = modifier
            .size(OverviewFabSize)
            .clip(shape)
            .semantics { contentDescription = description }
            .clickable(role = Role.Button, onClickLabel = description, onClick = onClick),
        shape = shape,
        color = container,
        contentColor = content,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            when {
                connecting -> LoadingIndicator(
                    modifier = Modifier.size(30.dp),
                    color = content,
                )
                running -> StopGlyph(tint = content)
                else -> PlayGlyph(tint = content)
            }
        }
    }
}

@Composable
private fun PlayGlyph(tint: Color) {
    Canvas(modifier = Modifier.size(32.dp)) {
        val w = size.width
        val h = size.height
        val triangle = Path().apply {
            moveTo(w * 0.30f, h * 0.18f)
            lineTo(w * 0.80f, h * 0.50f)
            lineTo(w * 0.30f, h * 0.82f)
            close()
        }
        drawPath(path = triangle, color = tint)
        drawPath(
            path = triangle,
            color = tint,
            style = Stroke(
                width = 3.dp.toPx(),
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
            ),
        )
    }
}

@Composable
private fun StopGlyph(tint: Color) {
    Canvas(modifier = Modifier.size(24.dp)) {
        val inset = size.minDimension * 0.08f
        drawRoundRect(
            color = tint,
            topLeft = Offset(inset, inset),
            size = Size(size.width - inset * 2f, size.height - inset * 2f),
            cornerRadius = CornerRadius(size.minDimension * 0.18f),
        )
    }
}

@Composable
private fun ActiveSubscriptionCard(
    active: ProfileItem?,
    countryText: String,
    waveEnabled: Boolean,
    onManage: () -> Unit,
) {
    AppCard(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(DashboardCardPadding),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                Text(
                    text = active?.name ?: stringResource(R.string.no_active_profile),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                FilledTonalButton(
                    onClick = onManage,
                    contentPadding = PaddingValues(horizontal = Spacing.sm, vertical = Spacing.xxs),
                    modifier = Modifier.heightIn(min = 40.dp),
                ) {
                    Text(
                        text = stringResource(R.string.overview_manage_profiles),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                    )
                }
            }
            if (active != null) {
                val traffic = remember(active) { trafficSummary(active) }
                val remaining = traffic.remainingBytes
                val total = traffic.totalBytes
                if (total != null && remaining != null) {
                    val hero = splitMetricValue(formatBytes(remaining))
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
                        Text(
                            text = stringResource(R.string.overview_remaining_traffic),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                            Text(
                                text = hero.number,
                                style = MaterialTheme.typography.displayMedium.copy(
                                    fontWeight = FontWeight.ExtraBold,
                                    fontFeatureSettings = "tnum",
                                ),
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                modifier = Modifier.alignByBaseline(),
                            )
                            if (hero.unit != null) {
                                Text(
                                    text = hero.unit,
                                    style = MaterialTheme.typography.headlineSmall.copy(
                                        fontWeight = FontWeight.Bold,
                                        fontFeatureSettings = "tnum",
                                    ),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    modifier = Modifier.alignByBaseline(),
                                )
                            }
                        }
                    }
                    val progress = (traffic.usedBytes.toDouble() / total.toDouble())
                        .toFloat()
                        .coerceIn(0f, 1f)
                    ExpressiveTrafficProgress(
                        progress = progress,
                        waveEnabled = waveEnabled,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = stringResource(
                            R.string.overview_used_of_total,
                            formatBytes(traffic.usedBytes),
                            formatBytes(total),
                            traffic.percentUsed ?: 0,
                        ),
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontFeatureSettings = "tnum",
                        ),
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
                        label = stringResource(R.string.overview_country),
                        value = countryText,
                        modifier = Modifier.weight(1f),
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
            style = MaterialTheme.typography.bodyLarge.copy(
                fontWeight = FontWeight.SemiBold,
                fontFeatureSettings = "tnum",
            ),
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** Constant traffic wave wavelength; usage only changes the progress fraction. */
internal val TrafficWavelength: Dp = 48.dp

/** One third of a wavelength per second keeps every full wave at a constant 3 s period. */
internal val TrafficWaveSpeed: Dp = TrafficWavelength / 3f

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ExpressiveTrafficProgress(
    progress: Float,
    waveEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val fraction = progress.coerceIn(0f, 1f)
    val scheme = MaterialTheme.colorScheme
    // Native secondaryContainer is only ~1.17:1 against the light surfaceContainerLow card.
    // In light schemes use the decorative outline at 55% for a clearer track; dark schemes
    // keep the native Material default, which already has materially higher contrast.
    val trackColor = if (scheme.surfaceContainerLow.luminance() > 0.5f) {
        scheme.outlineVariant.copy(alpha = 0.55f)
    } else {
        WavyProgressIndicatorDefaults.trackColor
    }
    LinearWavyProgressIndicator(
        progress = { fraction },
        modifier = modifier.fillMaxWidth(),
        color = scheme.primary,
        trackColor = trackColor,
        // Keep a real wave for small usage values instead of flattening below 10%.
        amplitude = { current -> if (waveEnabled && current > 0f && current < 1f) 1f else 0f },
        wavelength = TrafficWavelength,
        waveSpeed = if (waveEnabled) TrafficWaveSpeed else 0.dp,
    )
}

@Composable
private fun RealtimeMetrics(
    running: Boolean,
    connected: Boolean,
    downRate: Long,
    upRate: Long,
    totalDown: Long,
    totalUp: Long,
    memoryBytes: Long,
) {
    val rateActive = running && connected
    val unavailable = stringResource(R.string.unknown_value)
    AppCard(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(DashboardCardPadding),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            SectionHeader(
                title = stringResource(R.string.overview_metrics_title),
                // Connected sessions keep the live-rate hint; idle has no support copy at all.
                supporting = if (rateActive) stringResource(R.string.overview_metrics_live) else null,
            )
            Column(verticalArrangement = Arrangement.spacedBy(BentoGap)) {
                Row(horizontalArrangement = Arrangement.spacedBy(BentoGap)) {
                    MetricTile(
                        label = stringResource(R.string.metric_downlink),
                        value = if (rateActive) formatRate(downRate) else unavailable,
                        shape = BentoTopStartShape,
                        modifier = Modifier.weight(1f),
                    )
                    MetricTile(
                        label = stringResource(R.string.metric_uplink),
                        value = if (rateActive) formatRate(upRate) else unavailable,
                        shape = BentoTopEndShape,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(BentoGap)) {
                    MetricTile(
                        label = stringResource(R.string.metric_memory),
                        value = if (running) formatBytes(memoryBytes) else unavailable,
                        shape = BentoBottomStartShape,
                        modifier = Modifier.weight(1f),
                    )
                    MetricTile(
                        label = stringResource(R.string.metric_total_traffic),
                        value = if (running) formatBytes(totalUp + totalDown) else unavailable,
                        shape = BentoBottomEndShape,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun MetricTile(
    label: String,
    value: String,
    shape: Shape,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 62.dp)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                autoSize = TextAutoSize.StepBased(
                    minFontSize = 10.sp,
                    maxFontSize = 16.sp,
                    stepSize = 1.sp,
                ),
            )
        }
    }
}



private data class FormattedMetric(val number: String, val unit: String?)

private fun splitMetricValue(raw: String): FormattedMetric {
    val separator = raw.lastIndexOf(' ')
    return if (separator > 0 && separator < raw.lastIndex) {
        FormattedMetric(raw.substring(0, separator), raw.substring(separator + 1))
    } else {
        FormattedMetric(raw, null)
    }
}
