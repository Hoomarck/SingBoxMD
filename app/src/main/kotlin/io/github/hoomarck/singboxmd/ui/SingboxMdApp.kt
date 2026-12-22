package io.github.hoomarck.singboxmd.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.hoomarck.singboxmd.R
import io.github.hoomarck.singboxmd.ui.screens.ActivityScreen
import io.github.hoomarck.singboxmd.ui.screens.BackupConflictDialog
import io.github.hoomarck.singboxmd.ui.screens.OverviewScreen
import io.github.hoomarck.singboxmd.ui.screens.SettingsDetailScreen
import io.github.hoomarck.singboxmd.ui.screens.SettingsScreen
import io.github.hoomarck.singboxmd.ui.screens.SubscriptionsScreen
import io.github.hoomarck.singboxmd.ui.theme.SingboxMdTheme
import io.github.hoomarck.singboxmd.ui.theme.Spacing
import io.github.hoomarck.singboxmd.ui.theme.ThemePolicy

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

@Composable
fun SingboxMdApp(controller: AppController) {
    val shared by controller.shared.collectAsStateWithLifecycle()
    val android by controller.android.collectAsStateWithLifecycle()
    val darkTheme = ThemePolicy.isDark(android.themeMode, isSystemInDarkTheme())
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val controllerCompat = WindowCompat.getInsetsController(window, view)
            controllerCompat.isAppearanceLightStatusBars = !darkTheme
            controllerCompat.isAppearanceLightNavigationBars = !darkTheme
        }
    }

    SingboxMdTheme(
        darkTheme = darkTheme,
        dynamicColor = android.dynamicColor,
    ) {
        val resources = LocalResources.current
        val snackbarHostState = remember { SnackbarHostState() }
        val tabStateHolder = rememberSaveableStateHolder()
        var tab by rememberSaveable { mutableStateOf(AppTab.OVERVIEW) }
        var detail by rememberSaveable { mutableStateOf<SettingsDetail?>(null) }
        val backupConflict by controller.backupConflict.collectAsStateWithLifecycle()
        val backupBusy by controller.backupBusy.collectAsStateWithLifecycle()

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

        BackHandler(enabled = detail != null) { detail = null }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surface),
        ) {
            val compact = maxWidth < 600.dp
            val activeDetail = detail
            if (activeDetail != null) {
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
                        detail = activeDetail,
                        onBack = { detail = null },
                        modifier = Modifier.widthIn(max = 960.dp).fillMaxSize(),
                    )
                }
            } else if (compact) {
                CompactShell(
                    controller = controller,
                    tab = tab,
                    stateHolder = tabStateHolder,
                    onSelectTab = { tab = it },
                    onOpenSubscriptions = { tab = AppTab.SUBSCRIPTIONS },
                    onOpenDetail = { detail = it },
                )
            } else {
                WideShell(
                    controller = controller,
                    tab = tab,
                    stateHolder = tabStateHolder,
                    onSelectTab = { tab = it },
                    onOpenSubscriptions = { tab = AppTab.SUBSCRIPTIONS },
                    onOpenDetail = { detail = it },
                )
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
                        bottom = if (activeDetail == null && compact && maxWidth < 600.dp) 92.dp else Spacing.md,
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
                        painter = painterResource(R.drawable.ic_shield),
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
    contentBottom: androidx.compose.ui.unit.Dp,
    onOpenSubscriptions: () -> Unit,
    onOpenDetail: (SettingsDetail) -> Unit,
) {
    stateHolder.SaveableStateProvider(tab.name) {
        when (tab) {
        AppTab.OVERVIEW -> OverviewScreen(
            controller = controller,
            contentBottomPadding = contentBottom,
            onOpenSubscriptions = onOpenSubscriptions,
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
) {
    val motion = MaterialTheme.motionScheme
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 3.dp,
        shadowElevation = 6.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.xs)
                .selectableGroup(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (item in Tabs) {
                val isSelected = selected == item.tab
                val label = stringResource(item.labelRes)
                val background by animateColorAsState(
                    targetValue = if (isSelected) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    animationSpec = motion.defaultSpatialSpec(),
                    label = "floating-nav-bg",
                )
                val foreground by animateColorAsState(
                    targetValue = if (isSelected) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    animationSpec = motion.defaultSpatialSpec(),
                    label = "floating-nav-fg",
                )
                val iconScale by animateFloatAsState(
                    targetValue = if (isSelected) 1.1f else 1f,
                    animationSpec = motion.defaultSpatialSpec(),
                    label = "floating-nav-scale",
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 56.dp)
                        .clip(CircleShape)
                        .background(background)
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
                                    .size(22.dp)
                                    .graphicsLayer {
                                        scaleX = iconScale
                                        scaleY = iconScale
                                    },
                            )
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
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
