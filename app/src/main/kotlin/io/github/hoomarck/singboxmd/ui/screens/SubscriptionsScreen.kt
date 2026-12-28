package io.github.hoomarck.singboxmd.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.UnfoldLess
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumFloatingActionButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.hoomarck.singboxmd.R
import io.github.hoomarck.singboxmd.coreconfig.ProfileItem
import io.github.hoomarck.singboxmd.ipc.CoreConnectionState
import io.github.hoomarck.singboxmd.ipc.OutboundGroupSnapshot
import io.github.hoomarck.singboxmd.ipc.OutboundItemSnapshot
import io.github.hoomarck.singboxmd.ui.AppController
import io.github.hoomarck.singboxmd.ui.MixinEditorValidator
import io.github.hoomarck.singboxmd.ui.MixinKind
import io.github.hoomarck.singboxmd.ui.MixinValidationStatus
import io.github.hoomarck.singboxmd.ui.components.AppCard
import io.github.hoomarck.singboxmd.ui.components.EmptyState
import io.github.hoomarck.singboxmd.ui.components.ExpressiveSplitButton
import io.github.hoomarck.singboxmd.ui.components.JsoncVisualTransformation
import io.github.hoomarck.singboxmd.ui.components.PageHeading
import io.github.hoomarck.singboxmd.ui.components.QrScannerDialog
import io.github.hoomarck.singboxmd.ui.components.ReloadBanner
import io.github.hoomarck.singboxmd.ui.components.SectionHeader
import io.github.hoomarck.singboxmd.ui.components.SettingIcon
import io.github.hoomarck.singboxmd.ui.components.SmallStatusPill
import io.github.hoomarck.singboxmd.ui.format.formatBytes
import io.github.hoomarck.singboxmd.ui.format.formatDateTime
import io.github.hoomarck.singboxmd.ui.format.formatExpiry
import io.github.hoomarck.singboxmd.ui.format.trafficSummary
import io.github.hoomarck.singboxmd.ui.orderOutboundGroups
import io.github.hoomarck.singboxmd.ui.theme.LatencyLevel
import io.github.hoomarck.singboxmd.ui.theme.LocalLatencyColors
import io.github.hoomarck.singboxmd.ui.theme.Spacing
import io.github.hoomarck.singboxmd.ui.theme.contentFor
import io.github.hoomarck.singboxmd.ui.theme.indicatorFor
import io.github.hoomarck.singboxmd.ui.theme.latencyLevel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

