package com.anonymousx97.rei.module

import org.json.JSONArray
import org.json.JSONObject

sealed class ModuleParseResult {
    data class Success(val config: ModuleConfig) : ModuleParseResult()
    data class Error(val message: String) : ModuleParseResult()
}

/**
 * Parses Python plugin metadata from `sdk.loader.read_meta_json()` output or directly from
 * top-level Python literal assignments (`ID`, `NAME`, `VERSION`, `AUTHOR`, `DESCRIPTION`,
 * `ENABLED`, `APPS`, `TRIGGERS`, `COMMANDS`, `REQS`) without executing code.
 */
object ModuleHeaderParser {

    private val ASSIGN_REGEX = Regex("""^([A-Z][A-Z0-9_]*)\s*(?::[^=]+)?=\s*(.+)$""")

    fun fromMetaJson(obj: JSONObject): ModuleParseResult {
        val id = obj.optString("id", "").trim()
        if (id.isEmpty() || !ModuleLimits.isValidModuleId(id)) {
            return ModuleParseResult.Error("Invalid or missing plugin ID")
        }
        val name = obj.optString("name", "").trim().ifEmpty { id }.take(ModuleLimits.MAX_NAME_LENGTH)
        val version = obj.optString("version", "").trim()
            .ifEmpty { ModuleLimits.DEFAULT_VERSION }
            .take(ModuleLimits.MAX_VERSION_LENGTH)
        val author = obj.optString("author", "").trim().take(ModuleLimits.MAX_AUTHOR_LENGTH)
        val description = obj.optString("description", "").trim().take(ModuleLimits.MAX_DESCRIPTION_LENGTH)
        val enabled = obj.optBoolean("enabled", ModuleLimits.DEFAULT_ENABLED)

        val apps = readStringList(obj.optJSONArray("apps"))
            .filter { ModuleLimits.isValidPackageName(it) }
            .toSet()
        val triggers = readStringList(obj.optJSONArray("triggers"))
            .filter { ModuleLimits.isValidTriggerPrefix(it) }
            .distinct()
            .take(ModuleLimits.MAX_TRIGGERS)
        val commands = readStringList(obj.optJSONArray("commands"))
            .filter { ModuleLimits.isValidCommandName(it) }
            .distinct()
            .take(ModuleLimits.MAX_COMMANDS)
        val reqs = readStringList(obj.optJSONArray("reqs"))
            .distinct()
            .take(ModuleLimits.MAX_COMMANDS)
        val env = readStringList(obj.optJSONArray("env"))
            .filter { ModuleLimits.isValidEnvKey(it) }
            .distinct()
            .take(ModuleLimits.MAX_ENV_KEYS)
        val shareMime = readStringList(obj.optJSONArray("share_mime"))
            .filter { "/" in it && it.length <= 80 }
            .distinct()
            .take(16)

        return ModuleParseResult.Success(
            ModuleConfig(
                id = id,
                name = name,
                version = version,
                author = author,
                description = description,
                enabled = enabled,
                apps = apps,
                triggers = triggers,
                commands = commands,
                reqs = reqs,
                env = env,
                shareMime = shareMime
            )
        )
    }

