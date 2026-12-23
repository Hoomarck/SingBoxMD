package io.github.hoomarck.singboxmd.tile

import io.github.hoomarck.singboxmd.coreconfig.ProfileItem
import io.github.hoomarck.singboxmd.coreconfig.ProfileStore
import io.github.hoomarck.singboxmd.coreconfig.SharedJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

class TileStateResolverTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val profiles = listOf(
        ProfileItem(id = "p1", name = "Alpha", fileName = "p1.json"),
        ProfileItem(id = "p2", name = "Beta", fileName = "p2.json"),
    )

    @Test
    fun running_mapsToActive_andShowsActiveProfileName() {
        val state = TileStateResolver.resolve(running = true, activeProfileId = "p2", profiles = profiles)

        assertTrue(state.active)
        assertTrue(state.hasActiveProfile)
        assertEquals("Beta", state.activeProfileName)
        assertEquals("Beta", subtitle(state))
    }

    @Test
    fun notRunning_mapsToInactive_andShowsDisconnectedLabel() {
        val state = TileStateResolver.resolve(running = false, activeProfileId = "p2", profiles = profiles)

        assertFalse(state.active)
        assertTrue(state.hasActiveProfile)
        assertEquals("Disconnected", subtitle(state))
    }

    @Test
    fun runningWithoutReadableProfileName_fallsBackToConnectedLabel() {
        val unnamed = listOf(ProfileItem(id = "p1", name = "   ", fileName = "p1.json"))
        val state = TileStateResolver.resolve(running = true, activeProfileId = "p1", profiles = unnamed)

        assertTrue(state.active)
        assertNull(state.activeProfileName)
        assertEquals("Connected", subtitle(state))
    }

    @Test
    fun unknownActiveProfileId_fallsBackToFirstProfileLikeProfileManager() {
        val state = TileStateResolver.resolve(running = true, activeProfileId = "stale", profiles = profiles)

        assertEquals("Alpha", state.activeProfileName)
        assertTrue(state.hasActiveProfile)
    }

    @Test
    fun noProfiles_keepsInactiveState_andMarksProfileMissing() {
        val state = TileStateResolver.resolve(running = false, activeProfileId = "", profiles = emptyList())

        assertFalse(state.active)
        assertFalse(state.hasActiveProfile)
        assertNull(state.activeProfileName)
        assertEquals("Disconnected", subtitle(state))
    }

    @Test
    fun clickWhileRunning_routesToStopRegardlessOfProfileOrConsent() {
        assertEquals(TileClickAction.STOP, TileStateResolver.clickAction(true, true, true))
        assertEquals(TileClickAction.STOP, TileStateResolver.clickAction(true, true, false))
        assertEquals(TileClickAction.STOP, TileStateResolver.clickAction(true, false, false))
    }

    @Test
    fun clickWithoutUsableProfile_routesToSetupEvenWithConsent() {
        assertEquals(TileClickAction.OPEN_FOR_SETUP, TileStateResolver.clickAction(false, false, true))
        assertEquals(TileClickAction.OPEN_FOR_SETUP, TileStateResolver.clickAction(false, false, false))
    }

    @Test
    fun clickWhileStoppedWithProfile_routesByConsent() {
        assertEquals(TileClickAction.START, TileStateResolver.clickAction(false, true, true))
        assertEquals(TileClickAction.OPEN_FOR_CONSENT, TileStateResolver.clickAction(false, true, false))
    }

    @Test
    fun readProfiles_readsActiveProfileIdAndNameWithoutMutatingSettings() {
        val root = temporaryFolder.newFolder("tile-profiles").toPath()
        writeProfiles(root, profiles)
        writeFile(root, "profiles/p1.json", "{}")
        writeFile(root, "profiles/p2.json", "{}")
        writeFile(root, "app_settings.json", """{"ActiveProfileId":"p2","Unknown":{"keep":true}}""")
        val before = Files.readAllBytes(root.resolve("app_settings.json")).toString(StandardCharsets.UTF_8)

        val snapshot = TileStateResolver.readProfiles(root)

        assertEquals("p2", snapshot.activeProfileId)
        assertEquals("Beta", snapshot.activeProfileName)
        assertTrue(snapshot.hasActiveProfile)
        val after = Files.readAllBytes(root.resolve("app_settings.json")).toString(StandardCharsets.UTF_8)
        assertEquals(before, after)
    }

    @Test
    fun readProfiles_missingProfileFile_isNotUsable() {
        val root = temporaryFolder.newFolder("tile-missing-file").toPath()
        writeProfiles(root, profiles)
        writeFile(root, "app_settings.json", """{"ActiveProfileId":"p2"}""")
        writeFile(root, "profiles/p1.json", "{}")

        val snapshot = TileStateResolver.readProfiles(root)

        assertFalse(snapshot.hasActiveProfile)
        assertNull(snapshot.activeProfileName)
    }

    @Test
    fun readProfiles_corruptStoreOrEmptyConfig_isNotUsable() {
        val root = temporaryFolder.newFolder("tile-corrupt").toPath()
        writeFile(root, "profiles.json", "{not-json")
        writeFile(root, "app_settings.json", """{"ActiveProfileId":"p2"}""")

        val snapshot = TileStateResolver.readProfiles(root)

        assertFalse(snapshot.hasActiveProfile)
        assertNull(snapshot.activeProfileName)
    }

    @Test
    fun readProfiles_legacyConfigJson_isUsableWithoutProfileName() {
        val root = temporaryFolder.newFolder("tile-legacy").toPath()
        writeFile(root, "config.json", """{"outbounds":[]}""")

        val snapshot = TileStateResolver.readProfiles(root)

        assertTrue(snapshot.hasActiveProfile)
        assertNull(snapshot.activeProfileName)
    }

    @Test
    fun readProfiles_blankActiveName_fallsBackToConnectedLabelWhenRunning() {
        val root = temporaryFolder.newFolder("tile-blank-name").toPath()
        val unnamed = listOf(ProfileItem(id = "p1", name = "  ", fileName = "p1.json"))
        writeProfiles(root, unnamed)
        writeFile(root, "profiles/p1.json", "{}")
        writeFile(root, "app_settings.json", """{"ActiveProfileId":"p1"}""")

        val state = TileStateResolver.resolve(running = true, snapshot = TileStateResolver.readProfiles(root))

        assertTrue(state.active)
        assertNull(state.activeProfileName)
        assertEquals("Connected", subtitle(state))
    }

    private fun subtitle(state: TileState): String =
        TileStateResolver.subtitle(state, connectedFallback = "Connected", disconnectedLabel = "Disconnected")

    private fun writeProfiles(root: Path, items: List<ProfileItem>) {
        writeFile(
            root,
            "profiles.json",
            SharedJson.encodeToString(ProfileStore.serializer(), ProfileStore(items)),
        )
    }

    private fun writeFile(root: Path, relative: String, text: String) {
        val target = root.resolve(relative)
        Files.createDirectories(target.parent)
        Files.write(target, text.toByteArray(StandardCharsets.UTF_8))
    }
}
