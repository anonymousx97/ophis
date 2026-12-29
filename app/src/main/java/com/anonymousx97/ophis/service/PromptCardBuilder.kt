package com.anonymousx97.ophis.service

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.text.InputType
import android.text.TextUtils
import android.text.method.ScrollingMovementMethod
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Builds the approved monochrome SwiftSlate **Unified Box** prompt card with ergonomic
 * top-down `Reject -> Insert -> Send` stacked 48dp buttons. Reused identically by both
 * [com.anonymousx97.ophis.service.ime.Dialog] and [PromptOverlay].
 */
internal object PromptCardBuilder {

    data class BuiltCard(val root: LinearLayout, val editText: EditText?)

    fun build(
        context: Context,
        spec: PromptStyle.PromptSpec,
        overlayMode: Boolean,
        allowInlineEdit: Boolean,
        maxBodyHeightCapPx: Int? = null,
        onChoice: (String) -> Unit
    ): BuiltCard {
        val pal = PromptStyle.palette(context)
        val dark = PromptStyle.isDarkMode(context)
        fun dp(v: Int): Int = context.dp(v)

        val strokePx = PromptStyle.dpPx(context, PromptStyle.BORDER_WIDTH_DP)
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                dp(PromptStyle.CARD_PAD_H_DP),
                dp(PromptStyle.CARD_PAD_V_DP),
                dp(PromptStyle.CARD_PAD_H_DP),
                dp(PromptStyle.CARD_PAD_V_DP)
            )
            background = PromptStyle.roundedRect(
                fill = if (overlayMode) pal.overlayCardBg else pal.cardBg,
                radiusPx = dp(PromptStyle.CARD_RADIUS_DP).toFloat(),
                strokePx = strokePx,
                strokeColor = pal.outline
            )
            elevation = dp(if (overlayMode) 6 else 3).toFloat()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val shadowColor = if (dark) 0xAA000000.toInt() else 0x26000000
                outlineAmbientShadowColor = shadowColor
                outlineSpotShadowColor = shadowColor
            }
            PromptStyle.disableForceDarkIfSupported(this)
        }

        val hasHeader = spec.title.isNotEmpty() || spec.subtitle != null
        val hasQuote = spec.details != null
        val showEdit = allowInlineEdit && spec.editable
        val hasBody = showEdit || spec.body.isNotEmpty()
        var editView: EditText? = null

        if (hasHeader || hasQuote || hasBody) {
            val boxRadius = dp(PromptStyle.BOX_RADIUS_DP).toFloat()
            val unified = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = PromptStyle.roundedRect(
                    fill = pal.surface,
                    radiusPx = boxRadius,
                    strokePx = 0,
                    strokeColor = Color.TRANSPARENT
                )
                // Draw border on foreground so inner header/quote strips & dividers never paint over it.
                foreground = PromptStyle.roundedRect(
                    fill = Color.TRANSPARENT,
                    radiusPx = boxRadius,
                    strokePx = strokePx,
                    strokeColor = pal.outline
                )
                outlineProvider = ViewOutlineProvider.BACKGROUND
                clipToOutline = true
                PromptStyle.disableForceDarkIfSupported(this)
            }

            if (hasHeader) {
                unified.addView(buildHeaderRow(context, spec.title, spec.subtitle, pal))
                if (hasQuote || hasBody) unified.addView(divider(context, pal))
            }

            if (hasQuote) {
                unified.addView(buildQuoteStrip(context, spec.details.orEmpty(), pal))
                if (hasBody) unified.addView(divider(context, pal))
            }

            if (hasBody) {
                if (showEdit) {
                    val et = EditText(context).apply {
                        setText(spec.body)
                        setSelection(text?.length ?: 0)
                        setTextColor(pal.onSurface)
                        setHintTextColor(pal.onSurfaceVariant)
                        textSize = 15f
                        setLineSpacing(0f, 1.18f)
                        inputType = InputType.TYPE_CLASS_TEXT or
                            InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                            InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                        gravity = Gravity.TOP or Gravity.START
                        minLines = 1
                        maxLines = 5
                        isVerticalScrollBarEnabled = true
                        movementMethod = ScrollingMovementMethod.getInstance()
                        background = null
                        setPadding(
                            dp(PromptStyle.BODY_PAD_H_DP),
                            dp(PromptStyle.BODY_PAD_V_DP),
                            dp(PromptStyle.BODY_PAD_H_DP),
                            dp(PromptStyle.BODY_PAD_V_DP)
                        )
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            textCursorDrawable?.setTint(pal.onSurface)
                        }
                    }
                    editView = et
                    unified.addView(et, matchWrap())
                } else {
                    val tv = TextView(context).apply {
                        text = spec.body
                        textSize = 15f
                        setTextColor(pal.onSurface)
                        setLineSpacing(0f, 1.18f)
                        gravity = Gravity.START
                        setPadding(
                            dp(PromptStyle.BODY_PAD_H_DP),
                            dp(PromptStyle.BODY_PAD_V_DP),
                            dp(PromptStyle.BODY_PAD_H_DP),
                            dp(PromptStyle.BODY_PAD_V_DP)
                        )
                    }
                    val scroll = ScrollView(context).apply {
                        isVerticalScrollBarEnabled = true
                        addView(tv)
                        post {
                            val screenCap = (context.resources.displayMetrics.heightPixels * 0.35f).toInt()
                            val defaultCap = minOf(dp(PromptStyle.MAX_BODY_HEIGHT_DP), screenCap.coerceAtLeast(dp(72)))
                            val maxH = maxBodyHeightCapPx?.coerceIn(dp(48), defaultCap) ?: defaultCap
                            if (height > maxH) {
                                layoutParams = (layoutParams as LinearLayout.LayoutParams).apply { height = maxH }
                            }
                        }
                    }
                    unified.addView(scroll, matchWrap())
                }
            }

            // Leave 1dp inset so inner dividers never paint over the outer stroke.
            card.addView(unified, matchWrap())
        }

        val orderedButtons = PromptStyle.orderButtonsTopDown(spec.buttons)
        val actions = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        val btnH = dp(PromptStyle.BTN_HEIGHT_DP)
        val btnGap = dp(PromptStyle.BTN_GAP_DP)
        for ((idx, btn) in orderedButtons.withIndex()) {
            actions.addView(
                buildButton(context, btn, pal) { onChoice(btn.id) },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, btnH).apply {
                    if (idx > 0) topMargin = btnGap
                }
            )
        }
        card.addView(
            actions,
            matchWrap().apply {
                if (hasHeader || hasQuote || hasBody) topMargin = dp(PromptStyle.SECTION_GAP_DP)
            }
        )

        return BuiltCard(root = card, editText = editView)
    }

    private fun buildHeaderRow(
        context: Context,
        title: String,
        subtitle: String?,
        pal: PromptStyle.Palette
    ): View {
        fun dp(v: Int): Int = context.dp(v)
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(pal.headerBg)
            setPadding(
                dp(PromptStyle.HEAD_PAD_H_DP),
                dp(PromptStyle.HEAD_PAD_V_DP),
                dp(PromptStyle.HEAD_PAD_H_DP),
                dp(PromptStyle.HEAD_PAD_V_DP)
            )
            addView(
                TextView(context).apply {
                    text = title
                    textSize = 11.5f
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setTextColor(pal.onSurface)
                    includeFontPadding = false
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                },
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
            if (subtitle != null) {
                addView(
                    TextView(context).apply {
                        text = subtitle
                        textSize = 11.5f
                        setTextColor(pal.onSurfaceVariant)
                        includeFontPadding = false
                        gravity = Gravity.END
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    },
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = dp(8)
                    }
                )
            }
        }
    }

    private fun buildQuoteStrip(
        context: Context,
        details: String,
        pal: PromptStyle.Palette
    ): View {
        fun dp(v: Int): Int = context.dp(v)
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(pal.surfaceVariant)
            setPadding(
                dp(PromptStyle.QUOTE_PAD_H_DP),
                dp(PromptStyle.QUOTE_PAD_V_DP),
                dp(PromptStyle.QUOTE_PAD_H_DP),
                dp(PromptStyle.QUOTE_PAD_V_DP)
            )
            addView(
                View(context).apply {
                    background = PromptStyle.roundedRect(pal.onSurfaceVariant, dp(2).toFloat(), 0, Color.TRANSPARENT)
                },
                LinearLayout.LayoutParams(dp(PromptStyle.QUOTE_BAR_W_DP), LinearLayout.LayoutParams.MATCH_PARENT).apply {
                    marginEnd = dp(PromptStyle.QUOTE_GAP_DP)
                }
            )
            addView(
                TextView(context).apply {
                    text = details
                    textSize = 12f
                    setLineSpacing(0f, 1.15f)
                    setTextColor(pal.onSurfaceVariant)
                    includeFontPadding = false
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
        }
    }

    private fun buildButton(
        context: Context,
        btn: PromptStyle.BtnSpec,
        pal: PromptStyle.Palette,
        onClick: () -> Unit
    ): View {
        fun dp(v: Int): Int = context.dp(v)
        val isReject = PromptStyle.isRejectButton(btn)
        val (bg, border, fg, bold) = when {
            btn.primary -> Quad(pal.primary, pal.primary, pal.onPrimary, true)
            isReject -> Quad(pal.rejectBg, pal.outline, pal.secondary, false)
            else -> Quad(pal.surfaceVariant, pal.insertOutline, pal.onSurface, true)
        }
        val radius = dp(PromptStyle.BTN_RADIUS_DP).toFloat()
        val strokePx = PromptStyle.dpPx(context, PromptStyle.BORDER_WIDTH_DP)
        val base = PromptStyle.roundedRect(bg, radius, strokePx, border)
        val mask = PromptStyle.roundedRect(Color.WHITE, radius, 0, Color.TRANSPARENT)
        return TextView(context).apply {
            text = btn.label
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", if (bold) Typeface.BOLD else Typeface.NORMAL)
            setTextColor(fg)
            includeFontPadding = false
            gravity = Gravity.CENTER
            background = RippleDrawable(ColorStateList.valueOf(pal.ripple), base, mask)
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
    }

    private fun divider(context: Context, pal: PromptStyle.Palette): View =
        View(context).apply { setBackgroundColor(pal.outline) }.also {
            it.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                PromptStyle.dpPx(context, PromptStyle.BORDER_WIDTH_DP)
            )
        }

    private fun matchWrap(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )

    private data class Quad(val bg: Int, val border: Int, val fg: Int, val bold: Boolean)
}
