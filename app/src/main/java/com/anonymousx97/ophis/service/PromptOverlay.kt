package com.anonymousx97.ophis.service

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.TextUtils
import android.text.method.ScrollingMovementMethod
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Generic `TYPE_ACCESSIBILITY_OVERLAY` Material 3 prompt skeleton driven by Python JSON specs.
 *
 * Matches Ophis's monochrome AMOLED dark / light theme (`ui/theme/Theme.kt`) and standard Android
 * dialog spacing/hierarchy while remaining free of app-specific or Send-specific copy.
 * - Uses `TYPE_ACCESSIBILITY_OVERLAY` (never `SYSTEM_ALERT_WINDOW`).
 * - Non-editable dialogs stay `FLAG_NOT_FOCUSABLE` so they never steal focus from the composer.
 * - Editable dialogs (`"editable": true`) allow typing with `SOFT_INPUT_ADJUST_RESIZE`, handle Back,
 *   hide the IME on dismiss, and return `{"choice":"...","text":"..."}`.
 * - Enforces a hard timeout watchdog and never logs title, subtitle, body, or details text.
 */
class PromptOverlay(private val context: Context, private val handler: Handler) {

    private data class Palette(
        val cardBg: Int,
        val cardBorder: Int,
        val fieldBg: Int,
        val fieldBorder: Int,
        val quoteBg: Int,
        val quoteAccent: Int,
        val title: Int,
        val subtitle: Int,
        val details: Int,
        val body: Int,
        val primaryBg: Int,
        val primaryText: Int,
        val secondaryText: Int,
        val ripple: Int
    )

    private data class BtnSpec(val id: String, val label: String, val primary: Boolean)

    @Volatile
    private var activeView: View? = null

    @Volatile
    private var activeLatch: CountDownLatch? = null

    @Volatile
    private var watchdogRunnable: Runnable? = null

    @Volatile
    private var dialogToken: Long = 0L

    private fun dp(value: Int): Int = context.dp(value)

    private fun currentPalette(): Palette {
        val night = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        return if (night) {
            Palette(
                cardBg = 0xFF161618.toInt(),
                cardBorder = 0xFF2A2A2E.toInt(),
                fieldBg = 0xFF0D0D0D.toInt(),
                fieldBorder = 0xFF2A2A2E.toInt(),
                quoteBg = 0xFF222222.toInt(),
                quoteAccent = 0xFF8A8A90.toInt(),
                title = 0xFFE0E2E6.toInt(),
                subtitle = 0xFF8A8A90.toInt(),
                details = 0xFFB0B3B8.toInt(),
                body = 0xFFE0E2E6.toInt(),
                primaryBg = 0xFFE0E2E6.toInt(),
                primaryText = 0xFF000000.toInt(),
                secondaryText = 0xFFB0B3B8.toInt(),
                ripple = 0x26FFFFFF
            )
        } else {
            Palette(
                cardBg = 0xFFF2F2F4.toInt(),
                cardBorder = 0xFFD5D5DA.toInt(),
                fieldBg = 0xFFFFFFFF.toInt(),
                fieldBorder = 0xFFD5D5DA.toInt(),
                quoteBg = 0xFFE8E8EA.toInt(),
                quoteAccent = 0xFF6E6E73.toInt(),
                title = 0xFF1A1A1E.toInt(),
                subtitle = 0xFF6E6E73.toInt(),
                details = 0xFF4A4A4F.toInt(),
                body = 0xFF1A1A1E.toInt(),
                primaryBg = 0xFF1A1A1E.toInt(),
                primaryText = 0xFFFCFCFC.toInt(),
                secondaryText = 0xFF4A4A4F.toInt(),
                ripple = 0x1F000000
            )
        }
    }

