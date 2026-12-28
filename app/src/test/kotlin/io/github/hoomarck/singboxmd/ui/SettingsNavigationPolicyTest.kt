package io.github.hoomarck.singboxmd.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsNavigationPolicyTest {
    @Test
    fun settingsHomeNavOrder_isPerAppAdvancedBackupAbout() {
        assertEquals(
            listOf(
                SettingsDetail.PER_APP,
                SettingsDetail.ADVANCED,
                SettingsDetail.BACKUP,
                SettingsDetail.ABOUT,
            ),
            SettingsHomeNavOrder,
        )
    }

    @Test
    fun forwardNavigation_isDetectedByBackStackGrowth() {
        assertTrue(isForwardDetailNavigation(0, 1))
        assertTrue(isForwardDetailNavigation(1, 2))
        assertFalse(isForwardDetailNavigation(2, 1))
        assertFalse(isForwardDetailNavigation(1, 0))
        assertFalse(isForwardDetailNavigation(1, 1))
    }

    @Test
    fun sharedAxisFractions_matchNativeSharedAxisXSpec() {
        val forward = sharedAxisFractions(forward = true)
        assertEquals(0.2f, forward.enterOffsetFraction, 0f)
        assertEquals(-0.1f, forward.exitOffsetFraction, 0f)
        assertEquals(1f, forward.targetContentZIndex, 0f)

        val backward = sharedAxisFractions(forward = false)
        assertEquals(-0.1f, backward.enterOffsetFraction, 0f)
        assertEquals(0.2f, backward.exitOffsetFraction, 0f)
        assertEquals(-1f, backward.targetContentZIndex, 0f)
    }
}
