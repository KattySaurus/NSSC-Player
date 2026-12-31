package com.ssc.transmitter

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ListView
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager

/**
 * NSSC settings: adapter management, headphone discovery/pairing, SSC codec
 * configuration and diagnostics log. Everything here operates on the
 * application-scoped singletons in [SscApp], so changes apply immediately
 * and survive returning to the player.
 */
class SettingsActivity : AppCompatActivity() {

    private val app get() = applicationContext as SscApp
    private val hci get() = app.hci
    private val a2dp get() = app.a2dp

    private lateinit var statusView: TextView
    private lateinit var statusCard: TextView
    private val statusHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val statusTick = object : Runnable {
        override fun run() {
            updateStatusCard()
            refreshBtstackScanResults()
            refreshSystemAudioSwitch()
            statusHandler.postDelayed(this, 1000)
        }
    }
    private lateinit var deviceList: ListView
    private lateinit var scanList: ListView
    private lateinit var addrInput: EditText
    private lateinit var modeCards: LinearLayout
    private lateinit var bitrateSpinner: Spinner
    private lateinit var abrCheck: android.widget.CheckBox
    private lateinit var cfgLabel: TextView
    private lateinit var systemAudioSwitch: SwitchCompat
    private var updatingSystemAudioSwitch = false
    private lateinit var scanButton: Button
    private lateinit var connectButton: Button
    private lateinit var pairingHint: TextView
    private lateinit var manualAddressButton: Button
    private var connectPending = false
    private var scanInProgress = false
    private val scanTimeout = Runnable { finishScanUi("Scan timed out. Select any devices found or try again.") }

