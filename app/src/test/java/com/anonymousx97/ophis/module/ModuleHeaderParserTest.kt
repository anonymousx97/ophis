package com.anonymousx97.ophis.module

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ModuleHeaderParserTest {

    @Test
    fun parsesTopLevelPythonGlobalsWithAllFields() {
        val script = """
            ID = "hello-mod"
            NAME = "Hello Module"
            VERSION = "2.1.0"
            AUTHOR = "Alice"
            DESCRIPTION = "Greets: warmly"
            ENABLED = False
            APPS = ["com.whatsapp", "com.example.notes"]
            TRIGGERS = [".", "!"]
            COMMANDS = ["hi", "greet"]
            REQS = ["httpx"]

            import sdk
        """.trimIndent()

        val result = ModuleHeaderParser.parsePythonSource(script)
        assertTrue("Expected success, got $result", result is ModuleParseResult.Success)
        val cfg = (result as ModuleParseResult.Success).config
        assertEquals("hello-mod", cfg.id)
        assertEquals("Hello Module", cfg.name)
        assertEquals("2.1.0", cfg.version)
        assertEquals("Alice", cfg.author)
        assertEquals("Greets: warmly", cfg.description)
        assertFalse(cfg.enabled)
        assertEquals(setOf("com.whatsapp", "com.example.notes"), cfg.apps)
        assertEquals(listOf(".", "!"), cfg.triggers)
        assertEquals(listOf("hi", "greet"), cfg.commands)
        assertEquals(listOf("httpx"), cfg.reqs)
    }

    @Test
    fun parsesBomPrefixedAndMultilineListsAndFallbackId() {
        val script = "\uFEFFAPPS = [\n  \"com.whatsapp\",\n]\nCOMMANDS = [\"ping\"]\n"
        val result = ModuleHeaderParser.parsePythonSource(script, fallbackId = "fallback_mod")
        assertTrue(result is ModuleParseResult.Success)
        val cfg = (result as ModuleParseResult.Success).config
        assertEquals("fallback_mod", cfg.id)
        assertEquals("fallback_mod", cfg.name)
        assertEquals(ModuleLimits.DEFAULT_VERSION, cfg.version)
        assertTrue(cfg.enabled)
        assertEquals(setOf("com.whatsapp"), cfg.apps)
        assertEquals(listOf("ping"), cfg.commands)
    }

    @Test
    fun rejectsNullBytesAndInvalidFields() {
        val cases = listOf(
            "NAME = \"NoId\"",
            "ID = \"../evil\"",
            "ID = \"a/b\"",
            "ID = \"ok\"\nAPPS = [\"invalidpkg\"]",
            "ID = \"ok\"\nTRIGGERS = [\"abc\"]",
            "ID = \"ok\"\nCOMMANDS = [\"bad cmd\"]",
            "ID = \"ok\"\nENABLED = maybe",
            "ID = \"ok\"\u0000"
        )
        for (script in cases) {
            val res = ModuleHeaderParser.parsePythonSource(script)
            assertTrue("Expected error for: $script, got $res", res is ModuleParseResult.Error)
        }
    }

    @Test
    fun fromMetaJsonMapsSdkLoaderOutput() {
        val obj = JSONObject()
            .put("id", "py_plugin")
            .put("name", "Py Plugin")
            .put("version", "1.2.0")
            .put("enabled", true)
            .put("apps", JSONArray(listOf("com.whatsapp", "badpkg")))
            .put("triggers", JSONArray(listOf("!", "bad")))
            .put("commands", JSONArray(listOf("run", "bad cmd")))
            .put("reqs", JSONArray(listOf("pydantic")))

        val res = ModuleHeaderParser.fromMetaJson(obj)
        assertTrue(res is ModuleParseResult.Success)
        val cfg = (res as ModuleParseResult.Success).config
        assertEquals("py_plugin", cfg.id)
        assertEquals(setOf("com.whatsapp"), cfg.apps)
        assertEquals(listOf("!"), cfg.triggers)
        assertEquals(listOf("run"), cfg.commands)
        assertEquals(listOf("pydantic"), cfg.reqs)
    }

    @Test
    fun scratchTemplateParsesCleanly() {
        val template = buildModuleTemplate(".")
        val res = ModuleHeaderParser.parsePythonSource(template)
        assertTrue("Expected template to parse cleanly, got $res", res is ModuleParseResult.Success)
        val cfg = (res as ModuleParseResult.Success).config
        assertEquals("my_plugin", cfg.id)
        assertEquals(listOf("hello"), cfg.commands)
        assertTrue(template.contains("prefix=\".\""))
    }
}
