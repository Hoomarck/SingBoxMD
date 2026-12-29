package io.github.hoomarck.singboxmd.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toDrawable
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.hoomarck.singboxmd.R
import io.github.hoomarck.singboxmd.ui.components.AppUpdateDialog
import io.github.hoomarck.singboxmd.ui.screens.ActivityScreen
import io.github.hoomarck.singboxmd.ui.screens.BackupConflictDialog
import io.github.hoomarck.singboxmd.ui.screens.OverviewFabSize
import io.github.hoomarck.singboxmd.ui.screens.OverviewScreen
import io.github.hoomarck.singboxmd.ui.screens.SettingsDetailScreen
import io.github.hoomarck.singboxmd.ui.screens.SettingsScreen
import io.github.hoomarck.singboxmd.ui.screens.SubscriptionsScreen
import io.github.hoomarck.singboxmd.ui.theme.SingboxMdTheme
import io.github.hoomarck.singboxmd.ui.theme.Spacing
import io.github.hoomarck.singboxmd.ui.theme.ThemePolicy
import kotlin.math.roundToInt

private data class TabSpec(
    val tab: AppTab,
    val labelRes: Int,
    val iconRes: Int,
)

private val Tabs = listOf(
    TabSpec(AppTab.OVERVIEW, R.string.tab_overview, R.drawable.ic_overview),
    TabSpec(AppTab.SUBSCRIPTIONS, R.string.tab_subscriptions, R.drawable.ic_subscriptions),
    TabSpec(AppTab.ACTIVITY, R.string.tab_activity, R.drawable.ic_activity),
    TabSpec(AppTab.SETTINGS, R.string.tab_settings, R.drawable.ic_settings),
)

/**
 * R8-safe saver for the detail back stack: enum names are persisted as plain
 * strings instead of relying on default Serializable handling of Pair/Enum.
 * Unknown names are dropped on restore rather than crashing the screen.
 */
internal val DetailStackSaver: Saver<List<Pair<AppTab, SettingsDetail>>, Any> = listSaver(
    save = { stack -> stack.map { (owner, target) -> "${owner.name}:${target.name}" } },
    restore = { saved ->
        saved.mapNotNull { encoded ->
            val parts = encoded.split(':', limit = 2)
            if (parts.size != 2) return@mapNotNull null
            val owner = enumOrNull<AppTab>(parts[0]) ?: return@mapNotNull null
            val target = enumOrNull<SettingsDetail>(parts[1]) ?: return@mapNotNull null
            owner to target
        }
    },
)

private inline fun <reified T : Enum<T>> enumOrNull(name: String): T? =
    enumValues<T>().firstOrNull { it.name == name }

