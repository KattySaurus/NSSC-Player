package com.ssc.transmitter

import android.app.Application
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

/** Custom action used for the USB permission PendingIntent broadcast. */
const val ACTION_USB_PERMISSION = "android.hardware.usb.action.USB_PERMISSION"

/**
 * Central log + status bus. Activities subscribe in onResume and unsubscribe
 * in onPause; every log line also goes to a timestamped file for evidence.
 */
class LogBus {
    private val logListeners = CopyOnWriteArrayList<(String) -> Unit>()
    private val statusListeners = CopyOnWriteArrayList<(String) -> Unit>()
    private val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    private val fileLock = Any()

    /** Append-only across launches: diagnostics are never truncated on restart. */
    var file: File? = null
        set(value) { synchronized(fileLock) { field = value } }

    @Volatile
    var lastStatus: String = "starting"
        private set

    fun log(msg: String) {
        val line = "${fmt.format(Date())} $msg"
        Log.d("Nssc", msg)
        try {
            synchronized(fileLock) {
                val target = file
                if (target != null) FileOutputStream(target, true).use { stream ->
                    stream.write((line + "\n").toByteArray(StandardCharsets.UTF_8))
                    stream.fd.sync()
                }
            }
        } catch (e: Exception) { Log.e("Nssc", "Could not persist diagnostic line", e) }
        for (l in logListeners) try { l(line) } catch (_: Exception) {}
    }

    fun status(s: String) {
        lastStatus = s
        for (l in statusListeners) try { l(s) } catch (_: Exception) {}
    }

    fun addLogListener(l: (String) -> Unit) { logListeners.add(l) }
    fun removeLogListener(l: (String) -> Unit) { logListeners.remove(l) }
    fun addStatusListener(l: (String) -> Unit) { statusListeners.add(l) }
    fun removeStatusListener(l: (String) -> Unit) { statusListeners.remove(l) }
}

/**
 * Application scope: owns the USB HCI transport, the A2DP/SSC source and the
 * file player so they survive activity switches (player <-> settings).
 *
 * Also runs the USB auto-connect flow: when an adapter with an HCI interface
 * appears (app start or attach broadcast), it is opened automatically; if
 * permission has not been granted yet, the system dialog is shown exactly
 * once per device (per session).
 */
class SscApp : Application() {

    companion object {
        lateinit var instance: SscApp
            private set
    }