    fun parsePythonSource(source: String, fallbackId: String? = null): ModuleParseResult {
        val bytes = source.toByteArray(Charsets.UTF_8)
        if (bytes.size > ModuleLimits.MAX_FILE_BYTES) {
            return ModuleParseResult.Error("Plugin file exceeds 2 MB limit")
        }
        if (ModuleLimits.containsNullByte(bytes)) {
            return ModuleParseResult.Error("Binary file is not allowed")
        }
        val text = source.removePrefix("\uFEFF")
        val fields = HashMap<String, String>()
        val lines = text.lines()
        var i = 0
        while (i < lines.size) {
            val raw = lines[i]
            // Only inspect top-level (non-indented) assignments.
            if (raw.isEmpty() || raw[0].isWhitespace() || raw.startsWith("#")) {
                i++
                continue
            }
            val match = ASSIGN_REGEX.matchEntire(raw.trimEnd())
            if (match == null) {
                i++
                continue
            }
            val key = match.groupValues[1]
            var rhs = match.groupValues[2].trim()
            // Collect multi-line list literals `[ ... ]` when balanced across lines.
            if (rhs.startsWith("[") && !rhs.endsWith("]")) {
                val sb = StringBuilder(rhs)
                var j = i + 1
                while (j < lines.size && !sb.toString().trimEnd().endsWith("]")) {
                    sb.append(' ').append(lines[j].trim())
                    j++
                }
                rhs = sb.toString().trim()
                i = j
            } else {
                i++
            }
            fields[key] = rhs
        }

        val id = (fields["ID"]?.let(::parseStringLiteral) ?: fallbackId.orEmpty()).trim()
        if (id.isEmpty() || !ModuleLimits.isValidModuleId(id)) {
            return ModuleParseResult.Error("Invalid or missing plugin ID")
        }

        val name = (fields["NAME"]?.let(::parseStringLiteral) ?: id).trim()
            .ifEmpty { id }
            .take(ModuleLimits.MAX_NAME_LENGTH)
        val version = (fields["VERSION"]?.let(::parseStringLiteral) ?: ModuleLimits.DEFAULT_VERSION)
            .trim()
            .ifEmpty { ModuleLimits.DEFAULT_VERSION }
            .take(ModuleLimits.MAX_VERSION_LENGTH)
        val author = (fields["AUTHOR"]?.let(::parseStringLiteral) ?: "").trim()
            .take(ModuleLimits.MAX_AUTHOR_LENGTH)
        val description = (fields["DESCRIPTION"]?.let(::parseStringLiteral) ?: "").trim()
            .take(ModuleLimits.MAX_DESCRIPTION_LENGTH)

        val enabled = when (val raw = fields["ENABLED"]?.trim()) {
            null -> ModuleLimits.DEFAULT_ENABLED
            "True", "true" -> true
            "False", "false" -> false
            else -> return ModuleParseResult.Error("Invalid ENABLED boolean: $raw")
        }

        val apps = parseListLiteral(fields["APPS"])?.let { raw ->
            if (raw.any { !ModuleLimits.isValidPackageName(it) }) {
                return ModuleParseResult.Error("Invalid APPS list")
            }
            raw.toSet()
        } ?: if (fields.containsKey("APPS")) {
            return ModuleParseResult.Error("Invalid APPS list")
        } else {
            emptySet()
        }

        val triggers = parseListLiteral(fields["TRIGGERS"])?.let { raw ->
            if (raw.any { !ModuleLimits.isValidTriggerPrefix(it) }) {
                return ModuleParseResult.Error("Invalid TRIGGERS list")
            }
            raw.distinct().take(ModuleLimits.MAX_TRIGGERS)
        } ?: if (fields.containsKey("TRIGGERS")) {
            return ModuleParseResult.Error("Invalid TRIGGERS list")
        } else {
            emptyList()
        }

        val commands = parseListLiteral(fields["COMMANDS"])?.let { raw ->
            if (raw.any { !ModuleLimits.isValidCommandName(it) }) {
                return ModuleParseResult.Error("Invalid COMMANDS list")
            }
            raw.distinct().take(ModuleLimits.MAX_COMMANDS)
        } ?: if (fields.containsKey("COMMANDS")) {
            return ModuleParseResult.Error("Invalid COMMANDS list")
        } else {
            emptyList()
        }

        val reqs = parseListLiteral(fields["REQS"])
            ?.filter { it.isNotBlank() }
            ?.distinct()
            ?.take(ModuleLimits.MAX_COMMANDS)
            ?: emptyList()

        val env = parseListLiteral(fields["ENV"])
            ?.filter { ModuleLimits.isValidEnvKey(it) }
            ?.distinct()
            ?.take(ModuleLimits.MAX_ENV_KEYS)
            ?: emptyList()

        val shareMime = parseListLiteral(fields["SHARE_MIME"])
            ?.filter { "/" in it && it.length <= 80 }
            ?.distinct()
            ?.take(16)
            ?: emptyList()

        return ModuleParseResult.Success(
            ModuleConfig(
                id = id,
                name = name,
                version = version,
                author = author,
                description = description,
                enabled = enabled,
                apps = apps,
                triggers = triggers,
                commands = commands,
                reqs = reqs,
                env = env,
                shareMime = shareMime
            )
        )
    }

    private fun readStringList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val out = ArrayList<String>(arr.length())
        for (i in 0 until arr.length()) {
            val s = arr.optString(i, "").trim()
            if (s.isNotEmpty()) out.add(s)
        }
        return out
    }

    private fun parseStringLiteral(raw: String): String? {
        val trimmed = stripTrailingComment(raw).trim()
        if (trimmed.length < 2) return null
        val q = trimmed.first()
        if ((q != '"' && q != '\'') || trimmed.last() != q) return null
        return trimmed.substring(1, trimmed.length - 1)
    }

    private fun parseListLiteral(raw: String?): List<String>? {
        if (raw == null) return null
        val trimmed = stripTrailingComment(raw).trim()
        if (!trimmed.startsWith("[") || !trimmed.endsWith("]")) return null
        val inner = trimmed.substring(1, trimmed.length - 1).trim()
        if (inner.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        for (part in inner.split(',')) {
            val item = part.trim()
            if (item.isEmpty()) continue
            val unquoted = parseStringLiteral(item) ?: return null
            if (unquoted.isNotBlank()) out.add(unquoted.trim())
        }
        return out
    }

    private fun stripTrailingComment(raw: String): String {
        var inQuote: Char? = null
        var escaped = false
        for (idx in raw.indices) {
            val ch = raw[idx]
            if (escaped) {
                escaped = false
                continue
            }
            if (ch == '\\' && inQuote != null) {
                escaped = true
                continue
            }
            if (ch == '"' || ch == '\'') {
                if (inQuote == null) inQuote = ch else if (inQuote == ch) inQuote = null
                continue
            }
            if (ch == '#' && inQuote == null) {
                return raw.substring(0, idx)
            }
        }
        return raw
    }
}
