package com.ssc.transmitter

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

/** Dedicated second mode UI. It reuses the same SscApp BTstack and SSC encoder. */
class SystemModeActivity : AppCompatActivity() {
    private val app get() = applicationContext as SscApp
    private lateinit var status: TextView
    private lateinit var startButton: Button
    private lateinit var stopButton: Button
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) requestProjection()
            else Toast.makeText(this, "Android audio permission is required.", Toast.LENGTH_LONG).show()
        }

    private val projectionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val data = result.data
            if (result.resultCode == Activity.RESULT_OK && data != null) {
                if (app.player.isPlaying) PlaybackService.sendCommand(this, "pause")
                try {
                    SystemAudioCaptureService.start(this, result.resultCode, data)
                    app.logBus.log("NSSC System mode started from the mode switcher")
                    handler.postDelayed({ refreshState() }, 700)
                } catch (t: Throwable) {
                    app.logBus.log("NSSC System start failed: ${t.javaClass.simpleName}: ${t.message}")
                    Toast.makeText(this, "Could not start system audio capture.", Toast.LENGTH_LONG).show()
                    refreshState()
                }
            } else {
                Toast.makeText(this, "System audio permission was not granted.", Toast.LENGTH_SHORT).show()
                refreshState()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bg = 0xFF0D0F12.toInt()
        val surface = 0xFF171A20.toInt()
        val accent = 0xFFB8F36B.toInt()
        val muted = 0xFF9AA1AD.toInt()
        window.statusBarColor = bg
        window.navigationBarColor = bg
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(24), dp(22), dp(20))
            setBackgroundColor(bg)
        }
        val heading = TextView(this).apply {
            text = "NSSC System"
            textSize = 28f
            setTextColor(-1)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        root.addView(heading)
        root.addView(TextView(this).apply {
            text = "Transmit audio from supported Android apps through your existing SSC connection."
            textSize = 14f
            setTextColor(muted)
            setPadding(0, dp(8), 0, dp(22))
        })
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(18))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(surface)
                cornerRadius = dp(20).toFloat()
            }
        }
        card.addView(TextView(this).apply {
            text = "SYSTEM AUDIO"
            textSize = 10f
            setTextColor(accent)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        status = TextView(this).apply {
            textSize = 15f
            setTextColor(-1)
            setPadding(0, dp(9), 0, dp(16))
        }
        card.addView(status)
        startButton = Button(this).apply {
            text = "Start system audio"
            isAllCaps = false
            setOnClickListener { startSystemAudio() }
        }
        stopButton = Button(this).apply {
            text = "Stop system audio"
            isAllCaps = false
            setOnClickListener {
                SystemAudioCaptureService.stop(this@SystemModeActivity)
                handler.postDelayed({ refreshState() }, 500)
            }
        }
        card.addView(startButton, LinearLayout.LayoutParams(-1, dp(48)))
        card.addView(stopButton, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(8) })
        root.addView(card)
        root.addView(TextView(this).apply {
            text = "Android 10 or newer is required. Some apps prevent playback capture. Android will ask for screen/audio capture permission before transmission starts."
            textSize = 12f
            setTextColor(muted)
            setPadding(dp(2), dp(16), dp(2), dp(20))
        })
        val spacer = android.view.View(this)
        root.addView(spacer, LinearLayout.LayoutParams(1, 0, 1f))
        val back = Button(this).apply {
            text = "Switch to NSSC Player"
            isAllCaps = false
            setOnClickListener {
                if (SystemAudioCaptureService.isCapturing()) {
                    SystemAudioCaptureService.stop(this@SystemModeActivity)
                }
                finish()
            }
        }
        root.addView(back, LinearLayout.LayoutParams(-1, dp(52)))
        setContentView(root)
        refreshState()
    }

    override fun onResume() {
        super.onResume()
        refreshState()
    }

    private fun startSystemAudio() {
        if (Build.VERSION.SDK_INT < 29) {
            Toast.makeText(this, "System audio capture requires Android 10 or newer.", Toast.LENGTH_LONG).show()
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED) {
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        } else requestProjection()
    }

    private fun requestProjection() {
        try {
            val manager = getSystemService(MediaProjectionManager::class.java)
            projectionLauncher.launch(manager.createScreenCaptureIntent())
        } catch (t: Throwable) {
            app.logBus.log("NSSC System permission request failed: ${t.javaClass.simpleName}: ${t.message}")
            Toast.makeText(this, "Could not request Android capture permission.", Toast.LENGTH_LONG).show()
        }
    }

    private fun refreshState() {
        val capturing = SystemAudioCaptureService.isCapturing()
        status.text = if (capturing) "Active · capturing Android playback and sending it through SSC."
            else "Ready · connect your USB Bluetooth transmitter and earbuds, then start capture."
        startButton.isEnabled = !capturing
        stopButton.isEnabled = capturing
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
