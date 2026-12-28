package io.github.hoomarck.singboxmd.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PerAppPermissionPolicyTest {
    @Test
    fun autoRequest_onlyOnceWhenRuntimePermissionMissing() {
        assertTrue(PerAppPermissionPolicy.shouldAutoRequest(supported = true, granted = false, alreadyRequested = false))
        assertFalse(PerAppPermissionPolicy.shouldAutoRequest(supported = true, granted = false, alreadyRequested = true))
        assertFalse(PerAppPermissionPolicy.shouldAutoRequest(supported = true, granted = true, alreadyRequested = false))
        assertFalse(PerAppPermissionPolicy.shouldAutoRequest(supported = false, granted = false, alreadyRequested = false))
    }

    @Test
    fun grantButton_prefersRepromptThenFallsBackToSystemSettings() {
        // First denial while the OS still allows re-prompting.
        assertTrue(PerAppPermissionPolicy.shouldRequestAgain(true, false, deniedOnce = true, shouldShowRationale = true))
        assertFalse(PerAppPermissionPolicy.shouldOpenAppSettings(true, false, deniedOnce = true, shouldShowRationale = true))
        // Denied permanently / don't ask again: must go to app details settings.
        assertFalse(PerAppPermissionPolicy.shouldRequestAgain(true, false, deniedOnce = true, shouldShowRationale = false))
        assertTrue(PerAppPermissionPolicy.shouldOpenAppSettings(true, false, deniedOnce = true, shouldShowRationale = false))
        // AOSP without the OEM permission: open settings instead of requesting an unknown permission.
        assertFalse(PerAppPermissionPolicy.shouldRequestAgain(false, false, deniedOnce = false, shouldShowRationale = false))
        assertTrue(PerAppPermissionPolicy.shouldOpenAppSettings(false, false, deniedOnce = false, shouldShowRationale = false))
        // Already granted: no button action needed.
        assertFalse(PerAppPermissionPolicy.shouldOpenAppSettings(true, true, deniedOnce = false, shouldShowRationale = false))
    }

    @Test
    fun accessDenied_runtimePermissionIsAuthoritative_andAospUsesReadFallback() {
        assertTrue(PerAppPermissionPolicy.isAccessDenied(true, false, loading = false, loadFailed = false, loadedAppCount = 12))
        assertFalse(PerAppPermissionPolicy.isAccessDenied(true, true, loading = false, loadFailed = true, loadedAppCount = 0))
        assertFalse(PerAppPermissionPolicy.isAccessDenied(false, false, loading = true, loadFailed = false, loadedAppCount = 0))
        assertFalse(PerAppPermissionPolicy.isAccessDenied(false, false, loading = false, loadFailed = false, loadedAppCount = 8))
        assertTrue(PerAppPermissionPolicy.isAccessDenied(false, false, loading = false, loadFailed = true, loadedAppCount = 0))
        assertTrue(PerAppPermissionPolicy.isAccessDenied(false, false, loading = false, loadFailed = false, loadedAppCount = 0))
    }

    @Test
    fun normalizePackages_trimsDeduplicatesAndAlwaysExcludesSelf() {
        val self = "io.github.hoomarck.singboxmd"
        val normalized = PerAppPermissionPolicy.normalizePackages(
            listOf(" com.example.chat ", self, "com.example.bank", "com.example.chat", "", "   "),
            self,
        )
        assertEquals(listOf("com.example.chat", "com.example.bank"), normalized.toList())
        assertFalse(self in normalized)
        assertEquals(emptySet<String>(), PerAppPermissionPolicy.normalizePackages(emptyList(), self))
    }
}
