package com.anonymousx97.ophis.session

import com.anonymousx97.ophis.service.SnapshotBounds
import org.json.JSONObject
import java.security.MessageDigest

internal enum class ContextMatch {
    STRONG,
    AMBIGUOUS,
    MISMATCH
}

internal data class ContextMatchResult(
    val match: ContextMatch,
    val reason: String
)

/**
 * App-agnostic fingerprint of the active screen/chat.
 *
 * Raw visible item/message bodies are never retained here — only short SHA-256 digests so
 * deferred session metadata avoids holding screen history in memory or logs.
 */
internal data class ChatFingerprint(
    val packageName: String,
    val key: String?,
    val kind: String?,
    val subtitle: String?,
    val subtitleIsList: Boolean,
    val hasStructure: Boolean,
    val lastItemsHash: String?,
    val tailItemHashes: List<String>,
    val hasPfp: Boolean = false
) {
    companion object {
        fun generic(packageName: String): ChatFingerprint = ChatFingerprint(
            packageName = packageName,
            key = null,
            kind = null,
            subtitle = null,
            subtitleIsList = false,
            hasStructure = false,
            lastItemsHash = null,
            tailItemHashes = emptyList(),
            hasPfp = false
        )
    }
}

internal data class CapturedContext(
    val fingerprint: ChatFingerprint,
    val replyKey: String? = null,
    val replyMetaJson: String? = null
)

internal data class ChatSnapshotData(
    val context: CapturedContext,
    val regionBounds: SnapshotBounds? = null,
    val inputViewId: String? = null
)

/**
 * Parses the generic JSON payload returned by a Lua app adapter's `extract_context()`.
 * Item strings in `tail_items` are SHA-256-hashed immediately and discarded.
 */
internal object ChatFingerprintParser {
    private const val MAX_KEY_CHARS = 120
    private const val MAX_TAIL_ITEMS = 5
    private const val ITEM_HASH_HEX_CHARS = 8
    private const val COMBINED_HASH_HEX_CHARS = 12

    fun fromAdapterJson(packageName: String, rawJson: String?): ChatSnapshotData {
        val pkg = packageName.trim()
        if (pkg.isEmpty() || rawJson.isNullOrBlank()) {
            return ChatSnapshotData(CapturedContext(ChatFingerprint.generic(pkg)))
        }
        return try {
            val obj = JSONObject(rawJson)
            val structured = obj.optBoolean("structured", false)
            val key = obj.optStringOrNull("key")?.take(MAX_KEY_CHARS)
            val kind = obj.optStringOrNull("kind")?.take(32)
            val subtitle = obj.optStringOrNull("subtitle")?.take(MAX_KEY_CHARS)
            val subtitleIsList = obj.optBoolean("subtitle_is_list", false)
            val inputViewId = obj.optStringOrNull("input_view_id")?.take(160)
            val replyJson = obj.optStringOrNull("reply_json")
            val replyKey = obj.optStringOrNull("reply_key") ?: replyJson

            val tailHashes = ArrayList<String>()
            val tailArr = obj.optJSONArray("tail_items")
            if (tailArr != null) {
                val start = (tailArr.length() - MAX_TAIL_ITEMS).coerceAtLeast(0)
                for (i in start until tailArr.length()) {
                    val item = tailArr.optString(i, "")
                    tailHashes.add(sha256Hex(item, ITEM_HASH_HEX_CHARS))
                }
            }
            val combinedHash = if (tailHashes.isNotEmpty()) {
                sha256Hex(tailHashes.joinToString("|"), COMBINED_HASH_HEX_CHARS)
            } else {
                null
            }

            val regionBounds = obj.optJSONObject("region_bounds")?.let { b ->
                val left = b.optInt("left", 0)
                val top = b.optInt("top", 0)
                val right = b.optInt("right", 0)
                val bottom = b.optInt("bottom", 0)
                if (right > left && bottom > top) SnapshotBounds(left, top, right, bottom) else null
            }

            ChatSnapshotData(
                context = CapturedContext(
                    fingerprint = ChatFingerprint(
                        packageName = pkg,
                        key = key,
                        kind = kind,
                        subtitle = subtitle,
                        subtitleIsList = subtitleIsList,
                        hasStructure = structured,
                        lastItemsHash = combinedHash,
                        tailItemHashes = tailHashes,
                        hasPfp = regionBounds != null
                    ),
                    replyKey = replyKey,
                    replyMetaJson = replyJson
                ),
                regionBounds = regionBounds,
                inputViewId = inputViewId
            )
        } catch (_: Exception) {
            ChatSnapshotData(CapturedContext(ChatFingerprint.generic(pkg)))
        }
    }

