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
 * Minimal frosted-glass `TYPE_ACCESSIBILITY_OVERLAY` prompt card anchored centered at the bottom
 * (above the input box), styled with Ophis's monochrome AMOLED dark/light theme (`Theme.kt`).
 *
 * - Uses API 31+ `FLAG_BLUR_BEHIND` + `blurBehindRadius` when available.
 * - Rounded-rectangle buttons with faint tinted fills (green primary, red reject, neutral other).
 * - Non-editable prompts stay `FLAG_NOT_FOCUSABLE`; editable prompts (`"editable": true`) allow
 *   inline editing with `SOFT_INPUT_ADJUST_RESIZE` and return `{"choice":"<id>","text":"<edited>"}`.
 * - Enforces a hard timeout watchdog and never logs title, subtitle, body, or details text.
 */
class PromptOverlay(private val context: Context, private val handler: Handler) {

    private data class Palette(
        val cardBg: Int,
        val cardBorder: Int,
        val fieldBg: Int,
        val fieldBorder: Int,
        val title: Int,
        val subtitle: Int,
        val body: Int,
        val primaryBg: Int,
        val primaryBorder: Int,
        val primaryText: Int,
        val dangerBg: Int,
        val dangerBorder: Int,
        val dangerText: Int,
        val neutralBg: Int,
        val neutralBorder: Int,
        val neutralText: Int,
        val ripple: Int
    )

    private data class BtnSpec(val id: String, val label: String, val primary: Boolean)

    @Volatile private var activeView: View? = null
    @Volatile private var activeLatch: CountDownLatch? = null
    @Volatile private var watchdogRunnable: Runnable? = null
    @Volatile private var dialogToken: Long = 0L
    @Volatile private var nextAnchorBounds: SnapshotBounds? = null

    /** Supplies the screen-space bounds of the target input box for the next [showDialog] call. */
    internal fun setNextAnchor(bounds: SnapshotBounds?) {
        nextAnchorBounds = bounds
    }

    private fun dp(value: Int): Int = context.dp(value)

    private fun currentPalette(): Palette {
        val night = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        return if (night) {
            Palette(
                cardBg = 0xD9161618.toInt(),
                cardBorder = 0x33FFFFFF,
                fieldBg = 0x800D0D0D.toInt(),
                fieldBorder = 0x24FFFFFF,
                title = 0xFFE0E2E6.toInt(),
                subtitle = 0xFF9A9AA0.toInt(),
                body = 0xFFE0E2E6.toInt(),
                primaryBg = 0x2630D158,
                primaryBorder = 0x5530D158,
                primaryText = 0xFF5CE07B.toInt(),
                dangerBg = 0x26FF453A,
                dangerBorder = 0x55FF453A,
                dangerText = 0xFFFF6961.toInt(),
                neutralBg = 0x1AFFFFFF,
                neutralBorder = 0x29FFFFFF,
                neutralText = 0xFFD0D2D6.toInt(),
                ripple = 0x24FFFFFF
            )
        } else {
            Palette(
                cardBg = 0xE6F6F6F8.toInt(),
                cardBorder = 0x24000000,
                fieldBg = 0xB3FFFFFF.toInt(),
                fieldBorder = 0x1F000000,
                title = 0xFF1A1A1E.toInt(),
                subtitle = 0xFF6E6E73.toInt(),
                body = 0xFF1A1A1E.toInt(),
                primaryBg = 0x1E34C759,
                primaryBorder = 0x4D34C759,
                primaryText = 0xFF1B7F37.toInt(),
                dangerBg = 0x1AFF3B30,
                dangerBorder = 0x4DFF3B30,
                dangerText = 0xFFB3261E.toInt(),
                neutralBg = 0x12000000,
                neutralBorder = 0x1F000000,
                neutralText = 0xFF3A3A3F.toInt(),
                ripple = 0x1A000000
            )
        }
    }

    /**
     * Shows the floating prompt card specified by [specJson] and blocks the calling background
     * thread until a chip is tapped, dismissed, paused, or timed out.
     */
    fun showDialog(specJson: String, isPaused: () -> Boolean = { false }): String? {
        if (Looper.myLooper() == Looper.getMainLooper()) return null
        if (isPaused()) return null

        val spec = try { JSONObject(specJson) } catch (_: Exception) { return null }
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
            for (i in 0 until arr.length().coerceAtMost(MAX_BUTTONS)) {
                val b = arr.optJSONObject(i) ?: continue
                val id = b.optString("id", "").trim()
                val label = b.optString("label", "").trim().take(MAX_BUTTON_LABEL_CHARS)
                if (id.isNotEmpty() && label.isNotEmpty()) {
                    buttons.add(BtnSpec(id, label, b.optBoolean("primary", false)))
                }
            }
        }
        if (buttons.isEmpty()) buttons.add(BtnSpec("ok", "OK", true))

