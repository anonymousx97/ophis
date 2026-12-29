package com.anonymousx97.ophis.service

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.anonymousx97.ophis.R

/**
 * `ScrollView` that clamps its height synchronously during `onMeasure()` so prompt cards
 * never overflow `anchor.top - safeTop` on the first layout pass and always allow smooth
 * vertical scrolling of long message bodies in both IME and overlay hosts.
 */
internal class MaxHeightScrollView(
    context: Context,
    maxHeightPx: Int
) : ScrollView(context) {
    var maxHeightPx: Int = maxHeightPx.coerceAtLeast(1)
        set(value) {
            val next = value.coerceAtLeast(1)
            if (field != next) {
                field = next
                requestLayout()
            }
        }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val mode = MeasureSpec.getMode(heightMeasureSpec)
        val size = MeasureSpec.getSize(heightMeasureSpec)
        val clamped = if (mode == MeasureSpec.UNSPECIFIED) {
            MeasureSpec.makeMeasureSpec(maxHeightPx, MeasureSpec.AT_MOST)
        } else {
            MeasureSpec.makeMeasureSpec(minOf(size, maxHeightPx), MeasureSpec.AT_MOST)
        }
        super.onMeasure(widthMeasureSpec, clamped)
    }
}

/**
 * Builds the monochrome SwiftSlate **Notification-Style Hybrid** prompt card:
 * `22dp` rounded card, monochrome app-icon circle, `trigger · chat` meta row, optional inline
 * quote strip, synchronously capped scrollable body, and a horizontal pill row
 * (`Reject` | `Insert` | solid monochrome `Send`) that wraps text and grows height cleanly.
 * Reused identically by both [com.anonymousx97.ophis.service.ime.Dialog] and [PromptOverlay].
 */
internal object PromptCardBuilder {

    data class BuiltCard(
        val root: LinearLayout,
        val editText: EditText?,
        val bodyScroll: MaxHeightScrollView?
    )

    fun defaultBodyCapPx(context: Context): Int {
        val screenCap = (context.resources.displayMetrics.heightPixels * 0.35f).toInt()
        return minOf(context.dp(PromptStyle.MAX_BODY_HEIGHT_DP), screenCap.coerceAtLeast(context.dp(72)))
    }

    /** Estimates non-body chrome height (padding + meta + optional quote + pill row). */
    fun estimateChromeHeightPx(context: Context, spec: PromptStyle.PromptSpec, stackedButtons: Boolean = false): Int {
        val baseDp = PromptStyle.CARD_PAD_V_DP * 2 + 24 + PromptStyle.SECTION_GAP_DP + PromptStyle.BTN_HEIGHT_DP
        val quoteDp = if (spec.details != null) 42 else 0
        val extraBtnDp = if (stackedButtons) {
            (spec.buttons.size - 1).coerceAtLeast(0) * (PromptStyle.BTN_HEIGHT_DP + PromptStyle.BTN_GAP_DP)
        } else 0
        return context.dp(baseDp + quoteDp + extraBtnDp)
    }

    fun build(
        context: Context,
        spec: PromptStyle.PromptSpec,
        overlayMode: Boolean,
        allowInlineEdit: Boolean,
        maxBodyHeightCapPx: Int? = null,
        stackButtonsVertically: Boolean = false,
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
            elevation = dp(if (overlayMode) 6 else 4).toFloat()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val shadowColor = if (dark) 0xAA000000.toInt() else 0x22000000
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
        var bodyScroll: MaxHeightScrollView? = null

        if (hasHeader || hasQuote || hasBody) {
            val topRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.TOP
            }
            val iconCircle = FrameLayout(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(pal.primary)
                }
                addView(
                    ImageView(context).apply {
                        setImageResource(R.drawable.ic_tile_active)
                        setColorFilter(pal.onPrimary)
                        scaleType = ImageView.ScaleType.FIT_CENTER
                    },
                    FrameLayout.LayoutParams(dp(PromptStyle.ICON_GLYPH_DP), dp(PromptStyle.ICON_GLYPH_DP), Gravity.CENTER)
                )
            }
            val iconSize = dp(PromptStyle.ICON_CIRCLE_DP)
            topRow.addView(
                iconCircle,
                LinearLayout.LayoutParams(iconSize, iconSize).apply { topMargin = dp(2) }
            )

