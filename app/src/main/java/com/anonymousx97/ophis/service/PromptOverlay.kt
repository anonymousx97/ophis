package com.anonymousx97.ophis.service

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.anonymousx97.ophis.ui.components.SlateToastTokens
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Generic `TYPE_ACCESSIBILITY_OVERLAY` prompt UI skeleton driven strictly by Python JSON specs.
 *
 * Contains zero app-specific or Send-specific copy/logic.
 * - Uses `TYPE_ACCESSIBILITY_OVERLAY` (never `SYSTEM_ALERT_WINDOW`) with `FLAG_NOT_FOCUSABLE`
 *   so buttons are touchable without stealing focus from the active composer.
 * - Always enforces a hard timeout watchdog and cleans up on dismiss / pause / service destroy.
 * - Never logs title, subtitle, body, or details text.
 */
class PromptOverlay(private val context: Context, private val handler: Handler) {

    @Volatile
    private var activeView: View? = null

    @Volatile
    private var activeLatch: CountDownLatch? = null

    @Volatile
    private var activeResult: AtomicReference<String?>? = null

    @Volatile
    private var watchdogRunnable: Runnable? = null

    @Volatile
    private var dialogToken: Long = 0L

    private fun dp(value: Int): Int = context.dp(value)

    /**
     * Shows the dialog specified by [specJson] and blocks the calling background thread until a
     * button is tapped, dismissed, paused, or timed out. Returns the selected button `id`, or null.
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
        val cancelable = spec.optBoolean("cancelable", true)
        val timeoutMs = spec.optLong("timeout_ms", DEFAULT_TIMEOUT_MS)
            .coerceIn(MIN_TIMEOUT_MS, MAX_TIMEOUT_MS)

        data class BtnSpec(val id: String, val label: String, val primary: Boolean)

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

            fun finish(choice: String?) {
                if (token != dialogToken) return
                result.compareAndSet(null, choice)
                dismissInternal()
                latch.countDown()
            }

            val cardWidth = (context.resources.displayMetrics.widthPixels * CARD_WIDTH_FRACTION)
                .toInt()
                .coerceAtMost(dp(MAX_CARD_WIDTH_DP))

            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(18), dp(20), dp(14))
                background = GradientDrawable().apply {
                    setColor(CARD_BG_ARGB)
                    cornerRadius = dp(SlateToastTokens.CORNER_RADIUS_DP).toFloat()
                    setStroke(dp(1), CARD_BORDER_ARGB)
                }
                isClickable = true
            }

            if (title.isNotEmpty()) {
                card.addView(TextView(context).apply {
                    text = title
                    setTextColor(Color.WHITE)
                    textSize = 16f
                    typeface = Typeface.DEFAULT_BOLD
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                })
            }

            if (subtitle != null) {
                card.addView(TextView(context).apply {
                    text = subtitle
                    setTextColor(SUBTITLE_ARGB)
                    textSize = 13f
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(4) })
            }

            if (details != null) {
                card.addView(TextView(context).apply {
                    text = details
                    setTextColor(DETAILS_ARGB)
                    textSize = 12f
                    maxLines = 3
                    ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(6) })
            }

            if (body.isNotEmpty()) {
                val bodyView = TextView(context).apply {
                    text = body
                    setTextColor(BODY_ARGB)
                    textSize = 14f
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    background = GradientDrawable().apply {
                        setColor(BODY_BG_ARGB)
                        cornerRadius = dp(10).toFloat()
                    }
                }
                val scroll = ScrollView(context).apply {
                    addView(bodyView)
                }
                card.addView(scroll, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(10)
                    height = LinearLayout.LayoutParams.WRAP_CONTENT
                })
                scroll.post {
                    val maxH = dp(MAX_BODY_HEIGHT_DP)
                    if (scroll.height > maxH) {
                        scroll.layoutParams = (scroll.layoutParams as LinearLayout.LayoutParams).apply {
                            height = maxH
                        }
                    }
                }
            }

            val btnRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
            }
            for ((idx, btnSpec) in buttons.withIndex()) {
                val btn = Button(context, null, android.R.attr.borderlessButtonStyle).apply {
                    text = btnSpec.label
                    isAllCaps = false
                    textSize = 13f
                    setTextColor(if (btnSpec.primary) PRIMARY_BTN_TEXT_ARGB else SECONDARY_BTN_TEXT_ARGB)
                    if (btnSpec.primary) {
                        typeface = Typeface.DEFAULT_BOLD
                    }
                    setPadding(dp(14), dp(8), dp(14), dp(8))
                    minWidth = 0
                    minHeight = 0
                    setOnClickListener { finish(btnSpec.id) }
                }
                btnRow.addView(btn, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (idx > 0) marginStart = dp(6)
                })
            }
            card.addView(btnRow, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) })

            val scrim = FrameLayout(context).apply {
                setBackgroundColor(SCRIM_ARGB)
                if (cancelable) {
                    setOnClickListener { finish(null) }
                }
                addView(card, FrameLayout.LayoutParams(cardWidth, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            }

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.CENTER
                windowAnimations = 0
            }

            try {
                wm.addView(scrim, params)
                activeView = scrim
                activeLatch = latch
                activeResult = result
                val watchdog = Runnable { finish(null) }
                watchdogRunnable = watchdog
                handler.postDelayed(watchdog, timeoutMs)
            } catch (_: Exception) {
                activeView = null
                activeLatch = null
                activeResult = null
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
                view.visibility = View.GONE
                val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
                wm?.removeView(view)
            } catch (_: Exception) {
            }
        }
        activeView = null
        activeLatch = null
        activeResult = null
    }

    private fun JSONObject.optNonBlank(key: String, maxChars: Int): String? {
        if (!has(key) || isNull(key)) return null
        return optString(key, "").takeIf { it.isNotBlank() }?.take(maxChars)
    }

    companion object {
        private const val SCRIM_ARGB = 0x77000000
        private const val CARD_BG_ARGB = 0xF51E222A.toInt()
        private const val CARD_BORDER_ARGB = 0x33FFFFFF
        private const val BODY_BG_ARGB = 0x22FFFFFF
        private const val SUBTITLE_ARGB = 0xCCFFFFFF.toInt()
        private const val DETAILS_ARGB = 0x99FFFFFF.toInt()
        private const val BODY_ARGB = 0xEEFFFFFF.toInt()
        private const val PRIMARY_BTN_TEXT_ARGB = 0xFF8AB4F8.toInt()
        private const val SECONDARY_BTN_TEXT_ARGB = 0xCCFFFFFF.toInt()
        private const val CARD_WIDTH_FRACTION = 0.88f
        private const val MAX_CARD_WIDTH_DP = 420
        private const val MAX_BODY_HEIGHT_DP = 220
        private const val MAX_BUTTONS = 3
        private const val MAX_TITLE_CHARS = 120
        private const val MAX_SUBTITLE_CHARS = 140
        private const val MAX_DETAILS_CHARS = 240
        private const val MAX_BODY_CHARS = 2000
        private const val MAX_BUTTON_LABEL_CHARS = 32
        private const val DEFAULT_TIMEOUT_MS = 30_000L
        private const val MIN_TIMEOUT_MS = 1_000L
        private const val MAX_TIMEOUT_MS = 120_000L
    }
}
