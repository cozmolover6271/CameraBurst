package com.example.camburst

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

class MainActivity : Activity() {

    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (24 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(pad, pad * 2, pad, pad)
        }
        status = TextView(this).apply {
            textSize = 22f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, pad)
        }
        root.addView(status)
        root.addView(TextView(this).apply {
            text = "1. Tap \"Open Accessibility settings\"\n2. Open Installed apps, then Camera Burst, and turn it on\n3. Come back here and look for the check mark\n\nToggle greyed out? Tap the app info button, then the 3 dots at the top right, then \"Allow restricted settings\"."
            textSize = 15f
            setPadding(0, 0, 0, pad)
        })
        root.addView(Button(this).apply {
            text = "Open Accessibility settings"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        })
        root.addView(Button(this).apply {
            text = "Toggle greyed out? Open app info"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }
        })
        root.addView(Button(this).apply {
            text = "Check for updates (you have ${versionLabel()})"
            setOnClickListener { checkForUpdates() }
        })
        root.addView(Button(this).apply {
            text = "Test animation"
            setOnClickListener {
                val s = BurstService.instance
                if (s == null) Toast.makeText(this@MainActivity, "Turn Camera Burst on in Accessibility first", Toast.LENGTH_LONG).show()
                else s.playBurst()
            }
        })
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        updateStatus()
    }

    private fun isServiceEnabled(): Boolean {
        val me = ComponentName(this, BurstService::class.java)
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return enabled.split(':').mapNotNull { ComponentName.unflattenFromString(it) }.any { it == me }
    }

    private fun updateStatus() {
        if (isServiceEnabled()) {
            status.text = "\u2705 Camera Burst is ON"
            status.setTextColor(Color.parseColor("#2E7D32"))
        } else {
            status.text = "\u274C Not turned on yet"
            status.setTextColor(Color.parseColor("#C62828"))
        }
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
