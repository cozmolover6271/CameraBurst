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
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import kotlin.math.abs

class BurstService : AccessibilityService() {

    companion object {
        var instance: BurstService? = null
        // Samsung camera package. Add others if needed.
        val CAMERA_PACKAGES = setOf("com.sec.android.app.camera")
        // Where the power button sits on the right edge (0.0 = top, 1.0 = bottom)
        const val ORIGIN_Y_FRACTION = 0.38f
        // Whole animation, start to gone, in milliseconds. Lower = faster.
        const val TOTAL_MS = 320L
        // The first part of TOTAL_MS is the window growing; the rest is the fade-out.
        const val GROW_FRACTION = 0.72f
        // How blurry the screen behind gets (if the phone allows it)
        const val MAX_BLUR_DP = 28f
        // Safety: the overlay is always removed after this long, whatever happens.
        const val MAX_LIFETIME_MS = TOTAL_MS + 400L
        const val WATCHDOG_TICK_MS = 100L
    }

    private val handler = Handler(Looper.getMainLooper())
    private var lastPackage: String? = null
    private var lastTrigger = 0L
    private var overlay: BurstView? = null
    private var overlayParams: WindowManager.LayoutParams? = null
    private var overlayStart = 0L

    // Forget the last app when the screen turns off, so opening the camera
    // from the lock screen counts as a fresh launch. Also clears any overlay.
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            lastPackage = null
            removeOverlay()
        }
    }

    // Removes the overlay if it ever gets stuck: no new frames drawn, or it has
    // simply been on screen too long.
    private val watchdog = object : Runnable {
        override fun run() {
            val v = overlay ?: return
            val now = SystemClock.uptimeMillis()
            val age = now - overlayStart
            val stalled = age > 200 && now - v.lastFrameTime > 200
            if (age > MAX_LIFETIME_MS || stalled) {
                removeOverlay()
                return
            }
            handler.postDelayed(this, WATCHDOG_TICK_MS)
        }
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

    override fun onInterrupt() { removeOverlay() }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        val now = SystemClock.elapsedRealtime()

        // Any event is a chance to clean up an overlay that outstayed its welcome.
        if (overlay != null && SystemClock.uptimeMillis() - overlayStart > MAX_LIFETIME_MS) removeOverlay()

        // If you leave to another app (Recents, home, etc.) mid-animation, drop it.
        if (overlay != null && pkg != packageName && pkg !in CAMERA_PACKAGES &&
            pkg != "com.android.systemui" && SystemClock.uptimeMillis() - overlayStart > 100) {
            removeOverlay()
        }

        if (pkg == packageName) return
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
            lp.blurBehindRadius = 0
        }
        view.onBlur = { radius -> setBackgroundBlur(radius) }
        try {
            wm.addView(view, lp)
        } catch (_: Exception) {
            return
        }
        overlay = view
        overlayParams = lp
        overlayStart = SystemClock.uptimeMillis()
        view.start { removeOverlay() }
        handler.postDelayed(watchdog, WATCHDOG_TICK_MS)
    }

    private fun setBackgroundBlur(radius: Int) {
        if (Build.VERSION.SDK_INT < 31) return
        val v = overlay ?: return
        val lp = overlayParams ?: return
        if (lp.blurBehindRadius == radius) return
        lp.blurBehindRadius = radius
        try {
            (getSystemService(Context.WINDOW_SERVICE) as WindowManager).updateViewLayout(v, lp)
        } catch (_: Exception) {}
    }

    private fun removeOverlay() {
        handler.removeCallbacks(watchdog)
        val v = overlay ?: return
        overlay = null
        overlayParams = null
        v.cancelAnimation()
        try { (getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(v) } catch (_: Exception) {}
    }

    /**
     * Like the iPhone camera launch: a thin dark window slides out of the power-button
     * edge, grows into the full screen with a soft motion trail and a blur that sharpens,
     * the screen behind it dims and blurs, then everything fades to reveal the real camera.
     */
    class BurstView(context: Context) : View(context) {
        private val density = resources.displayMetrics.density
        private val windowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0B0B0F") }
        private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0B0B0F") }
        private val scrimPaint = Paint().apply { color = Color.BLACK }
        private val rect = RectF()
        private val trail = ArrayDeque<RectF>()
        private val ease = PathInterpolator(0.05f, 0.7f, 0.1f, 1f)
        private var anim: ValueAnimator? = null
        private var e = 0f      // how far the window has grown (eased, 0..1)
        private var fade = 0f   // how far it has faded out (0..1)
        private var lastTrailE = -1f
        private var lastBlur = 0

        @Volatile var lastFrameTime = SystemClock.uptimeMillis()
        var onBlur: ((Int) -> Unit)? = null

        fun start(onEnd: () -> Unit) {
            lastFrameTime = SystemClock.uptimeMillis()
            anim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = TOTAL_MS
                interpolator = LinearInterpolator()
                addUpdateListener { step(it.animatedValue as Float) }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(a: Animator) { onEnd() }
                })
                start()
            }
        }

        fun cancelAnimation() {
            anim?.removeAllListeners()
            anim?.cancel()
            anim = null
        }

        override fun onDetachedFromWindow() {
            cancelAnimation()
            super.onDetachedFromWindow()
        }

        private fun step(p: Float) {
            e = ease.getInterpolation((p / GROW_FRACTION).coerceAtMost(1f))
            fade = ((p - GROW_FRACTION) / (1f - GROW_FRACTION)).coerceIn(0f, 1f)

            // The window itself starts soft and sharpens as it opens
            if (Build.VERSION.SDK_INT >= 31) {
                val sigma = (1f - e) * 9f * density
                setRenderEffect(
                    if (sigma > 0.5f) RenderEffect.createBlurEffect(sigma, sigma, Shader.TileMode.DECAL) else null
                )
            }
            // The screen behind blurs in, then back out as everything fades
            val blur = (MAX_BLUR_DP * density * e * (1f - fade)).toInt()
            if (abs(blur - lastBlur) >= 3 || (blur == 0 && lastBlur != 0)) {
                lastBlur = blur
                onBlur?.invoke(blur)
            }
            invalidate()
        }

        private fun lerp(a: Float, b: Float) = a + (b - a) * e

        override fun onDraw(canvas: Canvas) {
            lastFrameTime = SystemClock.uptimeMillis()
            val w = width.toFloat()
            val h = height.toFloat()
            val cy = h * ORIGIN_Y_FRACTION
            val a = 1f - fade

            // The screen behind dims as the window opens
            scrimPaint.alpha = (115 * e * a).toInt()
            canvas.drawRect(0f, 0f, w, h, scrimPaint)

            // From a thin sliver on the right edge to the whole screen
            rect.set(
                lerp(w * 0.90f, 0f),
                lerp(cy - h * 0.10f, 0f),
                w,
                lerp(cy + h * 0.10f, h)
            )
            val radius = lerp(14f * density, 44f * density)

            // Faint ghost copies of the last few frames give the motion trail
            for ((i, r) in trail.withIndex()) {
                trailPaint.alpha = (255 * 0.28f * a * (i + 1) / trail.size).toInt()
                canvas.drawRoundRect(r, radius, radius, trailPaint)
            }
            windowPaint.alpha = (255 * a).toInt()
            canvas.drawRoundRect(rect, radius, radius, windowPaint)

            if (e != lastTrailE) {
                lastTrailE = e
                trail.addLast(RectF(rect))
                if (trail.size > 3) trail.removeFirst()
            }
        }
    }
}
