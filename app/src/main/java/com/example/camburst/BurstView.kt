package com.example.camburst

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

object BurstConfig {
    // Where the power button sits on the right edge (0.0 = top, 1.0 = bottom)
    const val ORIGIN_Y_FRACTION = 0.38f
    // Whole animation, start to gone, in milliseconds. Lower = faster.
    const val TOTAL_MS = 320L
    // The first part of TOTAL_MS is the window growing; the rest is the fade-out.
    const val GROW_FRACTION = 0.72f
    // How blurry the screen behind gets (if the phone allows it)
    const val MAX_BLUR_DP = 28f
    // Instant mode: how far into the animation the real camera is started (0..1)
    const val LAUNCH_CAMERA_AT = 0.30f
}

/**
 * The iPhone-style camera launch, from your reference video:
 *  - a soft glow sweeps out of the power button across the whole screen,
 *  - a thin dark window slides out of the same edge and grows into the full screen
 *    with a faint motion trail, starting blurry and sharpening,
 *  - the screen behind it dims and blurs.
 *
 * holdAtEnd = true keeps the full-screen dark window up (instant mode, until the real
 * camera covers it); false fades it out (backup mode, where the camera is already open).
 */
class BurstView(context: Context, private val holdAtEnd: Boolean) : View(context) {
    private val density = resources.displayMetrics.density
    private val windowColor = Color.parseColor("#0B0B0F")
    private val windowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = windowColor }
    private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = windowColor }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.WHITE
        strokeWidth = 1.5f * density
    }
    private val scrimPaint = Paint().apply { color = Color.BLACK }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val trail = ArrayDeque<RectF>()
    private val ease = PathInterpolator(0.05f, 0.7f, 0.1f, 1f)
    private val glowEase = PathInterpolator(0.2f, 0.6f, 0.3f, 1f)
    private var anim: ValueAnimator? = null
    private var e = 0f      // how far the window has grown (eased, 0..1)
    private var fade = 0f   // how far everything has faded out (0..1)
    private var gp = 0f     // glow progress (0..1)
    private var lastTrailE = -1f
    private var lastBlur = 0

    @Volatile var lastFrameTime = SystemClock.uptimeMillis()
    var onBlur: ((Int) -> Unit)? = null
    var onProgress: ((Float) -> Unit)? = null

    fun start(onEnd: () -> Unit) {
        lastFrameTime = SystemClock.uptimeMillis()
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = BurstConfig.TOTAL_MS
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
        val growEnd = BurstConfig.GROW_FRACTION
        e = ease.getInterpolation((p / growEnd).coerceAtMost(1f))
        fade = if (holdAtEnd) 0f else ((p - growEnd) / (1f - growEnd)).coerceIn(0f, 1f)
        gp = (p / 0.9f).coerceAtMost(1f)

        // The window starts soft and sharpens as it opens
        if (Build.VERSION.SDK_INT >= 31) {
            val sigma = (1f - e) * 9f * density
            setRenderEffect(
                if (sigma > 0.5f) RenderEffect.createBlurEffect(sigma, sigma, Shader.TileMode.DECAL) else null
            )
        }
        // The screen behind blurs in (and back out if the window fades)
        val blur = (BurstConfig.MAX_BLUR_DP * density * e * (1f - fade)).toInt()
        if (abs(blur - lastBlur) >= 3 || (blur == 0 && lastBlur != 0)) {
            lastBlur = blur
            onBlur?.invoke(blur)
        }
        onProgress?.invoke(p)
        invalidate()
    }

    private fun lerp(a: Float, b: Float) = a + (b - a) * e

    private fun glowColor(alpha: Float) =
        Color.argb((255f * alpha).toInt().coerceIn(0, 255), 205, 228, 255)

    override fun onDraw(canvas: Canvas) {
        lastFrameTime = SystemClock.uptimeMillis()
        val w = width.toFloat()
        val h = height.toFloat()
        val cy = h * BurstConfig.ORIGIN_Y_FRACTION
        val a = 1f - fade

        // The screen behind dims as the window opens
        scrimPaint.alpha = (140 * e * a).toInt()
        canvas.drawRect(0f, 0f, w, h, scrimPaint)

        // Glow sweeping out of the power button across the whole screen
        if (gp < 1f) {
            val sweep = glowEase.getInterpolation(gp)
            val pulse = min(1f, gp / 0.12f) * (1f - gp) * (1f - gp)
            val ga = pulse * a
            val r = max(1f, sweep * hypot(w, h) * 1.15f)
            glowPaint.shader = RadialGradient(
                w, cy, r,
                intArrayOf(glowColor(0.30f * ga), glowColor(0.38f * ga), glowColor(0.70f * ga), glowColor(0f)),
                floatArrayOf(0f, 0.5f, 0.88f, 1f), Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w, h, glowPaint)
            // Bright hot spot right at the button
            val hr = max(1f, w * 0.30f + w * 0.5f * gp)
            glowPaint.shader = RadialGradient(
                w, cy, hr,
                intArrayOf(glowColor(0.85f * ga), glowColor(0f)),
                null, Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w, h, glowPaint)
        }

        // From a thin sliver on the right edge to the whole screen
        rect.set(
            lerp(w * 0.90f, 0f),
            lerp(cy - h * 0.10f, 0f),
            w,
            lerp(cy + h * 0.10f, h)
        )
        val endScale = ((1f - e) / 0.08f).coerceIn(0f, 1f) // corners square off at full screen
        val radius = lerp(14f * density, 44f * density) * endScale

        // Faint ghost copies of the last few frames give the motion trail
        for ((i, r) in trail.withIndex()) {
            trailPaint.alpha = (255 * 0.28f * a * (i + 1) / trail.size).toInt()
            canvas.drawRoundRect(r, radius, radius, trailPaint)
        }
        windowPaint.alpha = (255 * a).toInt()
        canvas.drawRoundRect(rect, radius, radius, windowPaint)

        // Thin light rim so the dark window stays visible on dark backgrounds
        rimPaint.alpha = (255 * 0.40f * a * (1f - e * 0.8f)).toInt()
        canvas.drawRoundRect(rect, radius, radius, rimPaint)

        if (e != lastTrailE) {
            lastTrailE = e
            trail.addLast(RectF(rect))
            if (trail.size > 3) trail.removeFirst()
        }
    }
}
