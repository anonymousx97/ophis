package com.anonymousx97.ophis.service

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.TextView
import android.widget.Toast
import com.anonymousx97.ophis.ui.components.SlateToastTokens

internal fun Context.dp(value: Int): Int =
    (value * resources.displayMetrics.density + 0.5f).toInt()

/**
 * Renders the app's custom in-overlay toast: a TYPE_ACCESSIBILITY_OVERLAY view with
 * slide/fade in and out animations, auto-dismissed after a delay. Extracted verbatim
 * from AssistantService so the accessibility service no longer owns transient-UI
 * concerns. All methods must be called on the main thread.
 */
class OverlayToast(private val context: Context, private val handler: Handler) {

    private var currentOverlayToast: View? = null
    private var dismissRunnable: Runnable? = null
    private var enterAnimator: AnimatorSet? = null
    private val exitingToasts = ArrayList<Pair<View, AnimatorSet>>()

    private fun dp(value: Int): Int = context.dp(value)

    /** Show [msg], replacing any currently-visible overlay toast. */
    fun show(msg: String) {
        dismiss()
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

        val textView = TextView(context).apply {
            text = msg
            setTextColor(Color.WHITE)
            textSize = SlateToastTokens.TEXT_SIZE_SP.toFloat()
            setPadding(
                dp(SlateToastTokens.HORIZONTAL_PADDING_DP), dp(SlateToastTokens.VERTICAL_PADDING_DP),
                dp(SlateToastTokens.HORIZONTAL_PADDING_DP), dp(SlateToastTokens.VERTICAL_PADDING_DP)
            )
            maxWidth =
                (context.resources.displayMetrics.widthPixels * SlateToastTokens.MAX_WIDTH_FRACTION).toInt()
            background = GradientDrawable().apply {
                setColor(TOAST_BACKGROUND_COLOR)
                cornerRadius = dp(SlateToastTokens.CORNER_RADIUS_DP).toFloat()
            }
            gravity = Gravity.CENTER
            alpha = 0f
            translationY = dp(TOAST_SLIDE_DISTANCE_DP).toFloat()
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dp(TOAST_BOTTOM_MARGIN_DP)
            windowAnimations = 0
        }

        try {
            wm.addView(textView, params)
            currentOverlayToast = textView

            AnimatorSet().apply {
                playTogether(
                    ObjectAnimator.ofFloat(textView, View.ALPHA, 0f, 1f),
                    ObjectAnimator.ofFloat(textView, View.TRANSLATION_Y, dp(TOAST_SLIDE_DISTANCE_DP).toFloat(), 0f)
                )
                duration = TOAST_ANIM_DURATION_MS
                interpolator = DecelerateInterpolator()
                start()
                enterAnimator = this
            }

            val runnable = Runnable { dismissAnimated() }
            dismissRunnable = runnable
            handler.postDelayed(runnable, TOAST_DURATION_MS)
        } catch (_: Exception) {
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }

    /** Immediately remove any overlay toast (no exit animation). */
    fun dismiss() {
        dismissRunnable?.let { handler.removeCallbacks(it) }
        dismissRunnable = null
        enterAnimator?.cancel()
        enterAnimator = null
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        if (exitingToasts.isNotEmpty()) {
            val copy = exitingToasts.toList()
            exitingToasts.clear()
            for ((view, anim) in copy) {
                try { anim.cancel() } catch (_: Exception) {}
                try {
                    view.visibility = View.GONE
                    wm?.removeView(view)
                } catch (_: Exception) {}
            }
        }
        currentOverlayToast?.let { view ->
            try {
                view.visibility = View.GONE
                wm?.removeView(view)
            } catch (_: Exception) {}
            currentOverlayToast = null
        }
    }

    private fun dismissAnimated() {
        dismissRunnable?.let { handler.removeCallbacks(it) }
        dismissRunnable = null
        enterAnimator?.cancel()
        enterAnimator = null
        currentOverlayToast?.let { view ->
            currentOverlayToast = null
            try {
                val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
                val anim = AnimatorSet()
                val entry = view to anim
                anim.playTogether(
                    ObjectAnimator.ofFloat(view, View.ALPHA, view.alpha, 0f),
                    ObjectAnimator.ofFloat(view, View.TRANSLATION_Y, view.translationY, dp(TOAST_SLIDE_DISTANCE_DP).toFloat())
                )
                anim.duration = TOAST_ANIM_DURATION_MS
                anim.interpolator = DecelerateInterpolator()
                anim.addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (exitingToasts.remove(entry)) {
                            view.visibility = View.GONE
                            try { wm?.removeView(view) } catch (_: Exception) {}
                        }
                    }
                })
                exitingToasts.add(entry)
                anim.start()
            } catch (_: Exception) {
                try {
                    view.visibility = View.GONE
                    val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
                    wm?.removeView(view)
                } catch (_: Exception) {}
            }
        }
    }

    companion object {
        // Single source of truth shared with the Compose renderer, so the service's toast and
        // the in-app one cannot drift apart. See SlateToastTokens.
        private const val TOAST_BACKGROUND_COLOR = SlateToastTokens.BACKGROUND_ARGB
        private const val TOAST_DURATION_MS = SlateToastTokens.DURATION_MS
        private const val TOAST_BOTTOM_MARGIN_DP = SlateToastTokens.BOTTOM_MARGIN_DP
        private const val TOAST_ANIM_DURATION_MS = SlateToastTokens.ANIM_DURATION_MS.toLong()
        private const val TOAST_SLIDE_DISTANCE_DP = SlateToastTokens.SLIDE_DISTANCE_DP
    }
}
