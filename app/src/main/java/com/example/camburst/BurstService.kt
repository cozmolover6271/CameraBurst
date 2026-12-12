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
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.animation.DecelerateInterpolator
import kotlin.math.hypot
import kotlin.math.max

class BurstService : AccessibilityService() {

    companion object {
        var instance: BurstService? = null
        // Samsung camera package. Add others if needed.
        val CAMERA_PACKAGES = setOf("com.sec.android.app.camera")
        // Where the power button sits on the right edge (0.0 = top, 1.0 = bottom)
        const val ORIGIN_Y_FRACTION = 0.38f
        // How long the effect lasts, in milliseconds
        const val DURATION_MS = 550L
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

    /** A bright ring and glow grow out of the power-button edge and fade out.
     *  White is used because the camera's own launch screen is mostly black. */
    class BurstView(context: Context) : View(context) {
        private val density = resources.displayMetrics.density
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.WHITE
            strokeWidth = 10f * density
        }
        private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
        private var progress = 0f

        fun start(onEnd: () -> Unit) {
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = DURATION_MS
                interpolator = DecelerateInterpolator(1.4f)
                addUpdateListener { progress = it.animatedValue as Float; invalidate() }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(a: Animator) { onEnd() }
                })
                start()
            }
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width.toFloat()
            val cy = height * ORIGIN_Y_FRACTION
            val maxR = hypot(width.toFloat(), height.toFloat())
            val r = max(progress * maxR, 1f)
            val fade = 1f - progress * progress
            glow.shader = RadialGradient(
                cx, cy, r,
                intArrayOf(Color.argb(0, 255, 255, 255), Color.argb((110 * fade).toInt(), 255, 255, 255)),
                floatArrayOf(0.4f, 1f), Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, r, glow)
            ring.alpha = (255 * fade).toInt()
            canvas.drawCircle(cx, cy, r, ring)
        }
    }
}