/** Formats libbox's lowercase outbound type ids with their canonical product casing. */
internal fun displayOutboundType(raw: String): String {
    val value = raw.trim()
    if (value.isEmpty()) return ""
    return when (value.lowercase(Locale.ROOT)) {
        "selector" -> "Selector"
        "urltest", "url-test", "url_test" -> "URLTest"
        "anytls" -> "AnyTLS"
        "hysteria2" -> "Hysteria2"
        "hysteria" -> "Hysteria"
        "vless" -> "VLESS"
        "vmess" -> "VMess"
        "trojan" -> "Trojan"
        "shadowsocks" -> "Shadowsocks"
        "shadowtls" -> "ShadowTLS"
        "tuic" -> "TUIC"
        "wireguard" -> "WireGuard"
        "socks" -> "SOCKS"
        "http" -> "HTTP"
        "https" -> "HTTPS"
        "ssh" -> "SSH"
        "tor" -> "Tor"
        "direct" -> "Direct"
        "block" -> "Block"
        "dns" -> "DNS"
        "fallback" -> "Fallback"
        "loadbalance", "load-balance" -> "LoadBalance"
        else -> value.replaceFirstChar { ch ->
            if (ch.isLowerCase()) ch.titlecase(Locale.ROOT) else ch.toString()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SubscriptionsScreen(
    controller: AppController,
    contentBottomPadding: Dp,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val profiles by controller.profiles.collectAsStateWithLifecycle()
    val activeId by controller.activeProfileId.collectAsStateWithLifecycle()
    val running by controller.running.collectAsStateWithLifecycle()
    val groups by controller.client.groups.collectAsStateWithLifecycle()
    val outboundOrder by controller.outboundOrder.collectAsStateWithLifecycle()
    val shared by controller.shared.collectAsStateWithLifecycle()
    val profileBusy by controller.profileBusy.collectAsStateWithLifecycle()
    val updatingProfileId by controller.updatingProfileId.collectAsStateWithLifecycle()
    val testingGroups by controller.testingGroups.collectAsStateWithLifecycle()
    val reloadNeeded by controller.reloadNeeded.collectAsStateWithLifecycle()

    val active = profiles.firstOrNull { it.id == activeId }
    val orderedGroups = remember(groups, outboundOrder) { orderOutboundGroups(groups, outboundOrder) }
    val connection by controller.client.connection.collectAsStateWithLifecycle()
    val vpnConnected = running && connection == CoreConnectionState.CONNECTED
    val motion = MaterialTheme.motionScheme

    val uiScope = rememberCoroutineScope()
    var switcherOpen by remember { mutableStateOf(false) }
    var shareTarget by remember { mutableStateOf<ProfileItem?>(null) }
    var importSheetOpen by remember { mutableStateOf(false) }
    var qrOpen by remember { mutableStateOf(false) }
    var mixinEditor by remember { mutableStateOf<MixinKind?>(null) }
    var pendingDelete by remember { mutableStateOf<ProfileItem?>(null) }
    var pendingMixinImport by remember { mutableStateOf<MixinKind?>(null) }
    var profileEditorOpen by remember { mutableStateOf(false) }
    var editingProfile by remember { mutableStateOf<ProfileItem?>(null) }
    var pendingExport by remember { mutableStateOf<ProfileItem?>(null) }
    var qrSharePayload by remember { mutableStateOf<QrSharePayload?>(null) }
    var expandedGroupTags by remember { mutableStateOf(emptySet<String>()) }
    val allGroupsExpanded = orderedGroups.isNotEmpty() && orderedGroups.all { it.tag in expandedGroupTags }

    LaunchedEffect(vpnConnected) {
        if (!vpnConnected) switcherOpen = false
    }
    LaunchedEffect(orderedGroups) {
        val currentTags = orderedGroups.mapTo(HashSet()) { it.tag }
        if (!currentTags.containsAll(expandedGroupTags)) expandedGroupTags = expandedGroupTags.intersect(currentTags)
    }

    val localProfileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) controller.importLocalSubscription(uri)
    }
    val mixinLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val kind = pendingMixinImport
        pendingMixinImport = null
        if (uri != null && kind != null) controller.importMixin(kind, uri)
    }
    val cameraPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            qrOpen = true
        } else {
            controller.notify(R.string.notice_camera_denied)
        }
    }
    val openQrScanner: () -> Unit = {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            qrOpen = true
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }
    val openMixinImport: (MixinKind) -> Unit = { kind ->
        pendingMixinImport = kind
        mixinLauncher.launch(arrayOf("*/*"))
    }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val target = pendingExport
        pendingExport = null
        if (uri != null && target != null) {
            uiScope.launch {
                controller.exportProfileConfig(target.id, uri).fold(
                    onSuccess = { controller.notify(R.string.notice_profile_exported) },
                    onFailure = { error ->
                        controller.notify(R.string.notice_profile_export_failed, detail = error.message)
                    },
                )
            }
        }
    }
    val copyProfileText: (ProfileItem) -> Unit = { item ->
        if (item.isRemote && item.url.isNotBlank()) {
            if (copyTextToClipboard(context, "SingboxMD subscription link", item.url)) {
                controller.notify(R.string.notice_profile_url_copied)
            }
        } else {
            uiScope.launch {
                controller.readProfileConfig(item.id).fold(
                    onSuccess = { text ->
                        if (copyTextToClipboard(context, "SingboxMD profile JSON", text)) {
                            controller.notify(R.string.notice_profile_json_copied)
                        }
                    },
                    onFailure = { error ->
                        controller.notify(R.string.notice_profile_read_failed, detail = error.message)
                    },
                )
            }
        }
    }
    val shareProfileQr: (ProfileItem) -> Unit = { item ->
        uiScope.launch {
            val remoteLink = item.isRemote && item.url.isNotBlank()
            val content = if (remoteLink) {
                item.url
            } else {
                controller.readProfileConfig(item.id).getOrElse { error ->
                    controller.notify(R.string.notice_profile_read_failed, detail = error.message)
                    return@launch
                }
            }
            if (!fitsQrSharePayload(content)) {
                controller.notify(R.string.notice_qr_payload_too_large)
            } else {
                qrSharePayload = QrSharePayload(item.name, content, localConfig = !remoteLink)
            }
        }
    }
    val updateActive: () -> Unit = {
        val current = active
        if (current == null) {
            controller.notify(R.string.notice_profile_missing)
        } else if (!current.isRemote || current.url.isBlank()) {
            controller.notify(R.string.notice_profile_local_not_updatable)
        } else {
            controller.updateProfile(current.id)
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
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
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(Spacing.md),
                ) {
                    PageHeading(title = stringResource(R.string.subscriptions_title))
                    AnimatedVisibility(
                        visible = vpnConnected,
                        enter = expandVertically(animationSpec = motion.defaultSpatialSpec()) +
                            fadeIn(animationSpec = motion.fastEffectsSpec()),
                        exit = shrinkVertically(animationSpec = motion.defaultSpatialSpec()) +
                            fadeOut(animationSpec = motion.fastEffectsSpec()),
                    ) {
                        SubscriptionSwitcher(
                            profiles = profiles,
                            active = active,
                            expanded = switcherOpen,
                            enabled = !profileBusy,
                            refreshing = updatingProfileId != null && updatingProfileId == active?.id,
                            onExpandedChange = { switcherOpen = it },
                            onActivate = { item ->
                                switcherOpen = false
                                if (item.id != activeId) controller.activateProfile(item.id)
                            },
                            onRefresh = updateActive,
                            onEdit = { item ->
                                switcherOpen = false
                                editingProfile = item
                                profileEditorOpen = true
                            },
                            onShare = { item ->
                                switcherOpen = false
                                shareTarget = item
                            },
                            onDelete = { item ->
                                switcherOpen = false
                                pendingDelete = item
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
            if (reloadNeeded) {
                item(key = "reload_banner") {
                    ReloadBanner(onReload = controller::reloadCore)
                }
            }

            if (!running) {
                if (profiles.isEmpty()) {
                    item(key = "profiles_empty") {
                        AppCard(Modifier.fillMaxWidth()) {
                            EmptyState(
                                iconRes = R.drawable.ic_subscriptions,
                                title = stringResource(R.string.profiles_empty_title),
                                supporting = stringResource(R.string.profiles_empty_supporting),
                            )
                        }
                    }
                } else {
                    items(profiles, key = { it.id }) { item ->
                        ProfileCard(
                            item = item,
                            active = item.id == activeId,
                            enabled = !profileBusy,
                            onActivate = { controller.activateProfile(item.id) },
                            onUpdate = { controller.updateProfile(item.id) },
                            onDelete = { pendingDelete = item },
                            onEdit = { editingProfile = item; profileEditorOpen = true },
                            onCopy = { copyProfileText(item) },
                            onExport = {
                                pendingExport = item
                                exportLauncher.launch(sanitizeSubscriptionExportName(item.name))
                            },
                            onShareQr = { shareProfileQr(item) },
                        )
                    }
                }
                item(key = "mixins_header") {
                    SectionHeader(title = stringResource(R.string.mixins_section_title))
                }
                items(MixinKind.entries, key = { "mixin_${it.name}" }) { kind ->
                    MixinCard(
                        kind = kind,
                        enabled = when (kind) {
                            MixinKind.PRE -> shared.enablePreMixin
                            MixinKind.POST -> shared.enablePostMixin
                        },
                        onEnabledChange = { controller.setMixinEnabled(kind, it) },
                        onImport = { openMixinImport(kind) },
                        onEdit = { mixinEditor = kind },
                    )
                }
            } else {
                if (orderedGroups.isEmpty()) {
                    item(key = "groups_loading") {
                        AppCard(Modifier.fillMaxWidth()) {
                            EmptyState(
                                iconRes = R.drawable.ic_activity,
                                title = stringResource(R.string.groups_empty_title),
                                supporting = stringResource(R.string.groups_empty_supporting),
                            )
                        }
                    }
                } else {
                    item(key = "groups_header") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                        ) {
                            SectionHeader(
                                title = stringResource(R.string.groups_title),
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = {
                                    expandedGroupTags = if (allGroupsExpanded) {
                                        emptySet()
                                    } else {
                                        orderedGroups.mapTo(LinkedHashSet()) { it.tag }
                                    }
                                },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(
                                    imageVector = if (allGroupsExpanded) {
                                        Icons.Rounded.UnfoldLess
                                    } else {
                                        Icons.Rounded.UnfoldMore
                                    },
                                    contentDescription = stringResource(
                                        if (allGroupsExpanded) {
                                            R.string.groups_collapse_all
                                        } else {
                                            R.string.groups_expand_all
                                        },
                                    ),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                        }
                    }
                    item(key = "strategy_groups") {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                        ) {
                            for (group in orderedGroups) {
                                key(group.tag) {
                                    StrategyGroupCard(
                                        group = group,
                                        expanded = group.tag in expandedGroupTags,
                                        testing = group.tag in testingGroups,
                                        onToggle = {
                                            expandedGroupTags = if (group.tag in expandedGroupTags) {
                                                expandedGroupTags - group.tag
                                            } else {
                                                expandedGroupTags + group.tag
                                            }
                                        },
                                        onTest = { controller.testGroup(group.tag) },
                                        onSelectNode = { node ->
                                            controller.selectOutbound(group.tag, node.tag)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (!running) {
            MediumFloatingActionButton(
                onClick = { importSheetOpen = true },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(
                        end = Spacing.md,
                        bottom = (contentBottomPadding - Spacing.md).coerceAtLeast(Spacing.md),
                    ),
                shape = SubscriptionFabShape,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = stringResource(R.string.import_subscription),
                    modifier = Modifier.size(28.dp),
                )
            }
        }
    }

    if (importSheetOpen) {
        ModalBottomSheet(
            onDismissRequest = { importSheetOpen = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            ImportSheet(
                onDismiss = { importSheetOpen = false },
                onScan = {
                    importSheetOpen = false
                    openQrScanner()
                },
                onClipboard = {
                    importSheetOpen = false
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    val text = clipboard?.primaryClip?.takeIf { it.itemCount > 0 }
                        ?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
                    if (text.isBlank()) {
                        controller.notify(R.string.notice_clipboard_empty)
                    } else {
                        controller.importSubscription(text)
                    }
                },
                onLocalFile = {
                    importSheetOpen = false
                    localProfileLauncher.launch(arrayOf("*/*"))
                },
                onManualAdd = {
                    importSheetOpen = false
                    editingProfile = null
                    profileEditorOpen = true
                },
            )
        }
    }

    if (profileEditorOpen) {
        ModalBottomSheet(
            onDismissRequest = {
                if (!profileBusy) {
                    profileEditorOpen = false
                    editingProfile = null
                }
            },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            SubscriptionEditorSheet(
                profile = editingProfile,
                controller = controller,
                onDismiss = {
                    if (!profileBusy) {
                        profileEditorOpen = false
                        editingProfile = null
                    }
                },
                onSaved = {
                    profileEditorOpen = false
                    editingProfile = null
                },
            )
        }
    }

    if (qrOpen) {
        QrScannerDialog(
            onDecoded = { raw ->
                qrOpen = false
                controller.importSubscription(raw)
            },
            onDismiss = { qrOpen = false },
            onFailure = { controller.notify(R.string.notice_camera_unavailable) },
        )
    }

    mixinEditor?.let { kind ->
        MixinEditorDialog(controller = controller, kind = kind, onDismiss = { mixinEditor = null })
    }

    qrSharePayload?.let { payload ->
        SubscriptionQrDialog(payload = payload, onDismiss = { qrSharePayload = null })
    }

    shareTarget?.let { target ->
        ModalBottomSheet(
            onDismissRequest = { shareTarget = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            ProfileShareSheet(
                profile = target,
                onCopy = {
                    shareTarget = null
                    copyProfileText(target)
                },
                onExport = {
                    shareTarget = null
                    pendingExport = target
                    exportLauncher.launch(sanitizeSubscriptionExportName(target.name))
                },
                onShareQr = {
                    shareTarget = null
                    shareProfileQr(target)
                },
            )
        }
    }

    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.delete_profile_title)) },
            text = { Text(stringResource(R.string.delete_profile_message, target.name)) },
            confirmButton = {
                Button(
                    onClick = {
                        pendingDelete = null
                        controller.deleteProfile(target.id)
                    },
                ) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun subscriptionMicro(profile: ProfileItem?): String {
    if (profile == null) return stringResource(R.string.no_active_profile)
    val traffic = remember(profile) { trafficSummary(profile) }
    val remaining = traffic.remainingBytes
    val expiry = formatExpiry(profile.expireTimestamp) ?: profile.parsedExpireHint.takeIf { it.isNotBlank() }
    return when {
        remaining != null -> stringResource(
            R.string.split_remaining_expiry,
            formatBytes(remaining),
            expiry ?: stringResource(R.string.no_expiry),
        )

        expiry != null -> expiry
        profile.parsedTrafficHint.isNotBlank() -> profile.parsedTrafficHint
        else -> stringResource(R.string.node_count_value, profile.nodeCount)
    }
}

private val SubscriptionFabShape = RoundedCornerShape(20.dp)
private val SubscriptionOptionShape = RoundedCornerShape(20.dp)
private val SubscriptionMenuShape = RoundedCornerShape(20.dp)
private val SubscriptionSwitcherInset: Dp = 20.dp

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SubscriptionSwitcher(
    profiles: List<ProfileItem>,
    active: ProfileItem?,
    expanded: Boolean,
    enabled: Boolean,
    refreshing: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onActivate: (ProfileItem) -> Unit,
    onRefresh: () -> Unit,
    onEdit: (ProfileItem) -> Unit,
    onShare: (ProfileItem) -> Unit,
    onDelete: (ProfileItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val motion = MaterialTheme.motionScheme
    val arrowRotation = animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = motion.defaultSpatialSpec(),
        label = "subscription-switcher-arrow",
    )
    val refreshEnabled = enabled && active != null && !refreshing
    val refreshContentColor = if (refreshEnabled) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    AppCard(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = SubscriptionSwitcherInset,
                        end = Spacing.xs,
                        top = Spacing.xs,
                        bottom = Spacing.xs,
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 56.dp)
                        .clip(SubscriptionOptionShape)
                        .clickable(
                            enabled = enabled,
                            role = Role.Button,
                            onClickLabel = stringResource(R.string.subscription_switch_action),
                        ) { onExpandedChange(!expanded) }
                        .padding(horizontal = Spacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = active?.name ?: stringResource(R.string.no_active_profile),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = subscriptionMicro(active),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(Spacing.xs))
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .size(24.dp)
                            .graphicsLayer { rotationZ = arrowRotation.value },
                    )
                }
                FilledTonalIconButton(
                    onClick = onRefresh,
                    enabled = refreshEnabled,
                    modifier = Modifier.size(48.dp),
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                ) {
                    if (refreshing) {
                        LoadingIndicator(
                            modifier = Modifier.size(24.dp),
                            color = refreshContentColor,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = stringResource(R.string.action_update_subscription),
                            tint = refreshContentColor,
                            modifier = Modifier.size(24.dp),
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
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = Spacing.sm, end = Spacing.sm, bottom = Spacing.sm),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                ) {
                    if (profiles.isEmpty()) {
                        Text(
                            text = stringResource(R.string.profiles_empty_title),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = Spacing.xs, vertical = Spacing.sm),
                        )
                    } else {
                        for (item in profiles) {
                            key(item.id) {
                                SubscriptionOptionRow(
                                    item = item,
                                    selected = item.id == active?.id,
                                    enabled = enabled,
                                    onActivate = { onActivate(item) },
                                    onEdit = { onEdit(item) },
                                    onShare = { onShare(item) },
                                    onDelete = { onDelete(item) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SubscriptionOptionRow(
    item: ProfileItem,
    selected: Boolean,
    enabled: Boolean,
    onActivate: () -> Unit,
    onEdit: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
) {
    val motion = MaterialTheme.motionScheme
    val containerColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        animationSpec = motion.fastEffectsSpec(),
        label = "subscription-option-container",
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurface
        },
        animationSpec = motion.fastEffectsSpec(),
        label = "subscription-option-content",
    )
    val supportingColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = motion.fastEffectsSpec(),
        label = "subscription-option-supporting",
    )
    var menuExpanded by remember { mutableStateOf(false) }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = SubscriptionOptionShape,
        color = containerColor,
        contentColor = contentColor,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .selectable(
                        selected = selected,
                        enabled = enabled,
                        role = Role.RadioButton,
                        onClick = onActivate,
                    )
                    .padding(start = Spacing.md, end = Spacing.xs, top = Spacing.sm, bottom = Spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.name,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        ),
                        color = contentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = subscriptionSwitchSummary(item),
                        style = MaterialTheme.typography.bodySmall,
                        color = supportingColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Box(modifier = Modifier.padding(end = Spacing.xxs)) {
                IconButton(
                    onClick = { menuExpanded = true },
                    enabled = enabled,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = stringResource(R.string.profile_more_actions),
                        tint = contentColor,
                        modifier = Modifier.size(24.dp),
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    shape = SubscriptionMenuShape,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    tonalElevation = 0.dp,
                ) {
                    ProfileMenuItem(Icons.Rounded.Edit, stringResource(R.string.action_edit), enabled) {
                        menuExpanded = false
                        onEdit()
                    }
                    ProfileMenuItem(Icons.Rounded.Share, stringResource(R.string.profile_action_share), enabled) {
                        menuExpanded = false
                        onShare()
                    }
                    ProfileMenuItem(
                        icon = Icons.Rounded.Delete,
                        label = stringResource(R.string.action_delete),
                        enabled = enabled,
                        destructive = true,
                    ) {
                        menuExpanded = false
                        onDelete()
                    }
                }
            }
        }
    }
}


@Composable
private fun subscriptionSwitchSummary(profile: ProfileItem): String {
    val traffic = remember(profile) { trafficSummary(profile) }
    val nodes = stringResource(R.string.node_count_value, profile.nodeCount)
    val remaining = traffic.remainingBytes
    return if (remaining != null) {
        stringResource(R.string.subscription_switch_summary, formatBytes(remaining), nodes)
    } else {
        nodes
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ProfileCard(
    item: ProfileItem,
    active: Boolean,
    enabled: Boolean,
    onActivate: () -> Unit,
    onUpdate: () -> Unit,
    onDelete: () -> Unit,
    onEdit: () -> Unit,
    onCopy: () -> Unit,
    onExport: () -> Unit,
    onShareQr: () -> Unit,
) {
    val traffic = remember(item) { trafficSummary(item) }
    val haptics = LocalHapticFeedback.current
    var menuExpanded by remember { mutableStateOf(false) }
    val shape = MaterialTheme.shapes.extraLarge
    AppCard(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .combinedClickable(
                enabled = enabled,
                role = Role.Button,
                onClick = onActivate,
                onLongClickLabel = stringResource(R.string.action_edit),
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onEdit()
                },
            ),
        color = if (active) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier.padding(start = Spacing.md, end = Spacing.xs, top = Spacing.md, bottom = Spacing.xs),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(end = Spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (active) {
                    SmallStatusPill(
                        text = stringResource(R.string.profile_active),
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(end = Spacing.xs),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SmallStatusPill(
                    text = stringResource(if (item.isRemote) R.string.profile_remote else R.string.profile_local),
                    containerColor = if (active) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSecondaryContainer,
                )
                Text(
                    text = stringResource(R.string.node_count_value, item.nodeCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val expiry = formatExpiry(item.expireTimestamp) ?: item.parsedExpireHint.takeIf { it.isNotBlank() }
                if (expiry != null) {
                    Text(
                        text = stringResource(R.string.expires_value, expiry),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            val total = item.totalBytes
            if (total != null && total > 0) {
                val percent = traffic.percentUsed ?: 0
                LinearProgressIndicator(
                    progress = { percent / 100f },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                )
                Text(
                    text = stringResource(
                        R.string.used_of_total,
                        formatBytes(traffic.usedBytes),
                        formatBytes(total),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (item.parsedTrafficHint.isNotBlank()) {
                Text(
                    text = item.parsedTrafficHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val updated = formatDateTime(item.lastUpdated)
            if (updated != null) {
                Text(
                    text = stringResource(R.string.updated_value, updated),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (item.isRemote) {
                    TextButton(onClick = onUpdate, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
                        Icon(painter = painterResource(R.drawable.ic_refresh), contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(Spacing.xs))
                        Text(stringResource(R.string.action_update))
                    }
                }
                TextButton(onClick = onDelete, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(painter = painterResource(R.drawable.ic_delete), contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(Spacing.xs))
                    Text(stringResource(R.string.action_delete))
                }
                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        enabled = enabled,
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = stringResource(R.string.profile_more_actions),
                            tint = if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                        shape = SubscriptionMenuShape,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        tonalElevation = 0.dp,
                    ) {
                        ProfileMenuItem(Icons.Rounded.Edit, stringResource(R.string.action_edit), enabled) {
                            menuExpanded = false
                            onEdit()
                        }
                        ProfileMenuItem(Icons.Rounded.ContentCopy, stringResource(R.string.profile_action_copy), enabled) {
                            menuExpanded = false
                            onCopy()
                        }
                        ProfileMenuItem(Icons.Rounded.FileDownload, stringResource(R.string.profile_action_export), enabled) {
                            menuExpanded = false
                            onExport()
                        }
                        ProfileMenuItem(Icons.Rounded.QrCode2, stringResource(R.string.profile_action_share_qr), enabled) {
                            menuExpanded = false
                            onShareQr()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileMenuItem(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    val contentColor = if (destructive) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val iconColor = if (destructive) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    DropdownMenuItem(
        text = {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = contentColor,
            )
        },
        leadingIcon = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconColor,
                modifier = Modifier.size(22.dp),
            )
        },
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.heightIn(min = 52.dp),
    )
}

@Composable
private fun ProfileShareSheet(
    profile: ProfileItem,
    onCopy: () -> Unit,
    onExport: () -> Unit,
    onShareQr: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = Spacing.md)
            .padding(bottom = Spacing.lg),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        Text(
            text = stringResource(R.string.profile_share_title),
            style = MaterialTheme.typography.titleLarge,
        )
        Text(
            text = profile.name,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = Spacing.xs, vertical = Spacing.xxs),
        )
        ShareOption(
            icon = Icons.Rounded.ContentCopy,
            title = stringResource(R.string.profile_action_copy),
            onClick = onCopy,
        )
        ShareOption(
            icon = Icons.Rounded.FileDownload,
            title = stringResource(R.string.profile_action_export),
            onClick = onExport,
        )
        ShareOption(
            icon = Icons.Rounded.QrCode2,
            title = stringResource(R.string.profile_action_share_qr),
            onClick = onShareQr,
        )
    }
}

@Composable
private fun ShareOption(
    icon: ImageVector,
    title: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(MaterialTheme.shapes.large)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = Spacing.xs, vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Surface(
            modifier = Modifier.size(40.dp),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}


@Composable
private fun MixinCard(
    kind: MixinKind,
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    onImport: () -> Unit,
    onEdit: () -> Unit,
) {
    val title = stringResource(
        if (kind == MixinKind.PRE) R.string.mixin_pre_title else R.string.mixin_post_title,
    )
    val supporting = stringResource(
        if (kind == MixinKind.PRE) R.string.mixin_pre_supporting else R.string.mixin_post_supporting,
    )
    AppCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(start = Spacing.md, end = Spacing.xs, top = Spacing.sm, bottom = Spacing.xs)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                SettingIcon(iconRes = R.drawable.ic_rule, contentDescription = null)
                Spacer(Modifier.width(Spacing.sm))
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = title, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        text = supporting,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = enabled, onCheckedChange = onEnabledChange)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onImport, modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(
                        painter = painterResource(R.drawable.ic_file),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(Spacing.xs))
                    Text(stringResource(R.string.action_import_file))
                }
                TextButton(onClick = onEdit, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.action_edit))
                }
            }
        }
    }
}

private val StrategyGroupShape = RoundedCornerShape(24.dp)
private val StrategyNodeShape = RoundedCornerShape(14.dp)
private val StrategyGroupPadding: Dp = 14.dp
private val LatencyDotGap: Dp = 5.dp

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun StrategyGroupCard(
    group: OutboundGroupSnapshot,
    expanded: Boolean,
    testing: Boolean,
    onToggle: () -> Unit,
    onTest: () -> Unit,
    onSelectNode: (OutboundItemSnapshot) -> Unit,
    modifier: Modifier = Modifier,
) {
    val motion = MaterialTheme.motionScheme
    val arrowRotation = animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = motion.defaultSpatialSpec(),
        label = "strategy-group-arrow",
    )
    val nodeCountLabel = stringResource(R.string.node_count_value, group.items.size)
    val testLabel = stringResource(R.string.group_test_speed)
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = StrategyGroupShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(StrategyGroupPadding),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(MaterialTheme.shapes.large)
                    .clickable(
                        role = Role.Button,
                        onClickLabel = stringResource(
                            if (expanded) R.string.groups_collapse_group else R.string.groups_expand_group,
                        ),
                        onClick = onToggle,
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = group.tag,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (group.type.isNotBlank()) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = displayOutboundType(group.type),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(Spacing.xs))
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics { contentDescription = nodeCountLabel },
                ) {
                    Text(
                        text = group.items.size.toString(),
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = Spacing.xs, vertical = Spacing.xxs),
                    )
                }
                IconButton(
                    onClick = onTest,
                    enabled = !testing,
                    modifier = Modifier.size(48.dp),
                ) {
                    if (testing) {
                        LoadingIndicator(
                            modifier = Modifier
                                .size(20.dp)
                                .semantics { contentDescription = testLabel },
                            color = MaterialTheme.colorScheme.primary,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Speed,
                            contentDescription = testLabel,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .size(24.dp)
                        .graphicsLayer { rotationZ = arrowRotation.value },
                )
            }
            if (group.items.isNotEmpty()) {
                AnimatedVisibility(
                    visible = !expanded,
                    enter = expandVertically(animationSpec = motion.defaultSpatialSpec()) +
                        fadeIn(animationSpec = motion.fastEffectsSpec()),
                    exit = shrinkVertically(animationSpec = motion.defaultSpatialSpec()) +
                        fadeOut(animationSpec = motion.fastEffectsSpec()),
                ) {
                    LatencyDotMatrix(
                        nodes = group.items,
                        selectedTag = group.selected,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = Spacing.xs),
                    )
                }
                AnimatedVisibility(
                    visible = expanded,
                    enter = expandVertically(animationSpec = motion.defaultSpatialSpec()) +
                        fadeIn(animationSpec = motion.fastEffectsSpec()),
                    exit = shrinkVertically(animationSpec = motion.defaultSpatialSpec()) +
                        fadeOut(animationSpec = motion.fastEffectsSpec()),
                ) {
                    StrategyNodeGrid(
                        nodes = group.items,
                        selectedTag = group.selected,
                        selectable = group.selectable,
                        onSelect = onSelectNode,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = Spacing.xs),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LatencyDotMatrix(
    nodes: List<OutboundItemSnapshot>,
    selectedTag: String,
    modifier: Modifier = Modifier,
) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(LatencyDotGap),
        verticalArrangement = Arrangement.spacedBy(LatencyDotGap),
    ) {
        for (node in nodes) {
            LatencyDot(
                delayMs = node.urlTestDelayMs,
                selected = node.tag == selectedTag,
            )
        }
    }
}

@Composable
private fun LatencyDot(
    delayMs: Int,
    selected: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LocalLatencyColors.current
    val level = latencyLevel(delayMs)
    val fillColor = colors.indicatorFor(level)
    Canvas(modifier = modifier.size(12.dp)) {
        drawCircle(color = fillColor)
        if (selected) {
            val coreRadius = size.minDimension * 0.25f
            if (level == LatencyLevel.UNKNOWN) {
                // A subtle halo keeps the light bullseye readable on the pale unknown dot.
                drawCircle(color = colors.unknownContent, radius = coreRadius + 0.8.dp.toPx())
            }
            drawCircle(color = colors.selectedCore, radius = coreRadius)
        }
    }
}

@Composable
private fun StrategyNodeGrid(
    nodes: List<OutboundItemSnapshot>,
    selectedTag: String,
    selectable: Boolean,
    onSelect: (OutboundItemSnapshot) -> Unit,
    modifier: Modifier = Modifier,
) {
    val rows = remember(nodes) { nodes.chunked(2) }
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        for (row in rows) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                for (node in row) {
                    StrategyNodeCard(
                        node = node,
                        selected = node.tag == selectedTag,
                        enabled = selectable,
                        onClick = { onSelect(node) },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun StrategyNodeCard(
    node: OutboundItemSnapshot,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerLowest
    }
    val contentColor = if (selected) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Surface(
        modifier = modifier
            .clip(StrategyNodeShape)
            .selectable(
                selected = selected,
                enabled = enabled,
                role = Role.RadioButton,
                onClick = onClick,
            ),
        shape = StrategyNodeShape,
        color = containerColor,
        contentColor = contentColor,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = node.tag,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                Text(
                    text = displayOutboundType(node.type),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                LatencyResultText(delayMs = node.urlTestDelayMs)
            }
        }
    }
}

@Composable
private fun LatencyResultText(delayMs: Int) {
    if (delayMs == 0) return
    val colors = LocalLatencyColors.current
    val level = latencyLevel(delayMs)
    val color = colors.contentFor(level)
    val label = if (level == LatencyLevel.UNKNOWN) stringResource(R.string.conn_timeout) else "${delayMs}ms"
    Text(
        text = label,
        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
        color = color,
        maxLines = 1,
    )
}


@Composable
private fun ImportSheet(
    onDismiss: () -> Unit,
    onScan: () -> Unit,
    onClipboard: () -> Unit,
    onLocalFile: () -> Unit,
    onManualAdd: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = Spacing.md)
            .padding(bottom = Spacing.lg),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        Text(
            text = stringResource(R.string.import_sheet_title),
            style = MaterialTheme.typography.titleLarge,
        )
        ImportOption(iconRes = R.drawable.ic_add, title = stringResource(R.string.import_manual_add), onClick = onManualAdd)
        ImportOption(iconRes = R.drawable.ic_qr, title = stringResource(R.string.import_from_qr), onClick = onScan)
        ImportOption(iconRes = R.drawable.ic_clipboard, title = stringResource(R.string.import_from_clipboard), onClick = onClipboard)
        ImportOption(iconRes = R.drawable.ic_file, title = stringResource(R.string.import_from_file), onClick = onLocalFile)
    }
}

@Composable
private fun ImportOption(
    iconRes: Int,
    title: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(MaterialTheme.shapes.large)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = Spacing.xs, vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        SettingIcon(iconRes = iconRes, contentDescription = null)
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Icon(
            painter = painterResource(R.drawable.ic_chevron_right),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun copyTextToClipboard(context: Context, label: String, text: String): Boolean {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return false
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
    return true
}

private const val MIXIN_VALIDATION_DEBOUNCE_MS = 300L
private val MIXIN_EDITOR_MAX_WIDTH = 840.dp

private data class ValidatedMixinText(
    val text: String,
    val result: io.github.hoomarck.singboxmd.ui.MixinValidationResult,
)

private data class MixinSaveFeedback(
    val savedText: String,
    val needsReload: Boolean,
    val notEnabled: Boolean,
)

/**
 * Full-screen safe Mixin editor. Edits happen on a local copy; nothing touches
 * disk until the user saves a text that passed MixinMerger.parse in
 * :core-config, and AppController.saveMixin validates again before the atomic
 * write. The Mixin toggle is never changed here.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalFoundationApi::class)
@Composable
private fun MixinEditorDialog(
    controller: AppController,
    kind: MixinKind,
    onDismiss: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val darkSurface = colorScheme.surface.luminance() < 0.5f
    val shared by controller.shared.collectAsStateWithLifecycle()
    val enabled = when (kind) {
        MixinKind.PRE -> shared.enablePreMixin
        MixinKind.POST -> shared.enablePostMixin
    }
    val scope = rememberCoroutineScope()
    var originalText by remember(kind) { mutableStateOf<String?>(null) }
    var text by remember(kind) { mutableStateOf("") }
    var validation by remember(kind) { mutableStateOf<ValidatedMixinText?>(null) }
    var validating by remember(kind) { mutableStateOf(false) }
    var saving by remember(kind) { mutableStateOf(false) }
    var saveError by remember(kind) { mutableStateOf<String?>(null) }
    var saveFeedback by remember(kind) { mutableStateOf<MixinSaveFeedback?>(null) }
    var reloadRequested by remember(kind) { mutableStateOf(false) }
    var showDiscardDialog by remember(kind) { mutableStateOf(false) }
    var showFormatConfirm by remember(kind) { mutableStateOf(false) }

    LaunchedEffect(kind) {
        val loaded = controller.readMixin(kind)
        originalText = loaded
        text = loaded
        validation = ValidatedMixinText(
            text = loaded,
            result = MixinEditorValidator.validate(loaded, kind.fileName),
        )
        validating = false
        saving = false
        saveError = null
        saveFeedback = null
        reloadRequested = false
    }
    // Debounced live validation. Save stays disabled while the
    // current text has not been validated or is invalid.
    LaunchedEffect(text) {
        if (originalText == null) return@LaunchedEffect
        if (validation?.text == text) {
            validating = false
            return@LaunchedEffect
        }
        validating = true
        delay(MIXIN_VALIDATION_DEBOUNCE_MS)
        validation = ValidatedMixinText(
            text = text,
            result = MixinEditorValidator.validate(text, kind.fileName),
        )
        validating = false
    }

    val isDirty = originalText != null && text != originalText
    val currentValidation = validation?.takeIf { it.text == text }?.result
    val canSave = isDirty && !saving && !validating && currentValidation?.isValid == true
    val canFormat = !saving && !validating && currentValidation?.isValid == true && text.isNotBlank()
    val requestClose: () -> Unit = {
        if (isDirty) showDiscardDialog = true else onDismiss()
    }
    BackHandler(enabled = isDirty) { showDiscardDialog = true }

    val formatNow: () -> Unit = {
        val formatted = runCatching { MixinEditorValidator.format(text, kind.fileName) }.getOrNull()
        if (formatted != null && formatted != text) {
            text = formatted
            saveError = null
            saveFeedback = null
            reloadRequested = false
        }
    }
    val submitSave: () -> Unit = {
        val validated = validation
        if (!saving && originalText != null && isDirty && !validating &&
            validated != null && validated.text == text && validated.result.isValid
        ) {
            saving = true
            saveError = null
            val contentToSave = text
            scope.launch {
                val result = controller.saveMixin(kind, contentToSave)
                saving = false
                result.fold(
                    onSuccess = { needsReload ->
                        originalText = contentToSave
                        saveFeedback = MixinSaveFeedback(
                            savedText = contentToSave,
                            needsReload = needsReload,
                            notEnabled = contentToSave.isNotBlank() && !enabled,
                        )
                        reloadRequested = false
                    },
                    onFailure = { error ->
                        saveError = error.message?.takeIf { it.isNotBlank() } ?: "Invalid Mixin JSONC"
                    },
                )
            }
        }
    }

    Dialog(
        onDismissRequest = requestClose,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = colorScheme.surface,
                contentColor = colorScheme.onSurface,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(
                            WindowInsets.safeDrawing.only(
                                WindowInsetsSides.Top + WindowInsetsSides.Horizontal,
                            ),
                        )
                        .navigationBarsPadding()
                        .imePadding(),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxHeight()
                            .widthIn(max = MIXIN_EDITOR_MAX_WIDTH)
                            .fillMaxWidth()
                            .padding(start = Spacing.md, end = Spacing.md, top = Spacing.xs, bottom = Spacing.xs),
                        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                    ) {
                        // Header: back, title/file, explicit dirty pill and Save.
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(onClick = requestClose, modifier = Modifier.size(48.dp)) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_arrow_back),
                                    contentDescription = stringResource(R.string.action_back),
                                    tint = colorScheme.onSurface,
                                )
                            }
                            Column(
                                modifier = Modifier.weight(1f).padding(horizontal = Spacing.xs),
                            ) {
                                Text(
                                    text = stringResource(R.string.mixin_editor_title),
                                    style = MaterialTheme.typography.titleLarge,
                                    color = colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                                ) {
                                    Text(
                                        text = kind.fileName,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colorScheme.onSurfaceVariant,
                                    )
                                    if (isDirty) {
                                        SmallStatusPill(
                                            text = stringResource(R.string.mixin_editor_unsaved),
                                            containerColor = colorScheme.tertiaryContainer,
                                            contentColor = colorScheme.onTertiaryContainer,
                                        )
                                    }
                                }
                            }
                            Button(
                                onClick = submitSave,
                                enabled = canSave,
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text(
                                    stringResource(
                                        if (saving) R.string.mixin_editor_saving else R.string.mixin_editor_save,
                                    ),
                                )
                            }
                        }

                        // Toolbar: pretty print (with comment-removal guard) and revert.
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                        ) {
                            FilledTonalButton(
                                onClick = {
                                    if (MixinEditorValidator.hasComments(text)) {
                                        showFormatConfirm = true
                                    } else {
                                        formatNow()
                                    }
                                },
                                enabled = canFormat,
                                modifier = Modifier.heightIn(min = 48.dp),
                                contentPadding = PaddingValues(horizontal = Spacing.md, vertical = Spacing.xs),
                            ) {
                                Text(stringResource(R.string.mixin_editor_format))
                            }
                            OutlinedButton(
                                onClick = {
                                    originalText?.let { text = it }
                                    saveError = null
                                    saveFeedback = null
                                    reloadRequested = false
                                },
                                enabled = isDirty && !saving,
                                modifier = Modifier.heightIn(min = 48.dp),
                                contentPadding = PaddingValues(horizontal = Spacing.md, vertical = Spacing.xs),
                            ) {
                                Text(stringResource(R.string.mixin_editor_revert))
                            }
                        }

                        // Live validation status bar.
                        val statusText: String
                        val statusContainer: androidx.compose.ui.graphics.Color
                        val statusContent: androidx.compose.ui.graphics.Color
                        if (currentValidation == null) {
                            statusText = stringResource(R.string.mixin_editor_status_checking)
                            statusContainer = colorScheme.surfaceContainerHigh
                            statusContent = colorScheme.onSurfaceVariant
                        } else {
                            when (currentValidation.status) {
                                MixinValidationStatus.INVALID -> {
                                    statusText = currentValidation.errorMessage
                                        ?: stringResource(R.string.mixin_editor_save_failed, kind.fileName)
                                    statusContainer = colorScheme.errorContainer
                                    statusContent = colorScheme.onErrorContainer
                                }

                                MixinValidationStatus.BLANK -> {
                                    statusText = stringResource(R.string.mixin_editor_status_blank)
                                    statusContainer = colorScheme.surfaceContainerHigh
                                    statusContent = colorScheme.onSurfaceVariant
                                }

                                MixinValidationStatus.VALID -> {
                                    statusText = stringResource(
                                        R.string.mixin_editor_status_valid,
                                        currentValidation.topLevelKeys,
                                    )
                                    statusContainer = colorScheme.secondaryContainer
                                    statusContent = colorScheme.onSecondaryContainer
                                }
                            }
                        }
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.large,
                            color = statusContainer,
                            contentColor = statusContent,
                        ) {
                            Text(
                                text = statusText,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.xs),
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        // Inline save error / save result and optional reload action.
                        val errorText = saveError
                        if (errorText != null) {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.large,
                                color = colorScheme.errorContainer,
                                contentColor = colorScheme.onErrorContainer,
                            ) {
                                Text(
                                    text = stringResource(R.string.mixin_editor_save_failed, errorText),
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.xs),
                                )
                            }
                        }
                        val feedback = saveFeedback
                        if (feedback != null) {
                            when {
                                reloadRequested -> Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = MaterialTheme.shapes.large,
                                    color = colorScheme.tertiaryContainer,
                                    contentColor = colorScheme.onTertiaryContainer,
                                ) {
                                    Text(
                                        text = stringResource(R.string.mixin_editor_reload_requested),
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.xs),
                                    )
                                }

                                feedback.needsReload -> Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = MaterialTheme.shapes.large,
                                    color = colorScheme.tertiaryContainer,
                                    contentColor = colorScheme.onTertiaryContainer,
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = Spacing.sm, end = Spacing.xs, top = Spacing.xs, bottom = Spacing.xs),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                                    ) {
                                        Text(
                                            text = stringResource(R.string.mixin_editor_reload_needed),
                                            style = MaterialTheme.typography.bodySmall,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Button(
                                            onClick = {
                                                controller.reloadCore()
                                                reloadRequested = true
                                            },
                                            modifier = Modifier.heightIn(min = 48.dp),
                                        ) {
                                            Text(stringResource(R.string.mixin_editor_reload_now))
                                        }
                                    }
                                }

                                feedback.notEnabled -> Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = MaterialTheme.shapes.large,
                                    color = colorScheme.secondaryContainer,
                                    contentColor = colorScheme.onSecondaryContainer,
                                ) {
                                    Text(
                                        text = stringResource(R.string.mixin_editor_not_enabled_hint),
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.xs),
                                    )
                                }

                                else -> Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = MaterialTheme.shapes.large,
                                    color = colorScheme.surfaceContainerHigh,
                                    contentColor = colorScheme.onSurfaceVariant,
                                ) {
                                    Text(
                                        text = stringResource(R.string.mixin_editor_saved),
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.xs),
                                    )
                                }
                            }
                        }

                        // Editor fills the remaining height; BasicTextField scrolls
                        // large documents internally and highlights JSONC live.
                        if (originalText == null) {
                            Box(
                                modifier = Modifier.fillMaxWidth().weight(1f),
                                contentAlignment = Alignment.Center,
                            ) {
                                LoadingIndicator()
                            }
                        } else {
                            val editorTextStyle = TextStyle(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 13.sp,
                                lineHeight = 20.sp,
                                color = colorScheme.onSurface,
                            )
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                                    .heightIn(min = 120.dp),
                                shape = MaterialTheme.shapes.large,
                                color = colorScheme.surfaceContainerLowest,
                                contentColor = colorScheme.onSurface,
                            ) {
                                BasicTextField(
                                    value = text,
                                    onValueChange = { updated ->
                                        if (!saving) {
                                            text = updated
                                            saveError = null
                                            val feedbackSavedText = saveFeedback?.savedText
                                            if (feedbackSavedText != null && feedbackSavedText != updated) {
                                                saveFeedback = null
                                                reloadRequested = false
                                            }
                                        }
                                    },
                                    modifier = Modifier.fillMaxSize(),
                                    enabled = !saving,
                                    textStyle = editorTextStyle,
                                    keyboardOptions = KeyboardOptions(
                                        autoCorrectEnabled = false,
                                        capitalization = KeyboardCapitalization.None,
                                    ),
                                    cursorBrush = SolidColor(colorScheme.primary),
                                    visualTransformation = remember(colorScheme) {
                                        JsoncVisualTransformation(colorScheme)
                                    },
                                    decorationBox = { innerTextField ->
                                        Box(
                                            modifier = Modifier.fillMaxSize().padding(Spacing.sm),
                                        ) {
                                            if (text.isEmpty()) {
                                                Text(
                                                    text = stringResource(R.string.mixin_editor_placeholder),
                                                    style = editorTextStyle,
                                                    color = colorScheme.onSurfaceVariant,
                                                )
                                            }
                                            innerTextField()
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
            // The full-screen Dialog cannot reach its own Window from content;
            // system status-bar icons stay light. Paint the status-bar strip
            // with the primary role in light themes so those icons keep
            // contrast (dark themes already have light icons on a dark surface).
            if (!darkSurface) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .windowInsetsTopHeight(WindowInsets.statusBars)
                        .background(colorScheme.primary),
                )
            }

            if (showDiscardDialog) {
                AlertDialog(
                    onDismissRequest = { showDiscardDialog = false },
                    title = { Text(stringResource(R.string.mixin_editor_discard_title)) },
                    text = { Text(stringResource(R.string.mixin_editor_discard_message)) },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                showDiscardDialog = false
                                onDismiss()
                            },
                        ) { Text(stringResource(R.string.mixin_editor_discard)) }
                    },
                    dismissButton = {
                        TextButton(onClick = { showDiscardDialog = false }) {
                            Text(stringResource(R.string.mixin_editor_continue))
                        }
                    },
                )
            }

            if (showFormatConfirm) {
                AlertDialog(
                    onDismissRequest = { showFormatConfirm = false },
                    title = { Text(stringResource(R.string.mixin_editor_format_confirm_title)) },
                    text = { Text(stringResource(R.string.mixin_editor_format_confirm_message)) },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                showFormatConfirm = false
                                formatNow()
                            },
                        ) { Text(stringResource(R.string.mixin_editor_format_confirm_action)) }
                    },
                    dismissButton = {
                        TextButton(onClick = { showFormatConfirm = false }) {
                            Text(stringResource(R.string.action_cancel))
                        }
                    },
                )
            }
        }
    }
}
