package com.anonymousx97.ophis.service.ime

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.anonymousx97.ophis.service.dp
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Ophis-themed confirmation panel shown inside [com.anonymousx97.ophis.service.MediaImeService]
 * instead of a QWERTY keyboard, built on [ImeCommon].
 *
 * Visual style matches `ui/theme/Theme.kt`, `ui/components/CommonComponents.kt`,
 * `ui/components/SlateRhythm.kt`, and `ui/SettingsScreen.kt` (10dp rounded-rect 44dp buttons,
 * 20dp pill badges, 0.5dp divider, AMOLED dark / clean light palette).
 */
internal object Dialog {

    private const val DEFAULT_TIMEOUT_MS = 60_000L
    private const val MIN_TIMEOUT_MS = 1_000L
    private const val MAX_TIMEOUT_MS = 120_000L
    private const val HIDE_GRACE_MS = 450L

    data class PendingPrompt(
        val specJson: String,
        val previousImeId: String,
        val createdAtMs: Long = SystemClock.elapsedRealtime(),
        val onChoice: (choice: String?) -> Unit
    ) {
        val completed = AtomicBoolean(false)
    }

    private data class BtnSpec(val id: String, val label: String, val primary: Boolean)

    private data class Palette(
        val background: Int,
        val surface: Int,
        val surfaceVariant: Int,
        val fieldBg: Int,
        val outline: Int,
        val onSurface: Int,
        val onSurfaceVariant: Int,
        val primary: Int,
        val onPrimary: Int,
        val errorContainer: Int,
        val errorBorder: Int,
        val onErrorContainer: Int,
        val ripple: Int
    )

    @Volatile
    var pendingPrompt: PendingPrompt? = null

    fun canCancelOnHide(prompt: PendingPrompt): Boolean =
        (SystemClock.elapsedRealtime() - prompt.createdAtMs) >= HIDE_GRACE_MS

    fun complete(prompt: PendingPrompt, choice: String?) {
        if (!prompt.completed.compareAndSet(false, true)) return
        if (pendingPrompt === prompt) pendingPrompt = null
        prompt.onChoice(choice)
    }

    private fun palette(context: Context): Palette {
        val night = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        return if (night) {
            // Exact DarkColorScheme tokens from ui/theme/Theme.kt
            Palette(
                background = 0xFF000000.toInt(),
                surface = 0xFF0D0D0D.toInt(),
                surfaceVariant = 0xFF1A1A1A.toInt(),
                fieldBg = 0xFF0D0D0D.toInt(),
                outline = 0xFF2A2A2E.toInt(),
                onSurface = 0xFFE0E2E6.toInt(),
                onSurfaceVariant = 0xFF8A8A90.toInt(),
                primary = 0xFFE0E2E6.toInt(),
                onPrimary = 0xFF000000.toInt(),
                errorContainer = 0xFF3A1614.toInt(),
                errorBorder = 0x80FF453A.toInt(),
                onErrorContainer = 0xFFFF6961.toInt(),
                ripple = 0x24FFFFFF
            )
        } else {
            // Exact LightColorScheme tokens from ui/theme/Theme.kt
            Palette(
                background = 0xFFFCFCFC.toInt(),
                surface = 0xFFF2F2F4.toInt(),
                surfaceVariant = 0xFFE8E8EA.toInt(),
                fieldBg = 0xFFFFFFFF.toInt(),
                outline = 0xFFD5D5DA.toInt(),
                onSurface = 0xFF1A1A1E.toInt(),
                onSurfaceVariant = 0xFF6E6E73.toInt(),
                primary = 0xFF1A1A1E.toInt(),
                onPrimary = 0xFFFCFCFC.toInt(),
                errorContainer = 0xFFFFE5E3.toInt(),
                errorBorder = 0x80FF3B30.toInt(),
                onErrorContainer = 0xFFB3261E.toInt(),
                ripple = 0x1A000000
            )
        }
    }

