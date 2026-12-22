package io.github.hoomarck.singboxmd.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.hoomarck.singboxmd.R
import io.github.hoomarck.singboxmd.ui.AppController
import io.github.hoomarck.singboxmd.ui.BackupConflictUi
import io.github.hoomarck.singboxmd.ui.components.AppCard
import io.github.hoomarck.singboxmd.ui.components.EmptyState
import io.github.hoomarck.singboxmd.ui.components.ReloadBanner
import io.github.hoomarck.singboxmd.ui.components.SectionHeader
import io.github.hoomarck.singboxmd.ui.format.formatDateTime
import io.github.hoomarck.singboxmd.ui.theme.Spacing
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun BackupScreen(
    controller: AppController,
    modifier: Modifier = Modifier,
) {
    val android by controller.android.collectAsStateWithLifecycle()
    val syncState by controller.syncState.collectAsStateWithLifecycle()
    val busy by controller.backupBusy.collectAsStateWithLifecycle()
    val reloadNeeded by controller.reloadNeeded.collectAsStateWithLifecycle()

    var url by rememberSaveable { mutableStateOf(android.webDavUrl) }
    var username by rememberSaveable { mutableStateOf(android.webDavUsername) }
    // Keep the credential out of saved-instance-state; it is reloaded from the
    // persisted Android-local settings after recreation and can be re-entered safely.
    var password by remember { mutableStateOf(android.webDavPassword) }
    var showPassword by rememberSaveable { mutableStateOf(false) }
    var confirmCloudRestore by remember { mutableStateOf(false) }
    var pendingLocalImport by remember { mutableStateOf<Uri?>(null) }

    LaunchedEffect(android.webDavUrl, android.webDavUsername, android.webDavPassword) {
        url = android.webDavUrl
        username = android.webDavUsername
        password = android.webDavPassword
    }
    LaunchedEffect(Unit) { controller.refreshSyncState() }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri != null) controller.exportLocalBackup(uri)
    }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) pendingLocalImport = uri
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = Spacing.md,
            end = Spacing.md,
            top = Spacing.xs,
            bottom = Spacing.xl,
        ),
        verticalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        if (reloadNeeded) {
            item(key = "reload") { ReloadBanner(onReload = controller::reloadCore) }
        }
        item(key = "intro") {
            Text(
                text = stringResource(R.string.backup_supporting),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        item(key = "webdav") {
            SectionHeader(
                title = stringResource(R.string.backup_webdav_section),
                supporting = stringResource(R.string.backup_webdav_supporting),
            )
            Spacer(Modifier.height(Spacing.xs))
            AppCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(Spacing.md),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                ) {
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text(stringResource(R.string.webdav_url_label)) },
                        placeholder = { Text(stringResource(R.string.webdav_url_placeholder)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    )
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text(stringResource(R.string.webdav_username_label)) },
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text(stringResource(R.string.webdav_password_label)) },
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        trailingIcon = {
                            IconButton(
                                onClick = { showPassword = !showPassword },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(
                                    painter = painterResource(
                                        if (showPassword) R.drawable.ic_visibility_off else R.drawable.ic_visibility,
                                    ),
                                    contentDescription = stringResource(
                                        if (showPassword) R.string.action_hide_password else R.string.action_show_password,
                                    ),
                                )
                            }
                        },
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                    ) {
                        OutlinedButton(
                            onClick = { controller.saveWebDav(url, username, password) },
                            enabled = !busy,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        ) {
                            Text(stringResource(R.string.action_save_config), maxLines = 1)
                        }
                        FilledTonalButton(
                            onClick = { controller.testWebDav(url, username, password) },
                            enabled = !busy,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        ) {
                            if (busy) {
                                LoadingIndicator(modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(Spacing.xs))
                            }
                            Text(stringResource(R.string.action_test_connection), maxLines = 1)
                        }
                    }
                }
            }
        }
        item(key = "sync_state") {
            AppCard(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                Column(
                    modifier = Modifier.padding(Spacing.md),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                ) {
                    SectionHeader(title = stringResource(R.string.backup_state_title))
                    val state = syncState
                    if (state == null) {
                        Text(
                            text = stringResource(R.string.backup_state_never),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Text(
                            text = stringResource(
                                R.string.backup_state_revision,
                                state.lastSyncedRevision,
                                formatDateTime(state.lastSyncedAt) ?: "—",
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        val etag = state.lastSyncedEtag
                        if (!etag.isNullOrBlank()) {
                            Text(
                                text = stringResource(R.string.backup_state_etag, etag),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                            )
                        }
                    }
                }
            }
        }
        item(key = "cloud_actions") {
            SectionHeader(
                title = stringResource(R.string.backup_cloud_actions_title),
                supporting = stringResource(R.string.backup_cloud_actions_supporting),
            )
            Spacer(Modifier.height(Spacing.xs))
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Button(
                    onClick = controller::backupNow,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    if (busy) {
                        LoadingIndicator(modifier = Modifier.size(18.dp))
                    } else {
                        Icon(
                            painter = painterResource(R.drawable.ic_cloud),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Spacer(Modifier.width(Spacing.xs))
                    Text(
                        stringResource(if (busy) R.string.backup_working else R.string.action_backup_now),
                    )
                }
                OutlinedButton(
                    onClick = { confirmCloudRestore = true },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_refresh),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(Spacing.xs))
                    Text(stringResource(R.string.action_restore_from_cloud))
                }
                Text(
                    text = stringResource(R.string.backup_restore_warning),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item(key = "local_actions") {
            SectionHeader(
                title = stringResource(R.string.backup_local_title),
                supporting = stringResource(R.string.backup_local_supporting),
            )
            Spacer(Modifier.height(Spacing.xs))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                FilledTonalButton(
                    onClick = {
                        val stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm")
                            .withZone(ZoneId.systemDefault())
                            .format(Instant.now())
                        exportLauncher.launch("singboxmd-backup-$stamp.zip")
                    },
                    enabled = !busy,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_file),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(Spacing.xs))
                    Text(stringResource(R.string.action_export_zip), maxLines = 1)
                }
                OutlinedButton(
                    onClick = { importLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                    enabled = !busy,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_file),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(Spacing.xs))
                    Text(stringResource(R.string.action_import_local_zip), maxLines = 1)
                }
            }
        }
        item(key = "boundary") {
            Text(
                text = stringResource(R.string.backup_boundary_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (confirmCloudRestore) {
        AlertDialog(
            onDismissRequest = { confirmCloudRestore = false },
            title = { Text(stringResource(R.string.restore_cloud_confirm_title)) },
            text = { Text(stringResource(R.string.restore_cloud_confirm_message)) },
            confirmButton = {
                Button(
                    onClick = {
                        confirmCloudRestore = false
                        controller.restoreFromCloud()
                    },
                ) { Text(stringResource(R.string.action_restore)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmCloudRestore = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    pendingLocalImport?.let { uri ->
        AlertDialog(
            onDismissRequest = { pendingLocalImport = null },
            title = { Text(stringResource(R.string.restore_local_confirm_title)) },
            text = { Text(stringResource(R.string.restore_local_confirm_message)) },
            confirmButton = {
                Button(
                    onClick = {
                        pendingLocalImport = null
                        controller.importLocalBackup(uri)
                    },
                ) { Text(stringResource(R.string.action_import_restore)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingLocalImport = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

}

@Composable
fun BackupConflictDialog(
    conflict: BackupConflictUi,
    busy: Boolean,
    onPullCloud: () -> Unit,
    onForcePush: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = { if (!busy) onDismiss() }) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
            tonalElevation = 6.dp,
            shadowElevation = 8.dp,
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(Spacing.lg),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                Text(
                    text = stringResource(R.string.backup_conflict_title),
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(R.string.backup_conflict_message),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(Spacing.md),
                        verticalArrangement = Arrangement.spacedBy(Spacing.xxs),
                    ) {
                        Text(
                            text = stringResource(
                                R.string.backup_conflict_remote_device,
                                conflict.remoteSourceDevice ?: stringResource(R.string.unknown_value),
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        val remoteTime = formatDateTime(conflict.remoteUpdatedAt)
                            ?: conflict.remoteLastModified
                            ?: stringResource(R.string.unknown_value)
                        Text(
                            text = stringResource(R.string.backup_conflict_remote_time, remoteTime),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.backup_conflict_explanation),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = onPullCloud,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    if (busy) {
                        LoadingIndicator(modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(Spacing.xs))
                    }
                    Text(stringResource(R.string.action_pull_cloud_restore), maxLines = 1)
                }
                Button(
                    onClick = onForcePush,
                    enabled = !busy,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.action_force_cloud_overwrite), maxLines = 1)
                }
                TextButton(
                    onClick = onDismiss,
                    enabled = !busy,
                    modifier = Modifier.align(Alignment.CenterHorizontally).heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        }
    }
}