    /**
     * Shows the dialog specified by [specJson] and blocks the calling background thread until a
     * button is tapped, dismissed, paused, or timed out.
     * - Non-editable: returns selected button `id`, or null.
     * - Editable (`"editable": true`): returns JSON `{"choice":"<id>","text":"<edited>"}`, or null.
     */
    fun showDialog(specJson: String, isPaused: () -> Boolean = { false }): String? {
        if (Looper.myLooper() == Looper.getMainLooper()) return null
        if (isPaused()) return null

        val spec = try {
            JSONObject(specJson)
        } catch (_: Exception) {
            return null
        }

        val title = spec.optString("title", "").take(MAX_TITLE_CHARS)
        val subtitle = spec.optNonBlank("subtitle", MAX_SUBTITLE_CHARS)
        val body = spec.optString("body", "").take(MAX_BODY_CHARS)
        val details = spec.optNonBlank("details", MAX_DETAILS_CHARS)
        val editable = spec.optBoolean("editable", false)
        val cancelable = spec.optBoolean("cancelable", true)
        val timeoutMs = spec.optLong("timeout_ms", DEFAULT_TIMEOUT_MS)
            .coerceIn(MIN_TIMEOUT_MS, MAX_TIMEOUT_MS)

        val buttons = ArrayList<BtnSpec>()
        spec.optJSONArray("buttons")?.let { arr ->
            val count = arr.length().coerceAtMost(MAX_BUTTONS)
            for (i in 0 until count) {
                val b = arr.optJSONObject(i) ?: continue
                val id = b.optString("id", "").trim()
                val label = b.optString("label", "").trim().take(MAX_BUTTON_LABEL_CHARS)
                if (id.isNotEmpty() && label.isNotEmpty()) {
                    buttons.add(BtnSpec(id, label, b.optBoolean("primary", false)))
                }
            }
        }
        if (buttons.isEmpty()) {
            buttons.add(BtnSpec("ok", "OK", true))
        }

        val latch = CountDownLatch(1)
        val result = AtomicReference<String?>(null)
        val token = synchronized(this) { ++dialogToken }

        handler.post {
            if (token != dialogToken) {
                latch.countDown()
                return@post
            }
            dismissInternal()
            if (isPaused()) {
                latch.countDown()
                return@post
            }
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            if (wm == null) {
                latch.countDown()
                return@post
            }

            val pal = currentPalette()
            var editView: EditText? = null

            fun finish(choice: String?) {
                if (token != dialogToken) return
                val payload = when {
                    choice == null -> null
                    editable -> JSONObject()
                        .put("choice", choice)
                        .put("text", editView?.text?.toString().orEmpty().take(MAX_BODY_CHARS))
                        .toString()
                    else -> choice
                }
                result.compareAndSet(null, payload)
                dismissInternal()
                latch.countDown()
            }

            val cardWidth = (context.resources.displayMetrics.widthPixels * CARD_WIDTH_FRACTION)
                .toInt()
                .coerceAtMost(dp(MAX_CARD_WIDTH_DP))

            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(24), dp(22), dp(24), dp(18))
                background = roundedRect(pal.cardBg, dp(CARD_CORNER_DP).toFloat(), dp(1), pal.cardBorder)
                elevation = dp(8).toFloat()
                isClickable = true
                isFocusable = false
            }

            if (title.isNotEmpty()) {
                card.addView(TextView(context).apply {
                    text = title
                    setTextColor(pal.title)
                    textSize = 20f
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                })
            }

            if (subtitle != null) {
                card.addView(TextView(context).apply {
                    text = subtitle
                    setTextColor(pal.subtitle)
                    textSize = 13f
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                }, topMarginParams(dp(4)))
            }

            if (details != null) {
                card.addView(buildQuoteChip(details, pal), topMarginParams(dp(12)))
            }

