package io.github.hoomarck.singboxmd.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.hoomarck.singboxmd.R
import io.github.hoomarck.singboxmd.net.AppUpdateInfo
import io.github.hoomarck.singboxmd.net.GITHUB_REPOSITORY_URL
import io.github.hoomarck.singboxmd.ui.AppController
import io.github.hoomarck.singboxmd.ui.components.AppCard
import io.github.hoomarck.singboxmd.ui.components.AppDivider
import io.github.hoomarck.singboxmd.ui.components.SectionHeader
import io.github.hoomarck.singboxmd.ui.components.SettingNavRow
import io.github.hoomarck.singboxmd.ui.components.SettingSwitchRow
import io.github.hoomarck.singboxmd.ui.openExternalUrl
import io.github.hoomarck.singboxmd.ui.theme.Spacing

@Composable
fun AboutScreen(
    controller: AppController,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val nativeVersion by controller.nativeVersion.collectAsStateWithLifecycle()
    val android by controller.android.collectAsStateWithLifecycle()
    val updateChecking by controller.updateChecking.collectAsStateWithLifecycle()
    val availableUpdate by controller.availableUpdate.collectAsStateWithLifecycle()
    val appVersion = controller.appVersion
    LaunchedEffect(Unit) { controller.ensureNativeVersion() }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = Spacing.md,
            end = Spacing.md,
            top = Spacing.md,
            bottom = Spacing.xl,
        ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        item(key = "hero") {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(88.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            painter = painterResource(R.drawable.ic_whale_brand),
                            contentDescription = null,
                            modifier = Modifier.size(44.dp),
                        )
                    }
                }
                Spacer(Modifier.height(Spacing.xxs))
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(R.string.about_tagline),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
        availableUpdate?.let { update ->
            item(key = "update_${update.latestVersion}") {
                UpdateAvailableCard(
                    info = update,
                    onDownload = {
                        if (!openExternalUrl(context, update.releaseUrl)) {
                            controller.notify(R.string.notice_open_link_failed)
                        }
                    },
                )
            }
        }
        item(key = "versions") {
            AppCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(Spacing.md)) {
                    SectionHeader(title = stringResource(R.string.about_versions_title))
                    Spacer(Modifier.height(Spacing.xs))
                    VersionRow(
                        label = stringResource(R.string.about_app_version),
                        value = appVersion,
                    )
                    AppDivider(modifier = Modifier.padding(vertical = Spacing.xs))
                    VersionRow(
                        label = stringResource(R.string.about_libbox_version),
                        value = when (nativeVersion) {
                            "" -> stringResource(R.string.about_loading)
                            "!" -> stringResource(R.string.about_unavailable)
                            else -> nativeVersion
                        },
                    )
                }
            }
        }
        item(key = "updates_project") {
            AppCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(vertical = Spacing.xs)) {
                    Column(
                        modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.xs),
                    ) {
                        SectionHeader(title = stringResource(R.string.about_updates_title))
                    }
                    SettingSwitchRow(
                        title = stringResource(R.string.about_auto_check_update_title),
                        supporting = stringResource(R.string.about_auto_check_update_supporting),
                        checked = android.autoCheckAppUpdate,
                        onCheckedChange = controller::setAutoCheckAppUpdate,
                        iconRes = R.drawable.ic_refresh,
                    )
                    AppDivider(modifier = Modifier.padding(horizontal = Spacing.md))
                    SettingNavRow(
                        title = if (updateChecking) {
                            stringResource(R.string.about_checking_update)
                        } else {
                            stringResource(R.string.about_check_update_title)
                        },
                        supporting = if (updateChecking) {
                            null
                        } else {
                            stringResource(R.string.about_check_update_supporting)
                        },
                        iconRes = R.drawable.ic_refresh,
                        onClick = controller::checkForAppUpdate,
                        enabled = !updateChecking,
                        trailingLoading = updateChecking,
                    )
                    AppDivider(modifier = Modifier.padding(horizontal = Spacing.md))
                    SettingNavRow(
                        title = stringResource(R.string.about_github_title),
                        supporting = GITHUB_REPOSITORY_URL,
                        iconRes = R.drawable.ic_link,
                        onClick = {
                            if (!openExternalUrl(context, GITHUB_REPOSITORY_URL)) {
                                controller.notify(R.string.notice_open_link_failed)
                            }
                        },
                        trailingIconRes = R.drawable.ic_open_in_new,
                    )
                }
            }
        }
    }
}

@Composable
private fun UpdateAvailableCard(
    info: AppUpdateInfo,
    onDownload: () -> Unit,
) {
    AppCard(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.primaryContainer,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(48.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            painter = painterResource(R.drawable.ic_refresh),
                            contentDescription = null,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.update_available_title, info.latestVersion),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.weight(1f),
                )
            }
            Button(
                onClick = onDownload,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_open_in_new),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(Spacing.xs))
                Text(stringResource(R.string.update_action_download))
            }
        }
    }
}

@Composable
private fun VersionRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1.2f),
        )
    }
}
