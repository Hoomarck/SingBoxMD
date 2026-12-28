package io.github.hoomarck.singboxmd.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import io.github.hoomarck.singboxmd.R

/** Bottom navigation card on the Settings home screen, in strict display order. */
val SettingsHomeNavOrder: List<SettingsDetail> = listOf(
    SettingsDetail.PER_APP,
    SettingsDetail.ADVANCED,
    SettingsDetail.BACKUP,
    SettingsDetail.ABOUT,
)

@StringRes
fun settingsDetailTitleRes(detail: SettingsDetail): Int = when (detail) {
    SettingsDetail.PER_APP -> R.string.per_app_title
    SettingsDetail.ADVANCED -> R.string.advanced_title
    SettingsDetail.RULE_SETS -> R.string.rule_sets_title
    SettingsDetail.BACKUP -> R.string.backup_title
    SettingsDetail.ABOUT -> R.string.about_title
}

@DrawableRes
fun settingsDetailIconRes(detail: SettingsDetail): Int = when (detail) {
    SettingsDetail.PER_APP -> R.drawable.ic_apps
    SettingsDetail.ADVANCED -> R.drawable.ic_tune
    SettingsDetail.RULE_SETS -> R.drawable.ic_rule
    SettingsDetail.BACKUP -> R.drawable.ic_cloud
    SettingsDetail.ABOUT -> R.drawable.ic_info
}

/** Forward navigation grows the detail back stack; popping shrinks it. */
fun isForwardDetailNavigation(initialSize: Int, targetSize: Int): Boolean = targetSize > initialSize

/**
 * Android native Material 3 Shared Axis X fractions:
 * Forward: new page enters from +20% width, old page exits to -10%.
 * Backward: current page exits to +20%, underlying page enters from -10%.
 */
data class SharedAxisFractions(
    val enterOffsetFraction: Float,
    val exitOffsetFraction: Float,
    val targetContentZIndex: Float,
)

fun sharedAxisFractions(forward: Boolean): SharedAxisFractions =
    if (forward) {
        SharedAxisFractions(enterOffsetFraction = 0.2f, exitOffsetFraction = -0.1f, targetContentZIndex = 1f)
    } else {
        SharedAxisFractions(enterOffsetFraction = -0.1f, exitOffsetFraction = 0.2f, targetContentZIndex = -1f)
    }