    val logBus = LogBus()
    private val playbackStateListeners = CopyOnWriteArrayList<() -> Unit>()
    fun addPlaybackStateListener(listener: () -> Unit) { playbackStateListeners.add(listener) }
    fun removePlaybackStateListener(listener: () -> Unit) { playbackStateListeners.remove(listener) }
    fun notifyPlaybackStateChanged() {
        playbackStateListeners.forEach { listener ->
            try { listener() } catch (t: Throwable) {
                logBus.log("Playback UI listener failed: ${t.javaClass.simpleName}: ${t.message}")
            }
        }
    }
    // Playback state is application-scoped so the foreground service and UI
    // operate on the same queue and current track across Activity recreation.
    val playbackQueue = PlaybackQueue<Track>({ it.uri.toString() }, { it.folderPath })
    val libraryTracks = mutableListOf<Track>()
    @Volatile var currentTrack: Track? = null
    @Volatile var pausedPositionMs: Long = 0L
    @Volatile var playbackPaused: Boolean = false
    @Volatile var replayGainEnabled: Boolean = true
    @Volatile var sourceSpecs: String = ""
    val hci: UsbHciManager by lazy { UsbHciManager { logBus.log(it) } }
    val a2dp: A2dpSource by lazy {
        A2dpSource(hci, this, { logBus.log(it) }, { logBus.status(it) })
    }
    val player: FilePlayer by lazy { FilePlayer(this).apply {
        onDiagnostic = { logBus.log("Playback: $it") }
        peqProcessor = PeqStore.loadActiveProcessor(this@SscApp, targetRate)
    } }
    val btstackFound = CopyOnWriteArrayList<BtstackBackend.DiscoveredDevice>()
    @Volatile var bluetoothFlowStatus: String = "Waiting for USB Bluetooth adapter"
    @Volatile var bluetoothScanActive: Boolean = false
    @Volatile var btstackActive = false
        private set
    @Volatile private var savedDeviceAutoConnectAttempted = false
    private val bluetoothRecoveryHandler = Handler(Looper.getMainLooper())
    @Volatile private var playbackRecoveryAddress: String? = null
    private var playbackRecoveryAttempts = 0
    private var playbackRecoveryRestarted = false
    private var playbackRecoveryGeneration = 0
    private var playbackRecoveryTask: Runnable? = null
    private var manualReconnectGeneration = 0
    private var manualReconnectTask: Runnable? = null
    @Volatile var btstackStatus: String = "Not enabled"
        private set
    val btstack: BtstackBackend by lazy {
        BtstackBackend(this, hci, { logBus.log(it) },
            { device ->
                val index = btstackFound.indexOfFirst { it.address == device.address }
                if (index >= 0) btstackFound[index] = device else btstackFound.add(device)
            },
            { state ->
                btstackStatus = state
                val normalized = state.lowercase()
                if (!savedDeviceAutoConnectAttempted && player.isPlaying &&
                    normalized.startsWith("btstack ready:")) {
                    // One attempt per app process; never reclaim the earbuds in the background.
                    savedDeviceAutoConnectAttempted = true
                    val savedAddress = getSharedPreferences("ssc_transmitter", Context.MODE_PRIVATE)
                        .getString("lastAddr", null)
                    if (!savedAddress.isNullOrBlank()) {
                        try {
                            btstack.configureAudio(a2dp.mode, a2dp.bitrate) { a2dp.pcmSource }
                            val queued = btstack.connect(savedAddress)
                            bluetoothFlowStatus = if (queued) {
                                "Reconnecting to saved device · $savedAddress"
                            } else {
                                "Saved device reconnect could not be started · connect manually"
                            }
                            logBus.log(if (queued) {
                                "App-start reconnect queued for saved Bluetooth device $savedAddress"
                            } else {
                                "App-start reconnect request rejected for $savedAddress"
                            })
                        } catch (t: Throwable) {
                            bluetoothFlowStatus = "Saved device reconnect failed · ${t.message ?: t.javaClass.simpleName}"
                            logBus.log("App-start saved-device reconnect exception: ${t.stackTraceToString().take(1000)}")
                        }
                    }
                }
                bluetoothFlowStatus = when {
                    normalized.contains("stream started") ||
                        normalized.contains("media transport ready") -> {
                        cancelPlaybackReconnect("SSC stream restored", disconnect = false)
                        "Connected · SSC stream ready"
                    }
                    normalized.contains("disconnected") || normalized.contains("stream stopped") ->
                        "Disconnected · scan and reconnect when ready"
                    normalized.contains("failed") || normalized.contains("error") -> {
                        schedulePlaybackReconnectRetry("BTstack reported $state", 1500L)
                        "Connection needs attention · $state"
                    }
                    normalized.contains("connected") || normalized.contains("avdtp") ||
                        normalized.contains("signalling") ->
                        "Bluetooth link established · negotiating A2DP and SSC"
                    normalized.contains("connecting") ->
                        "Connecting · establishing Bluetooth link"
                    normalized.contains("scan complete") -> {
                        bluetoothScanActive = false
                        "Found ${btstackFound.size} device(s) · names may still be resolving"
                    }
                    else -> bluetoothFlowStatus
                }
                logBus.status("BTstack: $state")
                logBus.log("BTstack state: $state")
            }).apply {
                onUnexpectedDisconnect = { address -> beginPlaybackReconnect(address) }
                // The BTstack host is application-scoped, so AVRCP commands
                // must not depend on PlayerActivity being created or resumed.
                onRemoteCommand = { operation, pressed ->
                    PlaybackService.handleAvrcpOperation(operation, pressed)
                }
            }
    }

