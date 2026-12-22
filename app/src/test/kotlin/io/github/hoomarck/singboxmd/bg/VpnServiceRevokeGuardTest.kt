package io.github.hoomarck.singboxmd.bg

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/**
 * VpnService.onBind() returns the framework Callback Binder used to deliver
 * onRevoke(). Shadowing it with null silently disables external VPN preemption.
 */
class VpnServiceRevokeGuardTest {
    @Test
    fun serviceDoesNotOverrideVpnServiceOnBind() {
        val source = Files.readAllBytes(locateServiceSource()).toString(Charsets.UTF_8)
        assertTrue(source.contains("class SingboxMdVpnService : VpnService()"))
        assertTrue(source.contains("override fun onRevoke()"))
        assertFalse(
            "SingboxMdVpnService must inherit VpnService.onBind() so the framework can deliver onRevoke()",
            Regex("""override\s+fun\s+onBind\s*\(""").containsMatchIn(source),
        )
    }

    private fun locateServiceSource(): Path {
        var current: Path? = Paths.get("").toAbsolutePath().normalize()
        while (current != null) {
            val candidate = current.resolve(
                "app/src/main/kotlin/io/github/hoomarck/singboxmd/bg/SingboxMdVpnService.kt",
            )
            if (Files.isRegularFile(candidate)) return candidate
            current = current.parent
        }
        error("Cannot locate SingboxMdVpnService.kt from ${Paths.get("").toAbsolutePath()}")
    }
}