        val anchor = nextAnchorBounds
        nextAnchorBounds = null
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

            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = roundedRect(pal.cardBg, dp(16).toFloat(), dp(1), pal.cardBorder)
                elevation = dp(10).toFloat()
            }

            if (title.isNotEmpty() || subtitle != null) {
                val header = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                if (title.isNotEmpty()) {
                    header.addView(buildBadge(title, pal, strong = true), LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ))
                }
                if (subtitle != null) {
                    header.addView(TextView(context).apply {
                        text = "→"
                        setTextColor(pal.subtitle)
                        textSize = 12f
                        setPadding(dp(6), 0, dp(6), 0)
                    })
                    header.addView(buildBadge(subtitle, pal, strong = false), LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ))
                }
                card.addView(header)
                card.addView(View(context).apply {
                    setBackgroundColor(pal.fieldBorder)
                }, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(1)
                ).apply { topMargin = dp(9) })
            }

            if (details != null) {
                val quoteBox = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = roundedRect(pal.fieldBg, dp(8).toFloat(), dp(1), pal.fieldBorder)
                    setPadding(dp(8), dp(5), dp(10), dp(5))
                    addView(View(context).apply {
                        background = roundedRect(pal.subtitle, dp(2).toFloat(), 0, Color.TRANSPARENT)
                    }, LinearLayout.LayoutParams(dp(2), LinearLayout.LayoutParams.MATCH_PARENT).apply {
                        marginEnd = dp(8)
                    })
                    addView(TextView(context).apply {
                        text = details
                        setTextColor(pal.subtitle)
                        textSize = 11.5f
                        maxLines = 2
                        ellipsize = TextUtils.TruncateAt.END
                    }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                }
                card.addView(quoteBox, topMarginParams(dp(8)))
            }

            if (editable || body.isNotEmpty()) {
                val contentView = if (editable) {
                    EditText(context).apply {
                        setText(body)
                        setSelection(text?.length ?: 0)
                        setTextColor(pal.body)
                        setHintTextColor(pal.subtitle)
                        textSize = 13.5f
                        inputType = InputType.TYPE_CLASS_TEXT or
                            InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                            InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                        gravity = Gravity.TOP or Gravity.START
                        minLines = 1
                        maxLines = 4
                        isVerticalScrollBarEnabled = true
                        movementMethod = ScrollingMovementMethod.getInstance()
                        background = roundedRect(pal.fieldBg, dp(10).toFloat(), dp(1), pal.fieldBorder)
                        setPadding(dp(10), dp(8), dp(10), dp(8))
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            textCursorDrawable?.setTint(pal.body)
                        }
                        editView = this
                    }
                } else {
                    val tv = TextView(context).apply {
                        text = body
                        setTextColor(pal.body)
                        textSize = 13.5f
                        gravity = Gravity.START
                        setPadding(dp(10), dp(8), dp(10), dp(8))
                    }
                    ScrollView(context).apply {
                        background = roundedRect(pal.fieldBg, dp(10).toFloat(), dp(1), pal.fieldBorder)
                        addView(tv)
                        post {
                            val maxH = dp(MAX_BODY_HEIGHT_DP)
                            if (height > maxH) {
                                layoutParams = (layoutParams as LinearLayout.LayoutParams).apply { height = maxH }
                            }
                        }
                    }
                }
                card.addView(contentView, topMarginParams(dp(8)))
            }

            val chipRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
            }
            for ((idx, btnSpec) in buttons.withIndex()) {
                chipRow.addView(buildChip(btnSpec, pal) { finish(btnSpec.id) }, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { if (idx > 0) marginStart = dp(8) })
            }
            card.addView(chipRow, topMarginParams(dp(10)))

            val dm = context.resources.displayMetrics
            val screenW = dm.widthPixels
            val screenH = dm.heightPixels
            val sideMargin = dp(SIDE_MARGIN_DP)
            val gap = dp(ANCHOR_GAP_DP)
            val cardW = if (anchor != null && anchor.right > anchor.left) {
                (anchor.right - anchor.left).coerceIn(dp(MIN_CARD_WIDTH_DP), dp(MAX_CARD_WIDTH_DP))
                    .coerceAtMost((screenW - sideMargin * 2).coerceAtLeast(dp(220)))
            } else {
                (screenW - sideMargin * 2).coerceAtLeast(dp(220)).coerceAtMost(dp(MAX_CARD_WIDTH_DP))
            }

            val container = object : FrameLayout(context) {
                override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                    if (cancelable && event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                        finish(null)
                        return true
                    }
                    return super.dispatchKeyEvent(event)
                }
            }.apply {
                addView(card, FrameLayout.LayoutParams(cardW, FrameLayout.LayoutParams.WRAP_CONTENT))
            }

            var baseFlags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                if (editable) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                baseFlags = baseFlags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            }

            fun computeX(): Int {
                val rawX = if (anchor != null && anchor.right > anchor.left) {
                    (anchor.left + anchor.right - cardW) / 2
                } else {
                    (screenW - cardW) / 2
                }
                return rawX.coerceIn(sideMargin, (screenW - sideMargin - cardW).coerceAtLeast(sideMargin))
            }

            val params = WindowManager.LayoutParams(
                cardW,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                baseFlags,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = computeX()
                y = (screenH - dp(BOTTOM_OFFSET_DP) - dp(140)).coerceAtLeast(dp(SAFE_TOP_FALLBACK_DP))
                windowAnimations = 0
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    blurBehindRadius = dp(BLUR_RADIUS_DP)
                }
                if (editable) {
                    @Suppress("DEPRECATION")
                    softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                }
            }

            var lastSafeTop = dp(SAFE_TOP_FALLBACK_DP)
            var lastBottomInset = 0

            fun reposition() {
                if (activeView !== container) return
                val cardH = card.height.takeIf { it > 0 } ?: return
                val safeTop = lastSafeTop + dp(8)
                val safeBottom = (screenH - lastBottomInset - gap).coerceAtLeast(safeTop + cardH)
                val targetY = if (anchor != null && anchor.bottom > anchor.top) {
                    when {
                        anchor.top - gap - cardH >= safeTop -> anchor.top - gap - cardH
                        anchor.bottom + gap + cardH <= safeBottom -> anchor.bottom + gap
                        else -> safeBottom - cardH
                    }
                } else {
                    safeBottom - cardH - dp(UNANCHORED_BOTTOM_GAP_DP)
                }
                val clampedX = computeX()
                val clampedY = targetY.coerceIn(safeTop, (safeBottom - cardH).coerceAtLeast(safeTop))
                if (params.x != clampedX || params.y != clampedY) {
                    params.x = clampedX
                    params.y = clampedY
                    try {
                        wm.updateViewLayout(container, params)
                    } catch (_: Exception) {
                    }
                }
            }

            container.setOnApplyWindowInsetsListener { _, insets ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val sys = insets.getInsets(
                        android.view.WindowInsets.Type.systemBars() or
                            android.view.WindowInsets.Type.displayCutout()
                    )
                    val ime = insets.getInsets(android.view.WindowInsets.Type.ime())
                    lastSafeTop = sys.top
                    lastBottomInset = maxOf(sys.bottom, ime.bottom)
                } else {
                    @Suppress("DEPRECATION")
                    lastSafeTop = insets.systemWindowInsetTop
                    @Suppress("DEPRECATION")
                    lastBottomInset = insets.systemWindowInsetBottom
                }
                reposition()
                insets
            }

            card.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
                if ((bottom - top) != (oldBottom - oldTop) || top == 0) {
                    reposition()
                }
            }

            try {
                wm.addView(container, params)
                activeView = container
                activeLatch = latch
                container.post {
                    container.requestApplyInsets()
                    reposition()
                }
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

    private fun buildBadge(label: String, pal: Palette, strong: Boolean): View =
        TextView(context).apply {
            text = label
            textSize = 11.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(if (strong) pal.title else pal.neutralText)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            background = roundedRect(
                if (strong) pal.neutralBg else pal.fieldBg,
                dp(8).toFloat(),
                dp(1),
                pal.neutralBorder
            )
            setPadding(dp(8), dp(3), dp(8), dp(3))
        }

    private fun buildChip(btn: BtnSpec, pal: Palette, onClick: () -> Unit): View {
        val (bg, border, textColor) = when {
            btn.primary -> Triple(pal.primaryBg, pal.primaryBorder, pal.primaryText)
            btn.id.equals("reject", ignoreCase = true) -> Triple(pal.dangerBg, pal.dangerBorder, pal.dangerText)
            else -> Triple(pal.neutralBg, pal.neutralBorder, pal.neutralText)
        }
        val radius = dp(10).toFloat()
        val base = roundedRect(bg, radius, dp(1), border)
        val mask = roundedRect(Color.WHITE, radius, 0, Color.TRANSPARENT)
        return TextView(context).apply {
            text = btn.label
            textSize = 12.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(textColor)
            gravity = Gravity.CENTER
            minHeight = dp(34)
            setPadding(dp(14), dp(7), dp(14), dp(7))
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
        private const val BOTTOM_OFFSET_DP = 76
        private const val UNANCHORED_BOTTOM_GAP_DP = 56
        private const val ANCHOR_GAP_DP = 8
        private const val SAFE_TOP_FALLBACK_DP = 32
        private const val SIDE_MARGIN_DP = 14
        private const val MIN_CARD_WIDTH_DP = 280
        private const val MAX_CARD_WIDTH_DP = 500
        private const val BLUR_RADIUS_DP = 20
        private const val MAX_BODY_HEIGHT_DP = 110
        private const val MAX_BUTTONS = 3
        private const val MAX_TITLE_CHARS = 100
        private const val MAX_SUBTITLE_CHARS = 80
        private const val MAX_DETAILS_CHARS = 180
        private const val MAX_BODY_CHARS = 2000
        private const val MAX_BUTTON_LABEL_CHARS = 24
        private const val DEFAULT_TIMEOUT_MS = 60_000L
        private const val MIN_TIMEOUT_MS = 1_000L
        private const val MAX_TIMEOUT_MS = 120_000L
    }
}