    fun buildPanel(
        context: Context,
        spec: JSONObject,
        onChoice: (String?) -> Unit
    ): View {
        val pal = palette(context)
        fun dp(v: Int): Int = context.dp(v)

        val title = spec.optString("title", "").take(100)
        val subtitle = spec.optNonBlank("subtitle", 80)
        val details = spec.optNonBlank("details", 180)
        val body = spec.optString("body", "").take(2000)

        val buttons = ArrayList<BtnSpec>()
        spec.optJSONArray("buttons")?.let { arr ->
            for (i in 0 until arr.length().coerceAtMost(3)) {
                val b = arr.optJSONObject(i) ?: continue
                val id = b.optString("id", "").trim()
                val label = b.optString("label", "").trim().take(24)
                if (id.isNotEmpty() && label.isNotEmpty()) {
                    buttons.add(BtnSpec(id, label, b.optBoolean("primary", false)))
                }
            }
        }
        if (buttons.isEmpty()) buttons.add(BtnSpec("ok", "OK", true))

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(pal.background)
        }

        // SlateDivider (0.5dp outline)
        root.addView(
            View(context).apply { setBackgroundColor(pal.outline) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1))
        )

        val basePadH = dp(20) // SlateRhythm.screenPaddingH
        val basePadTop = dp(12)
        val basePadBottom = dp(16)
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(basePadH, basePadTop, basePadH, basePadBottom)
        }

        // Respect navigation bar / gesture pill inset so buttons never sit under system bars.
        content.setOnApplyWindowInsetsListener { v, insets ->
            val navBottom = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                insets.getInsets(WindowInsets.Type.navigationBars()).bottom
            } else {
                @Suppress("DEPRECATION")
                insets.systemWindowInsetBottom
            }
            v.setPadding(basePadH, basePadTop, basePadH, basePadBottom + navBottom)
            insets
        }

        if (title.isNotEmpty() || subtitle != null) {
            val header = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            if (title.isNotEmpty()) {
                header.addView(statusBadge(context, title, pal, strong = true))
            }
            if (subtitle != null) {
                header.addView(TextView(context).apply {
                    text = "→"
                    textSize = 12f
                    setTextColor(pal.onSurfaceVariant)
                    includeFontPadding = false
                    setPadding(dp(8), 0, dp(8), 0)
                })
                header.addView(statusBadge(context, subtitle, pal, strong = false))
            }
            content.addView(header)
        }

        if (details != null) {
            val quote = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = rounded(pal.surface, dp(10).toFloat(), dp(1), pal.outline)
                setPadding(dp(10), dp(7), dp(12), dp(7))
                addView(
                    View(context).apply {
                        background = rounded(pal.onSurfaceVariant, dp(2).toFloat(), 0, Color.TRANSPARENT)
                    },
                    LinearLayout.LayoutParams(dp(2), LinearLayout.LayoutParams.MATCH_PARENT).apply {
                        marginEnd = dp(8)
                    }
                )
                addView(
                    TextView(context).apply {
                        text = details
                        textSize = 12f
                        setTextColor(pal.onSurfaceVariant)
                        includeFontPadding = false
                        maxLines = 2
                        ellipsize = TextUtils.TruncateAt.END
                    },
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                )
            }
            content.addView(quote, topGap(dp(10)))
        }

        if (body.isNotEmpty()) {
            // SlateTextField-style outlined box (10dp radius, 1dp outline border)
            val bodyTv = TextView(context).apply {
                text = body
                textSize = 14f
                setTextColor(pal.onSurface)
                setLineSpacing(0f, 1.18f)
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }
            val scroll = ScrollView(context).apply {
                background = rounded(pal.fieldBg, dp(10).toFloat(), dp(1), pal.outline)
                addView(bodyTv)
                post {
                    val maxH = dp(140)
                    if (height > maxH) {
                        layoutParams = (layoutParams as LinearLayout.LayoutParams).apply { height = maxH }
                    }
                }
            }
            content.addView(scroll, topGap(dp(10)))
        }

        // SettingsScreen-style action row: 10dp rounded-rect, 44dp height, 8dp gap
        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        for ((idx, btn) in buttons.withIndex()) {
            btnRow.addView(
                actionButton(context, btn, pal) { onChoice(btn.id) },
                LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                    if (idx > 0) marginStart = dp(8)
                }
            )
        }
        content.addView(btnRow, topGap(dp(12)))

        root.addView(
            content,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        root.post { content.requestApplyInsets() }
        return root
    }

    /**
     * Shows the docked Ophis confirmation panel inside `MediaImeService` (API 30+),
     * always reverting strictly back to the user's previous IME.
     * Returns `true to choice` if handled by IME, or `false to null` to fall back to overlay.
     */
    fun showPrompt(
        service: AccessibilityService,
        handler: Handler,
        swapLock: Any,
        onActiveImeChanged: (String?) -> Unit,
        specJson: String,
        isPaused: () -> Boolean
    ): Pair<Boolean, String?> {
        if (isPaused()) return true to null
        if (Looper.myLooper() == Looper.getMainLooper()) return false to null
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false to null
        if (!ImeCommon.isImeEnabled(service)) return false to null

        val timeoutMs = try {
            JSONObject(specJson).optLong("timeout_ms", DEFAULT_TIMEOUT_MS)
                .coerceIn(MIN_TIMEOUT_MS, MAX_TIMEOUT_MS)
        } catch (_: Exception) {
            return false to null
        }

        val resultRef = AtomicReference<String?>(null)
        val started = ImeCommon.runGuardedSwap(
            service = service,
            handler = handler,
            swapLock = swapLock,
            onActiveImeChanged = onActiveImeChanged,
            timeoutMs = timeoutMs,
            tag = "dialog",
            onBeforeSwitch = { prev, latch ->
                pendingPrompt = PendingPrompt(specJson = specJson, previousImeId = prev) { choice ->
                    resultRef.compareAndSet(null, choice)
                    latch.countDown()
                }
            },
            onCleanup = { pendingPrompt = null }
        )
        return if (!started) false to null else true to if (isPaused()) null else resultRef.get()
    }

    private fun statusBadge(context: Context, label: String, pal: Palette, strong: Boolean): View {
        fun dp(v: Int): Int = context.dp(v)
        // StatusPillChip style: 20dp radius, 1dp outline border, compact padding
        return TextView(context).apply {
            text = label
            textSize = 12f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(if (strong) pal.onSurface else pal.onSurfaceVariant)
            includeFontPadding = false
            gravity = Gravity.CENTER
            minWidth = 0
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            background = rounded(
                if (strong) pal.surfaceVariant else pal.surface,
                dp(20).toFloat(),
                dp(1),
                pal.outline
            )
            setPadding(dp(12), dp(6), dp(12), dp(6))
        }
    }

    private fun actionButton(context: Context, btn: BtnSpec, pal: Palette, onClick: () -> Unit): View {
        fun dp(v: Int): Int = context.dp(v)
        val (bg, border, fg) = when {
            btn.primary -> Triple(pal.primary, Color.TRANSPARENT, pal.onPrimary)
            btn.id.equals("reject", ignoreCase = true) ->
                Triple(pal.errorContainer, pal.errorBorder, pal.onErrorContainer)
            else -> Triple(pal.surface, pal.outline, pal.onSurface)
        }
        val radius = dp(10).toFloat()
        val stroke = if (border == Color.TRANSPARENT) 0 else dp(1)
        val base = rounded(bg, radius, stroke, border)
        val mask = rounded(Color.WHITE, radius, 0, Color.TRANSPARENT)
        return TextView(context).apply {
            text = btn.label
            textSize = 13.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(fg)
            includeFontPadding = false
            gravity = Gravity.CENTER
            background = RippleDrawable(ColorStateList.valueOf(pal.ripple), base, mask)
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
    }

    private fun rounded(fill: Int, radius: Float, strokePx: Int, strokeColor: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = radius
            if (strokePx > 0) setStroke(strokePx, strokeColor)
        }

    private fun topGap(px: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = px }

    private fun JSONObject.optNonBlank(key: String, maxChars: Int): String? {
        if (!has(key) || isNull(key)) return null
        return optString(key, "").takeIf { it.isNotBlank() }?.take(maxChars)
    }
}
