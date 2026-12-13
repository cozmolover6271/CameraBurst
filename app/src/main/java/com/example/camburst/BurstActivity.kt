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
 * The app's only launcher entry.
 *  - Tapped from the home screen: just opens the settings screen.
 *  - Opened any other way (Samsung's side-button "Open app"): instant mode. It starts the
 *    animation the moment you press, launches the real camera, and gets out of the way
 *    as soon as the camera is on screen.
 */
class BurstActivity : Activity() {

    companion object {
        @Volatile var lastLaunch = -100000L
        const val MAX_HOLD_MS = 2500L
        // Set by the in-app test button so it plays even though it comes from this app
        const val EXTRA_FORCE_INSTANT = "force_instant"
        private val UI_CALLERS = setOf(
            "com.sec.android.app.launcher",
            "com.android.vending",
            "com.google.android.packageinstaller",
            "com.android.packageinstaller",
            "com.samsung.android.packageinstaller"
        )
    }

    private val handler = Handler(Looper.getMainLooper())
    private var cameraLaunched = false
    private var view: BurstView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val caller = referrer?.host
        val forced = intent.getBooleanExtra(EXTRA_FORCE_INSTANT, false)
        val prefs = getSharedPreferences("camburst", MODE_PRIVATE)
        if (!forced && isUiCaller(caller)) {
            // Opened by tapping the icon (or installing): show the settings screen
            prefs.edit().putString("uiCaller", caller ?: "unknown").apply()
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            )
            finish()
            return
        }
        prefs.edit().putString("instantCaller", if (forced) "in-app test button" else (caller ?: "none")).apply()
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

    private fun isUiCaller(caller: String?): Boolean {
        if (caller == null) return false
        if (caller == packageName || caller in UI_CALLERS) return true
        val homes = try {
            packageManager.queryIntentActivities(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0
            ).map { it.activityInfo.packageName }
        } catch (_: Exception) { emptyList() }
        return caller in homes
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
