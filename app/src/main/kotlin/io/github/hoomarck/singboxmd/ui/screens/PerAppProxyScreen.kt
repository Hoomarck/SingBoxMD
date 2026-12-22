package io.github.hoomarck.singboxmd.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.hoomarck.singboxmd.R
import io.github.hoomarck.singboxmd.coresync.PerAppProxyMode
import io.github.hoomarck.singboxmd.ui.AppController
import io.github.hoomarck.singboxmd.ui.InstalledApp
import io.github.hoomarck.singboxmd.ui.components.ConnectedButtonGroup
import io.github.hoomarck.singboxmd.ui.components.PackageIcon
import io.github.hoomarck.singboxmd.ui.components.SegmentOption
import io.github.hoomarck.singboxmd.ui.components.SettingSwitchRow
import io.github.hoomarck.singboxmd.ui.theme.Spacing
import java.util.Locale

@Composable
fun PerAppProxyScreen(
    controller: AppController,
    modifier: Modifier = Modifier,
) {
    val android by controller.android.collectAsStateWithLifecycle()
    val installedApps by controller.installedApps.collectAsStateWithLifecycle()
    val loading by controller.appsLoading.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var includeSystem by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) { controller.loadInstalledApps() }

    val selected = android.perAppProxyPackages
    val filtered = remember(installedApps, includeSystem, query) {
        val needle = query.trim().lowercase(Locale.getDefault())
        installedApps.filter { app ->
            (includeSystem || !app.isSystem) &&
                (needle.isEmpty() ||
                    app.label.lowercase(Locale.getDefault()).contains(needle) ||
                    app.packageName.lowercase(Locale.ROOT).contains(needle))
        }
    }
    val modeSupporting = when (android.perAppProxyMode) {
        PerAppProxyMode.ALLOW -> stringResource(R.string.per_app_mode_allow_supporting)
        PerAppProxyMode.DISALLOW -> stringResource(R.string.per_app_mode_disallow_supporting)
        else -> stringResource(R.string.per_app_mode_off_supporting)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = Spacing.md),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Text(
            text = stringResource(R.string.per_app_supporting),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ConnectedButtonGroup(
            options = listOf(
                SegmentOption(PerAppProxyMode.OFF, stringResource(R.string.per_app_mode_off)),
                SegmentOption(PerAppProxyMode.DISALLOW, stringResource(R.string.per_app_mode_disallow)),
                SegmentOption(PerAppProxyMode.ALLOW, stringResource(R.string.per_app_mode_allow)),
            ),
            selected = android.perAppProxyMode,
            onSelected = controller::setPerAppMode,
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
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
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
                    IconButton(onClick = { query = "" }, modifier = Modifier.size(48.dp)) {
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
            supporting = stringResource(R.string.per_app_selected_count, selected.size),
            checked = includeSystem,
            onCheckedChange = { includeSystem = it },
            iconRes = R.drawable.ic_apps,
        )
        if (filtered.isEmpty()) {
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                if (loading) {
                    LoadingIndicator()
                } else {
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
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(top = Spacing.xs, bottom = Spacing.xl),
                verticalArrangement = Arrangement.spacedBy(Spacing.xxs),
            ) {
                items(filtered, key = { it.packageName }) { app ->
                    InstalledAppRow(
                        app = app,
                        selected = app.packageName in selected,
                        onToggle = { controller.setPerAppSelected(app.packageName, it) },
                    )
                }
            }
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
