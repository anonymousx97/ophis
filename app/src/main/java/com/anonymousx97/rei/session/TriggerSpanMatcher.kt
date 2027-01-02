package com.anonymousx97.rei.session

internal enum class TriggerMatchMode {
    START,
    EXACT,
    END,
    ANY;

    companion object {
        fun fromRaw(raw: String?): TriggerMatchMode = when (raw?.trim()?.lowercase()) {
            "exact" -> EXACT
            "end" -> END
            "any" -> ANY
            else -> START
        }
    }
}

/**
 * Exact character span of a matched dynamic trigger inside the input field so Kotlin can
 * strip ONLY `[matchStart, matchEnd)` and keep surrounding draft text intact.
 */
internal data class TriggerSpan(
    val trigger: String,
    val matchStart: Int,
    val matchEnd: Int,
    val before: String,
    val after: String,
    val argsText: String,
    val raw: String
)

internal object TriggerSpanMatcher {
    fun match(
        text: String,
        trigger: String,
        mode: TriggerMatchMode,
        suffix: String?
    ): TriggerSpan? {
        if (trigger.isEmpty() || text.isEmpty()) return null
        val closer = suffix?.takeIf { it.isNotEmpty() }
        return when (mode) {
            TriggerMatchMode.EXACT -> {
                if (closer == null) {
                    if (text == trigger) {
                        TriggerSpan(trigger, 0, text.length, "", "", "", text)
                    } else null
                } else {
                    matchFromStart(text, trigger, closer, requireFullEnd = true)
                }
            }
            TriggerMatchMode.START -> {
                if (closer == null) {
                    if (text.startsWith(trigger) && isTriggerBoundary(text, trigger.length)) {
                        // Immediate fire on exact trigger completion (or start with trailing draft).
                        val after = text.substring(trigger.length)
                        TriggerSpan(trigger, 0, trigger.length, "", after, "", trigger)
                    } else null
                } else {
                    matchFromStart(text, trigger, closer, requireFullEnd = false)
                }
            }
            TriggerMatchMode.END -> {
                if (closer == null) {
                    if (text.endsWith(trigger)) {
                        val start = text.length - trigger.length
                        val before = text.substring(0, start)
                        TriggerSpan(trigger, start, text.length, before, "", before, trigger)
                    } else null
                } else {
                    if (!text.endsWith(closer)) return null
                    val start = text.lastIndexOf(trigger)
                    if (start < 0) return null
                    val argsStart = start + trigger.length
                    val endIdx = text.length - closer.length
                    if (endIdx < argsStart) return null
                    if (endIdx > argsStart && !text[argsStart].isWhitespace()) return null
                    val args = text.substring(argsStart, endIdx).removePrefix(" ")
                    TriggerSpan(
                        trigger = trigger,
                        matchStart = start,
                        matchEnd = text.length,
                        before = text.substring(0, start),
                        after = "",
                        argsText = args,
                        raw = text.substring(start, text.length)
                    )
                }
            }
            TriggerMatchMode.ANY -> {
                if (closer == null) {
                    val idx = text.lastIndexOf(trigger)
                    if (idx < 0) return null
                    if (idx > 0 && !text[idx - 1].isWhitespace()) return null
                    val end = idx + trigger.length
                    if (!isTriggerBoundary(text, end)) return null
                    TriggerSpan(
                        trigger = trigger,
                        matchStart = idx,
                        matchEnd = end,
                        before = text.substring(0, idx),
                        after = text.substring(end),
                        argsText = "",
                        raw = trigger
                    )
                } else {
                    var searchFrom = 0
                    var best: TriggerSpan? = null
                    while (searchFrom <= text.length - trigger.length) {
                        val idx = text.indexOf(trigger, startIndex = searchFrom)
                        if (idx < 0) break
                        searchFrom = idx + 1
                        if (idx > 0 && !text[idx - 1].isWhitespace()) continue
                        val argsStart = idx + trigger.length
                        val closeIdx = text.indexOf(closer, startIndex = argsStart)
                        if (closeIdx < 0) continue
                        if (closeIdx > argsStart && !text[argsStart].isWhitespace()) continue
                        val end = closeIdx + closer.length
                        val args = text.substring(argsStart, closeIdx).removePrefix(" ")
                        best = TriggerSpan(
                            trigger = trigger,
                            matchStart = idx,
                            matchEnd = end,
                            before = text.substring(0, idx),
                            after = text.substring(end),
                            argsText = args,
                            raw = text.substring(idx, end)
                        )
                    }
                    best
                }
            }
        }
    }