    private fun JSONObject.optStringOrNull(name: String): String? {
        if (!has(name) || isNull(name)) return null
        val value = optString(name, "")
        return value.takeIf { it.isNotEmpty() }
    }

    private fun sha256Hex(input: String, maxHexChars: Int): String =
        com.anonymousx97.ophis.session.sha256Hex(input.toByteArray(Charsets.UTF_8), maxHexChars)
}

/** Computes lowercase hex SHA-256 of [bytes], truncated to [maxHexChars]. */
internal fun sha256Hex(bytes: ByteArray, maxHexChars: Int = 64): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
    val hex = CharArray(maxHexChars.coerceAtMost(digest.size * 2))
    val alphabet = "0123456789abcdef"
    var out = 0
    for (b in digest) {
        if (out >= hex.size) break
        val v = b.toInt() and 0xFF
        hex[out++] = alphabet[v ushr 4]
        if (out < hex.size) hex[out++] = alphabet[v and 0x0F]
    }
    return String(hex)
}

internal object ChatFingerprintMatcher {

    /**
     * Compares an origin session context against the current passive snapshot context.
     * Always fails closed (`MISMATCH` or `AMBIGUOUS`) whenever identity cannot be proven.
     */
    fun compare(
        origin: ChatFingerprint,
        current: ChatFingerprint,
        originWindowId: Int = -1,
        currentWindowId: Int = -1,
        originSourceId: String? = null,
        currentSourceId: String? = null
    ): ContextMatch = compareDetailed(
        origin = origin,
        current = current,
        originWindowId = originWindowId,
        currentWindowId = currentWindowId,
        originSourceId = originSourceId,
        currentSourceId = currentSourceId
    ).match

    fun compareDetailed(
        origin: ChatFingerprint,
        current: ChatFingerprint,
        originWindowId: Int = -1,
        currentWindowId: Int = -1,
        originSourceId: String? = null,
        currentSourceId: String? = null
    ): ContextMatchResult {
        if (origin.packageName.isBlank() || origin.packageName != current.packageName) {
            return ContextMatchResult(ContextMatch.MISMATCH, "pkg")
        }

        if (origin.hasStructure) {
            if (!current.hasStructure) return ContextMatchResult(ContextMatch.MISMATCH, "no_struct")
            if (origin.key.isNullOrBlank() || origin.key != current.key) {
                return ContextMatchResult(ContextMatch.MISMATCH, "key")
            }
            return ContextMatchResult(ContextMatch.STRONG, "ok")
        }

        // Generic / unstructured app: require matching windowId (when known) and sourceId.
        if (current.hasStructure) return ContextMatchResult(ContextMatch.MISMATCH, "unexpected_struct")
        if (originWindowId != -1 && currentWindowId != -1 && originWindowId != currentWindowId) {
            return ContextMatchResult(ContextMatch.MISMATCH, "window")
        }
        if (!originSourceId.isNullOrBlank() && !currentSourceId.isNullOrBlank() && originSourceId != currentSourceId) {
            return ContextMatchResult(ContextMatch.MISMATCH, "source")
        }
        if (originSourceId.isNullOrBlank() || currentSourceId.isNullOrBlank()) {
            return ContextMatchResult(ContextMatch.AMBIGUOUS, "source_empty")
        }
        return ContextMatchResult(ContextMatch.STRONG, "ok")
    }

    fun hasSameIdentity(origin: ChatFingerprint, current: ChatFingerprint): Boolean {
        if (origin.packageName.isBlank() || origin.packageName != current.packageName) return false
        if (!origin.hasStructure || !current.hasStructure) return false
        if (origin.key.isNullOrBlank() || origin.key != current.key) return false
        return true
    }
}

internal object SessionTextHelper {
    /**
     * Preserves any existing draft text when inserting a deferred session result:
     * strips a trailing copy of [trigger] if present, and appends `"\n" + output` when non-empty.
     */
    fun resolveDeferredInsertText(currentText: String, trigger: String, output: String): String {
        val base = if (trigger.isNotEmpty() && currentText.endsWith(trigger)) {
            currentText.removeSuffix(trigger)
        } else {
            currentText
        }
        return when {
            base.isEmpty() -> output
            base.endsWith("\n") -> base + output
            else -> "$base\n$output"
        }
    }
}
