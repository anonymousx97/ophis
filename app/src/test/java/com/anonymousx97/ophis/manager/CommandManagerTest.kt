package com.anonymousx97.ophis.manager

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.anonymousx97.ophis.model.Command
import com.anonymousx97.ophis.model.CommandType
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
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
        context.getSharedPreferences("commands", 0).edit().clear().commit()
        context.getSharedPreferences("settings", 0).edit().clear().commit()
        commandManager = CommandManager(context)
    }

    // --- findCommand ---

    @Test
    fun findCommand_noKotlinBuiltInsRemain() {
        assertNull(commandManager.findCommand("text.undo"))
        assertNull(commandManager.findCommand("hello .ping"))
        assertNull(commandManager.findCommand("chat .dump"))
        assertNull(commandManager.findCommand("draft .fg"))
        assertNull(commandManager.findCommand(".jobs"))
    }

    @Test
    fun findCommand_noTrigger_returnsNull() {
        assertNull(commandManager.findCommand("just some plain text"))
    }

    @Test
    fun findCommand_emptyText_returnsNull() {
        assertNull(commandManager.findCommand(""))
    }

    @Test
    fun findCommand_longestMatchWins() {
        commandManager.saveCustomCommand(Command(".sig", "short"))
        commandManager.saveCustomCommand(Command(".sig2", "longer"))
        val result = commandManager.findCommand("text.sig2")
        assertNotNull(result)
        assertEquals(".sig2", result!!.trigger)
        assertFalse(result.isBuiltIn)
    }

    // --- getCommands ---

    @Test
    fun getCommands_returnsEmptyByDefaultSinceBuiltInsMovedToLua() {
        assertTrue(commandManager.getCommands().isEmpty())
    }

    @Test
    fun getCommands_afterAddingCustom_includesIt() {
        commandManager.saveCustomCommand(Command(".myCmd", "do something"))
        val commands = commandManager.getCommands()
        assertEquals(1, commands.size)
        assertTrue(commands.any { it.trigger == ".myCmd" })
    }

    @Test
    fun getCommands_customCommandsFollowCurrentPrefix() {
        commandManager.saveCustomCommand(Command(".myCmd", "do something"))
        commandManager.setTriggerPrefix("!")
        val commands = commandManager.getCommands()
        assertTrue(commands.all { it.trigger.startsWith("!") })
    }

    @Test
    fun getCommands_skipsLegacyAiEntriesInPrefs() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val raw = JSONArray()
            .put(JSONObject().put("trigger", ".fix").put("prompt", "Fix grammar").put("type", "AI"))
            .put(JSONObject().put("trigger", ".sig").put("prompt", "Regards").put("type", "TEXT_REPLACER"))
            .toString()
        context.getSharedPreferences("commands", 0).edit().putString("custom_commands", raw).commit()
        val commands = commandManager.getCommands()
        assertFalse(commands.any { it.trigger == ".fix" })
        assertTrue(commands.any { it.trigger == ".sig" })
    }

    // --- saveCustomCommand / removeCustomCommand ---

    @Test
    fun saveCustomCommand_makesFindable() {
        commandManager.saveCustomCommand(Command(".greet", "Say hello"))
        val result = commandManager.findCommand("hi.greet")
        assertNotNull(result)
        assertEquals(".greet", result!!.trigger)
    }

    @Test
    fun removeCustomCommand_makesUnfindable() {
        commandManager.saveCustomCommand(Command(".greet", "Say hello"))
        commandManager.removeCustomCommand(".greet")
        assertNull(commandManager.findCommand("hi.greet"))
    }

    @Test
    fun removeCustomCommand_nonExistentTrigger_doesNotCrash() {
        commandManager.removeCustomCommand(".nonexistent")
    }

    // --- getTriggerPrefix / setTriggerPrefix ---

    @Test
    fun getTriggerPrefix_defaultIsDot() {
        assertEquals(".", commandManager.getTriggerPrefix())
    }

    @Test
    fun setTriggerPrefix_validSymbol_returnsTrue() {
        assertTrue(commandManager.setTriggerPrefix("!"))
        assertEquals("!", commandManager.getTriggerPrefix())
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
    fun setTriggerPrefixes_combinedPrefixMigratesCustomCommands() {
        commandManager.setTriggerPrefixes(listOf("./"))
        commandManager.saveCustomCommand(Command("./hi", "hello", false, CommandType.TEXT_REPLACER))
        assertTrue(commandManager.setTriggerPrefixes(listOf("!>")))
        val cmds = commandManager.getCommands()
        assertEquals("!>hi", cmds.first().trigger)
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
        assertTrue(commandManager.setClosingTrigger("##"))
        assertEquals("##", commandManager.getClosingTrigger())
        assertFalse(commandManager.setClosingTrigger(""))
        assertFalse(commandManager.setClosingTrigger("   "))
        assertFalse(commandManager.setClosingTrigger("$ #"))
        assertFalse(commandManager.setClosingTrigger("a"))
        assertFalse(commandManager.setClosingTrigger("1"))
        assertFalse(commandManager.setClosingTrigger("!".repeat(33)))
        assertEquals("##", commandManager.getClosingTrigger())
    }

    @Test
    fun setTriggerPrefix_customCommandsMigrated() {
        commandManager.saveCustomCommand(Command(".myCmd", "do something"))
        commandManager.setTriggerPrefix("!")
        val commands = commandManager.getCommands()
        assertTrue(commands.any { it.trigger == "!myCmd" })
        assertFalse(commands.any { it.trigger == ".myCmd" })
    }

    // --- write-path validation ---

    @Test
    fun saveCustomCommand_rejectsInvalidCommands() {
        assertFalse(commandManager.saveCustomCommand(Command("noprefix", "do a thing")))
        assertFalse(commandManager.saveCustomCommand(Command(".", "do a thing")))
        assertFalse(commandManager.saveCustomCommand(Command(".thing", "   ")))
        assertFalse(commandManager.saveCustomCommand(Command("." + "a".repeat(CommandManager.MAX_TRIGGER_LENGTH), "p")))
        assertFalse(commandManager.saveCustomCommand(Command(".thing", "a".repeat(CommandManager.MAX_PROMPT_LENGTH + 1))))
    }

    @Test
    fun saveCustomCommand_acceptsValidCommandAtTheLimits() {
        val maxTrigger = "." + "a".repeat(CommandManager.MAX_TRIGGER_LENGTH - 1)
        assertTrue(commandManager.saveCustomCommand(Command(maxTrigger, "a".repeat(CommandManager.MAX_PROMPT_LENGTH))))
        assertNotNull(commandManager.findCommand("hello $maxTrigger"))
    }

    @Test
    fun saveCustomCommand_rejectsNewCommandWhenAtMaximum() {
        for (i in 0 until CommandManager.MAX_CUSTOM_COMMANDS) {
            assertTrue(commandManager.saveCustomCommand(Command(".c$i", "p")))
        }
        assertFalse(commandManager.saveCustomCommand(Command(".overflow", "p")))
        assertNull(commandManager.findCommand("x .overflow"))
    }

    @Test
    fun saveCustomCommand_allowsEditingAndRenamingAtMaximum() {
        for (i in 0 until CommandManager.MAX_CUSTOM_COMMANDS) {
            assertTrue(commandManager.saveCustomCommand(Command(".c$i", "p")))
        }
        assertTrue(commandManager.saveCustomCommand(Command(".c0", "updated")))
        assertEquals("updated", commandManager.findCommand("x .c0")!!.prompt)
        assertTrue(commandManager.saveCustomCommand(Command(".renamed", "p2"), replacing = ".c1"))
        assertNull(commandManager.findCommand("x .c1"))
        assertEquals("p2", commandManager.findCommand("x .renamed")!!.prompt)
    }

    @Test
    fun importCommands_sanitizesAndDropsLegacyAiEntries() {
        val overLongPrompt = "a".repeat(CommandManager.MAX_PROMPT_LENGTH + 10)
        val overLongTrigger = "." + "a".repeat(CommandManager.MAX_TRIGGER_LENGTH + 5)
        val json = JSONArray()
            .put(JSONObject().put("trigger", ".ai").put("prompt", "Rewrite").put("type", "AI"))
            .put(JSONObject().put("trigger", overLongTrigger).put("prompt", overLongPrompt).put("type", "TEXT_REPLACER"))
            .put(JSONObject().put("trigger", "noprefix").put("prompt", "p").put("type", "TEXT_REPLACER"))
            .toString()
        assertTrue(commandManager.importCommands(json))
        val stored = JSONArray(commandManager.exportCommands())
        assertEquals(2, stored.length())
        assertEquals(CommandManager.MAX_TRIGGER_LENGTH, stored.getJSONObject(0).getString("trigger").length)
        assertEquals(CommandManager.MAX_PROMPT_LENGTH, stored.getJSONObject(0).getString("prompt").length)
        assertEquals(".noprefix", stored.getJSONObject(1).getString("trigger"))
    }

    @Test
    fun importCommands_deduplicatesTriggersAfterMigrationAndTruncation() {
        val base = "a".repeat(CommandManager.MAX_TRIGGER_LENGTH)
        val json = JSONArray()
            .put(JSONObject().put("trigger", ".dup").put("prompt", "first").put("type", "TEXT_REPLACER"))
            .put(JSONObject().put("trigger", "!dup").put("prompt", "second").put("type", "TEXT_REPLACER"))
            .put(JSONObject().put("trigger", ".${base}1").put("prompt", "long1").put("type", "TEXT_REPLACER"))
            .put(JSONObject().put("trigger", ".${base}2").put("prompt", "long2").put("type", "TEXT_REPLACER"))
            .toString()
        assertTrue(commandManager.importCommands(json))
        val stored = JSONArray(commandManager.exportCommands())
        assertEquals(2, stored.length())
        assertEquals(".dup", stored.getJSONObject(0).getString("trigger"))
        assertEquals("first", stored.getJSONObject(0).getString("prompt"))
        assertEquals("long1", stored.getJSONObject(1).getString("prompt"))
    }

    @Test
    fun importCommands_keepsOnlyUpToTheMaximum() {
        val arr = JSONArray()
        for (i in 0 until (CommandManager.MAX_CUSTOM_COMMANDS + 5)) {
            arr.put(JSONObject().put("trigger", ".c$i").put("prompt", "p").put("type", "TEXT_REPLACER"))
        }
        assertTrue(commandManager.importCommands(arr.toString()))
        val stored = JSONArray(commandManager.exportCommands())
        assertEquals(CommandManager.MAX_CUSTOM_COMMANDS, stored.length())
    }

    @Test
    fun importCommands_emptyArray_isValidNoop() {
        assertTrue(commandManager.importCommands("[]"))
        assertEquals("[]", commandManager.exportCommands())
    }

    @Test
    fun importCommands_rejectsMalformedJsonAndLegacyOnlyBackups() {
        assertFalse(commandManager.importCommands("not json at all"))
        val aiOnly = JSONArray()
            .put(JSONObject().put("trigger", ".fix").put("prompt", "Fix").put("type", "AI"))
            .toString()
        assertFalse(commandManager.importCommands(aiOnly))
    }

    @Test
    fun saveCustomCommand_renamesAndUpdatesAtomically() {
        assertTrue(commandManager.saveCustomCommand(Command(".old", "original")))
        assertTrue(commandManager.saveCustomCommand(Command(".new", "changed"), replacing = ".old"))
        assertNull(commandManager.findCommand("hello .old"))
        assertEquals("changed", commandManager.findCommand("hello .new")!!.prompt)
        assertTrue(commandManager.saveCustomCommand(Command(".new", "v2")))
        assertEquals(1, commandManager.getCommands().count { it.trigger == ".new" })
        assertEquals("v2", commandManager.findCommand("x .new")!!.prompt)
    }

    @Test
    fun saveCustomCommand_invalidReplacementKeepsOriginal() {
        assertTrue(commandManager.saveCustomCommand(Command(".keep", "original")))
        assertFalse(commandManager.saveCustomCommand(Command("bad", "x"), replacing = ".keep"))
        assertEquals("original", commandManager.findCommand("y .keep")!!.prompt)
    }

    @Test
    fun changingPrefixWithNoCustomCommands_updatesPrefixCleanly() {
        commandManager.getCommands()
        assertTrue(commandManager.setTriggerPrefix("/"))
        assertEquals("/", commandManager.getTriggerPrefix())
        assertTrue(commandManager.getCommands().isEmpty())
    }

    @Test
    fun customCommandStillObeysGlobalAllowlist() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val guard = SecurityGuard(context)
        val manager = CommandManager(context, guard)
        guard.setAppAllowed("com.whatsapp", true)
        manager.saveCustomCommand(Command(".sig", "Regards"))

        assertNotNull(manager.findCommand("hi .sig", "com.whatsapp"))
        assertNull(manager.findCommand("hi .sig", "com.other.app"))
    }
}