    /**
     * User-requested recovery for a stale BTstack peer/profile state.
     * Unlike automatic recovery, this is explicitly user initiated and may
     * restart the BTstack host even when media is paused. USB HCI stays open.
     */
    fun reconnectBtstack(address: String): Boolean {
        if (address.isBlank() || !btstackActive || !hci.isOpen) return false
        bluetoothRecoveryHandler.post {
            // Supersede any previous manual or active-playback recovery attempt.
            manualReconnectGeneration++
            manualReconnectTask?.let { bluetoothRecoveryHandler.removeCallbacks(it) }
            manualReconnectTask = null
            playbackRecoveryGeneration++
            playbackRecoveryTask?.let { bluetoothRecoveryHandler.removeCallbacks(it) }
            playbackRecoveryTask = null
            playbackRecoveryAddress = null
            playbackRecoveryAttempts = 0
            playbackRecoveryRestarted = false
            try {
                if (bluetoothScanActive) {
                    btstack.stopInquiry()
                    bluetoothScanActive = false
                }
                bluetoothFlowStatus = "Resetting Bluetooth host before reconnecting…"
                logBus.log("Manual reconnect requested for $address; restarting BTstack while retaining USB HCI")
                if (!btstack.restart()) throw IllegalStateException("BTstack restart was rejected")

                val generation = manualReconnectGeneration
                var readinessChecks = 0
                lateinit var task: Runnable
                task = Runnable {
                    if (generation != manualReconnectGeneration) return@Runnable
                    if (!hci.isOpen || !btstack.running) {
                        manualReconnectTask = null
                        bluetoothFlowStatus = "Bluetooth adapter or BTstack host is unavailable"
                        logBus.log("Manual reconnect aborted: USB HCI or BTstack host stopped")
                        return@Runnable
                    }
                    if (!btstack.hostReady) {
                        if (readinessChecks++ < 40) {
                            bluetoothRecoveryHandler.postDelayed(task, 250L)
                        } else {
                            manualReconnectTask = null
                            bluetoothFlowStatus = "BTstack initialisation timed out · retry reconnect"
                            logBus.log("Manual reconnect timed out waiting for BTstack host readiness")
                        }
                        return@Runnable
                    }
                    try {
                        btstack.configureAudio(a2dp.mode, a2dp.bitrate) { a2dp.pcmSource }
                        val accepted = btstack.connect(address)
                        bluetoothFlowStatus = if (accepted) {
                            "Reconnecting to saved device · $address"
                        } else {
                            "Reconnect request rejected · tap reconnect to retry"
                        }
                        logBus.log("Manual reconnect after BTstack reset accepted=$accepted address=$address")
                    } catch (t: Throwable) {
                        bluetoothFlowStatus = "Reconnect failed · ${t.message ?: t.javaClass.simpleName}"
                        logBus.log("Manual BTstack reconnect failed safely: ${t.stackTraceToString().take(1000)}")
                    } finally {
                        manualReconnectTask = null
                    }
                }
                manualReconnectTask = task
                bluetoothRecoveryHandler.postDelayed(task, 250L)
            } catch (t: Throwable) {
                manualReconnectTask = null
                bluetoothFlowStatus = "BTstack reset failed · ${t.message ?: t.javaClass.simpleName}"
                logBus.log("Manual BTstack reset failed safely: ${t.stackTraceToString().take(1000)}")
            }
        }
        return true
    }

    /**
     * Recover an unexpected BTstack peer disconnect only when NSSC media was
     * actively playing at the instant the link dropped. Paused/stopped sessions
     * are left alone so Android can own the earbuds without NSSC reclaiming them.
     */
    private fun beginPlaybackReconnect(address: String) {
        bluetoothRecoveryHandler.post {
            if (!player.isPlaying) {
                logBus.log("Automatic Bluetooth recovery suppressed: media was not actively playing")
                return@post
            }
            if (playbackRecoveryAddress != null) return@post
            playbackRecoveryAddress = address
            playbackRecoveryAttempts = 0
            playbackRecoveryRestarted = false
            logBus.log("Unexpected Bluetooth disconnect during active playback; bounded recovery started for $address")
            schedulePlaybackReconnectRetry("unexpected disconnect", 1200L)
        }
    }

