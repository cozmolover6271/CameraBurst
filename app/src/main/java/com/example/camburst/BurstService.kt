package com.example.camburst

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent

/**
 * Backup mode: plays the animation when the camera window appears.
 * (Instant mode, via BurstActivity, is faster because it starts on the button press.)
 */
class BurstService : AccessibilityService() {

    companion object {
        var instance: BurstService? = null
        // Samsung camera package. Add others if needed.
        val CAMERA_PACKAGES = setOf("com.sec.android.app.camera")
        // Safety: the overlay is always removed after this long, whatever happens.
        const val MAX_LIFETIME_MS = BurstConfig.TOTAL_MS + 400L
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
        val uptime = SystemClock.uptimeMillis()

        // Any event is a chance to clean up an overlay that outstayed its welcome.
        if (overlay != null && uptime - overlayStart > MAX_LIFETIME_MS) removeOverlay()

        // If you leave to another app (Recents, home, etc.) mid-animation, drop it.
        if (overlay != null && pkg != packageName && pkg !in CAMERA_PACKAGES &&
            pkg != "com.android.systemui" && uptime - overlayStart > 100) {
            removeOverlay()
        }

        if (pkg == packageName) return

        // Instant mode already played the animation for this launch
        if (pkg in CAMERA_PACKAGES && now - BurstActivity.lastLaunch < 4000L) {
            lastPackage = pkg
            return
        }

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
        val view = BurstView(this, holdAtEnd = false)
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
}
