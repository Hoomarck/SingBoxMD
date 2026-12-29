package io.github.hoomarck.singboxmd.ui

import androidx.compose.runtime.saveable.SaverScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class DetailStackSaverTest {
    private val scope = object : SaverScope {
        override fun canBeSaved(value: Any): Boolean = true
    }

    private fun save(value: List<Pair<AppTab, SettingsDetail>>): Any? =
        with(DetailStackSaver) { with(scope) { save(value) } }

    @Test
    fun saver_roundTripsDetailStack_asEnumNameStrings() {
        val original = listOf(
            AppTab.OVERVIEW to SettingsDetail.ABOUT,
            AppTab.SETTINGS to SettingsDetail.BACKUP,
            AppTab.SETTINGS to SettingsDetail.RULE_SETS,
        )
        val saved = save(original)
        assertNotNull(saved)
        assertEquals(
            listOf("OVERVIEW:ABOUT", "SETTINGS:BACKUP", "SETTINGS:RULE_SETS"),
            saved,
        )
        assertEquals(original, DetailStackSaver.restore(saved!!))
    }

    @Test
    fun restore_dropsUnknownOrMalformedEntries_insteadOfCrashing() {
        val saved: Any = listOf("SETTINGS:BACKUP", "UNKNOWN:BACKUP", "SETTINGS:UNKNOWN", "malformed", ":BACKUP")
        assertEquals(
            listOf(AppTab.SETTINGS to SettingsDetail.BACKUP),
            DetailStackSaver.restore(saved),
        )
    }

    @Test
    fun emptyStack_roundTripsAsEmpty() {
        // listSaver declines to persist an empty list; rememberSaveable then
        // recreates the initial empty stack without invoking restore.
        assertNull(save(emptyList()))
        assertEquals(emptyList<Pair<AppTab, SettingsDetail>>(), DetailStackSaver.restore(emptyList<String>()))
    }
}