    private fun matchFromStart(
        text: String,
        trigger: String,
        closer: String,
        requireFullEnd: Boolean
    ): TriggerSpan? {
        if (!text.startsWith(trigger)) return null
        val argsStart = trigger.length
        val closeIdx = if (requireFullEnd) {
            if (!text.endsWith(closer)) return null
            text.length - closer.length
        } else {
            text.indexOf(closer, startIndex = argsStart)
        }
        if (closeIdx < argsStart) return null
        if (closeIdx > argsStart && !text[argsStart].isWhitespace()) return null
        val end = closeIdx + closer.length
        val args = text.substring(argsStart, closeIdx).removePrefix(" ")
        return TriggerSpan(
            trigger = trigger,
            matchStart = 0,
            matchEnd = end,
            before = "",
            after = text.substring(end),
            argsText = args,
            raw = text.substring(0, end)
        )
    }

    private fun isTriggerBoundary(text: String, endIdx: Int): Boolean =
        endIdx >= text.length || text[endIdx].isWhitespace()

    /** Removes `[matchStart, matchEnd)` and collapses a single double-space at the seam. */
    fun stripSpan(before: String, after: String): Pair<String, Int> = when {
        before.isEmpty() && after.startsWith(" ") -> after.substring(1) to 0
        after.isEmpty() -> before to before.length
        before.endsWith(" ") && after.startsWith(" ") -> (before + after.substring(1)) to before.length
        else -> (before + after) to before.length
    }
}

internal object InputSafetyHelper {
    /**
     * Allows automatic `ctx.insert()` / `ctx.send()` only when the input box has no new user
     * text beyond [expectedInputText] (or is empty / showing hint text).
     */
    fun canAutoWriteInput(
        currentText: String,
        expectedInputText: String?,
        showingHint: Boolean
    ): Boolean {
        if (showingHint || currentText.isEmpty()) return true
        return expectedInputText != null && currentText == expectedInputText
    }

    /**
     * Treats placeholder hint text as empty even when an app exposes `hintText` through
     * `node.text` with `isShowingHintText == false` or omits `hintText` while empty.
     */
    fun resolveEffectiveInputText(
        text: String,
        showingHint: Boolean,
        nodeHint: String?,
        knownHint: String? = null
    ): String {
        if (showingHint || text.isEmpty()) return ""
        val normalizedText = normalizeHint(text)
        val normNodeHint = nodeHint?.let(::normalizeHint)
        if (!normNodeHint.isNullOrEmpty() && normalizedText == normNodeHint) return ""
        val normKnownHint = knownHint?.let(::normalizeHint)
        if (!normKnownHint.isNullOrEmpty() && normalizedText == normKnownHint) return ""
        return text
    }

    private fun normalizeHint(value: String): String =
        value.replace('\u00A0', ' ').trim()

    /** Inserts [replacement] at the stripped span seam while preserving surrounding draft text. */
    fun insertAtSpan(before: String, after: String, replacement: String): String {
        val cleanBefore = before
        val cleanAfter = after
        return when {
            cleanBefore.isEmpty() && cleanAfter.isEmpty() -> replacement
            cleanBefore.isEmpty() -> {
                val trimAfter = cleanAfter.removePrefix(" ")
                if (trimAfter.isEmpty()) replacement else "$replacement $trimAfter"
            }
            cleanAfter.isEmpty() -> cleanBefore + replacement
            else -> {
                val left = if (cleanBefore.endsWith(" ")) cleanBefore else "$cleanBefore "
                val right = if (cleanAfter.startsWith(" ")) cleanAfter else " $cleanAfter"
                left + replacement + right
            }
        }
    }
}
