package io.github.hoomarck.singboxmd.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SettingsApplications
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.hoomarck.singboxmd.R
import io.github.hoomarck.singboxmd.coresync.PerAppProxyMode
import io.github.hoomarck.singboxmd.ui.AppController
import io.github.hoomarck.singboxmd.ui.InstalledApp
import io.github.hoomarck.singboxmd.ui.PerAppPermissionPolicy
import io.github.hoomarck.singboxmd.ui.components.ConnectedButtonGroup
import io.github.hoomarck.singboxmd.ui.components.PackageIcon
import io.github.hoomarck.singboxmd.ui.components.SegmentOption
import io.github.hoomarck.singboxmd.ui.components.SettingSwitchRow
import io.github.hoomarck.singboxmd.ui.theme.Spacing
import kotlinx.coroutines.launch
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PerAppProxyScreen(
    controller: AppController,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val android by controller.android.collectAsStateWithLifecycle()
    val installedApps by controller.installedApps.collectAsStateWithLifecycle()
    val loading by controller.appsLoading.collectAsStateWithLifecycle()
    val loadFailed by controller.appsLoadFailed.collectAsStateWithLifecycle()
    val motion = MaterialTheme.motionScheme
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    // View-only list preferences; not part of the persisted AndroidSettings.
    var query by rememberSaveable { mutableStateOf("") }
    var includeSystem by rememberSaveable { mutableStateOf(false) }

    // Staged edits: only the top-right check commits them to android_settings.json.
    var draftMode by rememberSaveable { mutableStateOf(android.perAppProxyMode) }
    var draftPackages by rememberSaveable { mutableStateOf(android.perAppProxyPackages.toList()) }
    var saving by rememberSaveable { mutableStateOf(false) }
    var discardDialogOpen by rememberSaveable { mutableStateOf(false) }
    var modeMenuExpanded by rememberSaveable { mutableStateOf(false) }
    var autoRequested by rememberSaveable { mutableStateOf(false) }
    var deniedOnce by rememberSaveable { mutableStateOf(false) }

    val permissionSupported = remember(context) {
        packageManagerSupportsInstalledAppsPermission(context.packageManager)
    }
    var permissionGranted by remember {
        mutableStateOf(isInstalledAppsPermissionGranted(context, permissionSupported))
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        deniedOnce = !granted
        permissionGranted = granted
        if (granted) controller.loadInstalledApps(force = true)
    }

    // First entry: auto-prompt once when the OEM runtime permission exists; on
    // AOSP/unsupported systems simply load through QUERY_ALL_PACKAGES.
    LaunchedEffect(Unit) {
        if (PerAppPermissionPolicy.shouldAutoRequest(permissionSupported, permissionGranted, autoRequested)) {
            autoRequested = true
            permissionLauncher.launch(PerAppPermissionPolicy.INSTALLED_APPS_PERMISSION)
        } else if (permissionGranted) {
            controller.loadInstalledApps()
        }
    }

    // Returning from the system settings page re-checks the live grant state and
    // reloads the picker automatically once access has been granted.
    val currentGrant by rememberUpdatedState(permissionGranted)
    DisposableEffect(lifecycleOwner, permissionSupported, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val granted = isInstalledAppsPermissionGranted(context, permissionSupported)
                val wasGranted = currentGrant
                permissionGranted = granted
                if (granted) {
                    controller.loadInstalledApps(
                        force = !wasGranted || controller.installedApps.value.isEmpty(),
                    )
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val permissionNeeded = PerAppPermissionPolicy.isAccessDenied(
        runtimeSupported = permissionSupported,
        runtimeGranted = permissionGranted,
        loading = loading,
        loadFailed = loadFailed,
        loadedAppCount = installedApps.size,
    )
    val selectedSet = remember(draftPackages) { draftPackages.toSet() }
    val isDirty = draftMode != android.perAppProxyMode ||
        draftPackages.toSet() != android.perAppProxyPackages

    val requestBack: () -> Unit = {
        if (isDirty) {
            discardDialogOpen = true
        } else {
            onBack()
        }
    }

    val requestSave: () -> Unit = {
        if (!saving) {
            saving = true
            controller.commitPerAppProxy(draftMode, draftPackages) { success, _ ->
                scope.launch {
                    if (success) onBack() else saving = false
                }
            }
        }
    }

    BackHandler(enabled = isDirty, onBack = requestBack)
    val filtered = remember(installedApps, includeSystem, query) {
        val needle = query.trim().lowercase(Locale.getDefault())
        installedApps.filter { app ->
            (includeSystem || !app.isSystem) &&
                (needle.isEmpty() ||
                    app.label.lowercase(Locale.getDefault()).contains(needle) ||
                    app.packageName.lowercase(Locale.ROOT).contains(needle))
        }
    }
    val modeSupporting = stringResource(
        when (draftMode) {
            PerAppProxyMode.ALLOW -> R.string.per_app_mode_allow_supporting
            PerAppProxyMode.DISALLOW -> R.string.per_app_mode_disallow_supporting
            else -> R.string.per_app_mode_off_supporting
        },
    )
    val headerCollapsed by remember(listState) {
        derivedStateOf {
            val first = listState.layoutInfo.visibleItemsInfo.firstOrNull()
            first != null && first.index > 0
        }
    }

    val onTogglePackage: (String, Boolean) -> Unit = { packageName, checked ->
        val updated = LinkedHashSet(draftPackages)
        if (checked) updated.add(packageName) else updated.remove(packageName)
        draftPackages = updated.toList()
    }

    val onGrantClick: () -> Unit = {
        val activity = context.findActivity()
        val shouldShowRationale = activity != null && ActivityCompat.shouldShowRequestPermissionRationale(
            activity,
            PerAppPermissionPolicy.INSTALLED_APPS_PERMISSION,
        )
        if (PerAppPermissionPolicy.shouldRequestAgain(
                supported = permissionSupported,
                granted = permissionGranted,
                deniedOnce = deniedOnce,
                shouldShowRationale = shouldShowRationale,
            )
        ) {
            permissionLauncher.launch(PerAppPermissionPolicy.INSTALLED_APPS_PERMISSION)
        } else {
            openAppDetailsSettings(context)
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.surface,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.per_app_title),
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = requestBack) {
                        Icon(
                            painter = painterResource(R.drawable.ic_arrow_back),
                            contentDescription = stringResource(R.string.action_back),
                        )
                    }
                },
                actions = {
                    AnimatedVisibility(
                        visible = headerCollapsed,
                        enter = fadeIn(animationSpec = motion.fastEffectsSpec<Float>()) +
                            slideInHorizontally(animationSpec = motion.defaultSpatialSpec<IntOffset>()) { full ->
                                full / 2
                            },
                        exit = fadeOut(animationSpec = motion.fastEffectsSpec<Float>()) +
                            slideOutHorizontally(animationSpec = motion.defaultSpatialSpec<IntOffset>()) { full ->
                                full / 2
                            },
                        label = "per-app-compact-actions",
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            PerAppModeMenuButton(
                                draftMode = draftMode,
                                expanded = modeMenuExpanded,
                                onExpandedChange = { modeMenuExpanded = it },
                                onModeSelected = { selectedMode ->
                                    draftMode = selectedMode
                                    modeMenuExpanded = false
                                },
                            )
                            IconButton(
                                onClick = {
                                    scope.launch {
                                        listState.animateScrollToItem(0)
                                        withFrameNanos { }
                                        runCatching { focusRequester.requestFocus() }
                                        keyboard?.show()
                                    }
                                },
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Search,
                                    contentDescription = stringResource(R.string.per_app_action_search),
                                )
                            }
                            FilledTonalIconToggleButton(
                                checked = includeSystem,
                                onCheckedChange = { includeSystem = it },
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.SettingsApplications,
                                    contentDescription = stringResource(R.string.per_app_show_system),
                                )
                            }
                        }
                    }
                    PerAppSaveAction(
                        isDirty = isDirty,
                        saving = saving,
                        onSave = requestSave,
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                    navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
                    actionIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ),
                windowInsets = TopAppBarDefaults.windowInsets,
            )
        },
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
        if (permissionNeeded) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .consumeWindowInsets(innerPadding)
                    .padding(horizontal = Spacing.md, vertical = Spacing.xs),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                PerAppControlsHeader(
                    draftMode = draftMode,
                    onModeChange = { draftMode = it },
                    modeSupporting = modeSupporting,
                    query = query,
                    onQueryChange = { query = it },
                    includeSystem = includeSystem,
                    onIncludeSystemChange = { includeSystem = it },
                    selectedCount = draftPackages.size,
                    searchFocusRequester = focusRequester,
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(bottom = Spacing.xl),
                    contentAlignment = Alignment.Center,
                ) {
                    NoPermissionEmptyState(onGrantClick = onGrantClick)
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .consumeWindowInsets(innerPadding),
                contentPadding = PaddingValues(
                    start = Spacing.md,
                    end = Spacing.md,
                    top = Spacing.xs,
                    bottom = if (isDirty) Spacing.xxl * 2 else Spacing.xl,
                ),
                verticalArrangement = Arrangement.spacedBy(Spacing.xxs),
            ) {
                item(key = "per_app_controls", contentType = "per_app_controls") {
                    PerAppControlsHeader(
                        modifier = Modifier.padding(bottom = Spacing.xs),
                        draftMode = draftMode,
                        onModeChange = { draftMode = it },
                        modeSupporting = modeSupporting,
                        query = query,
                        onQueryChange = { query = it },
                        includeSystem = includeSystem,
                        onIncludeSystemChange = { includeSystem = it },
                        selectedCount = draftPackages.size,
                        searchFocusRequester = focusRequester,
                    )
                }
                when {
                    loading && installedApps.isEmpty() -> {
                        item(key = "per_app_loading", contentType = "per_app_state") {
                            Box(
                                modifier = Modifier.fillMaxWidth().heightIn(min = 220.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                LoadingIndicator()
                            }
                        }
                    }

                    filtered.isEmpty() -> {
                        item(key = "per_app_empty", contentType = "per_app_state") {
                            Box(
                                modifier = Modifier.fillMaxWidth().heightIn(min = 220.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        text = stringResource(R.string.per_app_no_match),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    if (installedApps.isEmpty()) {
                                        TextButton(
                                            onClick = { controller.loadInstalledApps(force = true) },
                                            modifier = Modifier.heightIn(min = 48.dp),
                                        ) {
                                            Text(stringResource(R.string.action_retry))
                                        }
                                    }
                                }
                            }
                        }
                    }

                    else -> {
                        items(
                            items = filtered,
                            key = { it.packageName },
                            contentType = { "per_app_row" },
                        ) { app ->
                            InstalledAppRow(
                                app = app,
                                selected = app.packageName in selectedSet,
                                onToggle = { checked -> onTogglePackage(app.packageName, checked) },
                            )
                        }
                    }
                }
            }
        }
            UnsavedChangesBottomBar(
                visible = isDirty,
                saving = saving,
                onSave = requestSave,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = Spacing.md, vertical = Spacing.sm),
            )
        }
    }

    if (discardDialogOpen) {
        AlertDialog(
            onDismissRequest = { discardDialogOpen = false },
            title = { Text(stringResource(R.string.per_app_discard_title)) },
            text = { Text(stringResource(R.string.per_app_discard_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        discardDialogOpen = false
                        onBack()
                    },
                ) {
                    Text(
                        text = stringResource(R.string.per_app_discard_confirm),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { discardDialogOpen = false }) {
                    Text(stringResource(R.string.per_app_discard_continue))
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PerAppSaveAction(
    isDirty: Boolean,
    saving: Boolean,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val motion = MaterialTheme.motionScheme
    val scale by animateFloatAsState(
        targetValue = if (isDirty) 1f else 0.94f,
        animationSpec = motion.fastSpatialSpec(),
        label = "per-app-save-scale",
    )
    Box(modifier = modifier.padding(end = Spacing.xs), contentAlignment = Alignment.Center) {
        if (isDirty) {
            Button(
                onClick = onSave,
                enabled = !saving,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
                contentPadding = PaddingValues(horizontal = Spacing.sm, vertical = Spacing.xs),
                modifier = Modifier
                    .heightIn(min = 40.dp)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    },
            ) {
                if (saving) {
                    LoadingIndicator(
                        modifier = Modifier.size(20.dp),
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = stringResource(R.string.per_app_action_save),
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(Spacing.xxs))
                    Text(
                        text = stringResource(R.string.per_app_save_compact),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        } else {
            IconButton(
                onClick = {},
                enabled = false,
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = stringResource(R.string.per_app_action_save),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.42f),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun UnsavedChangesBottomBar(
    visible: Boolean,
    saving: Boolean,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val motion = MaterialTheme.motionScheme
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = slideInVertically(animationSpec = motion.defaultSpatialSpec()) { full -> full } +
            fadeIn(animationSpec = motion.fastEffectsSpec()),
        exit = slideOutVertically(animationSpec = motion.defaultSpatialSpec()) { full -> full } +
            fadeOut(animationSpec = motion.fastEffectsSpec()),
        label = "per-app-unsaved-bar",
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            tonalElevation = 2.dp,
            shadowElevation = 4.dp,
        ) {
            Row(
                modifier = Modifier.padding(start = Spacing.md, end = Spacing.xs, top = Spacing.xs, bottom = Spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                Text(
                    text = stringResource(R.string.per_app_unsaved_changes),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.inverseOnSurface,
                )
                Button(
                    onClick = onSave,
                    enabled = !saving,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                    contentPadding = PaddingValues(horizontal = Spacing.md, vertical = Spacing.xs),
                    modifier = Modifier.heightIn(min = 40.dp),
                ) {
                    if (saving) {
                        LoadingIndicator(
                            modifier = Modifier.size(20.dp),
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    } else {
                        Text(
                            text = stringResource(R.string.per_app_save_compact),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PerAppModeMenuButton(
    draftMode: String,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onModeSelected: (String) -> Unit,
) {
    Box {
        IconButton(onClick = { onExpandedChange(true) }) {
            Icon(
                imageVector = Icons.Rounded.SwapHoriz,
                contentDescription = stringResource(R.string.per_app_mode_menu_desc),
                tint = if (draftMode == PerAppProxyMode.OFF) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.primary
                },
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { onExpandedChange(false) },
        ) {
            val options = listOf(
                PerAppProxyMode.OFF to R.string.per_app_mode_off,
                PerAppProxyMode.DISALLOW to R.string.per_app_mode_disallow,
                PerAppProxyMode.ALLOW to R.string.per_app_mode_allow,
            )
            options.forEach { (mode, labelRes) ->
                val selected = draftMode == mode
                DropdownMenuItem(
                    text = {
                        Text(
                            text = stringResource(labelRes),
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        )
                    },
                    onClick = { onModeSelected(mode) },
                    leadingIcon = {
                        if (selected) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        } else {
                            Spacer(Modifier.size(24.dp))
                        }
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PerAppControlsHeader(
    draftMode: String,
    onModeChange: (String) -> Unit,
    modeSupporting: String,
    query: String,
    onQueryChange: (String) -> Unit,
    includeSystem: Boolean,
    onIncludeSystemChange: (Boolean) -> Unit,
    selectedCount: Int,
    searchFocusRequester: FocusRequester,
    modifier: Modifier = Modifier,
) {
    val modes = listOf(
        PerAppProxyMode.OFF to R.string.per_app_mode_off,
        PerAppProxyMode.DISALLOW to R.string.per_app_mode_disallow,
        PerAppProxyMode.ALLOW to R.string.per_app_mode_allow,
    )
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        ConnectedButtonGroup(
            options = modes.map { (mode, labelRes) -> SegmentOption(mode, stringResource(labelRes)) },
            selected = draftMode,
            onSelected = onModeChange,
            modifier = Modifier.fillMaxWidth(),
            role = Role.RadioButton,
        )
        Text(
            text = modeSupporting,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.fillMaxWidth().focusRequester(searchFocusRequester),
            singleLine = true,
            placeholder = { Text(stringResource(R.string.per_app_search_hint)) },
            leadingIcon = {
                Icon(
                    painter = painterResource(R.drawable.ic_search),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
            },
            trailingIcon = if (query.isNotEmpty()) {
                {
                    IconButton(onClick = { onQueryChange("") }, modifier = Modifier.size(48.dp)) {
                        Icon(
                            painter = painterResource(R.drawable.ic_close),
                            contentDescription = stringResource(R.string.action_clear_search),
                        )
                    }
                }
            } else {
                null
            },
            shape = CircleShape,
        )
        SettingSwitchRow(
            title = stringResource(R.string.per_app_show_system),
            supporting = stringResource(R.string.per_app_selected_count, selectedCount),
            checked = includeSystem,
            onCheckedChange = onIncludeSystemChange,
            iconRes = R.drawable.ic_apps,
        )
    }
}

@Composable
private fun NoPermissionEmptyState(
    onGrantClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(horizontal = Spacing.lg),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        Surface(
            modifier = Modifier.size(72.dp),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Rounded.Lock,
                    contentDescription = null,
                    modifier = Modifier.size(32.dp),
                )
            }
        }
        Text(
            text = stringResource(R.string.per_app_no_permission_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        FilledTonalButton(
            onClick = onGrantClick,
            modifier = Modifier.heightIn(min = 48.dp),
        ) {
            Text(text = stringResource(R.string.per_app_grant_permission))
        }
    }
}

@Composable
private fun InstalledAppRow(
    app: InstalledApp,
    selected: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    val shape = MaterialTheme.shapes.large
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(shape)
            .toggleable(value = selected, role = Role.Checkbox, onValueChange = onToggle)
            .padding(horizontal = Spacing.xs, vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = selected, onCheckedChange = null)
        Spacer(Modifier.width(Spacing.xs))
        PackageIcon(
            packageName = app.packageName,
            contentDescription = null,
            modifier = Modifier.size(40.dp),
        )
        Spacer(Modifier.width(Spacing.sm))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = app.label,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (app.isSystem) {
                    stringResource(R.string.per_app_system_package, app.packageName)
                } else {
                    app.packageName
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun packageManagerSupportsInstalledAppsPermission(packageManager: PackageManager): Boolean =
    try {
        packageManager.getPermissionInfo(PerAppPermissionPolicy.INSTALLED_APPS_PERMISSION, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

private fun isInstalledAppsPermissionGranted(context: Context, supported: Boolean): Boolean =
    !supported || ContextCompat.checkSelfPermission(
        context,
        PerAppPermissionPolicy.INSTALLED_APPS_PERMISSION,
    ) == PackageManager.PERMISSION_GRANTED

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun openAppDetailsSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
        data = Uri.fromParts("package", context.packageName, null)
        if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
}
