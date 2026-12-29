package io.github.hoomarck.singboxmd.ui.screens

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.hoomarck.singboxmd.R
import io.github.hoomarck.singboxmd.ipc.ConnectionSnapshot
import io.github.hoomarck.singboxmd.ipc.LogEntrySnapshot
import io.github.hoomarck.singboxmd.ipc.formatRate
import io.github.hoomarck.singboxmd.ui.ActivitySection
import io.github.hoomarck.singboxmd.ui.AppController
import io.github.hoomarck.singboxmd.ui.components.AppCard
import io.github.hoomarck.singboxmd.ui.components.ConnectedButtonGroup
import io.github.hoomarck.singboxmd.ui.components.EmptyState
import io.github.hoomarck.singboxmd.ui.components.PageHeading
import io.github.hoomarck.singboxmd.ui.components.PackageIcon
import io.github.hoomarck.singboxmd.ui.components.SegmentOption
import io.github.hoomarck.singboxmd.ui.components.SmallStatusPill
import io.github.hoomarck.singboxmd.ui.format.formatBytes
import io.github.hoomarck.singboxmd.ui.theme.Spacing
import java.io.File
import java.util.Locale

@Composable
fun ActivityScreen(
    controller: AppController,
    contentBottomPadding: Dp,
    modifier: Modifier = Modifier,
) {
    var section by rememberSaveable { mutableStateOf(ActivitySection.CONNECTIONS) }
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = Spacing.md)
            .padding(top = Spacing.md),
    ) {
        PageHeading(
            title = stringResource(R.string.activity_title),
            supporting = stringResource(R.string.activity_subtitle),
        )
        Spacer(Modifier.height(Spacing.md))
        ConnectedButtonGroup(
            options = listOf(
                SegmentOption(
                    value = ActivitySection.CONNECTIONS,
                    label = stringResource(R.string.activity_tab_connections),
                    iconRes = R.drawable.ic_activity,
                ),
                SegmentOption(
                    value = ActivitySection.LOGS,
                    label = stringResource(R.string.activity_tab_logs),
                    iconRes = R.drawable.ic_logs,
                ),
            ),
            selected = section,
            onSelected = { section = it },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(Spacing.sm))
        when (section) {
            ActivitySection.CONNECTIONS -> ConnectionsSection(
                controller = controller,
                contentBottomPadding = contentBottomPadding,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )

            ActivitySection.LOGS -> LogsSection(
                controller = controller,
                contentBottomPadding = contentBottomPadding,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ConnectionsSection(
    controller: AppController,
    contentBottomPadding: Dp,
    modifier: Modifier = Modifier,
) {
    val connections by controller.client.connections.collectAsStateWithLifecycle()
    val installedApps by controller.installedApps.collectAsStateWithLifecycle()
    val appLabels = remember(installedApps) { installedApps.associate { it.packageName to it.label } }
    // Only map native connection snapshots while this tab is visible, and load
    // the app-label index (with its async icons) on demand for process names.
    DisposableEffect(controller) {
        controller.client.setConnectionsObserved(true)
        onDispose { controller.client.setConnectionsObserved(false) }
    }
    LaunchedEffect(Unit) { controller.ensureInstalledAppsLoaded() }
    var query by rememberSaveable { mutableStateOf("") }
    var networkFilter by rememberSaveable { mutableIntStateOf(0) }

    val filtered = remember(connections, query, networkFilter, appLabels) {
        val needle = query.trim().lowercase(Locale.getDefault())
        connections.filter { connection ->
            val matchesNetwork = when (networkFilter) {
                1 -> connection.network.contains("tcp", ignoreCase = true)
                2 -> connection.network.contains("udp", ignoreCase = true)
                else -> true
            }
            if (!matchesNetwork) return@filter false
            if (needle.isEmpty()) return@filter true
            val process = connection.process
            val packages = process?.packageNames.orEmpty()
            val labels = packages.mapNotNull { appLabels[it] }
            listOf(
                connection.displayDestination,
                connection.domain,
                connection.destination,
                connection.rule,
                connection.outbound,
                connection.outboundType,
                connection.fromOutbound,
                connection.protocol,
                connection.network,
                connection.inbound,
                connection.source,
                connection.chains.joinToString(" "),
                process?.processPath.orEmpty(),
                process?.userName.orEmpty(),
                packages.joinToString(" "),
                labels.joinToString(" "),
            ).any { it.contains(needle, ignoreCase = true) }
        }
    }

    Column(modifier = modifier) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = { Text(stringResource(R.string.connections_search_hint)) },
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
        Spacer(Modifier.height(Spacing.xs))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            Row(
                modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                FilterChip(
                    selected = networkFilter == 0,
                    onClick = { networkFilter = 0 },
                    label = { Text(stringResource(R.string.filter_all)) },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
                FilterChip(
                    selected = networkFilter == 1,
                    onClick = { networkFilter = 1 },
                    label = { Text(stringResource(R.string.filter_tcp)) },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
                FilterChip(
                    selected = networkFilter == 2,
                    onClick = { networkFilter = 2 },
                    label = { Text(stringResource(R.string.filter_udp)) },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
            FilledTonalButton(
                onClick = { controller.client.closeConnections() },
                enabled = connections.isNotEmpty(),
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_close),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(Spacing.xxs))
                Text(stringResource(R.string.action_close_all), maxLines = 1)
            }
        }
        Spacer(Modifier.height(Spacing.xs))
        if (filtered.isEmpty()) {
            EmptyState(
                iconRes = R.drawable.ic_activity,
                title = stringResource(
                    if (connections.isEmpty()) R.string.connections_empty_title else R.string.connections_no_match_title,
                ),
                supporting = stringResource(
                    if (connections.isEmpty()) R.string.connections_empty_supporting else R.string.connections_no_match_supporting,
                ),
                modifier = Modifier.weight(1f),
            )
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(top = Spacing.xs, bottom = contentBottomPadding),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                items(filtered, key = { it.id }) { connection ->
                    ConnectionCard(
                        connection = connection,
                        appLabel = connection.process?.packageNames.orEmpty()
                            .firstNotNullOfOrNull { appLabels[it] },
                        onClose = { controller.client.closeConnection(connection.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ConnectionCard(
    connection: ConnectionSnapshot,
    appLabel: String?,
    onClose: () -> Unit,
) {
    val process = connection.process
    val packageName = process?.packageNames?.firstOrNull()
    val processFallback = process?.processPath?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
    val displayApp = appLabel
        ?: packageName
        ?: processFallback
        ?: stringResource(R.string.unknown_app)
    val appSupporting = packageName
        ?: processFallback
        ?: listOf(connection.inboundType, connection.protocol)
            .filter { it.isNotBlank() }
            .joinToString(" · ")
            .ifBlank { stringResource(R.string.unknown_app) }
    val destination = connection.displayDestination
        .ifBlank { connection.domain }
        .ifBlank { connection.destination }
        .ifBlank { "—" }
    val rule = connection.rule.ifBlank { "—" }
    val chain = connection.chains.filter { it.isNotBlank() }.joinToString(" → ")
        .ifBlank { connection.outbound }
        .ifBlank { "—" }
    val protocol = connection.protocol.ifBlank { connection.network }.uppercase(Locale.ROOT).ifBlank { "—" }

    AppCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                PackageIcon(
                    packageName = packageName,
                    contentDescription = null,
                    modifier = Modifier.size(40.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = displayApp,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = appSupporting,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_close),
                        contentDescription = stringResource(R.string.action_close_connection),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                text = destination,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (connection.domain.isNotBlank() && connection.destination.isNotBlank() &&
                connection.domain != connection.destination
            ) {
                Text(
                    text = stringResource(R.string.connection_domain_ip, connection.domain, connection.destination),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                SmallStatusPill(text = protocol)
                SmallStatusPill(
                    text = connection.network.uppercase(Locale.ROOT).ifBlank { "—" },
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = "↑ ${formatRate(connection.uplink)}  ↓ ${formatRate(connection.downlink)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            ConnectionDetailLine(
                label = stringResource(R.string.connection_rule),
                value = rule,
            )
            ConnectionDetailLine(
                label = stringResource(R.string.connection_chain),
                value = chain,
            )
            Text(
                text = stringResource(
                    R.string.connection_total_traffic,
                    formatBytes(connection.uplinkTotal + connection.downlinkTotal),
                    formatBytes(connection.uplinkTotal),
                    formatBytes(connection.downlinkTotal),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ConnectionDetailLine(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(64.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun LogsSection(
    controller: AppController,
    contentBottomPadding: Dp,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val shareSubject = stringResource(R.string.share_logs_subject)
    val shareChooserTitle = stringResource(R.string.action_share_logs)
    val logs by controller.client.logs.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var levelFilter by rememberSaveable { mutableIntStateOf(0) }
    val listState = rememberLazyListState()

    val filtered = remember(logs, query, levelFilter) {
        val needle = query.trim().lowercase(Locale.getDefault())
        logs.filter { entry ->
            val levelMatches = when (levelFilter) {
                1 -> entry.level <= 4
                2 -> entry.level <= 3
                3 -> entry.level <= 2
                else -> true
            }
            if (!levelMatches) return@filter false
            needle.isEmpty() || entry.message.lowercase(Locale.getDefault()).contains(needle)
        }
    }

    LaunchedEffect(logs.lastOrNull(), query, levelFilter) {
        if (query.isNotBlank() || filtered.isEmpty()) return@LaunchedEffect
        val layout = listState.layoutInfo
        val lastVisible = layout.visibleItemsInfo.lastOrNull()?.index ?: -1
        val nearBottom = layout.totalItemsCount == 0 || lastVisible >= layout.totalItemsCount - 2
        if (nearBottom) {
            listState.scrollToItem(filtered.lastIndex)
        }
    }

    Column(modifier = modifier) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = { Text(stringResource(R.string.logs_search_hint)) },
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
        Spacer(Modifier.height(Spacing.xs))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xxs),
        ) {
            Row(
                modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                for ((value, labelRes) in listOf(
                    0 to R.string.logs_level_all,
                    1 to R.string.logs_level_info_up,
                    2 to R.string.logs_level_warn_up,
                    3 to R.string.logs_level_error,
                )) {
                    FilterChip(
                        selected = levelFilter == value,
                        onClick = { levelFilter = value },
                        label = { Text(stringResource(labelRes)) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
            }
            IconButton(
                onClick = { controller.client.clearLogs() },
                enabled = logs.isNotEmpty(),
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_delete),
                    contentDescription = stringResource(R.string.action_clear_logs),
                )
            }
            IconButton(
                onClick = {
                    if (filtered.isNotEmpty()) {
                        val shared = filtered.joinToString("\n") { entry ->
                            "[${logLevelLabel(entry.level)}] ${entry.message}"
                        }
                        val intent = buildLogShareIntent(context, shared, shareSubject)
                        runCatching {
                            context.startActivity(Intent.createChooser(intent, shareChooserTitle))
                        }.onFailure {
                            controller.notify(R.string.notice_share_failed, it.message)
                        }
                    }
                },
                enabled = filtered.isNotEmpty(),
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_share),
                    contentDescription = stringResource(R.string.action_share_logs),
                )
            }
        }
        Spacer(Modifier.height(Spacing.xs))
        if (filtered.isEmpty()) {
            EmptyState(
                iconRes = R.drawable.ic_rule,
                title = stringResource(
                    if (logs.isEmpty()) R.string.logs_empty_title else R.string.logs_no_match_title,
                ),
                supporting = stringResource(
                    if (logs.isEmpty()) R.string.logs_empty_supporting else R.string.logs_no_match_supporting,
                ),
                modifier = Modifier.weight(1f),
            )
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(top = Spacing.xs, bottom = contentBottomPadding),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                items(filtered, key = { it.id }) { entry ->
                    LogRow(entry)
                }
            }
        }
    }
}

private const val MAX_SHARE_FALLBACK_CHARS = 64_000

/**
 * Shares logs as a cache file through FileProvider so large logs never cross the
 * Binder transaction limit as an EXTRA_TEXT payload. If the file cannot be
 * written or exposed, falls back to a bounded EXTRA_TEXT share.
 */
internal fun buildLogShareIntent(
    context: Context,
    logText: String,
    shareSubject: String,
): Intent {
    val base = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, shareSubject)
    }
    val fileIntent = runCatching {
        val directory = File(context.cacheDir, "shared_logs")
        if (directory.exists()) {
            directory.listFiles()?.forEach { old -> old.delete() }
        } else if (!directory.mkdirs()) {
            error("Cannot create shared_logs cache directory")
        }
        val file = File(directory, "singboxmd-logs.txt")
        file.writeText(logText, Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
        Intent(base).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri("SingboxMD logs", uri)
        }
    }.getOrNull()
    if (fileIntent != null) return fileIntent
    return base.apply {
        putExtra(Intent.EXTRA_TEXT, logText.takeLast(MAX_SHARE_FALLBACK_CHARS))
    }
}

private fun logLevelLabel(level: Int): String = when {
    level <= 0 -> "PANIC"
    level == 1 -> "FATAL"
    level == 2 -> "ERROR"
    level == 3 -> "WARN"
    level == 4 -> "INFO"
    level == 5 -> "DEBUG"
    else -> "TRACE"
}

@Composable
private fun LogRow(entry: LogEntrySnapshot) {
    val container = when {
        entry.level <= 2 -> MaterialTheme.colorScheme.errorContainer
        entry.level == 3 -> MaterialTheme.colorScheme.tertiaryContainer
        entry.level == 4 -> MaterialTheme.colorScheme.secondaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainerHighest
    }
    val content = when {
        entry.level <= 2 -> MaterialTheme.colorScheme.onErrorContainer
        entry.level == 3 -> MaterialTheme.colorScheme.onTertiaryContainer
        entry.level == 4 -> MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier.padding(Spacing.sm),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            Surface(
                shape = CircleShape,
                color = container,
                contentColor = content,
            ) {
                Text(
                    text = logLevelLabel(entry.level),
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = Spacing.xs, vertical = Spacing.xxs),
                )
            }
            SelectionContainer {
                Text(
                    text = entry.message,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}
