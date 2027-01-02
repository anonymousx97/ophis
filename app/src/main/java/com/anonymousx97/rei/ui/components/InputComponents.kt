package com.anonymousx97.rei.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

private val CODE_SYMBOLS = listOf(
    "Tab" to "    ",
    ":" to ":",
    "(" to "(",
    ")" to ")",
    "[" to "[",
    "]" to "]",
    "{" to "{",
    "}" to "}",
    "\"" to "\"",
    "'" to "'",
    "=" to "=",
    "#" to "#"
)

/**
 * Shared monospace multi-line editor for script/task dialogs.
 * Owns its own [rememberScrollState] and keeps the active cursor visible when the IME resizes
 * the dialog so tapping inside a scrolled field does not jump back to the top.
 */
@Composable
fun SlateCodeField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: @Composable (() -> Unit)? = null,
    enabled: Boolean = true,
    minHeight: Dp = Dp.Unspecified,
    maxHeight: Dp = 420.dp,
    showSymbolBar: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default
) {
    val rhythm = LocalSlateRhythm.current
    val scrollState = rememberScrollState()
    val density = LocalDensity.current
    val imeBottom = WindowInsets.ime.getBottom(density)
    val verticalPadPx = with(density) { 12.dp.roundToPx() }

    var internalValue by remember { mutableStateOf(TextFieldValue(value)) }
    val currentValue = if (value == internalValue.text) {
        internalValue
    } else {
        internalValue.copy(
            text = value,
            selection = TextRange(
                internalValue.selection.start.coerceIn(0, value.length),
                internalValue.selection.end.coerceIn(0, value.length)
            )
        )
    }

    var isFocused by remember { mutableStateOf(false) }
    var viewportHeightPx by remember { mutableIntStateOf(0) }
    var textLayoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }

    LaunchedEffect(isFocused, imeBottom, viewportHeightPx, currentValue.selection.end, textLayoutResult) {
        if (!isFocused || viewportHeightPx <= 0) return@LaunchedEffect
        val layout = textLayoutResult ?: return@LaunchedEffect
        val safeOffset = currentValue.selection.end.coerceIn(0, layout.layoutInput.text.length)
        val cursorRect = layout.getCursorRect(safeOffset)
        val cursorTop = (cursorRect.top + verticalPadPx).roundToInt()
        val cursorBottom = (cursorRect.bottom + verticalPadPx).roundToInt()
        val visibleTop = scrollState.value
        val visibleBottom = visibleTop + viewportHeightPx
        when {
            cursorTop < visibleTop -> scrollState.scrollTo(cursorTop.coerceIn(0, scrollState.maxValue))
            cursorBottom > visibleBottom ->
                scrollState.scrollTo((cursorBottom - viewportHeightPx).coerceIn(0, scrollState.maxValue))
        }
    }

    fun insertToken(token: String) {
        val text = currentValue.text
        val start = currentValue.selection.start.coerceIn(0, text.length)
        val end = currentValue.selection.end.coerceIn(start, text.length)
        val nextText = text.replaceRange(start, end, token)
        val nextCursor = start + token.length
        internalValue = TextFieldValue(nextText, TextRange(nextCursor))
        onValueChange(nextText)
    }

    val borderColor = if (isFocused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    Column(modifier = modifier.fillMaxWidth()) {
        if (showSymbolBar && enabled) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                for ((label, token) in CODE_SYMBOLS) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.clickable { insertToken(token) }
                    ) {
                        Text(
                            text = label,
                            fontFamily = FontFamily.Monospace,
                            fontSize = rhythm.captionSize,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            }
        }
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = minHeight, max = maxHeight),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLowest,
            border = BorderStroke(if (isFocused) 1.5.dp else 1.dp, borderColor)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .onSizeChanged { viewportHeightPx = it.height }
                    .verticalScroll(scrollState)
                    .padding(horizontal = 14.dp, vertical = 12.dp)
            ) {
                BasicTextField(
                    value = currentValue,
                    onValueChange = { updated ->
                        internalValue = updated
                        if (updated.text != value) {
                            onValueChange(updated.text)
                        }
                    },
                    enabled = enabled,
                    singleLine = false,
                    maxLines = Int.MAX_VALUE,
                    textStyle = LocalTextStyle.current.copy(
                        fontFamily = FontFamily.Monospace,
                        fontSize = rhythm.captionSize,
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = keyboardOptions,
                    keyboardActions = keyboardActions,
                    onTextLayout = { textLayoutResult = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { isFocused = it.isFocused },
                    decorationBox = { innerTextField ->
                        if (currentValue.text.isEmpty() && placeholder != null) {
                            placeholder()
                        }
                        innerTextField()
                    }
                )
            }
        }
    }
}

/**
 * Shared single-line search bar with search icon and clear button.
 */
@Composable
fun SlateSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholderText: String,
    clearContentDescription: String,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surface
) {
    val rhythm = LocalSlateRhythm.current
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .semantics { contentDescription = placeholderText },
        shape = RoundedCornerShape(10.dp),
        color = containerColor
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = LocalTextStyle.current.copy(
                    fontSize = rhythm.emphasisSize,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier.weight(1f),
                decorationBox = { innerTextField ->
                    Box {
                        if (value.isEmpty()) {
                            Text(
                                text = placeholderText,
                                fontSize = rhythm.emphasisSize,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        innerTextField()
                    }
                }
            )
            if (value.isNotEmpty()) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = clearContentDescription,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .size(18.dp)
                        .clickable(interactionSource = null, indication = null) {
                            onValueChange("")
                        }
                )
            }
        }
    }
}