    private fun schedulePlaybackReconnectRetry(reason: String, delayMs: Long) {
        bluetoothRecoveryHandler.post {
            val address = playbackRecoveryAddress ?: return@post
            playbackRecoveryTask?.let { bluetoothRecoveryHandler.removeCallbacks(it) }
            val generation = playbackRecoveryGeneration
            val task = Runnable {
                if (generation != playbackRecoveryGeneration ||
                    playbackRecoveryAddress != address) return@Runnable
                if (!player.isPlaying) {
                    cancelPlaybackReconnect("media playback stopped", disconnect = true)
                    return@Runnable
                }
                if (btstack.sscReady) {
                    cancelPlaybackReconnect("SSC stream already restored", disconnect = false)
                    return@Runnable
                }
                if (!btstack.running || !hci.isOpen) {
                    cancelPlaybackReconnect("Bluetooth host or USB adapter unavailable", disconnect = false)
                    return@Runnable
                }
                // A dropped peer can leave native profile state wedged. Restart the
                // host once per active-playback recovery episode while keeping USB open.
                if (!playbackRecoveryRestarted) {
                    playbackRecoveryRestarted = true
                    try {
                        logBus.log("Restarting BTstack after unexpected active-playback disconnect")
                        if (!btstack.restart()) throw IllegalStateException("BTstack restart was rejected")
                        schedulePlaybackReconnectRetry("BTstack restart settling", 1800L)
                    } catch (t: Throwable) {
                        logBus.log("BTstack recovery restart failed safely: ${t.javaClass.simpleName}: ${t.message}")
                        schedulePlaybackReconnectRetry("BTstack restart failed", 2500L)
                    }
                    return@Runnable
                }
                if (!btstack.hostReady) {
                    schedulePlaybackReconnectRetry("waiting for BTstack host readiness", 1000L)
                    return@Runnable
                }
                if (playbackRecoveryAttempts >= 3) {
                    logBus.log("Automatic Bluetooth recovery exhausted after 3 attempts; manual reconnect remains available")
                    cancelPlaybackReconnect("automatic recovery exhausted", disconnect = false)
                    bluetoothFlowStatus = "Disconnected · tap reconnect"
                    return@Runnable
                }

                playbackRecoveryAttempts++
                try {
                    btstack.configureAudio(a2dp.mode, a2dp.bitrate) { a2dp.pcmSource }
                    val accepted = btstack.connect(address)
                    logBus.log("Active-playback reconnect attempt $playbackRecoveryAttempts/3 accepted=$accepted reason=$reason")
                    if (!accepted) {
                        schedulePlaybackReconnectRetry("connect request rejected", 2500L)
                    } else {
                        // If BTstack never reports a terminal failure, clear the
                        // stale in-flight request before the next bounded attempt.
                        val watchdog = Runnable {
                            if (generation != playbackRecoveryGeneration ||
                                playbackRecoveryAddress != address) return@Runnable
                            if (!player.isPlaying) {
                                cancelPlaybackReconnect("media playback stopped", disconnect = true)
                            } else if (!btstack.sscReady) {
                                logBus.log("Reconnect attempt timed out without an SSC stream; resetting the pending BTstack link")
                                btstack.disconnect()
                                schedulePlaybackReconnectRetry("connection attempt timed out", 1500L)
                            }
                        }
                        playbackRecoveryTask = watchdog
                        bluetoothRecoveryHandler.postDelayed(watchdog, 15000L)
                    }
                } catch (t: Throwable) {
                    logBus.log("Active-playback reconnect exception: ${t.javaClass.simpleName}: ${t.message}")
                    schedulePlaybackReconnectRetry("reconnect exception", 2500L)
                }
            }
            playbackRecoveryTask = task
            bluetoothRecoveryHandler.postDelayed(task, delayMs)
        }
    }

    /** Called by PlaybackService immediately when the user pauses/stops playback. */
    fun cancelPlaybackReconnect(reason: String, disconnect: Boolean = true) {
        bluetoothRecoveryHandler.post {
            val hadRecovery = playbackRecoveryAddress != null
            playbackRecoveryGeneration++
            playbackRecoveryTask?.let { bluetoothRecoveryHandler.removeCallbacks(it) }
            playbackRecoveryTask = null
            playbackRecoveryAddress = null
            playbackRecoveryAttempts = 0
            playbackRecoveryRestarted = false
            if (hadRecovery) {
                logBus.log("Automatic Bluetooth recovery cancelled: $reason")
                if (disconnect && btstack.running) btstack.disconnect()
            }
        }
    }