    private val systemAudioPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) requestSystemAudioProjection()
            else {
                setSystemAudioSwitchChecked(false)
                Toast.makeText(this, "Android audio permission is required for playback capture.", Toast.LENGTH_LONG).show()
            }
        }

    private val systemAudioProjectionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val data = result.data
            if (result.resultCode == Activity.RESULT_OK && data != null) {
                if (app.player.isPlaying) PlaybackService.sendCommand(this, "pause")
                try {
                    SystemAudioCaptureService.start(this, result.resultCode, data)
                    app.logBus.log("Experimental system-wide SSC capture requested")
                    statusHandler.postDelayed({ refreshSystemAudioSwitch() }, 500)
                } catch (t: Throwable) {
                    setSystemAudioSwitchChecked(false)
                    app.logBus.log("Could not start experimental system audio capture: " + t.javaClass.simpleName + ": " + t.message)
                    Toast.makeText(this, "System-wide SSC could not start. Check diagnostics.", Toast.LENGTH_LONG).show()
                }
            } else {
                setSystemAudioSwitchChecked(false)
                Toast.makeText(this, "System audio capture permission was not granted.", Toast.LENGTH_LONG).show()
            }
        }

    private val devices = mutableListOf<UsbDevice>()
    private val scanResults = mutableListOf<A2dpSource.DiscoveredDevice>()
    private var selectedAddr: String? = null
    private lateinit var deviceAdapter: ArrayAdapter<String>
    private lateinit var scanAdapter: ArrayAdapter<String>
    private val prefs by lazy { getSharedPreferences("ssc_transmitter", MODE_PRIVATE) }
    // All four negotiated SSC modes are supported. The 24-bit modes retain
    // their wide-PCM paths; Standard modes down-convert high-resolution sources
    // to signed PCM16 in FilePlayer before the standard SSC encoder.
    private val codecModes = listOf(
        A2dpSource.MODE_UHQ96,
        A2dpSource.MODE_HIFI48,
        A2dpSource.MODE_48,
        A2dpSource.MODE_44
    )

    private val statusListener: (String) -> Unit = { s ->
        runOnUiThread {
            statusView.text = s
            renderPairingHint(s)
            updateConnectState(s)
        }
    }

    private fun updateConnectState(status: String) {
        if (!connectPending) return
        val s = status.lowercase()
        val terminal = s.contains("streaming") || s.contains("stream started") ||
            s.contains("failed") || s.contains("error") || s.contains("disconnected") ||
            s.contains("adapter removed")
        if (terminal) {
            connectPending = false
            connectButton.isEnabled = true
            connectButton.text = "Pair & connect"
        }
    }

    private fun renderPairingHint(status: String = app.logBus.lastStatus) {
        val value = status.lowercase()
        pairingHint.text = when {
            value.contains("streaming") || value.contains("stream started") ->
                "Connected and streaming SSC audio. You can return to the player."
            value.contains("a2dp stream open") ->
                "Bluetooth link established. Finishing SSC stream setup…"
            value.contains("pairing") ->
                "Pairing with your headphones… Keep them nearby and accept any confirmation shown by the earbuds."
            value.contains("paired") && (value.contains("secur") || value.contains("authenticat")) ->
                "Paired. Securing the Bluetooth link before opening the audio connection…"
            value.contains("paired") || value.contains("pairing complete") ->
                "Bluetooth pairing complete. NSSC is setting up the audio connection…"
            value.contains("connected to") || value.contains("acl connected") ||
                value.contains("signalling connected") || value.contains("connecting") ->
                "Bluetooth link established. Completing audio setup… Keep the earbuds nearby."
            value.contains("failed") || value.contains("error") ->
                "Connection needs attention: $status. Check pairing mode and try again."
            value.contains("disconnect") ->
                "Not connected. Select your headphones or a saved pairing, then tap Pair & connect."
            else ->
                "Select your headphones below, then tap Pair & connect. Saved pairings can reconnect without scanning."
        }
    }

    private fun finishScanUi(message: String? = null) {
        scanInProgress = false
        app.bluetoothScanActive = false
        statusHandler.removeCallbacks(scanTimeout)
        if (::scanButton.isInitialized) { scanButton.text = "Scan nearby devices"; scanButton.isEnabled = true }
        if (message != null && ::pairingHint.isInitialized) pairingHint.text = message
    }

    /** Live STATUS card: codec/bitrate/kHz, link, adapter, player, paired MACs. */
    private fun updateStatusCard() {
        val a = app.a2dp
        val h = app.hci
        val p = app.player
        val sb = StringBuilder()
        sb.append("CODEC  ").append(
            if (a.negotiatedConfig != null)
                "SSC cfg=0x%02X (sink caps 0x%02X) | %s | %d kHz | %d kbps".format(
                    a.negotiatedConfig ?: 0, a.sinkCapsByte ?: 0, a.mode.name,
                    a.mode.sampleRate / 1000, a.streamBitrate / 1000)
            else "not negotiated - connect headphones first")
        sb.append('\n').append("LINK   ").append(
            when {
                a.connectedAddress == null -> "none"
                a.a2dpStarted -> "%s  STREAMING".format(a.connectedAddress)
                a.a2dpOpen -> "%s  connected, not streaming".format(a.connectedAddress)
                else -> "%s  ACL connected".format(a.connectedAddress)
            })
        sb.append('\n').append("ADAPT  ").append(
            if (h.isOpen) "%s  %s  init-responses=%d".format(
                app.adapterName ?: "?", h.adapterVidPid ?: "?", h.initCcCount)
            else "not open")
        if (h.isOpen && h.initCcCount == 0) {
            sb.append("\n       WARNING: adapter has not answered a single HCI command")
            sb.append("\n       (power? firmware? wrong interface?) - see diagnostics")
        }
        sb.append('\n').append("BTSTACK ").append(app.btstackStatus)
        sb.append('\n').append("PLAYER ").append(
            if (p.isPlaying) "playing: %s  buffer %d%%".format(p.fileName, p.bufferFillPct)
            else "stopped")
        val bonds = app.pairedAddresses()
        if (bonds.isNotEmpty()) sb.append('\n').append("PAIRED ").append(bonds.joinToString(", "))
        statusCard.text = sb.toString()
    }

    /** Copies descriptor dump + full log to the clipboard (no adb needed). */
    private fun copyDiagnostics() {
        val crashFile = java.io.File(getExternalFilesDir(null) ?: filesDir, "crash-latest.txt")
        val txt = buildString {
            append("NSSC DIAGNOSTICS\n")
            append("Persistent log: ${app.logBus.file?.absolutePath}\n\n")
            append(app.hci.lastDescriptorDump ?: "(no descriptor dump yet)\n")
            append("\n===== PERSISTENT LOG (survives app restarts) =====\n")
            append(app.logBus.file?.readText() ?: "(no log file yet)")
            append("\n===== JAVA CRASH REPORT =====\n")
            append(if (crashFile.exists()) crashFile.readText() else "(no Java uncaught exception recorded; a native crash may not create this file)")
        }
        val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText("nssc-diagnostics", txt))
        android.widget.Toast.makeText(this, "Persistent diagnostics copied - paste to chat",
            android.widget.Toast.LENGTH_LONG).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        // Edge-to-edge (targetSdk 36): keep content above the navigation bar.
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(
            findViewById<android.view.View>(R.id.rootView)) { v, insets ->
            val bars = insets.getInsets(
                androidx.core.view.WindowInsetsCompat.Type.systemBars())
            v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight,
                maxOf(v.paddingBottom, bars.bottom))
            insets
        }

        statusView = findViewById(R.id.setStatus)
        statusCard = TextView(this).apply {
            textSize = 11f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(getColor(R.color.text_secondary))
            setPadding(0, 8, 0, 0)
            text = "status: starting"
        }
        val diagnosticsPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = android.view.View.GONE
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(getColor(R.color.surface))
                cornerRadius = dp(16).toFloat()
            }
        }
        statusCard = TextView(this).apply {
            textSize = 11f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(getColor(R.color.text_secondary))
            setPadding(0, dp(4), 0, dp(10))
            text = "status: starting"
        }
        diagnosticsPanel.addView(statusCard)
        diagnosticsPanel.addView(android.widget.Button(this).apply {
            text = "Copy diagnostics"
            textSize = 13f
            isAllCaps = false
            minHeight = dp(44)
            backgroundTintList = android.content.res.ColorStateList.valueOf(getColor(R.color.surface_raised))
            setTextColor(getColor(R.color.brand))
            setOnClickListener { copyDiagnostics() }
        })
        val toolsButton = android.widget.Button(this).apply {
            text = "More settings tools  ·  Updates & diagnostics"
            textSize = 13f
            isAllCaps = false
            minHeight = dp(48)
            backgroundTintList = android.content.res.ColorStateList.valueOf(getColor(R.color.surface_raised))
            setTextColor(getColor(R.color.brand))
            setOnClickListener { anchor ->
                val menu = android.widget.PopupMenu(this@SettingsActivity, anchor)
                menu.menu.add("Diagnostics & troubleshooting").setOnMenuItemClickListener {
                    diagnosticsPanel.visibility =
                        if (diagnosticsPanel.visibility == android.view.View.VISIBLE)
                            android.view.View.GONE else android.view.View.VISIBLE
                    true
                }
                menu.menu.add("Check for updates").setOnMenuItemClickListener {
                    NsscUpdater(this@SettingsActivity).check()
                    true
                }
                menu.menu.add("Send feedback").setOnMenuItemClickListener {
                    val issuesUrl = "https://github.com/KattySaurus/NSSC-Player/issues"
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(issuesUrl)))
                    } catch (_: android.content.ActivityNotFoundException) {
                        Toast.makeText(this@SettingsActivity, "No browser is available to open the feedback page.", Toast.LENGTH_LONG).show()
                    }
                    true
                }
                menu.show()
            }
        }
        val settingsParent = statusView.parent as android.view.ViewGroup
        val statusIndex = settingsParent.indexOfChild(statusView)
        val appearancePanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(getColor(R.color.surface))
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), getColor(R.color.outline))
            }
        }
        appearancePanel.addView(TextView(this).apply {
            text = "APPEARANCE"
            textSize = 11f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(getColor(R.color.brand_variant))
        })
        appearancePanel.addView(TextView(this).apply {
            text = "Choose how NSSC looks"
            textSize = 13f
            setTextColor(getColor(R.color.text_secondary))
            setPadding(0, dp(4), 0, dp(8))
        })
        val appearanceSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@SettingsActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("System default", "Light", "Dark"))
            val saved = prefs.getString(AppAppearance.PREF_KEY, AppAppearance.SYSTEM)
            setSelection(when (saved) { AppAppearance.LIGHT -> 1; AppAppearance.DARK -> 2; else -> 0 })
        }
        appearancePanel.addView(appearanceSpinner,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)))
        appearanceSpinner.setOnItemSelectedListener(object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                val mode = when (position) { 1 -> AppAppearance.LIGHT; 2 -> AppAppearance.DARK; else -> AppAppearance.SYSTEM }
                if (prefs.getString(AppAppearance.PREF_KEY, AppAppearance.SYSTEM) != mode) {
                    prefs.edit().putString(AppAppearance.PREF_KEY, mode).apply()
                    AppAppearance.apply(this@SettingsActivity)
                    app.logBus.log("Appearance changed: $mode")
                }
            }
        })
        settingsParent.addView(appearancePanel, statusIndex + 1)

        val replayGainPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(getColor(R.color.surface))
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), getColor(R.color.outline))
            }
        }
        replayGainPanel.addView(TextView(this).apply {
            text = "AUDIO PROCESSING"
            textSize = 11f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(getColor(R.color.brand_variant))
        })
        replayGainPanel.addView(TextView(this).apply {
            text = "ReplayGain adjusts track loudness using embedded ReplayGain tags. It does not change the SSC codec output."
            textSize = 13f
            setTextColor(getColor(R.color.text_secondary))
            setPadding(0, dp(5), 0, dp(8))
        })
        val replayGainRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        replayGainRow.addView(TextView(this).apply {
            text = "Enable ReplayGain"
            textSize = 14f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(getColor(R.color.text_primary))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        val replayGainSwitch = SwitchCompat(this).apply {
            isChecked = prefs.getBoolean("replayGainEnabled", true)
        }
        replayGainRow.addView(replayGainSwitch)
        replayGainPanel.addView(replayGainRow)
        replayGainSwitch.setOnCheckedChangeListener { _, enabled ->
            prefs.edit().putBoolean("replayGainEnabled", enabled).apply()
            app.replayGainEnabled = enabled
            val track = app.currentTrack
            app.player.replayGainDb = if (enabled) track?.replayGainDb ?: 0f else 0f
            app.sourceSpecs = app.sourceSpecs.substringBefore(" · ReplayGain")
            if (enabled) track?.replayGainDb?.let {
                app.sourceSpecs += " · ReplayGain " + "%.1f dB".format(it)
            }
            app.logBus.log("ReplayGain " + if (enabled) "enabled" else "disabled")
            app.notifyPlaybackStateChanged()
        }
        settingsParent.addView(replayGainPanel, statusIndex + 2)

        val systemAudioPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(getColor(R.color.surface))
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), getColor(R.color.outline))
            }
        }
        val systemAudioHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        systemAudioHeader.addView(TextView(this).apply {
            text = "SYSTEM-WIDE SSC"
            textSize = 11f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(getColor(R.color.brand_variant))
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        systemAudioHeader.addView(TextView(this).apply {
            text = "EXPERIMENTAL"
            textSize = 10f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(getColor(R.color.section))
            setPadding(dp(9), dp(5), dp(9), dp(5))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(getColor(R.color.surface_raised))
                cornerRadius = dp(20).toFloat()
            }
        })
        systemAudioPanel.addView(systemAudioHeader)
        systemAudioPanel.addView(TextView(this).apply {
            text = "Transmit eligible audio from other Android apps using Samsung Seamless Codec. The regular player remains unchanged when this is off."
            textSize = 13f
            setTextColor(getColor(R.color.text_secondary))
            setPadding(0, dp(6), 0, dp(10))
        })
        val systemAudioRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        val systemAudioLabel = TextView(this).apply {
            text = "Enable system-wide SSC"
            textSize = 14f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(getColor(R.color.text_primary))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        systemAudioSwitch = SwitchCompat(this).apply {
            contentDescription = "Enable experimental system-wide SSC"
            isChecked = SystemAudioCaptureService.isCapturing()
        }
        systemAudioRow.addView(systemAudioLabel)
        systemAudioRow.addView(systemAudioSwitch)
        systemAudioPanel.addView(systemAudioRow)
        systemAudioPanel.addView(TextView(this).apply {
            text = "Android 10 or newer, an active SSC connection and capture permission are required. Some apps block playback capture. A persistent notification appears while capturing."
            textSize = 11f
            setTextColor(getColor(R.color.text_secondary))
            setPadding(0, dp(7), 0, 0)
        })
        systemAudioSwitch.setOnCheckedChangeListener { _, checked ->
            if (updatingSystemAudioSwitch) return@setOnCheckedChangeListener
            if (checked) enableSystemWideSsc() else disableSystemWideSsc()
        }
        settingsParent.addView(systemAudioPanel, statusIndex + 2)
        deviceList = findViewById(R.id.setDeviceList)
        scanList = findViewById(R.id.setScanList)
        // Headphone discovery and pairing live in the dedicated Bluetooth tab.
        // Keep the legacy views initialised for compatibility, but do not show a
        // second pairing interface in Settings.
        (scanList.parent?.parent as? android.view.View)?.visibility = android.view.View.GONE
        scanButton = findViewById(R.id.setBtnScan)
        connectButton = findViewById(R.id.setBtnConnect)
        pairingHint = TextView(this).apply {
            textSize = 12f
            setTextColor(getColor(R.color.text_secondary))
            setPadding(0, (6 * resources.displayMetrics.density).toInt(), 0, (8 * resources.displayMetrics.density).toInt())
            text = "Select your headphones below, then tap Pair & connect."
        }
        (scanList.parent as android.view.ViewGroup).addView(pairingHint, (scanList.parent as android.view.ViewGroup).indexOfChild(scanList))
        addrInput = findViewById(R.id.setAddrInput)
        manualAddressButton = findViewById(R.id.setBtnManualAddress)
        addrInput.visibility = android.view.View.GONE
        manualAddressButton.setOnClickListener {
            val show = addrInput.visibility != android.view.View.VISIBLE
            addrInput.visibility = if (show) android.view.View.VISIBLE else android.view.View.GONE
            manualAddressButton.text = if (show) "Hide manual address" else "Enter address manually"
            if (show) addrInput.requestFocus()
        }
        scanList.contentDescription = "Nearby Bluetooth headphones. Tap one to select it."
        deviceList.contentDescription = "USB Bluetooth adapters. Tap an adapter to open it."
        modeCards = findViewById(R.id.setModeCards)
        bitrateSpinner = findViewById(R.id.setBitrateSpinner)
        abrCheck = findViewById(R.id.setAbrCheck)
        cfgLabel = findViewById(R.id.setCfgLabel)

        deviceAdapter = ArrayAdapter(this, android.R.layout.simple_list_item_1)
        deviceList.adapter = deviceAdapter
        deviceList.isNestedScrollingEnabled = true
        scanList.isNestedScrollingEnabled = true
        // The lists live inside the settings ScrollView. Keep vertical drags
        // inside each fixed-height list instead of letting the parent steal them.
        listOf(deviceList, scanList).forEach { list ->
            list.setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN,
                    android.view.MotionEvent.ACTION_MOVE ->
                        view.parent?.requestDisallowInterceptTouchEvent(true)
                    android.view.MotionEvent.ACTION_UP,
                    android.view.MotionEvent.ACTION_CANCEL ->
                        view.parent?.requestDisallowInterceptTouchEvent(false)
                }
                false
            }
        }
        deviceList.setOnItemClickListener { _, _, pos, _ ->
            if (pos < devices.size) onDevicePicked(devices[pos])
        }

        scanAdapter = ArrayAdapter(this, android.R.layout.simple_list_item_1)
        scanList.adapter = scanAdapter
        scanList.choiceMode = ListView.CHOICE_MODE_SINGLE
        // Saved link keys make repeat connections possible without another scan.
        app.pairedAddresses().forEach { address ->
            scanResults.add(A2dpSource.DiscoveredDevice(address, "Previously paired"))
            scanAdapter.add("Previously paired\n$address")
        }
        scanAdapter.notifyDataSetChanged()
        scanList.setOnItemClickListener { _, _, pos, _ ->
            if (pos < scanResults.size) {
                scanList.setItemChecked(pos, true)
                selectedAddr = scanResults[pos].address
                addrInput.setText(selectedAddr)
                val label = scanResults[pos].name?.takeIf { it.isNotBlank() } ?: "headphones"
                pairingHint.text = "Selected $label. Tap Pair & connect."
            }
        }

        // Restore by the negotiated config byte, not a stale list index.
        // Restore an explicit saved mode; fresh installs default to HiFi.
        val savedConfig = prefs.getInt("sscModeConfig", -1)
        val savedMode = codecModes.indexOfFirst { it.configByte == savedConfig }
            .takeIf { it >= 0 } ?: codecModes.indexOf(A2dpSource.MODE_HIFI48)
        applyCodecSelection(savedMode, persist = false)

        // Dynamic (adaptive) bitrate toggle
        abrCheck.isChecked = prefs.getBoolean("abr", false)
        a2dp.adaptiveBitrate = abrCheck.isChecked
        abrCheck.setOnCheckedChangeListener { _, v ->
            prefs.edit().putBoolean("abr", v).apply()
            a2dp.adaptiveBitrate = v
            app.logBus.log("Adaptive bitrate: " + if (v) "ON (steps within selected mode)" else "OFF")
        }

        addrInput.setText(prefs.getString("lastAddr", ""))

        findViewById<Button>(R.id.setBtnRefresh).setOnClickListener { refreshDevices() }
        scanButton.setOnClickListener { onScan() }
        val btstackButton = Button(this).apply {
            text = if (app.btstackActive) "BTstack SSC active (default)" else "Retry BTstack startup"
            textSize = 12f
            isEnabled = !app.btstackActive
            setOnClickListener {
                isEnabled = false
                text = "Starting BTstack…"
                app.logBus.log("BTstack enable requested; preparing safe controller handover")
                Thread({
                    val result = try { app.enableBtstackBackend() } catch (t: Throwable) {
                        app.logBus.log("BTstack enable failed: ${t.javaClass.simpleName}: ${t.message}")
                        false
                    }
                    runOnUiThread {
                        if (result) {
                            text = "BTstack host starting…"
                            scanResults.clear()
                            app.btstackFound.clear()
                            scanAdapter.clear()
                            scanAdapter.add("BTstack starting. Wait for 'BTstack ready' before scanning.")
                            scanAdapter.notifyDataSetChanged()
                            Toast.makeText(this@SettingsActivity, "BTstack starting. Watch the status and diagnostics.", Toast.LENGTH_LONG).show()
                        } else {
                            text = "Retry BTstack startup"
                            Toast.makeText(this@SettingsActivity, "BTstack could not start. Check the stage shown above and copy diagnostics.", Toast.LENGTH_LONG).show()
                        }
                        isEnabled = !app.btstackActive || !result
                    }
                }, "nssc-btstack-enable").start()
            }
        }
        // Keep manual BTstack recovery with the USB adapter controls.
        val adapterActions = deviceList.parent as android.view.ViewGroup
        adapterActions.addView(btstackButton,
            android.view.ViewGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT))
        btstackButton.minWidth = 0
        val horizontalPadding = (12 * resources.displayMetrics.density).toInt()
        btstackButton.setPadding(horizontalPadding, btstackButton.paddingTop,
            horizontalPadding, btstackButton.paddingBottom)
        btstackButton.maxLines = 2
        btstackButton.isAllCaps = false
        connectButton.text = "Pair & connect"
        connectButton.setOnClickListener { onConnect() }
        findViewById<Button>(R.id.setBtnDisconnect).setOnClickListener { onDisconnect() }
        findViewById<Button>(R.id.setBtnClose).setOnClickListener { finish() }

        // Primary settings first; optional tools and diagnostics stay at the bottom.
        val closeButton = findViewById<Button>(R.id.setBtnClose)
        val closeIndex = settingsParent.indexOfChild(closeButton)
        settingsParent.addView(toolsButton, closeIndex)
        settingsParent.addView(diagnosticsPanel, closeIndex + 1)

        statusView.text = app.adapterName?.let { "$it - ${app.logBus.lastStatus}" }
            ?: "no adapter - ${app.logBus.lastStatus}"
    }

    override fun onResume() {
        super.onResume()
        app.logBus.addStatusListener(statusListener)
        statusHandler.post(statusTick)
        refreshDevices()
    }

    override fun onPause() {
        super.onPause()
        app.logBus.removeStatusListener(statusListener)
        statusHandler.removeCallbacks(statusTick)
    }

    // ------------------------------------------------------------------ adapter

    private fun refreshDevices() {
        val um = app.usbManager
        devices.clear()
        devices.addAll(um.deviceList.values)
        deviceAdapter.clear()
        if (devices.isEmpty()) {
            deviceAdapter.add("(no USB devices - plug the adapter in)")
        } else {
            devices.forEachIndexed { i, d ->
                deviceAdapter.add("#%d %04X:%04X %s".format(
                    i, d.vendorId, d.productId, d.productName ?: d.deviceName))
            }
        }
        deviceAdapter.notifyDataSetChanged()
        statusView.text = app.adapterName?.let { "$it - ${app.logBus.lastStatus}" }
            ?: "no adapter - ${app.logBus.lastStatus}"
    }

    private fun onDevicePicked(device: UsbDevice) {
        try {
            app.logBus.log("--- descriptors ---")
            app.logBus.log(hci.dumpDescriptors(app.usbManager, device))
            if (app.usbManager.hasPermission(device)) {
                app.openAdapter(device)
            } else {
                app.logBus.log("Requesting USB permission ...")
                app.requestPermission(device)
            }
        } catch (e: Exception) {
            app.logBus.log("onDevicePicked error: ${e.stackTraceToString().take(800)}")
            Toast.makeText(this, "Adapter open failed (see log)", Toast.LENGTH_LONG).show()
        }
    }

    // ------------------------------------------------------------------ discovery

    private fun refreshBtstackScanResults() {
        if (!app.btstackActive) return
        val found = app.btstackFound.toList()
        val labels = found.map { d ->
            val name = d.name.ifBlank { "Name not yet available" }
            "$name\n${d.address}  RSSI ${d.rssi} dBm"
        }
        val current = (0 until scanAdapter.count).map { scanAdapter.getItem(it) }
        if (labels != current) {
            scanResults.clear()
            scanResults.addAll(found.map {
                A2dpSource.DiscoveredDevice(it.address, it.name.takeIf { n -> n.isNotBlank() })
            })
            scanAdapter.clear()
            if (labels.isEmpty() && !app.bluetoothScanActive && app.btstackStatus.contains("scan complete", true)) {
                scanAdapter.add("No devices found. Put your earbuds in pairing mode and scan again.")
            } else {
                labels.forEach { scanAdapter.add(it) }
            }
            scanAdapter.notifyDataSetChanged()
        }
        // Do not trust the previous scan's status string; wait for this inquiry's active flag to clear.
        if (scanInProgress && !app.bluetoothScanActive &&
            app.btstackStatus.contains("scan complete", ignoreCase = true)) {
            finishScanUi(if (found.isEmpty())
                "No headphones found. Put them in pairing mode and try again."
            else "Found ${found.size} device(s). Tap your headphones, then Pair & connect.")
        }
    }

    private fun onScan() {
        if (scanInProgress) {
            if (app.btstackActive) app.btstack.stopInquiry() else a2dp.inquiryCancel()
            finishScanUi("Scan cancelled. Select a result or scan again.")
            return
        }
        if (!hci.isOpen) {
            Toast.makeText(this, "Connect the USB Bluetooth transmitter first", Toast.LENGTH_SHORT).show()
            return
        }
        scanInProgress = true
        scanButton.text = "Stop scan"
        scanResults.clear()
        app.btstackFound.clear()
        scanAdapter.clear()
        scanAdapter.add("Searching nearby Bluetooth devices…")
        scanAdapter.notifyDataSetChanged()
        pairingHint.text = "Searching nearby. Put your earbuds in pairing mode; discovered names will appear here."
        statusHandler.removeCallbacks(scanTimeout)
        statusHandler.postDelayed(scanTimeout, 30_000)
        if (app.btstackActive) {
            app.bluetoothScanActive = true
            if (!app.btstack.startInquiry(4)) {
                app.bluetoothScanActive = false
                finishScanUi("Bluetooth host is not ready. Wait a moment and retry.")
            }
            return
        }
        a2dp.inquiry(4) { found ->
            runOnUiThread {
                finishScanUi(if (found.isEmpty()) "No headphones found. Put them in pairing mode and try again." else "Found ${found.size} device(s). Tap your headphones, then Pair & connect.")
                scanResults.clear()
                scanResults.addAll(found)
                scanAdapter.clear()
                if (found.isEmpty()) scanAdapter.add("No devices found. Try again with headphones in pairing mode.")
                else found.forEach { device ->
                    val label = device.name?.takeIf { it.isNotBlank() } ?: "Name unavailable"
                    scanAdapter.add("$label\n${device.address}")
                }
                scanAdapter.notifyDataSetChanged()
                app.logBus.log("Scan done: ${found.size} device(s). Select one, then Pair & connect.")
            }
        }
    }

    private fun onConnect() {
        if (connectPending) return
        val manualAddress = addrInput.text.toString().trim()
        val addr = manualAddress.ifEmpty { selectedAddr }
        if (addr == null) {
            Toast.makeText(this, "Enter or scan a BD_ADDR first", Toast.LENGTH_SHORT).show()
            return
        }
        if (!hci.isOpen) {
            Toast.makeText(this, "Open an adapter first", Toast.LENGTH_SHORT).show()
            return
        }
        if (!addr.matches(Regex("(?i)^[0-9a-f]{2}(:[0-9a-f]{2}){5}$"))) {
            addrInput.error = "Use AA:BB:CC:DD:EE:FF"
            addrInput.visibility = android.view.View.VISIBLE
            manualAddressButton.text = "Hide manual address"
            return
        }
        addrInput.error = null
        prefs.edit().putString("lastAddr", addr).apply()
        app.logBus.log("Connect requested: $addr (mode=${a2dp.mode.name} " +
            "${a2dp.bitrate} bps cfg=0x%02X)".format(a2dp.mode.configByte))
        connectPending = true
        connectButton.isEnabled = false
        connectButton.text = "Connecting…"
        pairingHint.text = "Connecting to $addr. Keep the earbuds awake and nearby."
        val accepted = if (app.btstackActive) {
            app.btstack.configureAudio(a2dp.mode, a2dp.bitrate) { a2dp.pcmSource }
            app.btstack.connect(addr)
        } else a2dp.connect(addr)
        if (!accepted) {
            connectPending = false
            connectButton.isEnabled = true
            connectButton.text = "Pair & connect"
            pairingHint.text = "Connection request rejected. Check the adapter status and retry."
            Toast.makeText(this, "Bluetooth host rejected the connection request", Toast.LENGTH_LONG).show()
        }
    }

    private fun onDisconnect() {
        connectPending = false
        connectButton.isEnabled = true
        connectButton.text = "Pair & connect"
        if (app.btstackActive) app.btstack.disconnect() else a2dp.disconnect()
    }

    // ------------------------------------------------------------------ codec

    private fun applyCodecSelection(idx: Int, persist: Boolean = true) {
        if (SystemAudioCaptureService.isCapturing()) {
            Toast.makeText(this, "Stop system-wide SSC before changing codec mode.", Toast.LENGTH_LONG).show()
            return
        }
        val mode = codecModes[idx]
        if (app.player.isPlaying || app.player.hasPendingPcm) {
            Toast.makeText(this, "Stop playback before changing the SSC output mode", Toast.LENGTH_LONG).show()
            renderCodecModes(codecModes.indexOfFirst { it.configByte == a2dp.mode.configByte }.coerceAtLeast(0))
            return
        }
        if (persist) prefs.edit().putInt("sscModeConfig", mode.configByte).putInt("modeIdx", idx).apply()
        a2dp.mode = mode
        a2dp.bitrate = mode.defaultBitrate
        renderCodecModes(idx)
        updateBitrateSpinner(mode)
        if (app.btstackActive) {
            app.btstack.configureAudio(mode, mode.defaultBitrate) { a2dp.pcmSource }
        } else if (a2dp.connectedAddress != null) {
            app.logBus.log("SSC mode changed on legacy backend; disconnect and reconnect to renegotiate")
            a2dp.disconnect()
            Toast.makeText(this, "Codec changed. Reconnect your headphones to renegotiate SSC.", Toast.LENGTH_LONG).show()
        }
        app.logBus.log("SSC output selected: ${mode.name}, ${mode.sampleRate} Hz / ${mode.bitsPerSample}-bit")
    }

    private fun renderCodecModes(selectedIndex: Int) {
        modeCards.removeAllViews()
        codecModes.forEachIndexed { index, mode ->
            val selected = index == selectedIndex
            val card = com.google.android.material.card.MaterialCardView(this).apply {
                setRadius(dp(13).toFloat())
                setCardElevation(0f)
                setStrokeWidth(dp(if (selected) 2 else 1))
                setStrokeColor(if (selected) getColor(R.color.brand) else getColor(R.color.outline))
                setCardBackgroundColor(if (selected) getColor(R.color.surface_raised) else getColor(R.color.surface))
                isClickable = true
                isFocusable = true
                contentDescription = "${mode.name}, ${if (selected) "selected" else "not selected"}"
                setOnClickListener { applyCodecSelection(index) }
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(dp(13), dp(11), dp(13), dp(11))
            }
            val marker = TextView(this).apply {
                text = if (selected) "●" else "○"
                textSize = 19f
                setTextColor(if (selected) getColor(R.color.brand) else getColor(R.color.text_secondary))
                setPadding(0, 0, dp(12), 0)
            }
            val textColumn = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val title = TextView(this).apply {
                text = when (mode.configByte) {
                    0x20 -> "SSC Standard · 44.1 kHz"
                    0x10 -> "SSC Standard · 48 kHz"
                    0x04 -> "SSC HiFi · 48 kHz"
                    else -> "SSC UHQ · 96 kHz"
                }
                textSize = 14f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(getColor(R.color.text_primary))
            }
            val detail = TextView(this).apply {
                text = "${mode.bitsPerSample}-bit PCM  ·  ${mode.bitrates.joinToString(" / ") { "${it / 1000}" }} kbps"
                textSize = 11f
                setTextColor(getColor(R.color.text_secondary))
                setPadding(0, dp(3), 0, 0)
            }
            textColumn.addView(title)
            textColumn.addView(detail)
            row.addView(marker)
            row.addView(textColumn)
            card.addView(row)
            modeCards.addView(card, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(7) })
        }
    }

    private fun setSystemAudioSwitchChecked(checked: Boolean) {
        if (!::systemAudioSwitch.isInitialized) return
        updatingSystemAudioSwitch = true
        systemAudioSwitch.isChecked = checked
        updatingSystemAudioSwitch = false
    }

    private fun refreshSystemAudioSwitch() {
        if (!::systemAudioSwitch.isInitialized) return
        val capturing = SystemAudioCaptureService.isCapturing()
        if (systemAudioSwitch.isChecked != capturing) setSystemAudioSwitchChecked(capturing)
    }

    private fun enableSystemWideSsc() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            setSystemAudioSwitchChecked(false)
            Toast.makeText(this, "System playback capture requires Android 10 or newer.", Toast.LENGTH_LONG).show()
            return
        }
        if (!app.hci.isOpen || !app.btstackActive || !app.btstack.sscReady) {
            setSystemAudioSwitchChecked(false)
            Toast.makeText(this, "Connect the USB adapter and SSC headphones before enabling system-wide SSC.", Toast.LENGTH_LONG).show()
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            systemAudioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        } else {
            requestSystemAudioProjection()
        }
    }

    private fun requestSystemAudioProjection() {
        try {
            val manager = getSystemService(MediaProjectionManager::class.java)
            systemAudioProjectionLauncher.launch(manager.createScreenCaptureIntent())
        } catch (t: Throwable) {
            setSystemAudioSwitchChecked(false)
            app.logBus.log("System audio permission flow failed: " + t.javaClass.simpleName + ": " + t.message)
            Toast.makeText(this, "Android could not start the system audio permission flow.", Toast.LENGTH_LONG).show()
        }
    }

    private fun disableSystemWideSsc() {
        SystemAudioCaptureService.stop(this)
        app.logBus.log("Experimental system-wide SSC disabled by user")
        setSystemAudioSwitchChecked(false)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun updateBitrateSpinner(m: A2dpSource.Mode) {
        val names = m.bitrates.map { "%d kbps".format(it / 1000) }
        bitrateSpinner.adapter = ArrayAdapter(this,
            android.R.layout.simple_spinner_item, names).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        val defIdx = m.bitrates.indexOfFirst { it == m.defaultBitrate }
        if (defIdx >= 0) bitrateSpinner.setSelection(defIdx)
        bitrateSpinner.onItemSelectedListener =
            object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: android.widget.AdapterView<*>?, v: android.view.View?, pos: Int, id: Long) {
                    if (SystemAudioCaptureService.isCapturing()) {
                        Toast.makeText(this@SettingsActivity, "Stop system-wide SSC before changing bitrate.", Toast.LENGTH_LONG).show()
                        updateBitrateSpinner(m)
                        return
                    }
                    if (pos !in m.bitrates.indices) return
                    a2dp.bitrate = m.bitrates[pos]
                    showCfg(m)
                    if (app.btstackActive) app.btstack.configureAudio(m, a2dp.bitrate) { a2dp.pcmSource }
                }
                override fun onNothingSelected(p: android.widget.AdapterView<*>?) {}
            }
        showCfg(m)
    }

    private fun showCfg(m: A2dpSource.Mode) {
        cfgLabel.text = "AVDTP mode 0x%02X  ·  %d Hz  ·  %d-bit  ·  %d kbps top rate".format(
            m.configByte, m.sampleRate, m.bitsPerSample, a2dp.bitrate / 1000)
    }
}