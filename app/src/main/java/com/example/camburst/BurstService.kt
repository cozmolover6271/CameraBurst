package com.example.camburst

import android.accessibilityservice.AccessibilityService
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.animation.DecelerateInterpolator
import kotlin.math.hypot

class BurstService : AccessibilityService() {

    companion object {
        var instance: BurstService? = null
        // Samsung camera package. Add others if needed.
        private val CAMERA_PACKAGES = setOf("com.sec.android.app.camera")
        // Where the power button sits on the right edge (0.0 = top, 1.0 = bottom)
        private const val ORIGIN_Y_FRACTION = 0.38f
    }

    private var lastPackage: String? = null
    private var overlay: BurstView? = null

    override fun onServiceConnected() { instance = this }

    override fun onDestroy() { instance = null; removeOverlay(); super.onDestroy() }

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg in CAMERA_PACKAGES && lastPackage !in CAMERA_PACKAGES) playBurst()
        // Ignore our own overlay and system UI flicker when tracking the last app
        if (pkg != packageName && pkg != "com.android.systemui") lastPackage = pkg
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

    /** Black circle grows out of the power-button edge, then fades to reveal the camera. */
    class BurstView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
        private var radius = 0f
        private var cx = 0f
        private var cy = 0f

        fun start(onEnd: () -> Unit) {
            post {
                cx = width.toFloat()
                cy = height * ORIGIN_Y_FRACTION
                val maxR = hypot(width.toFloat(), height.toFloat())
                val grow = ValueAnimator.ofFloat(0f, maxR).apply {
                    duration = 260
                    interpolator = DecelerateInterpolator()
                    addUpdateListener { radius = it.animatedValue as Float; invalidate() }
                }
                val fade = ValueAnimator.ofFloat(1f, 0f).apply {
                    duration = 180
                    addUpdateListener { alpha = it.animatedValue as Float }
                }
                grow.addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(a: Animator) { fade.start() }
                })
                fade.addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(a: Animator) { onEnd() }
                })
                grow.start()
            }
        }

        override fun onDraw(canvas: Canvas) {
            canvas.drawCircle(cx, cy, radius, paint)
        }
    }
}