@Composable
fun SingboxMdApp(controller: AppController) {
    val shared by controller.shared.collectAsStateWithLifecycle()
    val android by controller.android.collectAsStateWithLifecycle()
    val darkTheme = ThemePolicy.isDark(android.themeMode, isSystemInDarkTheme())

    SingboxMdTheme(
        darkTheme = darkTheme,
        dynamicColor = android.dynamicColor,
        themeSeed = android.themeSeed,
        customThemeColor = android.customThemeColor,
    ) { colorScheme ->
        val view = LocalView.current
        if (!view.isInEditMode) {
            SideEffect {
                val window = (view.context as? Activity)?.window ?: return@SideEffect
                window.setBackgroundDrawable(colorScheme.surface.toArgb().toDrawable())
                val controllerCompat = WindowCompat.getInsetsController(window, view)
                controllerCompat.isAppearanceLightStatusBars = !darkTheme
                controllerCompat.isAppearanceLightNavigationBars = !darkTheme
            }
        }
        val resources = LocalResources.current
        val context = LocalContext.current
        val snackbarHostState = remember { SnackbarHostState() }
        val tabStateHolder = rememberSaveableStateHolder()
        var tab by rememberSaveable { mutableStateOf(AppTab.OVERVIEW) }
        val backupConflict by controller.backupConflict.collectAsStateWithLifecycle()
        val backupBusy by controller.backupBusy.collectAsStateWithLifecycle()
        val updateDialog by controller.updateDialog.collectAsStateWithLifecycle()

        LaunchedEffect(controller) {
            controller.notices.collect { notice ->
                val base = resources.getString(notice.messageRes, *notice.args.toTypedArray())
                val text = notice.detail?.takeIf { it.isNotBlank() }?.let { "$base · $it" } ?: base
                snackbarHostState.currentSnackbarData?.dismiss()
                snackbarHostState.showSnackbar(
                    message = text,
                    actionLabel = null,
                    withDismissAction = true,
                    duration = SnackbarDuration.Short,
                )
            }
        }

        // Detail back stack of (owning tab, detail) pairs. Keeping the underlying tab
        // shell in composition preserves tab scroll state and the bottom capsule.
        var detailStack by rememberSaveable(stateSaver = DetailStackSaver) {
            mutableStateOf<List<Pair<AppTab, SettingsDetail>>>(emptyList())
        }
        val motion = MaterialTheme.motionScheme
        val popDetail: () -> Unit = {
            if (detailStack.isNotEmpty()) detailStack = detailStack.dropLast(1)
        }
        val openDetail: (AppTab, SettingsDetail) -> Unit = { owner, target ->
            val entry = owner to target
            // Ignore double taps on the same row that would push an identical page twice.
            if (detailStack.lastOrNull() != entry) detailStack = detailStack + entry
        }

        BackHandler(enabled = detailStack.isNotEmpty()) { popDetail() }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surface),
        ) {
            val compact = maxWidth < 600.dp
            val activeDetail = detailStack.lastOrNull()?.second
            val detailOpen = activeDetail != null
            val shellExitFraction = sharedAxisFractions(forward = true).exitOffsetFraction
            val density = LocalDensity.current
            val containerWidthPx = with(density) { maxWidth.toPx() }
            val shellOffsetX by animateFloatAsState(
                targetValue = if (detailOpen) containerWidthPx * shellExitFraction else 0f,
                animationSpec = motion.defaultSpatialSpec(),
                label = "shell-axis-offset",
            )
            val shellAlpha by animateFloatAsState(
                targetValue = if (detailOpen) 0f else 1f,
                animationSpec = motion.defaultEffectsSpec(),
                label = "shell-axis-alpha",
            )

            // Persistent shell shifts -10% and fades out underneath the incoming page;
            // on back it slides from -10% back to 0 while fading in.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        translationX = shellOffsetX
                        alpha = shellAlpha
                    },
            ) {
                if (compact) {
                    CompactShell(
                        controller = controller,
                        tab = tab,
                        stateHolder = tabStateHolder,
                        onSelectTab = { if (!detailOpen) tab = it },
                        onOpenSubscriptions = { if (!detailOpen) tab = AppTab.SUBSCRIPTIONS },
                        onOpenDetail = { openDetail(tab, it) },
                    )
                } else {
                    WideShell(
                        controller = controller,
                        tab = tab,
                        stateHolder = tabStateHolder,
                        onSelectTab = { if (!detailOpen) tab = it },
                        onOpenSubscriptions = { if (!detailOpen) tab = AppTab.SUBSCRIPTIONS },
                        onOpenDetail = { openDetail(tab, it) },
                    )
                }
            }

            // Settings subpages use Android native Material 3 Shared Axis X transitions
            // driven exclusively by MaterialTheme.motionScheme spatial/effects specs.
            AnimatedContent(
                targetState = detailStack,
                modifier = Modifier.fillMaxSize(),
                transitionSpec = {
                    val forward = isForwardDetailNavigation(initialState.size, targetState.size)
                    val axis = sharedAxisFractions(forward)
                    val spatial = motion.defaultSpatialSpec<IntOffset>()
                    val effects = motion.defaultEffectsSpec<Float>()
                    ContentTransform(
                        targetContentEnter = (
                            slideInHorizontally(animationSpec = spatial) { width ->
                                (width * axis.enterOffsetFraction).roundToInt()
                            } + fadeIn(animationSpec = effects)
                        ),
                        initialContentExit = (
                            slideOutHorizontally(animationSpec = spatial) { width ->
                                (width * axis.exitOffsetFraction).roundToInt()
                            } + fadeOut(animationSpec = effects)
                        ),
                        targetContentZIndex = axis.targetContentZIndex,
                        sizeTransform = SizeTransform(clip = false),
                    )
                },
                label = "settings-detail-shared-axis-x",
                contentKey = { stack -> stack.size },
            ) { stack ->
                if (stack.isNotEmpty()) {
                    val currentDetail = stack.last().second
                    // Non-Dialog opaque Surface: status/navigation icon contrast follows
                    // the Activity theme cleanly in both light and dark modes.
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.surface,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                                .navigationBarsPadding()
                                .imePadding(),
                            contentAlignment = Alignment.TopCenter,
                        ) {
                            SettingsDetailScreen(
                                controller = controller,
                                detail = currentDetail,
                                onBack = popDetail,
                                onOpenDetail = { next -> openDetail(tab, next) },
                                modifier = Modifier.widthIn(max = 960.dp).fillMaxSize(),
                            )
                        }
                    }
                } else {
                    Spacer(Modifier.fillMaxSize())
                }
            }

            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(
                        start = Spacing.md,
                        end = Spacing.md,
                        bottom = when {
                            activeDetail != null -> Spacing.md
                            compact && maxWidth < 600.dp && tab == AppTab.OVERVIEW ->
                                // Keep transient messages above both the FAB and its 16dp gap.
                                Spacing.sm + 80.dp + Spacing.md + OverviewFabSize + Spacing.sm
                            compact && maxWidth < 600.dp -> 92.dp
                            else -> Spacing.md
                        },
                    ),
            )
        }

        // The conflict prompt belongs to the app shell, not only the Backup
        // subpage: navigating away while a backup reported a conflict must
        // never silently discard the user's Pull / Force choice.
        backupConflict?.let { value ->
            BackupConflictDialog(
                conflict = value,
                busy = backupBusy,
                onPullCloud = controller::pullCloudAndRestore,
                onForcePush = controller::forcePushCloud,
                onDismiss = controller::dismissBackupConflict,
            )
        }
        if (backupConflict == null) {
            updateDialog?.let { update ->
                AppUpdateDialog(
                    update = update,
                    currentVersion = controller.appVersion,
                    onDownload = {
                        if (openExternalUrl(context, update.releaseUrl)) {
                            controller.dismissUpdateDialog()
                        } else {
                            controller.notify(R.string.notice_open_link_failed)
                        }
                    },
                    onLater = controller::dismissUpdateDialog,
                )
            }
        }
    }
}

