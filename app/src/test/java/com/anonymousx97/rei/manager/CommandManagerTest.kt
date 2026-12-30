package com.anonymousx97.rei.manager

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CommandManagerTest {
    private lateinit var commandManager: CommandManager

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        context.getSharedPreferences(SecurityGuard.PREFS_NAME, 0).edit().clear().commit()
        commandManager = CommandManager(context)
    }

    @Test
    fun getTriggerPrefix_defaultIsDot() {
        assertEquals(".", commandManager.getTriggerPrefix())
        assertEquals(".", commandManager.peekTriggerPrefix())
    }

    @Test
    fun setTriggerPrefix_validSymbol_returnsTrue() {
        assertTrue(commandManager.setTriggerPrefix("!"))
        assertEquals("!", commandManager.getTriggerPrefix())
        assertEquals("!", commandManager.peekTriggerPrefix())
    }

    @Test
    fun setTriggerPrefix_invalidValues_returnFalse() {
        assertFalse(commandManager.setTriggerPrefix("a"))
        assertFalse(commandManager.setTriggerPrefix("1"))
        assertFalse(commandManager.setTriggerPrefix(" "))
        assertFalse(commandManager.setTriggerPrefix("!!"))
    }

    @Test
    fun setTriggerPrefixes_multipleArbitraryItems_persistsAndDedupes() {
        assertTrue(commandManager.setTriggerPrefixes(listOf(".", "./", "...//", "!", "./")))
        assertEquals(listOf(".", "./", "...//", "!"), commandManager.getTriggerPrefixes())
        assertEquals(".", commandManager.getTriggerPrefix())
        assertEquals(listOf(".", "./", "...//", "!"), CommandManager.parseTriggerPrefixes(". ./, ...//  ! ./"))
    }

    @Test
    fun setTriggerPrefixes_invalidList_returnsFalse() {
        assertFalse(commandManager.setTriggerPrefixes(emptyList()))
        assertFalse(commandManager.setTriggerPrefixes(listOf(".", "a")))
        assertFalse(commandManager.setTriggerPrefixes(listOf(" ")))
    }

    @Test
    fun closingTrigger_defaultsToDollarAndAllowsSingleOrMultiSymbolOnly() {
        assertEquals("$", commandManager.getClosingTrigger())
        assertTrue(commandManager.setClosingTrigger(";"))
        assertEquals(";", commandManager.getClosingTrigger())
        assertEquals(";", commandManager.peekClosingTrigger())
        assertTrue(commandManager.setClosingTrigger("##"))
        assertEquals("##", commandManager.getClosingTrigger())
        assertFalse(commandManager.setClosingTrigger(""))
        assertFalse(commandManager.setClosingTrigger("   "))
        assertFalse(commandManager.setClosingTrigger("$ #"))
        assertFalse(commandManager.setClosingTrigger(" $"))
        assertFalse(commandManager.setClosingTrigger("$ "))
        assertFalse(commandManager.setClosingTrigger(" $ "))
        assertFalse(commandManager.setClosingTrigger("a"))
        assertFalse(commandManager.setClosingTrigger("1"))
        assertFalse(commandManager.setClosingTrigger("!".repeat(33)))
        assertEquals("##", commandManager.getClosingTrigger())
    }

    @Test
    fun warmCache_loadsPersistedPrefixesAndClosingTrigger() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        commandManager.setTriggerPrefixes(listOf("!", "!!"))
        commandManager.setClosingTrigger(";;")

        val fresh = CommandManager(context)
        fresh.warmCache()
        assertEquals("!", fresh.peekTriggerPrefix())
        assertEquals(";;", fresh.peekClosingTrigger())
    }
}
