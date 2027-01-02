package com.anonymousx97.rei.service.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.anonymousx97.rei.service.OverlayWindowSupport
import com.anonymousx97.rei.service.PromptStyle
import com.anonymousx97.rei.service.dp

internal data class DrawerAction(
    val label: String,
    val primary: Boolean = false,
    val onClick: () -> Unit
)

/**
 * Lightweight bottom overlay drawer for Kotlin-driven trampoline flows (`.py` import and
 * universal share target selection) so users can act without leaving their current app.
 *
 * Uses `TYPE_APPLICATION_OVERLAY` when granted (falling back to `TYPE_ACCESSIBILITY_OVERLAY`),
 * styled with the strict monochrome [PromptStyle.Palette]. Returns `false` if no window can be
 * attached so callers can fall back to a regular `AlertDialog`.
 */
internal object ActionDrawerOverlay {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeView: View? = null

    fun dismiss(context: Context) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { dismiss(context) }
            return
        }
        activeView?.let { view ->
            try {
                view.visibility = View.GONE
                val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
                wm?.removeView(view)
            } catch (_: Exception) {
            }
        }
        activeView = null
    }

    fun show(
        context: Context,
        title: String,
        subtitle: String,
        actions: List<DrawerAction>,
        onCancel: () -> Unit = {}
    ): Boolean {
        val appCtx = context.applicationContext ?: context
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { show(appCtx, title, subtitle, actions, onCancel) }
            return true
        }
        dismiss(appCtx)
        val hostCtx = if (context is android.accessibilityservice.AccessibilityService) context else appCtx
        val wm = hostCtx.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return false
        val windowType = if (hostCtx is android.accessibilityservice.AccessibilityService) {
            OverlayWindowSupport.resolvePromptWindowType(hostCtx)
        } else {
            OverlayWindowSupport.resolveNonInteractiveWindowType(hostCtx) ?: return false
        }
        val pal = PromptStyle.palette(appCtx)

        val root = LinearLayout(appCtx).apply {
            orientation = LinearLayout.VERTICAL
            PromptStyle.disableForceDarkIfSupported(this)
            background = PromptStyle.dockedSheetBackground(
                fill = pal.cardBg,
                topBorder = pal.outline,
                radiusPx = appCtx.dp(20).toFloat(),
                strokePx = appCtx.dp(1)
            )
            setPadding(appCtx.dp(16), appCtx.dp(14), appCtx.dp(16), appCtx.dp(20))
        }

        val titleView = TextView(appCtx).apply {
            text = title
            textSize = 15f
            paint.isFakeBoldText = true
            setTextColor(pal.onSurface)
        }
        root.addView(titleView)

        if (subtitle.isNotBlank()) {
            val subView = TextView(appCtx).apply {
                text = subtitle
                textSize = 12.5f
                setTextColor(pal.onSurfaceVariant)
                setPadding(0, appCtx.dp(4), 0, appCtx.dp(12))
            }
            root.addView(subView)
        }

        for (action in actions) {
            val chip = TextView(appCtx).apply {
                text = action.label
                textSize = 13.5f
                paint.isFakeBoldText = action.primary
                gravity = Gravity.CENTER
                minHeight = appCtx.dp(42)
                setTextColor(if (action.primary) pal.onPrimary else pal.onSurface)
                background = PromptStyle.roundedRect(
                    fill = if (action.primary) pal.primary else pal.surfaceVariant,
                    radiusPx = appCtx.dp(999).toFloat(),
                    strokePx = if (action.primary) 0 else appCtx.dp(1),
                    strokeColor = pal.outline
                )
                setPadding(appCtx.dp(14), appCtx.dp(8), appCtx.dp(14), appCtx.dp(8))
                setOnClickListener {
                    dismiss(appCtx)
                    action.onClick()
                }
            }
            root.addView(
                chip,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = appCtx.dp(8) }
            )
        }

        val cancelChip = TextView(appCtx).apply {
            text = "Cancel"
            textSize = 13f
            gravity = Gravity.CENTER
            minHeight = appCtx.dp(38)
            setTextColor(pal.onSurfaceVariant)
            setPadding(appCtx.dp(12), appCtx.dp(6), appCtx.dp(12), appCtx.dp(6))
            setOnClickListener {
                dismiss(appCtx)
                onCancel()
            }
        }
        root.addView(
            cancelChip,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = appCtx.dp(6) }
        )

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            windowAnimations = 0
        }
        return try {
            wm.addView(root, params)
            activeView = root
            true
        } catch (_: Exception) {
            false
        }
    }
}