@Composable
private fun CompactShell(
    controller: AppController,
    tab: AppTab,
    stateHolder: androidx.compose.runtime.saveable.SaveableStateHolder,
    onSelectTab: (AppTab) -> Unit,
    onOpenSubscriptions: () -> Unit,
    onOpenDetail: (SettingsDetail) -> Unit,
) {
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val contentBottom = navBarBottom + 116.dp
    val fabBottom = navBarBottom + Spacing.sm + 76.dp + Spacing.md
    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .imePadding(),
        ) {
            TabContent(
                controller = controller,
                tab = tab,
                stateHolder = stateHolder,
                contentBottom = contentBottom,
                overviewFabBottomPadding = fabBottom,
                overviewFabEndPadding = Spacing.md,
                onOpenSubscriptions = onOpenSubscriptions,
                onOpenDetail = onOpenDetail,
            )
        }
        FloatingBottomBar(
            selected = tab,
            onSelect = onSelectTab,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = Spacing.md, vertical = Spacing.sm)
                .widthIn(max = 480.dp)
                .fillMaxWidth(),
        )
    }
}

@Composable
private fun WideShell(
    controller: AppController,
    tab: AppTab,
    stateHolder: androidx.compose.runtime.saveable.SaveableStateHolder,
    onSelectTab: (AppTab) -> Unit,
    onOpenSubscriptions: () -> Unit,
    onOpenDetail: (SettingsDetail) -> Unit,
) {
    Row(modifier = Modifier.fillMaxSize()) {
        NavigationRail(
            modifier = Modifier
                .fillMaxHeight()
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start),
                ),
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Spacer(Modifier.height(Spacing.sm))
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(44.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        painter = painterResource(R.drawable.ic_whale_brand),
                        contentDescription = null,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
            Spacer(Modifier.height(Spacing.md))
            for (item in Tabs) {
                val label = stringResource(item.labelRes)
                NavigationRailItem(
                    selected = tab == item.tab,
                    onClick = { onSelectTab(item.tab) },
                    icon = {
                        Icon(
                            painter = painterResource(item.iconRes),
                            contentDescription = label,
                            modifier = Modifier.size(24.dp),
                        )
                    },
                    label = { Text(label, maxLines = 1) },
                    alwaysShowLabel = true,
                )
            }
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.End),
                )
                .imePadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Box(modifier = Modifier.widthIn(max = 960.dp).fillMaxSize()) {
                TabContent(
                    controller = controller,
                    tab = tab,
                    stateHolder = stateHolder,
                    contentBottom = Spacing.xl,
                    overviewFabBottomPadding = Spacing.lg,
                    overviewFabEndPadding = Spacing.md,
                    onOpenSubscriptions = onOpenSubscriptions,
                    onOpenDetail = onOpenDetail,
                )
            }
        }
    }
}

