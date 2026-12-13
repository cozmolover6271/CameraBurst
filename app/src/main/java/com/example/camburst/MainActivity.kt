package com.example.camburst

import android.animation.ValueAnimator
import android.content.ComponentName
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.DynamicColors
import com.google.android.material.color.MaterialColors
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread
import com.google.android.material.R as MR

class MainActivity : AppCompatActivity() {

    private lateinit var statusCard: MaterialCardView
    private lateinit var badge: FrameLayout
    private lateinit var badgeText: TextView
    private lateinit var statusTitle: TextView
    private lateinit var statusSub: TextView
    private lateinit var primary: MaterialButton
    private var lastState: Boolean? = null

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun c(attr: Int) = MaterialColors.getColor(this, attr, Color.MAGENTA)

    override fun onCreate(savedInstanceState: Bundle?) {
        DynamicColors.applyToActivityIfAvailable(this)
        super.onCreate(savedInstanceState)

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(48), dp(20), dp(32))
        }

        // Header
        column.addView(tv("Camera Burst", MR.style.TextAppearance_Material3_DisplayMedium, c(MR.attr.colorOnSurface), bold = true))
        column.addView(tv("Your camera bursts out of the power button.", MR.style.TextAppearance_Material3_BodyLarge, c(MR.attr.colorOnSurfaceVariant)).apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(6)
        })

        // Status card
        statusCard = MaterialCardView(this).apply {
            radius = dp(44).toFloat()
            cardElevation = 0f
            strokeWidth = 0
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(24) }
        }
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(28), dp(32), dp(28), dp(32))
        }
        badge = FrameLayout(this).apply { layoutParams = LinearLayout.LayoutParams(dp(96), dp(96)) }
        badgeText = TextView(this).apply {
            textSize = 48f
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        badge.addView(badgeText, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
        statusTitle = tv("", MR.style.TextAppearance_Material3_HeadlineMedium, Color.BLACK, bold = true).apply {
            gravity = Gravity.CENTER
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(20)
        }
        statusSub = tv("", MR.style.TextAppearance_Material3_BodyLarge, Color.BLACK).apply {
            gravity = Gravity.CENTER
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(8)
        }
        inner.addView(badge)
        inner.addView(statusTitle)
        inner.addView(statusSub)
        statusCard.addView(inner)
        column.addView(statusCard)

        // Buttons
        primary = pill("", c(MR.attr.colorPrimary), c(MR.attr.colorOnPrimary)) {
            if (isServiceEnabled()) {
                val s = BurstService.instance
                if (s == null) toast("Turn Camera Burst on in Accessibility first") else s.playBurst()
            } else {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }
        column.addView(primary)
        column.addView(pill("Check for updates (${versionLabel()})", c(MR.attr.colorSecondaryContainer), c(MR.attr.colorOnSecondaryContainer)) {
            checkForUpdates()
        })
        column.addView(pill("Try instant mode (opens camera)", c(MR.attr.colorSecondaryContainer), c(MR.attr.colorOnSecondaryContainer)) {
            startActivity(
                Intent(this@MainActivity, BurstActivity::class.java)
                    .putExtra(BurstActivity.EXTRA_FORCE_INSTANT, true)
            )
        })
        column.addView(pill("Toggle greyed out? Open app info", c(MR.attr.colorSurfaceContainerHighest), c(MR.attr.colorOnSurface)) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        })

        // How it works
        val help = MaterialCardView(this).apply {
            radius = dp(32).toFloat()
            cardElevation = 0f
            strokeWidth = 0
            setCardBackgroundColor(c(MR.attr.colorSurfaceContainerHigh))
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(24) }
        }
        val helpInner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(24), dp(24), dp(24))
        }
        helpInner.addView(tv("Setup", MR.style.TextAppearance_Material3_TitleLarge, c(MR.attr.colorOnSurface), bold = true))
        listOf(
            "Instant mode (best): Settings > Advanced features > Side button > Double press > Open app > Camera Burst.",
            "Backup mode: turn on Camera Burst in Accessibility. It plays once the camera window appears, so it is slower.",
            "A glow sweeps out of the power button and the camera window bursts open."
        ).forEach {
            helpInner.addView(tv(it, MR.style.TextAppearance_Material3_BodyLarge, c(MR.attr.colorOnSurfaceVariant)).apply {
                (layoutParams as LinearLayout.LayoutParams).topMargin = dp(12)
            })
        }
        help.addView(helpInner)
        column.addView(help)

        val prefs = getSharedPreferences("camburst", MODE_PRIVATE)
        column.addView(tv(
            "Last instant launch: ${prefs.getString("instantCaller", "none yet")}\n" +
                "Last icon launch: ${prefs.getString("uiCaller", "none yet")}",
            MR.style.TextAppearance_Material3_BodySmall, c(MR.attr.colorOnSurfaceVariant)
        ).apply { (layoutParams as LinearLayout.LayoutParams).topMargin = dp(16) })

        setContentView(ScrollView(this).apply { addView(column) })
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    // ---------- UI helpers ----------

    private fun tv(text: String, appearance: Int, color: Int, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            setTextAppearance(appearance)
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
        }

    private fun pill(label: String, bg: Int, fg: Int, onClick: () -> Unit): MaterialButton =
        MaterialButton(this).apply {
            text = label
            isAllCaps = false
            textSize = 17f
            setTypeface(typeface, Typeface.BOLD)
            backgroundTintList = ColorStateList.valueOf(bg)
            setTextColor(fg)
            minimumHeight = dp(64)
            insetTop = 0
            insetBottom = 0
            cornerRadius = dp(32)
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) }
            setOnClickListener { onClick() }
            // Shape morph: the pill squares off while pressed, then springs back.
            setOnTouchListener { v, e ->
                val b = v as MaterialButton
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> morph(b, dp(14))
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> morph(b, dp(32))
                }
                false
            }
        }

    private fun morph(b: MaterialButton, to: Int) {
        ValueAnimator.ofInt(b.cornerRadius, to).apply {
            duration = 180
            addUpdateListener { b.cornerRadius = it.animatedValue as Int }
            start()
        }
    }

    private fun render() {
        val on = isServiceEnabled()
        statusCard.setCardBackgroundColor(c(if (on) MR.attr.colorPrimaryContainer else MR.attr.colorErrorContainer))
        val onContainer = c(if (on) MR.attr.colorOnPrimaryContainer else MR.attr.colorOnErrorContainer)
        statusTitle.setTextColor(onContainer)
        statusSub.setTextColor(onContainer)
        statusTitle.text = if (on) "Backup mode is on" else "Almost there"
        statusSub.text = if (on) "For instant mode, set your double-press to open Camera Burst."
        else "Set your double-press to open Camera Burst, or turn on backup mode."
        badge.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(c(if (on) MR.attr.colorPrimary else MR.attr.colorError))
        }
        badgeText.text = if (on) "\u2713" else "!"
        badgeText.setTextColor(c(if (on) MR.attr.colorOnPrimary else MR.attr.colorOnError))
        primary.text = if (on) "Test backup animation" else "Turn on backup mode"

        if (lastState != on) {
            badge.scaleX = 0.5f
            badge.scaleY = 0.5f
            badge.animate().scaleX(1f).scaleY(1f)
                .setInterpolator(OvershootInterpolator(2.5f)).setDuration(500).start()
        }
        lastState = on
    }

    // ---------- Logic ----------

    private fun isServiceEnabled(): Boolean {
        val me = ComponentName(this, BurstService::class.java)
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return enabled.split(':').mapNotNull { ComponentName.unflattenFromString(it) }.any { it == me }
    }

    private fun currentVersionCode(): Int {
        val info = packageManager.getPackageInfo(packageName, 0)
        return if (android.os.Build.VERSION.SDK_INT >= 28) info.longVersionCode.toInt()
        else @Suppress("DEPRECATION") info.versionCode
    }

    private fun versionLabel(): String = "v" + currentVersionCode()

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    private fun checkForUpdates() {
        toast("Checking for updates...")
        thread {
            try {
                val conn = URL("https://api.github.com/repos/cozmolover6271/CameraBurst/releases/latest")
                    .openConnection() as HttpURLConnection
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                conn.setRequestProperty("Accept", "application/vnd.github+json")
                val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                val latest = json.getString("tag_name").removePrefix("v").toInt()
                val url = json.getJSONArray("assets").getJSONObject(0).getString("browser_download_url")
                runOnUiThread {
                    if (latest > currentVersionCode()) {
                        toast("Update found: v$latest. Tap the downloaded file to install.")
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    } else {
                        toast("You're up to date")
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { toast("Couldn't check for updates") }
            }
        }
    }
}
