package io.github.hoomarck.singboxmd.ui.screens

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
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
import io.github.hoomarck.singboxmd.ui.format.LatencyBucket
import io.github.hoomarck.singboxmd.ui.format.formatBytes
import io.github.hoomarck.singboxmd.ui.format.formatDateTime
import io.github.hoomarck.singboxmd.ui.format.formatExpiry
import io.github.hoomarck.singboxmd.ui.format.latencyBucket
import io.github.hoomarck.singboxmd.ui.format.trafficSummary
import io.github.hoomarck.singboxmd.ui.orderOutboundGroups
import io.github.hoomarck.singboxmd.ui.theme.Spacing
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

private const val SORT_DEFAULT = 0
private const val SORT_LATENCY = 1
private const val SORT_NAME = 2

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

    var drawerOpen by remember { mutableStateOf(false) }
    var importSheetOpen by remember { mutableStateOf(false) }
    var qrOpen by remember { mutableStateOf(false) }
    var mixinEditor by remember { mutableStateOf<MixinKind?>(null) }
    var pendingDelete by remember { mutableStateOf<ProfileItem?>(null) }
    var pendingMixinImport by remember { mutableStateOf<MixinKind?>(null) }
    var selectedGroupTag by rememberSaveable { mutableStateOf<String?>(null) }
    var sortMode by rememberSaveable { mutableIntStateOf(SORT_DEFAULT) }
    var ascending by rememberSaveable { mutableStateOf(true) }
    var availableOnly by rememberSaveable { mutableStateOf(false) }
    val activeGroup = orderedGroups.firstOrNull { it.tag == selectedGroupTag }
        ?: orderedGroups.firstOrNull()
    val nodes = remember(activeGroup, sortMode, ascending, availableOnly) {
        activeGroup?.let { sortNodes(it.items, sortMode, ascending, availableOnly) }.orEmpty()
    }
    val nodeRows = remember(nodes) { nodes.chunked(2) }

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
                PageHeading(
                    title = stringResource(R.string.subscriptions_title),
                    supporting = stringResource(
                        if (running) R.string.subscriptions_running_subtitle else R.string.subscriptions_idle_subtitle,
                    ),
                )
            }
            item(key = "split") {
                val micro = subscriptionMicro(active)
                ExpressiveSplitButton(
                    title = active?.name ?: stringResource(R.string.no_active_profile),
                    supporting = micro,
                    onClick = { drawerOpen = true },
                    onTrailingClick = updateActive,
                    trailingBusy = updatingProfileId != null && updatingProfileId == active?.id,
                    trailingEnabled = active != null,
                    trailingDescription = stringResource(R.string.action_update_subscription),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (profileBusy) {
                item(key = "profile_progress") {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
            if (reloadNeeded) {
                item(key = "reload_banner") {
                    ReloadBanner(onReload = controller::reloadCore)
                }
            }

            if (!running) {
                item(key = "profiles_header") {
                    SectionHeader(
                        title = stringResource(R.string.profiles_section_title),
                        supporting = stringResource(R.string.profiles_section_supporting),
                    )
                }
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
                        )
                    }
                }
                item(key = "mixins_header") {
                    SectionHeader(
                        title = stringResource(R.string.mixins_section_title),
                        supporting = stringResource(R.string.mixins_section_supporting),
                    )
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
                    item(key = "group_chips") {
                        SectionHeader(title = stringResource(R.string.groups_title))
                        Spacer(Modifier.height(Spacing.xs))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                            items(orderedGroups, key = { it.tag }) { group ->
                                FilterChip(
                                    selected = group.tag == activeGroup?.tag,
                                    onClick = { selectedGroupTag = group.tag },
                                    label = {
                                        Text(
                                            text = group.tag,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    leadingIcon = if (group.tag == activeGroup?.tag) {
                                        {
                                            Icon(
                                                painter = painterResource(R.drawable.ic_check),
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    } else {
                                        null
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp),
                                )
                            }
                        }
                    }
                    if (activeGroup != null) {
                        item(key = "group_actions") {
                            GroupActionRow(
                                group = activeGroup,
                                testing = activeGroup.tag in testingGroups,
                                sortMode = sortMode,
                                ascending = ascending,
                                availableOnly = availableOnly,
                                onTest = { controller.testGroup(activeGroup.tag) },
                                onCycleSort = {
                                    sortMode = (sortMode + 1) % 3
                                    if (sortMode == SORT_DEFAULT) ascending = true
                                },
                                onToggleDirection = { ascending = !ascending },
                                onToggleAvailable = { availableOnly = !availableOnly },
                            )
                        }
                        if (nodes.isEmpty()) {
                            item(key = "nodes_empty") {
                                AppCard(Modifier.fillMaxWidth()) {
                                    EmptyState(
                                        iconRes = R.drawable.ic_filter,
                                        title = stringResource(R.string.nodes_empty_title),
                                        supporting = stringResource(R.string.nodes_empty_supporting),
                                    )
                                }
                            }
                        } else {
                            items(nodeRows, key = { row -> "node_row_${row.first().tag}" }) { row ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                                ) {
                                    for (node in row) {
                                        NodeCard(
                                            node = node,
                                            selected = node.tag == activeGroup.selected,
                                            enabled = activeGroup.selectable,
                                            onClick = { controller.selectOutbound(activeGroup.tag, node.tag) },
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                    if (row.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        }

        if (!running) {
            FloatingActionButton(
                onClick = { importSheetOpen = true },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(
                        end = Spacing.md,
                        bottom = (contentBottomPadding - Spacing.md).coerceAtLeast(Spacing.md),
                    ),
                shape = CircleShape,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_add),
                    contentDescription = stringResource(R.string.import_subscription),
                )
            }
        }
    }

    if (drawerOpen) {
        ModalBottomSheet(
            onDismissRequest = { drawerOpen = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            SubscriptionDrawer(
                controller = controller,
                profiles = profiles,
                activeId = activeId,
                profileBusy = profileBusy,
                onDismiss = { drawerOpen = false },
                onImport = {
                    drawerOpen = false
                    importSheetOpen = true
                },
                onDelete = {
                    drawerOpen = false
                    pendingDelete = it
                },
                onViewMixin = { kind ->
                    drawerOpen = false
                    mixinEditor = kind
                },
            )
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

@Composable
private fun ProfileCard(
    item: ProfileItem,
    active: Boolean,
    enabled: Boolean,
    onActivate: () -> Unit,
    onUpdate: () -> Unit,
    onDelete: () -> Unit,
) {
    val traffic = remember(item) { trafficSummary(item) }
    val shape = MaterialTheme.shapes.extraLarge
    AppCard(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onActivate),
        color = if (active) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier.padding(start = Spacing.md, end = Spacing.md, top = Spacing.md, bottom = Spacing.xs),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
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
                modifier = Modifier.fillMaxWidth(),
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
                    TextButton(
                        onClick = onUpdate,
                        enabled = enabled,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_refresh),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(Spacing.xs))
                        Text(stringResource(R.string.action_update))
                    }
                }
                TextButton(
                    onClick = onDelete,
                    enabled = enabled,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_delete),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(Spacing.xs))
                    Text(stringResource(R.string.action_delete))
                }
            }
        }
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

@Composable
private fun GroupActionRow(
    group: OutboundGroupSnapshot,
    testing: Boolean,
    sortMode: Int,
    ascending: Boolean,
    availableOnly: Boolean,
    onTest: () -> Unit,
    onCycleSort: () -> Unit,
    onToggleDirection: () -> Unit,
    onToggleAvailable: () -> Unit,
) {
    val sortLabel = when (sortMode) {
        SORT_LATENCY -> stringResource(R.string.sort_latency)
        SORT_NAME -> stringResource(R.string.sort_name)
        else -> stringResource(R.string.sort_default)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AssistChip(
            onClick = onTest,
            enabled = !testing,
            label = {
                Text(
                    stringResource(if (testing) R.string.action_testing else R.string.action_test_group),
                )
            },
            leadingIcon = {
                if (testing) {
                    LoadingIndicator(modifier = Modifier.size(18.dp))
                } else {
                    Icon(
                        painter = painterResource(R.drawable.ic_refresh),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                }
            },
            modifier = Modifier.heightIn(min = 48.dp),
        )
        AssistChip(
            onClick = onCycleSort,
            label = { Text(stringResource(R.string.sort_chip_label, sortLabel)) },
            leadingIcon = {
                Icon(
                    painter = painterResource(R.drawable.ic_sort),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            },
            modifier = Modifier.heightIn(min = 48.dp),
        )
        IconButton(
            onClick = onToggleDirection,
            modifier = Modifier.size(48.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_sort),
                contentDescription = stringResource(
                    if (ascending) R.string.action_sort_ascending else R.string.action_sort_descending,
                ),
                modifier = Modifier.graphicsLayer(rotationZ = if (ascending) 0f else 180f),
            )
        }
        FilterChip(
            selected = availableOnly,
            onClick = onToggleAvailable,
            label = { Text(stringResource(R.string.action_available_only)) },
            leadingIcon = if (availableOnly) {
                {
                    Icon(
                        painter = painterResource(R.drawable.ic_check),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                }
            } else {
                null
            },
            modifier = Modifier.heightIn(min = 48.dp),
        )
    }
}

private fun sortNodes(
    items: List<OutboundItemSnapshot>,
    sortMode: Int,
    ascending: Boolean,
    availableOnly: Boolean,
): List<OutboundItemSnapshot> {
    val filtered = if (availableOnly) items.filter { it.urlTestDelayMs > 0 } else items
    val comparator = when (sortMode) {
        SORT_LATENCY -> compareBy<OutboundItemSnapshot> {
            if (it.urlTestDelayMs > 0) it.urlTestDelayMs.toLong() else Long.MAX_VALUE
        }.thenBy { it.tag.lowercase(Locale.getDefault()) }

        SORT_NAME -> compareBy { it.tag.lowercase(Locale.getDefault()) }
        else -> compareBy { items.indexOf(it) }
    }
    return if (ascending) filtered.sortedWith(comparator) else filtered.sortedWith(comparator.reversed())
}

@Composable
private fun NodeCard(
    node: OutboundItemSnapshot,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bucket = latencyBucket(node.urlTestDelayMs)
    val latencyContainer = when (bucket) {
        LatencyBucket.GOOD -> MaterialTheme.colorScheme.secondaryContainer
        LatencyBucket.FAIR -> MaterialTheme.colorScheme.tertiaryContainer
        LatencyBucket.POOR -> MaterialTheme.colorScheme.errorContainer
        LatencyBucket.UNKNOWN -> MaterialTheme.colorScheme.surfaceContainerHighest
    }
    val latencyContent = when (bucket) {
        LatencyBucket.GOOD -> MaterialTheme.colorScheme.onSecondaryContainer
        LatencyBucket.FAIR -> MaterialTheme.colorScheme.onTertiaryContainer
        LatencyBucket.POOR -> MaterialTheme.colorScheme.onErrorContainer
        LatencyBucket.UNKNOWN -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val shape = MaterialTheme.shapes.large
    val container = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow
    val content = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
    Surface(
        modifier = modifier
            .heightIn(min = 112.dp)
            .clip(shape)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick),
        shape = shape,
        color = container,
        contentColor = content,
        tonalElevation = if (selected) 2.dp else 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(Spacing.sm),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(Spacing.xxs),
            ) {
                Text(
                    text = node.tag,
                    style = MaterialTheme.typography.titleSmall,
                    color = content,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (selected) {
                    Icon(
                        painter = painterResource(R.drawable.ic_check),
                        contentDescription = stringResource(R.string.node_selected),
                        tint = content,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            Spacer(Modifier.height(Spacing.sm))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                Text(
                    text = node.type.uppercase(Locale.ROOT),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Surface(
                    shape = CircleShape,
                    color = latencyContainer,
                    contentColor = latencyContent,
                ) {
                    Text(
                        text = if (node.urlTestDelayMs > 0) "${node.urlTestDelayMs} ms" else stringResource(R.string.latency_untested),
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = Spacing.xs, vertical = Spacing.xxs),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun SubscriptionDrawer(
    controller: AppController,
    profiles: List<ProfileItem>,
    activeId: String,
    profileBusy: Boolean,
    onDismiss: () -> Unit,
    onImport: () -> Unit,
    onDelete: (ProfileItem) -> Unit,
    onViewMixin: (MixinKind) -> Unit,
) {
    val shared by controller.shared.collectAsStateWithLifecycle()
    val reloadNeeded by controller.reloadNeeded.collectAsStateWithLifecycle()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = Spacing.md)
            .padding(bottom = Spacing.lg),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.drawer_title),
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(
                    text = stringResource(R.string.drawer_supporting),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FilledTonalButton(
                onClick = onImport,
                enabled = !profileBusy,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_add),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(Spacing.xs))
                Text(stringResource(R.string.import_subscription))
            }
        }
        if (reloadNeeded) {
            ReloadBanner(onReload = controller::reloadCore)
        }
        if (profiles.isEmpty()) {
            Text(
                text = stringResource(R.string.profiles_empty_title),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = Spacing.md),
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                for (item in profiles) {
                    val selected = item.id == activeId
                    val shape = MaterialTheme.shapes.large
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(shape)
                            .clickable(enabled = !profileBusy, role = Role.Button) {
                                if (!selected) controller.activateProfile(item.id)
                                onDismiss()
                            },
                        shape = shape,
                        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                        contentColor = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
                    ) {
                        Row(
                            modifier = Modifier.heightIn(min = 64.dp).padding(start = Spacing.md, end = Spacing.xs),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.name,
                                    style = MaterialTheme.typography.bodyLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = subscriptionMicro(item),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (selected) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_check),
                                    contentDescription = stringResource(R.string.profile_active),
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            IconButton(
                                onClick = { onDelete(item) },
                                enabled = !profileBusy,
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_delete),
                                    contentDescription = stringResource(R.string.action_delete),
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
        SectionHeader(title = stringResource(R.string.mixins_section_title))
        for (kind in MixinKind.entries) {
            val enabled = when (kind) {
                MixinKind.PRE -> shared.enablePreMixin
                MixinKind.POST -> shared.enablePostMixin
            }
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                contentColor = MaterialTheme.colorScheme.onSurface,
            ) {
                Row(
                    modifier = Modifier.heightIn(min = 56.dp).padding(start = Spacing.md, end = Spacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(
                            if (kind == MixinKind.PRE) R.string.mixin_pre_title else R.string.mixin_post_title,
                        ),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = { onViewMixin(kind) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text(stringResource(R.string.action_edit)) }
                    Switch(
                        checked = enabled,
                        onCheckedChange = { controller.setMixinEnabled(kind, it) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ImportSheet(
    onDismiss: () -> Unit,
    onScan: () -> Unit,
    onClipboard: () -> Unit,
    onLocalFile: () -> Unit,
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
        Text(
            text = stringResource(R.string.import_sheet_supporting),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(Spacing.xs))
        ImportOption(
            iconRes = R.drawable.ic_qr,
            title = stringResource(R.string.import_from_qr),
            supporting = stringResource(R.string.import_from_qr_supporting),
            onClick = onScan,
        )
        ImportOption(
            iconRes = R.drawable.ic_clipboard,
            title = stringResource(R.string.import_from_clipboard),
            supporting = stringResource(R.string.import_from_clipboard_supporting),
            onClick = onClipboard,
        )
        ImportOption(
            iconRes = R.drawable.ic_file,
            title = stringResource(R.string.import_from_file),
            supporting = stringResource(R.string.import_from_file_supporting),
            onClick = onLocalFile,
        )
    }
}

@Composable
private fun ImportOption(
    iconRes: Int,
    title: String,
    supporting: String,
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
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = supporting,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(
            painter = painterResource(R.drawable.ic_chevron_right),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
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
    // Debounced live validation (~300 ms). Save stays disabled while the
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
