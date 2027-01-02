package com.anonymousx97.rei.ui.console

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle

internal val LOG_FILTERS = listOf(
    "All", "Errors", "Python", "Bridge", "Event", "Task", "Cmd", "Session", "Adapter", "Modules", "Notif", "Dump"
)

private val ERROR_LINE_REGEX = Regex(
    """(?:\bERROR\b|\bERR:|\bREJECTED\b|\bTraceback\b|\bFAIL(?:ED)?\b|\bdenied\b|\bexc=|\berrors=[1-9]\d*|\bmissing bundled\b|\berror\b(?!\.py\b|=0\b)|\w+Error:)""",
    RegexOption.IGNORE_CASE
)

private val LOG_BADGE_REGEX = Regex(
    """\[(bundled|custom|user|diverged|disabled|rejected|fallback|shadowed)]|Trigger \[[^\]]+](?: \.\.\. \[[^\]]+])?:|\b(builtins|user):"""
)

internal fun isErrorLogLine(line: String): Boolean = ERROR_LINE_REGEX.containsMatchIn(line)

internal fun AnnotatedString.Builder.appendStyledLogLine(
    line: String,
    isError: Boolean,
    errorColor: Color,
    normalColor: Color,
    primaryColor: Color,
    tertiaryColor: Color,
    mutedColor: Color
) {
    if (isError) {
        withStyle(SpanStyle(color = errorColor)) { append(line) }
        return
    }
    var cursor = 0
    for (match in LOG_BADGE_REGEX.findAll(line)) {
        val start = match.range.first
        val end = match.range.last + 1
        if (start > cursor) {
            withStyle(SpanStyle(color = normalColor)) { append(line.substring(cursor, start)) }
        }
        val token = match.value
        val style = when (match.groupValues[1]) {
            "rejected" -> SpanStyle(color = errorColor, fontWeight = FontWeight.Bold)
            "diverged", "fallback", "shadowed" -> SpanStyle(color = tertiaryColor, fontWeight = FontWeight.Bold)
            "disabled" -> SpanStyle(color = mutedColor, fontWeight = FontWeight.Bold)
            "bundled", "custom", "user" -> SpanStyle(color = primaryColor, fontWeight = FontWeight.Bold)
            else -> SpanStyle(color = normalColor, fontWeight = FontWeight.Bold)
        }
        withStyle(style) { append(token) }
        cursor = end
    }
    if (cursor < line.length) {
        withStyle(SpanStyle(color = normalColor)) { append(line.substring(cursor)) }
    }
}

internal fun filterLogLines(raw: String, activeFilters: Set<String>): List<String> {
    if (raw.isEmpty()) return emptyList()
    val lines = raw.split('\n').filter { it.isNotEmpty() }
    if (activeFilters.isEmpty()) return lines
    return lines.filter { line ->
        activeFilters.any { filter ->
            if (filter == "Errors") isErrorLogLine(line)
            else line.contains("[$filter]") || line.contains("$filter ") || line.contains("$filter:")
        }
    }
}
