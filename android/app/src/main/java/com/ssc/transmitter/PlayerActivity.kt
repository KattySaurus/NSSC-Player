package com.ssc.transmitter

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.widget.Toast
import org.json.JSONArray
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import kotlin.math.roundToInt
import kotlin.random.Random
import java.util.concurrent.Executors
import java.util.concurrent.ConcurrentHashMap

/** Compose front end for the existing application-scoped SSC audio engine. */
class PlayerActivity : AppCompatActivity() {
    private val app get() = application as SscApp
    private val player get() = app.player
    private val a2dp get() = app.a2dp
    private val prefs by lazy { getSharedPreferences("ssc_transmitter", MODE_PRIVATE) }

    private val ui = androidx.compose.runtime.mutableStateOf(PlayerUiState())
    private val libraryTracks get() = app.libraryTracks
    private val playbackQueue get() = app.playbackQueue
    private var libraryUri: Uri? = null
    private var currentTrack: Track?
        get() = app.currentTrack
        set(value) { app.currentTrack = value }
    private var paused: Boolean
        get() = app.playbackPaused
        set(value) { app.playbackPaused = value }
    private var pausedPositionMs: Long
        get() = app.pausedPositionMs
        set(value) { app.pausedPositionMs = value }
    private var absoluteVolumeActive = false
    private var currentFolder = ""
    private val savedTab: PlayerTab
        get() = when (prefs.getString("lastPlayerTab", PlayerTab.NOW_PLAYING.name)) {
            PlayerTab.LIBRARY.name -> PlayerTab.LIBRARY
            PlayerTab.BLUETOOTH.name -> PlayerTab.BLUETOOTH
            else -> PlayerTab.NOW_PLAYING
        }
    private var sourceSpecs: String
        get() = app.sourceSpecs
        set(value) { app.sourceSpecs = value }
    private var volumePercent = 100
    private var replayGainEnabled = true
    private var scanGeneration = 0
    private var lastSessionPersistAtMs = 0L
    private var lastArtworkTrackUri: Uri? = null
    private val artworkExecutor = Executors.newFixedThreadPool(4) { runnable ->
        Thread(runnable, "nssc-artwork-worker").apply { isDaemon = true }
    }
    private val pendingArtwork = ConcurrentHashMap.newKeySet<String>()

