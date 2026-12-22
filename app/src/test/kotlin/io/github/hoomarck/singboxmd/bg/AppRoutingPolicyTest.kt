package io.github.hoomarck.singboxmd.bg

import io.github.hoomarck.singboxmd.coresync.AndroidSettings
import io.github.hoomarck.singboxmd.coresync.PerAppProxyMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppRoutingPolicyTest {
    private val self = "io.github.hoomarck.singboxmd"

    @Test
    fun offMode_disallowsOnlyOwnPackage_neverAllowsSelf() {
        val policy = AppRoutingPolicy.resolve(
            AndroidSettings(perAppProxyMode = PerAppProxyMode.OFF, perAppProxyPackages = setOf("com.example.app")),
            self,
        )
        assertEquals(PerAppProxyMode.OFF, policy.mode)
        assertTrue(policy.allowedPackages.isEmpty())
        assertEquals(listOf(self), policy.disallowedPackages)
        assertFalse(self in policy.allowedPackages)
    }

    @Test
    fun allowMode_usesOnlyConfiguredPackagesSortedDistinct_excludingSelfAndBlank() {
        val policy = AppRoutingPolicy.resolve(
            AndroidSettings(
                perAppProxyMode = PerAppProxyMode.ALLOW,
                perAppProxyPackages = linkedSetOf(" com.example.zeta ", "com.example.alpha", self, "com.example.alpha", "", "  "),
            ),
            self,
        )
        assertEquals(PerAppProxyMode.ALLOW, policy.mode)
        assertEquals(listOf("com.example.alpha", "com.example.zeta"), policy.allowedPackages)
        assertTrue(policy.disallowedPackages.isEmpty())
        assertFalse(self in policy.allowedPackages)
    }

    @Test
    fun allowMode_emptyAfterExcludingSelf_fallsBackToDisallowOnlySelf() {
        val policy = AppRoutingPolicy.resolve(
            AndroidSettings(perAppProxyMode = PerAppProxyMode.ALLOW, perAppProxyPackages = setOf(self, "")),
            self,
        )
        assertTrue(policy.allowedPackages.isEmpty())
        assertEquals(listOf(self), policy.disallowedPackages)
    }

    @Test
    fun disallowMode_alwaysIncludesSelfFirst_plusConfiguredApps() {
        val policy = AppRoutingPolicy.resolve(
            AndroidSettings(
                perAppProxyMode = PerAppProxyMode.DISALLOW,
                perAppProxyPackages = linkedSetOf("com.example.bank", "com.example.chat", self, "com.example.bank"),
            ),
            self,
        )
        assertEquals(PerAppProxyMode.DISALLOW, policy.mode)
        assertTrue(policy.allowedPackages.isEmpty())
        assertEquals(listOf(self, "com.example.bank", "com.example.chat"), policy.disallowedPackages)
    }
}
