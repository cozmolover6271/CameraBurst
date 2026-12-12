package com.example.camburst

import android.app.Activity
import android.app.ActivityOptions
import android.app.KeyguardManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.view.WindowManager
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * Instant mode. Set Samsung's side-button double press to open this activity.
 * It starts the animation the moment you press, then launches the real camera
 * and gets out of the way as soon as the camera is on screen.
 */
class BurstActivity : Activity() {

    companion object {
        @Volatile var lastLaunch = -100000L
        const val MAX_HOLD_MS = 2500L
    }

    private val handler = Handler(Looper.getMainLooper())
    private var cameraLaunched = false
    private var view: BurstView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lastLaunch = SystemClock.elapsedRealtime()

        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val lp = window.attributes
        if (Build.VERSION.SDK_INT >= 28) {
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        if (Build.VERSION.SDK_INT >= 31) {
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            lp.blurBehindRadius = 0
        }
        window.attributes = lp

        val v = BurstView(this, holdAtEnd = true)
        v.onBlur = { r ->
            if (Build.VERSION.SDK_INT >= 31) {
                val a = window.attributes
                a.blurBehindRadius = r
                window.attributes = a
            }
        }
        v.onProgress = { p ->
            if (!cameraLaunched && p >= BurstConfig.LAUNCH_CAMERA_AT) launchCamera()
        }
        setContentView(v)
        view = v
        WindowInsetsControllerCompat(window, v).hide(WindowInsetsCompat.Type.systemBars())

        v.start {
            if (!cameraLaunched) launchCamera()
            // Safety: never linger if the camera never takes over
            handler.postDelayed({ finish() }, MAX_HOLD_MS)
        }
    }

    private fun launchCamera() {
        cameraLaunched = true
        val locked = (getSystemService(KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked
        val action = if (locked) MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE
        else MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA
        // No system transition, so our own animation is the only one you see
        val options = ActivityOptions.makeCustomAnimation(this, 0, 0).toBundle()
        try {
            startActivity(Intent(action), options)
        } catch (e: Exception) {
            try {
                packageManager.getLaunchIntentForPackage("com.sec.android.app.camera")
                    ?.let { startActivity(it, options) }
            } catch (_: Exception) {}
        }
    }

    // Once the camera is on top (or you leave), this activity is done.
    override fun onStop() {
        super.onStop()
        finish()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        view?.cancelAnimation()
        super.onDestroy()
    }
}