            if (editable || body.isNotEmpty()) {
                val contentView = if (editable) {
                    EditText(context).apply {
                        setText(body)
                        setSelection(text?.length ?: 0)
                        setTextColor(pal.body)
                        setHintTextColor(pal.subtitle)
                        textSize = 15f
                        inputType = InputType.TYPE_CLASS_TEXT or
                            InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                            InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                        gravity = Gravity.TOP or Gravity.START
                        minLines = 2
                        maxLines = 8
                        isVerticalScrollBarEnabled = true
                        movementMethod = ScrollingMovementMethod.getInstance()
                        background = roundedRect(pal.fieldBg, dp(14).toFloat(), dp(1), pal.fieldBorder)
                        setPadding(dp(14), dp(12), dp(14), dp(12))
                        setLineSpacing(0f, 1.15f)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            textCursorDrawable?.setTint(pal.body)
                        }
                        editView = this
                    }
                } else {
                    val bodyText = TextView(context).apply {
                        text = body
                        setTextColor(pal.body)
                        textSize = 15f
                        setLineSpacing(0f, 1.15f)
                        setPadding(dp(14), dp(12), dp(14), dp(12))
                    }
                    ScrollView(context).apply {
                        background = roundedRect(pal.fieldBg, dp(14).toFloat(), dp(1), pal.fieldBorder)
                        addView(bodyText)
                        post {
                            val maxH = dp(MAX_BODY_HEIGHT_DP)
                            if (height > maxH) {
                                layoutParams = (layoutParams as LinearLayout.LayoutParams).apply { height = maxH }
                            }
                        }
                    }
                }
                card.addView(contentView, topMarginParams(dp(14)))
            }

            val btnRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
            }
            for ((idx, btnSpec) in buttons.withIndex()) {
                val btn = buildDialogButton(btnSpec, pal) { finish(btnSpec.id) }
                btnRow.addView(btn, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (idx > 0) marginStart = dp(8)
                })
            }
            card.addView(btnRow, topMarginParams(dp(18)))

            val scrim = object : FrameLayout(context) {
                override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                    if (cancelable && event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                        finish(null)
                        return true
                    }
                    return super.dispatchKeyEvent(event)
                }
            }.apply {
                setBackgroundColor(SCRIM_ARGB)
                if (cancelable) {
                    setOnClickListener { finish(null) }
                }
                addView(
                    card,
                    FrameLayout.LayoutParams(cardWidth, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
                )
            }

            val baseFlags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                if (editable) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                baseFlags,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.CENTER
                windowAnimations = 0
                if (editable) {
                    @Suppress("DEPRECATION")
                    softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                }
            }

            try {
                wm.addView(scrim, params)
                activeView = scrim
                activeLatch = latch
                val watchdog = Runnable { finish(null) }
                watchdogRunnable = watchdog
                handler.postDelayed(watchdog, timeoutMs)
            } catch (_: Exception) {
                activeView = null
                activeLatch = null
                latch.countDown()
            }
        }

        return try {
            val completed = latch.await(timeoutMs + 1_000L, TimeUnit.MILLISECONDS)
            if (!completed || isPaused()) {
                dismiss()
                null
            } else {
                result.get()
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            dismiss()
            null
        }
    }

    /** Immediately dismisses any active prompt and unblocks its caller with null. */
    fun dismiss() {
        synchronized(this) { dialogToken++ }
        val prevLatch = activeLatch
        if (Looper.myLooper() == Looper.getMainLooper()) {
            dismissInternal()
        } else {
            handler.post { dismissInternal() }
        }
        prevLatch?.countDown()
    }

    private fun dismissInternal() {
        watchdogRunnable?.let { handler.removeCallbacks(it) }
        watchdogRunnable = null
        activeView?.let { view ->
            try {
                val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.hideSoftInputFromWindow(view.windowToken, 0)
            } catch (_: Exception) {
            }
            try {
                view.visibility = View.GONE
                val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
                wm?.removeView(view)
            } catch (_: Exception) {
            }
        }
        activeView = null
        activeLatch = null
    }

    private fun buildQuoteChip(details: String, pal: Palette): View =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedRect(pal.quoteBg, dp(10).toFloat(), 0, Color.TRANSPARENT)
            setPadding(dp(10), dp(8), dp(12), dp(8))
            addView(View(context).apply {
                background = roundedRect(pal.quoteAccent, dp(2).toFloat(), 0, Color.TRANSPARENT)
            }, LinearLayout.LayoutParams(dp(3), LinearLayout.LayoutParams.MATCH_PARENT).apply {
                marginEnd = dp(10)
            })
            addView(TextView(context).apply {
                text = details
                setTextColor(pal.details)
                textSize = 12.5f
                maxLines = 3
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }

    private fun buildDialogButton(btn: BtnSpec, pal: Palette, onClick: () -> Unit): View {
        val radius = dp(999).toFloat()
        val base = if (btn.primary) {
            roundedRect(pal.primaryBg, radius, 0, Color.TRANSPARENT)
        } else {
            roundedRect(Color.TRANSPARENT, radius, 0, Color.TRANSPARENT)
        }
        val mask = roundedRect(Color.WHITE, radius, 0, Color.TRANSPARENT)
        return TextView(context).apply {
            text = btn.label
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(if (btn.primary) pal.primaryText else pal.secondaryText)
            gravity = Gravity.CENTER
            minHeight = dp(40)
            setPadding(dp(if (btn.primary) 20 else 12), dp(8), dp(if (btn.primary) 20 else 12), dp(8))
            background = RippleDrawable(ColorStateList.valueOf(pal.ripple), base, mask)
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
    }

    private fun roundedRect(fill: Int, radiusPx: Float, strokePx: Int, strokeColor: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = radiusPx
            if (strokePx > 0) setStroke(strokePx, strokeColor)
        }

    private fun topMarginParams(marginPx: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = marginPx }

    private fun JSONObject.optNonBlank(key: String, maxChars: Int): String? {
        if (!has(key) || isNull(key)) return null
        return optString(key, "").takeIf { it.isNotBlank() }?.take(maxChars)
    }

    companion object {
        private const val SCRIM_ARGB = 0x88000000.toInt()
        private const val CARD_CORNER_DP = 28
        private const val CARD_WIDTH_FRACTION = 0.90f
        private const val MAX_CARD_WIDTH_DP = 420
        private const val MAX_BODY_HEIGHT_DP = 220
        private const val MAX_BUTTONS = 3
        private const val MAX_TITLE_CHARS = 120
        private const val MAX_SUBTITLE_CHARS = 140
        private const val MAX_DETAILS_CHARS = 240
        private const val MAX_BODY_CHARS = 2000
        private const val MAX_BUTTON_LABEL_CHARS = 32
        private const val DEFAULT_TIMEOUT_MS = 60_000L
        private const val MIN_TIMEOUT_MS = 1_000L
        private const val MAX_TIMEOUT_MS = 120_000L
    }
}