            val contentCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
            }

            if (hasHeader) {
                val metaText = if (spec.subtitle != null) "${spec.title} · ${spec.subtitle}" else spec.title
                val metaView = TextView(context).apply {
                    text = metaText
                    textSize = 11.5f
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    setTextColor(pal.onSurfaceVariant)
                    includeFontPadding = false
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                }
                contentCol.addView(metaView, matchWrap())
            }

            if (hasQuote) {
                contentCol.addView(
                    buildQuoteStrip(context, spec.details.orEmpty(), pal),
                    matchWrap().apply { if (hasHeader) topMargin = dp(5) }
                )
            }

            if (hasBody) {
                val defaultCap = defaultBodyCapPx(context)
                val effCap = maxBodyHeightCapPx?.coerceIn(dp(48), defaultCap) ?: defaultCap
                val scroll = MaxHeightScrollView(context, effCap).apply {
                    isVerticalScrollBarEnabled = true
                    isNestedScrollingEnabled = true
                    overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
                }
                if (showEdit) {
                    val et = EditText(context).apply {
                        setText(spec.body)
                        setSelection(text?.length ?: 0)
                        setTextColor(pal.onSurface)
                        setHintTextColor(pal.onSurfaceVariant)
                        textSize = 14f
                        setLineSpacing(0f, 1.2f)
                        inputType = InputType.TYPE_CLASS_TEXT or
                            InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                            InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                        gravity = Gravity.TOP or Gravity.START
                        minLines = 1
                        background = PromptStyle.roundedRect(
                            fill = pal.surface,
                            radiusPx = dp(PromptStyle.BOX_RADIUS_DP).toFloat(),
                            strokePx = strokePx,
                            strokeColor = pal.outline
                        )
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
                    scroll.addView(
                        et,
                        FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.WRAP_CONTENT
                        )
                    )
                } else {
                    val tv = TextView(context).apply {
                        text = spec.body
                        textSize = 14f
                        setTextColor(pal.onSurface)
                        setLineSpacing(0f, 1.2f)
                        gravity = Gravity.START
                        setPadding(0, dp(2), 0, dp(2))
                    }
                    scroll.addView(
                        tv,
                        FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.WRAP_CONTENT
                        )
                    )
                }
                bodyScroll = scroll
                contentCol.addView(
                    scroll,
                    matchWrap().apply { if (hasHeader || hasQuote) topMargin = dp(5) }
                )
            }

            topRow.addView(
                contentCol,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(11)
                }
            )
            card.addView(topRow, matchWrap())
        }

        val orderedButtons = PromptStyle.orderButtonsTopDown(spec.buttons)
        val btnGap = dp(PromptStyle.BTN_GAP_DP)
        val actions = LinearLayout(context).apply {
            orientation = if (stackButtonsVertically) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        for ((idx, btn) in orderedButtons.withIndex()) {
            val lp = if (stackButtonsVertically) {
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    if (idx > 0) topMargin = btnGap
                }
            } else {
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) marginStart = btnGap
                }
            }
            actions.addView(buildChipButton(context, btn, pal) { onChoice(btn.id) }, lp)
        }
        card.addView(
            actions,
            matchWrap().apply {
                if (hasHeader || hasQuote || hasBody) topMargin = dp(PromptStyle.SECTION_GAP_DP)
            }
        )

        return BuiltCard(root = card, editText = editView, bodyScroll = bodyScroll)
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
            background = PromptStyle.roundedRect(
                fill = pal.surfaceVariant,
                radiusPx = dp(PromptStyle.QUOTE_RADIUS_DP).toFloat(),
                strokePx = 0,
                strokeColor = Color.TRANSPARENT
            )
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

    private fun buildChipButton(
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
            textSize = 13f
            typeface = Typeface.create("sans-serif-medium", if (bold) Typeface.BOLD else Typeface.NORMAL)
            setTextColor(fg)
            includeFontPadding = false
            gravity = Gravity.CENTER
            minHeight = dp(PromptStyle.BTN_HEIGHT_DP)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            background = RippleDrawable(ColorStateList.valueOf(pal.ripple), base, mask)
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
    }

    private fun matchWrap(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )

    private data class Quad(val bg: Int, val border: Int, val fg: Int, val bold: Boolean)
}