    private val handler = Handler(Looper.getMainLooper())
    private val progressTask = object : Runnable {
        override fun run() {
            if (player.isPlaying) {
                val position = player.positionMs
                ui.value = ui.value.copy(positionMs = position,
                    durationMs = currentTrack?.durationMs ?: 0L)
                val now = System.currentTimeMillis()
                if (now - lastSessionPersistAtMs >= 5_000L) {
                    persistPlaybackSession(position)
                    lastSessionPersistAtMs = now
                }
            }
            handler.postDelayed(this, 500L)
        }
    }

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            app.logBus.log(if (granted) "Notification permission granted" else
                "Notification permission denied; lock-screen notification visibility may be limited")
        }

    private val folderPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) {
                try {
                    contentResolver.takePersistableUriPermission(uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (_: Exception) {}
                libraryUri = uri
                prefs.edit().putString("libFolder", uri.toString()).apply()
                scanLibrary(uri)
            }
        }

    private val importPlaylistPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) importM3u(uri)
        }

    private val exportPlaylistPicker =
        registerForActivityResult(ActivityResultContracts.CreateDocument("audio/x-mpegurl")) { uri ->
            if (uri != null) exportM3u(uri)
        }

    private val statusListener: (String) -> Unit = { runOnUiThread { refreshUi() } }
    private val playbackStateListener: () -> Unit = { runOnUiThread { refreshUi() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        currentFolder = prefs.getString("lastLibraryFolder", "") ?: ""
        ui.value = ui.value.copy(tab = savedTab)
        volumePercent = prefs.getInt("volumePercent", 30).coerceIn(0, 100)
        replayGainEnabled = prefs.getBoolean("replayGainEnabled", true)
        app.replayGainEnabled = replayGainEnabled
        player.volumePercent = volumePercent
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent {
            NsscPlayerTheme {
                NsscPlayerScreen(
                    state = ui.value,
                    onTabChange = {
                        ui.value = ui.value.copy(tab = it)
                        prefs.edit().putString("lastPlayerTab", it.name).apply()
                    },
                    onPlayPause = ::togglePlayback,
                    onPrevious = ::previousTrack,
                    onNext = ::nextTrack,
                    onSeek = ::seekTo,
                    onVolume = ::setVolume,
                    onPickFolder = { folderPicker.launch(null) },
                    onRescan = { libraryUri?.let(::scanLibrary) },
                    onImportPlaylist = { importPlaylistPicker.launch(arrayOf("audio/x-mpegurl", "audio/mpegurl", "audio/x-m3u", "text/plain")) },
                    onExportPlaylist = { exportPlaylistPicker.launch("NSSC-Queue.m3u8") },
                    onSleepTimer = { minutes ->
                        if (minutes == 0) {
                            PlaybackService.setSleepTimer(this, 0)
                            Toast.makeText(this, "Sleep timer cancelled", Toast.LENGTH_SHORT).show()
                        } else if (player.isPlaying) {
                            PlaybackService.setSleepTimer(this, minutes)
                            Toast.makeText(this, "Sleep timer set for $minutes minutes",
                                Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(this, "Start playback before setting a sleep timer",
                                Toast.LENGTH_SHORT).show()
                        }
                    },
                    onFolderClick = { path ->
                        currentFolder = path
                        prefs.edit().putString("lastLibraryFolder", path).apply()
                        refreshUi()
                        loadVisibleTrackArtwork()
                    },
                    onFolderPlay = ::playFolder,
                    onTrackClick = ::playSelectedTrack,
                    onShuffleAll = ::shuffleAll,
                    onQueueTrack = ::enqueueTrack,
                    onRemoveQueuedTrack = ::removeQueuedTrack,
                    onMoveQueuedTrack = ::moveQueuedTrack,
                    onScanBluetooth = ::scanBluetooth,
                    onConnectBluetooth = ::connectBluetooth,
                    onDisconnectBluetooth = {
                        try { app.btstack.disconnect() }
                        catch (t: Throwable) { app.logBus.log("Disconnect failed: ${t.message}") }
                        app.bluetoothFlowStatus = "Disconnect requested"
                        refreshUi()
                    },
                    onEqualizer = {
                        startActivity(Intent(this, PeqActivity::class.java))
                    },
                    onSettings = {
                        startActivity(Intent(this, SettingsActivity::class.java))
                    }
                )
            }
        }

        app.maybeAutoConnect()

        prefs.getString("libFolder", null)?.let {
            try {
                libraryUri = Uri.parse(it)
                scanLibrary(libraryUri!!)
            } catch (_: Exception) {
                app.logBus.log("Stored music folder is unavailable; choose it again")
            }
        }
        refreshUi()
    }

    override fun onResume() {
        super.onResume()
        app.logBus.addStatusListener(statusListener)
        app.addPlaybackStateListener(playbackStateListener)
        handler.removeCallbacks(progressTask)
        handler.post(progressTask)
        refreshUi()
    }

    override fun onPause() {
        persistPlaybackSession()
        app.logBus.removeStatusListener(statusListener)
        app.removePlaybackStateListener(playbackStateListener)
        handler.removeCallbacks(progressTask)
        super.onPause()
    }

    override fun onDestroy() {
        persistPlaybackSession()
        handler.removeCallbacks(progressTask)
        // onStop also runs when minimised; only finish the engine when this task is closing idle.
        if (isFinishing && !player.isPlaying && !SystemAudioCaptureService.isCapturing()) {
            PlaybackService.closeIfIdle(this)
        }
        super.onDestroy()
    }

    private fun refreshUi() {
        volumePercent = prefs.getInt("volumePercent", volumePercent).coerceIn(0, 100)
        val selectedTrack = currentTrack
        if (selectedTrack?.uri != lastArtworkTrackUri) {
            lastArtworkTrackUri = selectedTrack?.uri
            if (selectedTrack != null) loadArtwork(selectedTrack)
        }
        // Decode full-resolution artwork ahead of time for both the current
        // track and the immediate next item in the real playback order. This
        // avoids showing a blank placeholder on first play/skip while artwork
        // is only being fetched after the track becomes current.
        selectedTrack?.let { preloadPlayerArtwork(it) }
        val status = app.logBus.lastStatus
        val ready = app.btstackActive && app.btstack.hostReady
        ui.value = ui.value.copy(
            tracks = libraryTracks.toList(),
            currentTrack = currentTrack,
            isPlaying = player.isPlaying,
            positionMs = if (player.isPlaying) player.positionMs else pausedPositionMs,
            durationMs = currentTrack?.durationMs ?: 0L,
            volumePercent = volumePercent,
            sourceSpecs = sourceSpecs,
            libraryName = libraryUri?.lastPathSegment?.substringAfterLast(':') ?: "No music folder selected",
            scanning = ui.value.scanning,
            currentFolder = currentFolder,
            adapterName = app.adapterName ?: "No USB adapter detected",
            adapterReady = app.hci.isOpen,
            btstackStatus = if (app.btstackActive) app.btstackStatus else "Not enabled",
            connectionStatus = status,
            btstackReady = ready,
            absoluteVolumeActive = absoluteVolumeActive,
            shuffleScope = playbackQueue.shuffleScope,
            queuedTracks = playbackQueue.manualUpcomingSnapshot(),
            queueSize = playbackQueue.manualUpcomingSnapshot().size,
            discoveredDevices = app.btstackFound.toList(),
            savedDeviceAddress = prefs.getString("lastAddr", null),
            savedDeviceName = prefs.getString("lastDeviceName", null),
            bluetoothFlowStatus = app.bluetoothFlowStatus,
            scanningBluetooth = app.bluetoothScanActive,
            sscReady = app.btstackActive && app.btstack.sscReady
        )
    }

    private fun scanBluetooth() {
        if (app.bluetoothScanActive) {
            try { app.btstack.stopInquiry() } catch (t: Throwable) {
                app.logBus.log("Stopping Bluetooth scan failed: ${t.message}")
            }
            app.bluetoothScanActive = false
            app.bluetoothFlowStatus = "Scan stopped"
            refreshUi()
            return
        }
        if (!app.hci.isOpen || !app.btstackActive || !app.btstack.hostReady) {
            app.bluetoothFlowStatus = "Connect the USB adapter and wait for BTstack to become ready"
            refreshUi()
            return
        }
        app.btstackFound.clear()
        app.bluetoothScanActive = true
        app.bluetoothFlowStatus = "Scanning · put your headphones in pairing mode"
        val started = try { app.btstack.startInquiry(4) } catch (t: Throwable) {
            app.logBus.log("Bluetooth scan failed: ${t.stackTraceToString().take(1000)}")
            false
        }
        if (!started) {
            app.bluetoothScanActive = false
            app.bluetoothFlowStatus = "Scan could not start · check BTstack status"
        }
        refreshUi()
    }

    private fun connectBluetooth(address: String) {
        if (!app.btstackActive || !app.btstack.hostReady) {
            app.bluetoothFlowStatus = "BTstack is not ready yet"
            refreshUi()
            return
        }
        try {
            if (app.bluetoothScanActive) {
                app.btstack.stopInquiry()
                app.bluetoothScanActive = false
            }
            app.logBus.log("Player UI connect requested: $address")
            app.btstack.configureAudio(a2dp.mode, a2dp.bitrate) { a2dp.pcmSource }
            val queued = app.btstack.connect(address)
            if (queued) {
                val deviceName = app.btstackFound.firstOrNull { it.address == address }?.name
                prefs.edit()
                    .putString("lastAddr", address)
                    .putString("lastDeviceName", deviceName?.takeIf { it.isNotBlank() })
                    .apply()
                app.bluetoothFlowStatus = "Connecting to ${deviceName?.takeIf { it.isNotBlank() } ?: address} · waiting for A2DP and SSC negotiation"
            } else {
                app.bluetoothFlowStatus = "Connection request rejected · try scanning again"
            }
        } catch (t: Throwable) {
            app.bluetoothFlowStatus = "Connection failed: ${t.message ?: t.javaClass.simpleName}"
            app.logBus.log("Player UI connect exception: ${t.stackTraceToString().take(1400)}")
        }
        refreshUi()
    }

    private fun scanLibrary(uri: Uri) {
        scanGeneration++
        val generation = scanGeneration
        Library.cancelled = false
        ui.value = ui.value.copy(scanning = true, scanMessage = "Preparing folder scan…")
        Thread({
            val found = try {
                Library.scan(this, uri,
                    onProgress = { count -> runOnUiThread {
                        if (generation == scanGeneration)
                            ui.value = ui.value.copy(scanMessage = "Found $count tracks")
                    } },
                    onInfo = { message -> app.logBus.log("Library: $message") },
                    onFolder = { folder, count -> runOnUiThread {
                        if (generation == scanGeneration)
                            ui.value = ui.value.copy(scanMessage = "Scanning $folder · $count tracks")
                    } },
                    onArtworkProgress = { completed, total -> runOnUiThread {
                        if (generation == scanGeneration)
                            ui.value = ui.value.copy(
                                scanMessage = "Fetching album art · $completed/$total tracks")
                    } })
            } catch (t: Throwable) {
                app.logBus.log("Library scan failed: ${t.javaClass.simpleName}: ${t.message}")
                null
            }
            runOnUiThread {
                if (generation != scanGeneration) return@runOnUiThread
                if (found != null) {
                    libraryTracks.clear()
                    libraryTracks.addAll(found)
                    playbackQueue.clear()
                    currentTrack = null
                    paused = false
                    pausedPositionMs = 0L
                    currentFolder = ""
                    restorePlaybackSession(found)
                    val preferredFolder = prefs.getString("lastLibraryFolder", "") ?: ""
                    if (currentFolder.isBlank() && preferredFolder.isNotBlank() &&
                        found.any { it.folderPath == preferredFolder ||
                            it.folderPath.startsWith("$preferredFolder/") }) {
                        currentFolder = preferredFolder
                    }
                }
                ui.value = ui.value.copy(scanning = false,
                    scanMessage = if (found == null) "Scan failed — check folder access"
                        else if (Library.cancelled) "Scan cancelled · ${found.size} tracks"
                        else "${found.size} tracks indexed · album art checked")
                refreshUi()
                loadVisibleTrackArtwork()
            }
        }, "nssc-library-scan").start()
    }

    private fun importM3u(uri: Uri) {
        val availableTracks = libraryTracks.toList()
        Thread({
            try {
                val text = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
                    it.readText()
                } ?: throw java.io.IOException("Could not open playlist")
                if (text.length > 2_000_000) throw java.io.IOException("Playlist is too large (2 MB limit)")
                val items = availableTracks.map { M3uPlaylist.Item.from(it) }
                val tracksByUri = availableTracks.associateBy { it.uri.toString() }
                val resolved = M3uPlaylist.resolve(M3uPlaylist.parse(text), items)
                    .mapNotNull { tracksByUri[it.uri] }
                runOnUiThread {
                    if (resolved.isEmpty()) {
                        Toast.makeText(this, "No playlist entries matched the selected music folder",
                            Toast.LENGTH_LONG).show()
                    } else {
                        val first = playbackQueue.start(resolved, 0, ShuffleScope.OFF)
                        if (first != null) playTrack(first)
                        Toast.makeText(this, "Imported playlist · ${resolved.size} tracks",
                            Toast.LENGTH_SHORT).show()
                    }
                    refreshUi()
                }
            } catch (t: Throwable) {
                app.logBus.log("M3U import failed: ${t.javaClass.simpleName}: ${t.message}")
                runOnUiThread {
                    Toast.makeText(this, "Playlist import failed: ${t.message}",
                        Toast.LENGTH_LONG).show()
                }
            }
        }, "nssc-m3u-import").start()
    }

    private fun exportM3u(uri: Uri) {
        try {
            val snapshot = playbackQueue.snapshot()
            val start = playbackQueue.currentIndex().coerceAtLeast(0)
            val tracks = snapshot.drop(start)
            if (tracks.isEmpty()) {
                Toast.makeText(this, "There are no queued tracks to export", Toast.LENGTH_SHORT).show()
                return
            }
            val text = M3uPlaylist.encode(tracks.map { M3uPlaylist.Item.from(it) })
            contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use {
                it.write(text)
            } ?: throw java.io.IOException("Could not create playlist file")
            Toast.makeText(this, "Exported ${tracks.size} tracks", Toast.LENGTH_SHORT).show()
        } catch (t: Throwable) {
            app.logBus.log("M3U export failed: ${t.javaClass.simpleName}: ${t.message}")
            Toast.makeText(this, "Playlist export failed: ${t.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun enqueueTrack(track: Track) {
        playbackQueue.enqueue(track)
        persistPlaybackSession()
        refreshUi()
        Toast.makeText(this, "Added to queue · " + track.title, Toast.LENGTH_SHORT).show()
    }

    private fun removeQueuedTrack(index: Int) {
        if (playbackQueue.removeUpcoming(index) != null) {
            persistPlaybackSession()
            refreshUi()
        }
    }

    private fun moveQueuedTrack(fromIndex: Int, toIndex: Int) {
        if (playbackQueue.moveUpcoming(fromIndex, toIndex)) {
            persistPlaybackSession()
            refreshUi()
        }
    }

    private fun playSelectedTrack(track: Track) {
        val folderTracks = if (track.folderPath.isBlank()) {
            libraryTracks.filter { it.folderPath.isBlank() }
        } else {
            libraryTracks.filter { it.folderPath == track.folderPath ||
                it.folderPath.startsWith("${track.folderPath}/") }
        }
        val index = folderTracks.indexOfFirst { it.uri == track.uri }
        if (index < 0) return
        playbackQueue.start(folderTracks, index, ShuffleScope.OFF)
        playTrack(track)
    }

    private fun playFolder(path: String, shuffle: Boolean) {
        val first = playbackQueue.startFolder(libraryTracks, path, shuffle, Random.Default)
        if (first == null) {
            Toast.makeText(this, "This folder has no playable tracks", Toast.LENGTH_SHORT).show()
            return
        }
        playTrack(first)
    }

    private fun shuffleAll() {
        if (libraryTracks.isEmpty()) return
        val first = playbackQueue.start(libraryTracks, 0,
            ShuffleScope.LIBRARY, Random.Default) ?: return
        playTrack(first)
    }

    private fun playTrack(track: Track, positionMs: Long = 0L, startPlayback: Boolean = true) {
        PlaybackService.requestTrack(this, track, positionMs, startPlayback)
        loadArtwork(track)
    }

    private fun loadArtwork(track: Track) {
        // A previous decode can finish without finding embedded art. Retry
        // whenever the track is selected until a real bitmap is available.
        if (track.largeArt != null) {
            track.largeArtLoaded = true
            return
        }
        track.largeArtLoaded = false
        val key = "player:" + track.uri
        if (!pendingArtwork.add(key)) return
        artworkExecutor.execute {
            try {
                val art = Library.loadArtwork(applicationContext, track.uri, Library.PLAYER_ART_PX)
                track.largeArt = art
                // This flag means the latest decode attempt completed, even
                // when the file has no embedded cover. A null bitmap is retried
                // the next time the track is selected.
                track.largeArtLoaded = true
                if (art == null) app.logBus.log("No embedded player artwork found for " + track.name)
            } catch (t: Exception) {
                track.largeArtLoaded = true
                app.logBus.log("Artwork load failed for " + track.name + ": " + t.javaClass.simpleName + ": " + t.message)
            } finally {
                pendingArtwork.remove(key)
                runOnUiThread {
                    if (currentTrack?.uri == track.uri) refreshUi()
                }
            }
        }
    }

    private fun preloadPlayerArtwork(current: Track) {
        if (!current.largeArtLoaded || current.largeArt == null) loadArtwork(current)
        val next = playbackQueue.upcomingSnapshot().firstOrNull() ?: return
        if (!next.largeArtLoaded || next.largeArt == null) loadArtwork(next)
    }

    private fun loadVisibleTrackArtwork() {
        val childPaths = FolderBrowser.childFolders(libraryTracks.map { it.folderPath }, currentFolder)
            .map { it.path }
        // One representative cover per visible folder, decoded concurrently.
        // If the first track has no embedded artwork, try subsequent tracks.
        val candidates = libraryTracks.filter { track ->
            !track.thumbnailArtLoaded && (track.folderPath == currentFolder ||
                childPaths.any { track.folderPath == it || track.folderPath.startsWith(it + "/") })
        }.groupBy { track ->
            childPaths.firstOrNull { track.folderPath == it || track.folderPath.startsWith(it + "/") }
                ?: currentFolder
        }.values.toList()

        for (folderTracks in candidates) {
            val key = "thumb:" + (folderTracks.firstOrNull()?.folderPath ?: currentFolder)
            if (!pendingArtwork.add(key)) continue
            artworkExecutor.execute {
                var chosen: Track? = null
                for (candidate in folderTracks) {
                    if (candidate.thumbnailArtLoaded) continue
                    val art = Library.loadArtwork(applicationContext, candidate.uri, Library.ART_PX)
                    candidate.thumbnailArtLoaded = true
                    if (art != null) {
                        candidate.thumbnailArt = art
                        chosen = candidate
                        break
                    }
                }
                pendingArtwork.remove(key)
                if (chosen != null) runOnUiThread { refreshUi() }
            }
        }
    }

    private fun togglePlayback() {
        PlaybackService.sendCommand(this, if (player.isPlaying) "pause" else "play")
    }

    private fun nextTrack() = PlaybackService.sendCommand(this, "next")
    private fun previousTrack() = PlaybackService.sendCommand(this, "previous")
    private fun seekTo(position: Long) = PlaybackService.sendSeek(this, position)

    private fun restorePlaybackSession(scannedTracks: List<Track>) {
        val serialized = prefs.getString("playbackQueueUris", null) ?: return
        val savedUris = try { JSONArray(serialized) } catch (_: Exception) { return }
        val tracksByUri = scannedTracks.associateBy { it.uri.toString() }
        val restored = buildList {
            for (index in 0 until savedUris.length()) {
                val uri = savedUris.optString(index).takeIf { it.isNotBlank() } ?: continue
                tracksByUri[uri]?.let(::add)
            }
        }
        val savedCursor = prefs.getInt("playbackQueueCursor", -1)
        val savedCurrentUri = prefs.getString("playbackCurrentUri", null)
        val restoredCursor = when {
            savedCursor < 0 -> -1
            savedCurrentUri.isNullOrBlank() -> -1
            else -> restored.indexOfFirst { it.uri.toString() == savedCurrentUri }
        }
        val scope = try {
            ShuffleScope.valueOf(prefs.getString("playbackQueueShuffle", "OFF") ?: "OFF")
        } catch (_: Exception) { ShuffleScope.OFF }
        val manualCount = prefs.getInt("playbackQueueManualCount", 0).coerceAtLeast(0)
        val savedBoundary = prefs.getInt("playbackQueueManualBoundary", -1)
        val restoredBoundary = if (savedBoundary >= 0) {
            (0 until minOf(savedBoundary, savedUris.length())).count { index ->
                tracksByUri.containsKey(savedUris.optString(index))
            }
        } else -1

        playbackQueue.restore(restored, restoredCursor, scope, manualCount, restoredBoundary)
        currentTrack = playbackQueue.current()
        pausedPositionMs = if (currentTrack != null) {
            prefs.getLong("playbackPositionMs", 0L)
                .coerceIn(0L, currentTrack!!.durationMs.coerceAtLeast(0L))
        } else 0L
        paused = currentTrack != null
        currentFolder = currentTrack?.folderPath ?: ""
        if (restored.isNotEmpty()) {
            app.logBus.log("Restored playback queue: ${restored.size} tracks, " +
                "${playbackQueue.upcomingSnapshot().size} upcoming")
        }
    }

    private fun persistPlaybackSession(positionOverrideMs: Long? = null) {
        val queue = playbackQueue.snapshot()
        val serialized = JSONArray()
        queue.forEach { serialized.put(it.uri.toString()) }
        val position = positionOverrideMs
            ?: if (player.isPlaying) player.positionMs else pausedPositionMs
        prefs.edit()
            .putString("playbackQueueUris", serialized.toString())
            .putInt("playbackQueueCursor", playbackQueue.currentIndex())
            .putString("playbackQueueShuffle", playbackQueue.shuffleScope.name)
            .putInt("playbackQueueManualCount", playbackQueue.manualUpcomingCount())
            .putInt("playbackQueueManualBoundary", playbackQueue.manualBoundaryIndex())
            .putString("playbackCurrentUri", currentTrack?.uri?.toString())
            .putLong("playbackPositionMs", if (currentTrack != null) position.coerceAtLeast(0L) else 0L)
            .apply()
    }

    private fun applySystemVolume(value: Int) {
        volumePercent = value.coerceIn(0, 100)
        player.volumePercent = volumePercent
        prefs.edit().putInt("volumePercent", volumePercent).apply()
        refreshUi()
    }

    private fun setVolume(value: Int) {
        // Earbud AVRCP volume keys adjust PCM gain; no AVRCP absolute-volume negotiation.
        volumePercent = value.coerceIn(0, 100)
        player.volumePercent = volumePercent
        prefs.edit().putInt("volumePercent", volumePercent).apply()
        PlaybackService.updateVolumeFromUi(volumePercent)
        refreshUi()
    }
}