    /** Release USB Bluetooth only when the app task is actually closed while idle. */
    fun shutdownBluetoothForIdleClose() {
        bluetoothRecoveryHandler.post {
            if (player.isPlaying || SystemAudioCaptureService.isCapturing()) {
                logBus.log("Idle-close Bluetooth shutdown suppressed because audio is active")
                return@post
            }
            playbackRecoveryGeneration++
            playbackRecoveryTask?.let { bluetoothRecoveryHandler.removeCallbacks(it) }
            playbackRecoveryTask = null
            playbackRecoveryAddress = null
            playbackRecoveryAttempts = 0
            playbackRecoveryRestarted = false
            try {
                if (btstackActive) {
                    btstack.stop()
                    btstackActive = false
                    btstackStatus = "Stopped while app task is closed"
                }
            } catch (t: Throwable) {
                logBus.log("BTstack idle shutdown failed safely: ${t.javaClass.simpleName}: ${t.message}")
            }
            try { hci.close() } catch (t: Throwable) {
                logBus.log("USB HCI idle shutdown failed safely: ${t.javaClass.simpleName}: ${t.message}")
            }
        }
    }

    /** Switch controller ownership from the legacy protocol engine to BTstack. */
    @Synchronized fun enableBtstackBackend(): Boolean {
        if (btstackActive) return true
        if (!hci.isOpen) { logBus.log("BTstack switch refused: USB adapter is not open"); return false }
        if (hci.initCcCount < 9) { logBus.log("BTstack switch refused: USB adapter initialisation is incomplete (${hci.initCcCount}/9 HCI command responses)"); return false }
        // Check JNI availability before shutting down the legacy stack. A missing
        // ABI/library must never turn a settings-button tap into an app crash.
        val backend = try { btstack } catch (t: Throwable) {
            logBus.log("BTstack backend construction failed: ${t.javaClass.simpleName}: ${t.message}")
            return false
        }
        if (!backend.prepare()) {
            logBus.log("BTstack not enabled; legacy A2DP remains active")
            return false
        }
        btstackStatus = "Stopping legacy Bluetooth engine…"
        logBus.log("Stopping legacy A2DP engine before handing HCI ownership to BTstack")
        try { a2dp.shutdown() } catch (t: Throwable) {
            btstackStatus = "Handover blocked: legacy engine did not stop"
            logBus.log("Legacy A2DP shutdown error: ${t.javaClass.simpleName}: ${t.message}")
            return false
        }
        val started = try { backend.start() } catch (t: Throwable) {
            logBus.log("BTstack start failed safely: ${t.javaClass.simpleName}: ${t.message}")
            false
        }
        btstackActive = started
        btstackStatus = if (started) "Starting BTstack host…" else "BTstack start failed; restart required"
        if (!started) logBus.log("BTstack failed to start; restart app to restore legacy backend")
        return started
    }

    @Volatile
    var adapterName: String? = null

    /** BD_ADDRs of devices this app has paired (stored link keys). */
    fun pairedAddresses(): List<String> =
        getSharedPreferences("ssc_transmitter", Context.MODE_PRIVATE).all.keys
            .filter { it.startsWith("linkkey_") }
            .map { it.removePrefix("linkkey_").uppercase().chunked(2).joinToString(":") }
    private var lastDevice: UsbDevice? = null
    private var lastReopenMs = 0L
        private set

    /** VID:PID keys we already asked permission for this session. */
    private val permissionRequested = mutableSetOf<Int>()

    val usbManager: UsbManager get() = getSystemService(UsbManager::class.java)

