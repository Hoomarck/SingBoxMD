package io.github.hoomarck.singboxmd.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.hoomarck.singboxmd.R
import io.github.hoomarck.singboxmd.coreconfig.ProfileItem
import io.github.hoomarck.singboxmd.coresync.ProfileManager
import io.github.hoomarck.singboxmd.ui.AppController
import io.github.hoomarck.singboxmd.ui.theme.Spacing
import kotlinx.coroutines.launch
import java.math.BigDecimal
import kotlin.math.roundToInt

// Mirrors the Windows profile interval choices (plus 72h) in minutes on disk.
private val UpdateIntervalPresetsHours = listOf(1, 6, 12, 24, 72)

private fun parseUpdateIntervalMinutes(raw: String): Int? {
    val hours = raw.trim().replace(',', '.').toDoubleOrNull() ?: return null
    if (!hours.isFinite() || hours <= 0.0 || hours > 24.0 * 366.0) return null
    return (hours * 60.0).roundToInt().takeIf { it > 0 }
}

private fun intervalMinutesToHoursText(minutes: Int): String {
    if (minutes <= 0) return "24"
    if (minutes % 60 == 0) return (minutes / 60).toString()
    return BigDecimal(minutes).divide(BigDecimal(60)).stripTrailingZeros().toPlainString()
}

/**
 * Unified editor for an existing profile or a manual create. It edits only
 * Windows-compatible metadata; the profile body remains in ProfileManager.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SubscriptionEditorSheet(
    profile: ProfileItem?,
    controller: AppController,
    onDismiss: () -> Unit,
    onSaved: (ProfileItem) -> Unit,
) {
    val motion = MaterialTheme.motionScheme
    val scope = rememberCoroutineScope()
    val key = profile?.id
    val initialMinutes = profile?.updateIntervalMinutes ?: 0
    var name by rememberSaveable(key) { mutableStateOf(profile?.name.orEmpty()) }
    var url by rememberSaveable(key) { mutableStateOf(profile?.url.orEmpty()) }
    var autoUpdate by rememberSaveable(key) { mutableStateOf(initialMinutes > 0) }
    var hoursText by rememberSaveable(key) {
        mutableStateOf(if (initialMinutes > 0) intervalMinutesToHoursText(initialMinutes) else "24")
    }
    var nameError by rememberSaveable(key) { mutableStateOf<Int?>(null) }
    var urlError by rememberSaveable(key) { mutableStateOf<Int?>(null) }
    var hoursError by rememberSaveable(key) { mutableStateOf<Int?>(null) }
    var saveError by rememberSaveable(key) { mutableStateOf<String?>(null) }
    var saving by rememberSaveable(key) { mutableStateOf(false) }
    val fallbackSaveError = stringResource(R.string.notice_profile_save_failed)
    val canAutoUpdate = url.isNotBlank() || profile?.isRemote == true
    val intervalMinutes = parseUpdateIntervalMinutes(hoursText)

    val submit: () -> Unit = {
        val normalizedName = name.trim()
        val normalizedUrl = url.trim()
        val mustHaveUrl = profile?.isRemote == true || normalizedUrl.isNotEmpty()
        val nextNameError = if (normalizedName.isEmpty()) R.string.subscription_name_required else null
        val nextUrlError = when {
            mustHaveUrl && normalizedUrl.isEmpty() -> R.string.subscription_url_required
            normalizedUrl.isNotEmpty() && !ProfileManager.isSupportedSubscriptionUrl(normalizedUrl) -> R.string.subscription_url_invalid
            else -> null
        }
        val updateEnabled = autoUpdate && canAutoUpdate
        val nextHoursError = if (updateEnabled && intervalMinutes == null) {
            R.string.subscription_interval_invalid
        } else {
            null
        }
        nameError = nextNameError
        urlError = nextUrlError
        hoursError = nextHoursError
        if (nextNameError == null && nextUrlError == null && nextHoursError == null && !saving) {
            val minutes = if (updateEnabled) intervalMinutes ?: 0 else 0
            saving = true
            saveError = null
            scope.launch {
                val result = controller.saveProfile(key, normalizedName, normalizedUrl, minutes)
                saving = false
                result.fold(
                    onSuccess = { saved -> onSaved(saved) },
                    onFailure = { error -> saveError = error.message?.takeIf { it.isNotBlank() } ?: fallbackSaveError },
                )
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = Spacing.lg)
            .padding(bottom = Spacing.lg),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Text(
            text = stringResource(
                if (profile == null) R.string.subscription_editor_title_new else R.string.subscription_editor_title_edit,
            ),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        OutlinedTextField(
            value = name,
            onValueChange = { name = it; nameError = null; saveError = null },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.subscription_name_label)) },
            singleLine = true,
            isError = nameError != null,
            supportingText = nameError?.let { { Text(stringResource(it)) } },
            enabled = !saving,
        )
        OutlinedTextField(
            value = url,
            onValueChange = { value ->
                url = value
                urlError = null
                hoursError = null
                saveError = null
                if (value.isBlank() && profile?.isRemote != true) autoUpdate = false
            },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.subscription_url_label)) },
            placeholder = { Text("https://...") },
            singleLine = true,
            isError = urlError != null,
            supportingText = {
                Text(stringResource(urlError ?: R.string.subscription_url_supporting))
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            enabled = !saving,
        )
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
        ) {
            Column(
                modifier = Modifier.padding(Spacing.md),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.subscription_auto_update_label),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = stringResource(
                                if (canAutoUpdate) R.string.subscription_auto_update_supporting
                                else R.string.subscription_auto_update_needs_url,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = autoUpdate && canAutoUpdate,
                        onCheckedChange = { checked ->
                            autoUpdate = checked
                            hoursError = null
                            saveError = null
                        },
                        enabled = canAutoUpdate && !saving,
                    )
                }
                AnimatedVisibility(
                    visible = autoUpdate && canAutoUpdate,
                    enter = expandVertically(animationSpec = motion.defaultSpatialSpec()) +
                        fadeIn(animationSpec = motion.fastEffectsSpec()),
                    exit = shrinkVertically(animationSpec = motion.defaultSpatialSpec()) +
                        fadeOut(animationSpec = motion.fastEffectsSpec()),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                        Text(
                            text = stringResource(R.string.subscription_interval_label),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                        ) {
                            for (hours in UpdateIntervalPresetsHours) {
                                val targetMinutes = hours * 60
                                FilterChip(
                                    selected = intervalMinutes == targetMinutes,
                                    onClick = {
                                        hoursText = hours.toString()
                                        hoursError = null
                                        saveError = null
                                    },
                                    label = {
                                        Text(stringResource(R.string.subscription_hours_option, hours))
                                    },
                                    enabled = !saving,
                                )
                            }
                        }
                        OutlinedTextField(
                            value = hoursText,
                            onValueChange = { value ->
                                if (value.length <= 8) {
                                    hoursText = value
                                    hoursError = null
                                    saveError = null
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.subscription_custom_hours_label)) },
                            singleLine = true,
                            isError = hoursError != null,
                            supportingText = hoursError?.let { { Text(stringResource(it)) } },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            enabled = !saving,
                        )
                    }
                }
            }
        }
        saveError?.let { message ->
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                tonalElevation = 0.dp,
                shadowElevation = 0.dp,
            ) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(Spacing.sm),
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onDismiss, enabled = !saving, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.action_cancel))
            }
            Spacer(Modifier.width(Spacing.xs))
            Button(onClick = submit, enabled = !saving, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(
                    text = stringResource(
                        if (saving) R.string.subscription_editor_saving else R.string.subscription_editor_save,
                    ),
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}