@Composable
private fun TabContent(
    controller: AppController,
    tab: AppTab,
    stateHolder: androidx.compose.runtime.saveable.SaveableStateHolder,
    contentBottom: Dp,
    overviewFabBottomPadding: Dp,
    overviewFabEndPadding: Dp,
    onOpenSubscriptions: () -> Unit,
    onOpenDetail: (SettingsDetail) -> Unit,
) {
    val motion = MaterialTheme.motionScheme
    AnimatedContent(
        targetState = tab,
        modifier = Modifier.fillMaxSize(),
        transitionSpec = {
            ContentTransform(
                targetContentEnter = fadeIn(animationSpec = motion.defaultEffectsSpec()) +
                    scaleIn(initialScale = 0.96f, animationSpec = motion.fastSpatialSpec()),
                initialContentExit = fadeOut(animationSpec = motion.fastEffectsSpec()),
                sizeTransform = null,
            )
        },
        contentKey = { it },
        label = "top-tab-fade-through",
    ) { targetTab ->
        // Keep each tab's own saveable state inside the animated content, keyed by the
        // transition's target rather than the outer selection, so the exiting page stays intact.
        stateHolder.SaveableStateProvider(targetTab.name) {
            when (targetTab) {
                AppTab.OVERVIEW -> OverviewScreen(
                    controller = controller,
                    contentBottomPadding = contentBottom,
                    onOpenSubscriptions = onOpenSubscriptions,
                    floatingActionBottomPadding = overviewFabBottomPadding,
                    floatingActionEndPadding = overviewFabEndPadding,
                )

                AppTab.SUBSCRIPTIONS -> SubscriptionsScreen(
                    controller = controller,
                    contentBottomPadding = contentBottom,
                )

                AppTab.ACTIVITY -> ActivityScreen(
                    controller = controller,
                    contentBottomPadding = contentBottom,
                )

                AppTab.SETTINGS -> SettingsScreen(
                    controller = controller,
                    contentBottomPadding = contentBottom,
                    onOpenDetail = onOpenDetail,
                )
            }
        }
    }
}

/**
 * Compact (<600dp) MD3E capsule navigation: tonal container, expressive
 * spring pill indicator, floating above the bottom system inset instead of a
 * traditional edge-to-edge NavigationBar.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun FloatingBottomBar(
    selected: AppTab,
    onSelect: (AppTab) -> Unit,
    modifier: Modifier = Modifier,
    onHeightChanged: (Dp) -> Unit = {},
) {
    val motion = MaterialTheme.motionScheme
    val density = LocalDensity.current
    val pillDirection = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
    // Keep the animated index as State and read it only inside graphicsLayer: the slide then
    // invalidates the layer, not the composition, on every animation frame.
    val pillIndex = animateFloatAsState(
        targetValue = Tabs.indexOfFirst { it.tab == selected }.coerceAtLeast(0).toFloat(),
        animationSpec = motion.fastSpatialSpec(),
        label = "floating-nav-pill-index",
    )
    Surface(
        modifier = modifier.onSizeChanged { layout ->
            onHeightChanged(with(density) { layout.height.toDp() })
        },
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.xs),
        ) {
            // Shared indicator underneath the row: it stretches with large-font row height and
            // translates across four equal slots (negated for RTL).
            Box(modifier = Modifier.matchParentSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(1f / Tabs.size)
                        .graphicsLayer {
                            translationX = pillIndex.value * size.width * pillDirection
                        }
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.secondaryContainer),
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (item in Tabs) {
                    val isSelected = selected == item.tab
                    val label = stringResource(item.labelRes)
                    val foreground by animateColorAsState(
                        targetValue = if (isSelected) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        animationSpec = motion.fastEffectsSpec(),
                        label = "floating-nav-fg",
                    )
                    val iconScale by animateFloatAsState(
                        targetValue = if (isSelected) 1.08f else 1f,
                        animationSpec = motion.fastSpatialSpec(),
                        label = "floating-nav-scale",
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 60.dp)
                            .clip(CircleShape)
                            .selectable(
                                selected = isSelected,
                                role = Role.Tab,
                                onClick = { onSelect(item.tab) },
                            )
                            .padding(horizontal = Spacing.xxs, vertical = Spacing.xs),
                        contentAlignment = Alignment.Center,
                    ) {
                        CompositionLocalProvider(
                            androidx.compose.material3.LocalContentColor provides foreground,
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Icon(
                                    painter = painterResource(item.iconRes),
                                    contentDescription = null,
                                    tint = foreground,
                                    modifier = Modifier
                                        .size(24.dp)
                                        .graphicsLayer {
                                            scaleX = iconScale
                                            scaleY = iconScale
                                        },
                                )
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelMedium.copy(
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
    }
}