    override fun onCreate() {
        super.onCreate()
        AppAppearance.apply(this)
        instance = this

        // Crash capture: any uncaught exception (UI or background thread) is
        // written to crash-latest.txt so it can be pulled after the fact.
        val crashFile = File(getExternalFilesDir(null) ?: filesDir, "crash-latest.txt")
        val prevHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                FileOutputStream(crashFile, true).use { stream ->
                    stream.write("\n=== JAVA FATAL ${Date()} thread=${t.name} ===\n${e.stackTraceToString()}\n".toByteArray(StandardCharsets.UTF_8))
                    stream.fd.sync()
                }
            } catch (_: Exception) {}
            Log.e("Nssc", "FATAL in ${t.name}", e)
            prevHandler?.uncaughtException(t, e)
        }

        val dir = getExternalFilesDir(null) ?: filesDir
        logBus.file = File(dir, "nssc-current.log")
        logBus.log("\n=== NSSC APP START ${Date()} pid=${android.os.Process.myPid()} ===")
        logBus.log("Persistent log: ${logBus.file?.absolutePath}")

        registerReceiver(usbReceiver, IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            addAction(ACTION_USB_PERMISSION)
        }, Context.RECEIVER_EXPORTED)

        // Auto-recovery: when the adapter's IN endpoint fails persistently
        // (bulkTransfer errors), tear down and re-open the connection once
        // per 15 s instead of leaving the app half-dead.
        hci.onTransportLost = {
            val d = lastDevice
            val now = System.currentTimeMillis()
            if (d != null && adapterName != null && now - lastReopenMs > 15_000) {
                lastReopenMs = now
                logBus.log("Transport lost - attempting automatic re-open ...")
                hci.close()
                openAdapter(d)
            }
        }
    }

    /**
     * Find an external adapter with an HCI interface and open it. Called on
     * app start and on every USB attach broadcast. Non-HCI USB devices (hubs,
     * storage, ...) are ignored. Permission is requested at most once per
     * device per session; once granted it persists across restarts.
     */
    fun maybeAutoConnect() {
        val um = usbManager
        for (dev in um.deviceList.values) {
            if (hci.findHciInterface(dev) == null) continue
            val key = (dev.vendorId and 0xFFFF) or ((dev.productId and 0xFFFF) shl 16)
            if (um.hasPermission(dev)) {
                openAdapter(dev)
            } else if (permissionRequested.add(key)) {
                logBus.log("Requesting USB permission for " +
                    "${dev.productName ?: dev.deviceName} ...")
                requestPermission(dev)
            }
            return
        }
    }

    fun requestPermission(device: UsbDevice) {
        val pi = PendingIntent.getBroadcast(this, 0,
            Intent(ACTION_USB_PERMISSION).setPackage(packageName),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        usbManager.requestPermission(device, pi)
    }

    /** Open + initialise the adapter and hand it to the A2DP source. */
    fun openAdapter(device: UsbDevice) {
        if (hci.isOpen) {
            logBus.log("adapter already open - ignoring")
            return
        }
        try {
            logBus.log("--- descriptors ---")
            logBus.log(hci.dumpDescriptors(usbManager, device))
            val ok = hci.open(usbManager, device)
            if (!ok) {
                logBus.status("adapter open failed")
                return
            }
            adapterName = device.productName ?: device.deviceName
            lastDevice = device
            // init sequence off the UI thread (bulk transfers block)
            a2dp.start()
            Thread({
                try {
                    if (!hci.runInitSequence()) {
                        logBus.status("USB HCI initialisation incomplete; BTstack handover cancelled")
                        logBus.log("BTstack auto-start skipped because HCI init did not receive all 9 command responses")
                        return@Thread
                    }
                    logBus.log("USB HCI initialisation complete; handing controller to BTstack")
                    if (!enableBtstackBackend())
                        logBus.status("BTstack auto-start failed; open Settings and inspect diagnostics")
                } catch (e: Exception) {
                    logBus.log("init sequence / BTstack handover error: ${e.stackTraceToString().take(1000)}")
                    logBus.status("Bluetooth initialisation failed")
                }
            }, "hci-init").start()
            logBus.status("adapter ready")
            logBus.log("Adapter opened: $adapterName")
        } catch (e: Exception) {
            logBus.log("openAdapter error: ${e.stackTraceToString().take(800)}")
            logBus.status("adapter open failed")
        }
    }

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    logBus.log("USB attached")
                    maybeAutoConnect()
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    logBus.log("USB detached")
                    adapterName = null
                    // NOTE: no a2dp.shutdown() here - the executor must survive
                    // so the adapter can be re-plugged and re-opened. The
                    // streaming/signalling threads die on their own when sends
                    // start failing.
                    hci.close()
                    logBus.status("adapter removed")
                }
                ACTION_USB_PERMISSION -> {
                    val dev = intent.getParcelableExtra(
                        UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                    val granted = intent.getBooleanExtra(
                        UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    logBus.log("USB permission ${dev?.deviceName}: $granted")
                    if (granted && dev != null) {
                        // Re-resolve the live instance: while the dialog was up
                        // the USB stack may have re-enumerated, and
                        // openDevice() on a stale UsbDevice throws
                        // SecurityException.
                        val fresh = usbManager.deviceList.values
                            .firstOrNull { it.deviceName == dev.deviceName }
                        if (fresh == null) {
                            logBus.log("warn: device no longer listed; using stale instance")
                        }
                        openAdapter(fresh ?: dev)
                    }
                }
            }
        }
    }
}