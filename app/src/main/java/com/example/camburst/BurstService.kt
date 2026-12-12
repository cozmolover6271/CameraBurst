package com.example.camburst

import android.accessibilityservice.AccessibilityService
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.animation.PathInterpolator

class BurstService : AccessibilityService() {

    companion object {
        var instance: BurstService? = null
        // Samsung camera package. Add others if needed.
        val CAMERA_PACKAGES = setOf("com.sec.android.app.camera")
        // Where the power button sits on the right edge (0.0 = top, 1.0 = bottom)
        const val ORIGIN_Y_FRACTION = 0.38f
        // How long the window takes to grow to full screen, in milliseconds
        const val DURATION_MS = 520L
        // How long the final fade into the real camera takes
        const val FADE_MS = 180L
    }

    private var lastPackage: String? = null
    private var lastTrigger = 0L
    private var overlay: BurstView? = null

    // Forget the last app when the screen turns off, so opening the camera
    // from the lock screen counts as a fresh launch.
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) { lastPackage = null }
    }

    override fun onServiceConnected() {
        instance = this
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenOff, filter, Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(screenOff, filter)
    }

    override fun onDestroy() {
        instance = null
        try { unregisterReceiver(screenOff) } catch (_: Exception) {}
        removeOverlay()
        super.onDestroy()
    }

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName) return
        val now = SystemClock.elapsedRealtime()
        if (pkg in CAMERA_PACKAGES && lastPackage !in CAMERA_PACKAGES && now - lastTrigger > 800) {
            lastTrigger = now
            playBurst()
        }
        // System UI (lock screen, status bar) shouldn't count as "leaving" the camera
        if (pkg != "com.android.systemui") lastPackage = pkg
    }

    fun playBurst() {
        removeOverlay()
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val view = BurstView(this)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        if (Build.VERSION.SDK_INT >= 31) {
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            lp.blurBehindRadius = (30 * resources.displayMetrics.density).toInt()
        }
        wm.addView(view, lp)
        overlay = view
        view.start { removeOverlay() }
    }

    private fun removeOverlay() {
        overlay?.let {
            try { (getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(it) } catch (_: Exception) {}
        }
        overlay = null
    }

    /** Like the iPhone camera launch: a small dark window pops out of the power-button
     *  edge, grows into a full-screen rounded window while the screen behind it dims,
     *  then fades away to reveal the real camera. */
    class BurstView(context: Context) : View(context) {
        private val density = resources.displayMetrics.density
        private val windowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0B0B0F") }
        private val scrimPaint = Paint().apply { color = Color.BLACK }
        private val rect = RectF()
        private var t = 0f

        fun start(onEnd: () -> Unit) {
            val grow = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = DURATION_MS
                interpolator = PathInterpolator(0.05f, 0.7f, 0.1f, 1f)
                addUpdateListener { t = it.animatedValue as Float; invalidate() }
            }
            val fade = ValueAnimator.ofFloat(1f, 0f).apply {
                duration = FADE_MS
                addUpdateListener { alpha = it.animatedValue as Float }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(a: Animator) { onEnd() }
                })
            }
            grow.addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: Animator) { fade.start() }
            })
            grow.start()
        }

        private fun lerp(a: Float, b: Float) = a + (b - a) * t

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val cy = h * ORIGIN_Y_FRACTION

            // The screen behind dims as the window opens
            scrimPaint.alpha = (115 * t).toInt()
            canvas.drawRect(0f, 0f, w, h, scrimPaint)

            // Starts as a small rounded window on the right edge, ends as the full screen
            val startHalfH = h * 0.11f
            val startLeft = w - w * 0.07f
            rect.set(
                lerp(startLeft, 0f),
                lerp(cy - startHalfH, 0f),
                w,
                lerp(cy + startHalfH, h)
            )
            val radius = lerp(14f * density, 44f * density)
            canvas.drawRoundRect(rect, radius, radius, windowPaint)
        }
    }
}
