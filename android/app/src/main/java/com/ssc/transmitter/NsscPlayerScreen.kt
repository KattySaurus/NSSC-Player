package com.ssc.transmitter

import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

private val NsscBackground: Color @Composable get() = MaterialTheme.colorScheme.background
private val NsscSurface: Color @Composable get() = MaterialTheme.colorScheme.surface
private val NsscSurfaceHigh: Color @Composable get() = MaterialTheme.colorScheme.surfaceVariant
private val NsscAccent: Color @Composable get() = MaterialTheme.colorScheme.primary
private val NsscText: Color @Composable get() = MaterialTheme.colorScheme.onSurface
private val NsscMuted: Color @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant

enum class PlayerTab { NOW_PLAYING, LIBRARY, BLUETOOTH }

data class PlayerUiState(
    val tab: PlayerTab = PlayerTab.NOW_PLAYING,
    val tracks: List<Track> = emptyList(),
    val currentTrack: Track? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val volumePercent: Int = 100,
    val sourceSpecs: String = "",
    val libraryName: String = "No music folder selected",
    val scanning: Boolean = false,
    val scanMessage: String = "",
    val currentFolder: String = "",
    val adapterName: String = "No USB adapter",
    val adapterReady: Boolean = false,
    val btstackStatus: String = "Not initialised",
    val connectionStatus: String = "Not connected",
    val btstackReady: Boolean = false,
    val absoluteVolumeActive: Boolean = false,
    val shuffleScope: ShuffleScope = ShuffleScope.OFF,
    val queueSize: Int = 0,
    val queuedTracks: List<Track> = emptyList(),
    val discoveredDevices: List<BtstackBackend.DiscoveredDevice> = emptyList(),
    val savedDeviceAddress: String? = null,
    val savedDeviceName: String? = null,
    val bluetoothFlowStatus: String = "Waiting for Bluetooth",
    val scanningBluetooth: Boolean = false,
    val sscReady: Boolean = false
)

@Composable
fun NsscPlayerTheme(content: @Composable () -> Unit) {
    val colors = if (androidx.compose.foundation.isSystemInDarkTheme()) darkColorScheme(
        primary = Color(0xFFB8F36B), onPrimary = Color(0xFF17200D),
        secondary = Color(0xFF9BC7FF), background = Color(0xFF0D0F12),
        surface = Color(0xFF171A20), surfaceVariant = Color(0xFF222630),
        onBackground = Color(0xFFF2F3F5), onSurface = Color(0xFFF2F3F5),
        onSurfaceVariant = Color(0xFF9AA1AD)
    ) else lightColorScheme(
        primary = Color(0xFF527A20), onPrimary = Color.White,
        secondary = Color(0xFF315F91), background = Color(0xFFF5F6F8),
        surface = Color.White, surfaceVariant = Color(0xFFEEF0F3),
        onBackground = Color(0xFF171A20), onSurface = Color(0xFF171A20),
        onSurfaceVariant = Color(0xFF596273)
    )
    MaterialTheme(colorScheme = colors, content = content)
}

@Composable
fun NsscPlayerScreen(
    state: PlayerUiState,
    onTabChange: (PlayerTab) -> Unit,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onVolume: (Int) -> Unit,
    onPickFolder: () -> Unit,
    onRescan: () -> Unit,
    onImportPlaylist: () -> Unit,
    onExportPlaylist: () -> Unit,
    onSleepTimer: (Int) -> Unit,
    onSystemMode: () -> Unit,
    onFolderClick: (String) -> Unit,
    onFolderPlay: (String, Boolean) -> Unit,
    onTrackClick: (Track) -> Unit,
    onShuffleAll: () -> Unit,
    onQueueTrack: (Track) -> Unit,
    onRemoveQueuedTrack: (Int) -> Unit,
    onMoveQueuedTrack: (Int, Int) -> Unit,
    onScanBluetooth: () -> Unit,
    onConnectBluetooth: (String) -> Unit,
    onDisconnectBluetooth: () -> Unit,
    onEqualizer: () -> Unit,
    onSystemMode: () -> Unit,
    onSettings: () -> Unit
) {
    BackHandler(enabled = state.tab != PlayerTab.NOW_PLAYING) {
        if (state.tab != PlayerTab.NOW_PLAYING) onTabChange(PlayerTab.NOW_PLAYING)
        else onTabChange(PlayerTab.LIBRARY)
    }
    Scaffold(
        containerColor = NsscBackground,
        bottomBar = {
            NavigationBar(containerColor = NsscSurface, contentColor = NsscText) {
                NavigationBarItem(
                    selected = state.tab == PlayerTab.NOW_PLAYING,
                    onClick = { onTabChange(PlayerTab.NOW_PLAYING) },
                    icon = { Icon(Icons.Rounded.GraphicEq, null) },
                    label = { Text("Player") }
                )
                NavigationBarItem(
                    selected = state.tab == PlayerTab.LIBRARY,
                    onClick = { onTabChange(PlayerTab.LIBRARY) },
                    icon = { Icon(Icons.Rounded.LibraryMusic, null) },
                    label = { Text("Library") }
                )
                NavigationBarItem(
                    selected = state.tab == PlayerTab.BLUETOOTH,
                    onClick = { onTabChange(PlayerTab.BLUETOOTH) },
                    icon = { Icon(Icons.Rounded.Bluetooth, null) },
                    label = { Text("Bluetooth") }
                )
            }
        }
    ) { insets ->
        Column(
            modifier = Modifier.fillMaxSize().padding(insets)
                .background(NsscBackground)
        ) {
            TopBar(onEqualizer, onSettings, onSystemMode)
            when (state.tab) {
                PlayerTab.NOW_PLAYING -> NowPlayingScreen(
                    state, onPlayPause, onPrevious, onNext, onSeek, onVolume,
                    onTabChange, onRemoveQueuedTrack, onMoveQueuedTrack, onSleepTimer
                )
                PlayerTab.LIBRARY -> LibraryScreen(
                    state, onPickFolder, onRescan, onImportPlaylist, onExportPlaylist,
                    onFolderClick, onFolderPlay, onTrackClick, onShuffleAll, onQueueTrack
                )
                PlayerTab.BLUETOOTH -> BluetoothScreen(
                    state, onScanBluetooth, onConnectBluetooth, onDisconnectBluetooth
                )
            }
        }
    }
}

@Composable
private fun TopBar(onEqualizer: () -> Unit, onSettings: () -> Unit,
                   onSystemMode: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 18.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Surface(
            modifier = Modifier.size(42.dp),
            color = NsscSurfaceHigh,
            shape = RoundedCornerShape(14.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.GraphicEq, contentDescription = null,
                    tint = NsscAccent, modifier = Modifier.size(25.dp))
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text("NSSC", fontSize = 21.sp, fontWeight = FontWeight.Black,
                letterSpacing = 1.15.sp, maxLines = 1, softWrap = false)
            Text("SSC. No Samsung needed.", fontSize = 10.sp,
                color = NsscMuted, maxLines = 1, softWrap = false)
        }
        Button(
            onClick = onSystemMode,
            modifier = Modifier.height(42.dp),
            contentPadding = PaddingValues(horizontal = 11.dp, vertical = 0.dp)
        ) {
            Icon(Icons.Rounded.SwapHoriz, contentDescription = null,
                modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(5.dp))
            Text("System", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
        Surface(color = NsscSurface, shape = RoundedCornerShape(13.dp)) {
            IconButton(onClick = onEqualizer, modifier = Modifier.size(42.dp)) {
                Icon(Icons.Rounded.Equalizer, contentDescription = "Equalizer",
                    tint = NsscAccent, modifier = Modifier.size(21.dp))
            }
        }
        Surface(color = NsscSurface, shape = RoundedCornerShape(13.dp)) {
            IconButton(onClick = onSettings, modifier = Modifier.size(42.dp)) {
                Icon(Icons.Rounded.Settings, contentDescription = "Settings",
                    tint = NsscMuted, modifier = Modifier.size(20.dp))
            }
        }
    }
}

@Composable
private fun NowPlayingScreen(
    state: PlayerUiState,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onVolume: (Int) -> Unit,
    onTabChange: (PlayerTab) -> Unit,
    onRemoveQueuedTrack: (Int) -> Unit,
    onMoveQueuedTrack: (Int, Int) -> Unit,
    onSleepTimer: (Int) -> Unit
) {
    var queueDialogOpen by remember { mutableStateOf(false) }
    var timerDialogOpen by remember { mutableStateOf(false) }
    var timerMinutes by remember { mutableFloatStateOf(30f) }
    val track = state.currentTrack
    val artworkSwipe = remember { Animatable(0f) }
    val swipeScope = rememberCoroutineScope()
    val currentTrackUri by rememberUpdatedState(track?.uri)
    val swipeThresholdPx = with(LocalDensity.current) { 72.dp.toPx() }
    var pendingSwipeDirection by remember { mutableIntStateOf(0) }
    var displayedArtwork by remember { mutableStateOf(track?.largeArt) }
    var draggedQueueIndex by remember { mutableIntStateOf(-1) }
    var queueDragDistance by remember { mutableFloatStateOf(0f) }
    val queueRowHeightPx = with(LocalDensity.current) { 72.dp.toPx() }
    LaunchedEffect(track?.uri, track?.largeArtLoaded, track?.largeArt) {
        // Clear the previous track's cover while the selected track's artwork is loading.
        if (track?.largeArtLoaded != true) displayedArtwork = null
        if (track?.largeArtLoaded == true) {
            displayedArtwork = track.largeArt
            if (pendingSwipeDirection != 0) {
                artworkSwipe.snapTo(if (pendingSwipeDirection < 0) 280f else -280f)
                artworkSwipe.animateTo(0f, animationSpec = tween(180))
                pendingSwipeDirection = 0
            } else {
                artworkSwipe.snapTo(0f)
            }
        }
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(0.dp))
        Surface(
            modifier = Modifier.fillMaxWidth(0.68f).aspectRatio(1f).heightIn(max = 210.dp)
                .graphicsLayer { translationX = artworkSwipe.value }
                .pointerInput(track?.uri) {
                    detectHorizontalDragGestures(
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            swipeScope.launch {
                                artworkSwipe.snapTo((artworkSwipe.value + dragAmount).coerceIn(-360f, 360f))
                            }
                        },
                        onDragEnd = {
                            swipeScope.launch {
                                val distance = artworkSwipe.value
                                if (abs(distance) >= swipeThresholdPx) {
                                    artworkSwipe.animateTo(
                                        if (distance < 0f) -320f else 320f,
                                        animationSpec = tween(130)
                                    )
                                    val direction = if (distance < 0f) -1 else 1
                                    pendingSwipeDirection = direction
                                    val previousUri = track?.uri
                                    if (direction < 0) onNext() else onPrevious()
                                    swipeScope.launch {
                                        delay(350)
                                        if (currentTrackUri == previousUri && pendingSwipeDirection != 0) {
                                            pendingSwipeDirection = 0
                                            artworkSwipe.animateTo(0f, animationSpec = tween(160))
                                        }
                                    }
                                } else {
                                    artworkSwipe.animateTo(0f, animationSpec = tween(180))
                                }
                            }
                        },
                        onDragCancel = {
                            swipeScope.launch { artworkSwipe.animateTo(0f, animationSpec = tween(180)) }
                        }
                    )
                },
            shape = RoundedCornerShape(24.dp),
            color = NsscSurfaceHigh
        ) {
            if (displayedArtwork != null) {
                Image(displayedArtwork!!.asImageBitmap(), contentDescription = "Album artwork",
                    modifier = Modifier.fillMaxSize())
            } else {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Album, null, tint = NsscMuted,
                        modifier = Modifier.size(112.dp))
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(
                    track?.title ?: "Nothing playing",
                    modifier = Modifier.fillMaxWidth().basicMarquee(
                        iterations = Int.MAX_VALUE,
                        initialDelayMillis = 1_400,
                        repeatDelayMillis = 1_800,
                        velocity = 32.dp
                    ),
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 3,
                    softWrap = true
                )
                Text(
                    listOfNotNull(track?.artist, track?.album?.takeIf { it.isNotBlank() })
                        .joinToString("  •  ").ifBlank { "Choose music from your library" },
                    color = NsscMuted, fontSize = 13.sp,
                    maxLines = 3, softWrap = true
                )
            }
            if (state.shuffleScope != ShuffleScope.OFF) {
                Icon(Icons.Rounded.Shuffle, "Shuffle active", tint = NsscAccent)
            }
            IconButton(onClick = { timerDialogOpen = true }) {
                Icon(Icons.Rounded.Bedtime, "Sleep timer", tint = NsscMuted)
            }
            IconButton(onClick = { queueDialogOpen = true }) {
                Icon(Icons.Rounded.QueueMusic, "Open playback queue",
                    tint = if (state.queuedTracks.isNotEmpty()) NsscAccent else NsscMuted)
            }
        }
        if (state.sourceSpecs.isNotBlank()) {
            Text(state.sourceSpecs, color = NsscMuted, fontSize = 11.sp,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 6.dp),
                softWrap = true, maxLines = Int.MAX_VALUE)
        }
        Spacer(Modifier.height(7.dp))
        val duration = state.durationMs.coerceAtLeast(0L)
        var seeking by remember { mutableStateOf(false) }
        val seekValue = remember {
            mutableFloatStateOf(if (duration > 0) (state.positionMs.toFloat() / duration).coerceIn(0f, 1f) else 0f)
        }
        LaunchedEffect(state.positionMs, duration, seeking) {
            if (!seeking) seekValue.floatValue =
                if (duration > 0) (state.positionMs.toFloat() / duration).coerceIn(0f, 1f) else 0f
        }
        Slider(
            value = seekValue.floatValue,
            onValueChange = { seeking = true; seekValue.floatValue = it },
            onValueChangeFinished = {
                if (duration > 0) onSeek((duration * seekValue.floatValue).toLong())
                seeking = false
            },
            enabled = duration > 0,
            colors = SliderDefaults.colors(thumbColor = NsscAccent, activeTrackColor = NsscAccent)
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatPlayerTime(state.positionMs), color = NsscMuted, fontSize = 11.sp)
            Text("-${formatPlayerTime((duration - state.positionMs).coerceAtLeast(0L))}",
                color = NsscMuted, fontSize = 11.sp)
        }
        Spacer(Modifier.height(5.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onPrevious, modifier = Modifier.size(54.dp)) {
                Icon(Icons.Rounded.SkipPrevious, "Previous", tint = NsscText,
                    modifier = Modifier.size(34.dp))
            }
            FilledIconButton(
                onClick = onPlayPause,
                modifier = Modifier.size(64.dp),
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = NsscAccent, contentColor = MaterialTheme.colorScheme.onPrimary
                )
            ) {
                Icon(if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    if (state.isPlaying) "Pause" else "Play", modifier = Modifier.size(38.dp))
            }
            IconButton(onClick = onNext, modifier = Modifier.size(54.dp)) {
                Icon(Icons.Rounded.SkipNext, "Next", tint = NsscText,
                    modifier = Modifier.size(34.dp))
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(
            Modifier.fillMaxWidth().padding(top = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("PLAYER VOLUME", color = NsscMuted, fontSize = 10.sp,
                fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp,
                modifier = Modifier.weight(1f))
            Text("${state.volumePercent.coerceIn(0, 100)}%",
                color = NsscText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
        Slider(
            value = state.volumePercent.coerceIn(0, 100) / 100f,
            onValueChange = { onVolume((it * 100f).roundToInt()) },
            valueRange = 0f..1f,
            colors = SliderDefaults.colors(
                thumbColor = NsscAccent,
                activeTrackColor = NsscAccent
            )
        )
        Text(
            "Galaxy Buds4 Pro have their own independent volume. Adjust the earbuds' volume as well as Player Volume.",
            modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 8.dp),
            color = NsscMuted, fontSize = 11.sp, lineHeight = 15.sp
        )


        if (timerDialogOpen) {
            AlertDialog(
                onDismissRequest = { timerDialogOpen = false },
                title = { Text("Sleep timer") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Pause playback after ${timerMinutes.roundToInt()} minutes")
                        Slider(value = timerMinutes, onValueChange = { timerMinutes = it },
                            valueRange = 1f..180f, steps = 178)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("1 min", color = NsscMuted, fontSize = 11.sp)
                            Text("3 hours", color = NsscMuted, fontSize = 11.sp)
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        timerDialogOpen = false
                        onSleepTimer(timerMinutes.roundToInt())
                    }) { Text("Start timer") }
                },
                dismissButton = {
                    Row {
                        TextButton(onClick = {
                            timerDialogOpen = false
                            onSleepTimer(0)
                        }) { Text("Cancel timer") }
                        TextButton(onClick = { timerDialogOpen = false }) { Text("Close") }
                    }
                }
            )
        }
        if (queueDialogOpen) {
            AlertDialog(
                onDismissRequest = { queueDialogOpen = false },
                title = { Text("Up next · ${state.queuedTracks.size}") },
                text = {
                    if (state.queuedTracks.isEmpty()) {
                        Text("Your queue is empty.", color = NsscMuted)
                    } else {
                        LazyColumn(Modifier.heightIn(max = 420.dp),
                            verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            items(state.queuedTracks.size) { index ->
                                val queued = state.queuedTracks[index]
                                Surface(color = NsscSurface, shape = RoundedCornerShape(12.dp)) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(8.dp)
                                            .graphicsLayer {
                                                translationY = if (draggedQueueIndex == index) queueDragDistance else 0f
                                                alpha = if (draggedQueueIndex == index) 0.82f else 1f
                                            }
                                            .pointerInput(index, state.queuedTracks.size) {
                                                detectDragGesturesAfterLongPress(
                                                    onDragStart = {
                                                        draggedQueueIndex = index
                                                        queueDragDistance = 0f
                                                    },
                                                    onDrag = { change, amount ->
                                                        change.consume()
                                                        if (draggedQueueIndex == index) queueDragDistance += amount.y
                                                    },
                                                    onDragEnd = {
                                                        if (draggedQueueIndex == index) {
                                                            val target = (index + (queueDragDistance / queueRowHeightPx).roundToInt())
                                                                .coerceIn(0, state.queuedTracks.lastIndex)
                                                            if (target != index) onMoveQueuedTrack(index, target)
                                                        }
                                                        draggedQueueIndex = -1
                                                        queueDragDistance = 0f
                                                    },
                                                    onDragCancel = {
                                                        draggedQueueIndex = -1
                                                        queueDragDistance = 0f
                                                    }
                                                )
                                            },
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(Icons.Rounded.DragHandle, "Hold and drag to reorder",
                                            tint = NsscMuted, modifier = Modifier.padding(end = 6.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(queued.title, maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                fontWeight = FontWeight.Medium)
                                            Text(queued.artist, color = NsscMuted, fontSize = 11.sp,
                                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        IconButton(onClick = { onMoveQueuedTrack(index, index - 1) },
                                            enabled = index > 0) {
                                            Icon(Icons.Rounded.KeyboardArrowUp, "Move up")
                                        }
                                        IconButton(onClick = { onMoveQueuedTrack(index, index + 1) },
                                            enabled = index < state.queuedTracks.lastIndex) {
                                            Icon(Icons.Rounded.KeyboardArrowDown, "Move down")
                                        }
                                        IconButton(onClick = { onRemoveQueuedTrack(index) }) {
                                            Icon(Icons.Rounded.Close, "Remove from queue", tint = NsscMuted)
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { queueDialogOpen = false }) { Text("Done") }
                },
                containerColor = NsscSurface
            )
        }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun LibraryScreen(
    state: PlayerUiState,
    onPickFolder: () -> Unit,
    onRescan: () -> Unit,
    onImportPlaylist: () -> Unit,
    onExportPlaylist: () -> Unit,
    onFolderClick: (String) -> Unit,
    onFolderPlay: (String, Boolean) -> Unit,
    onTrackClick: (Track) -> Unit,
    onShuffleAll: () -> Unit,
    onQueueTrack: (Track) -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    val query = searchQuery.trim()
    // Build the complete folder index once per library scan. Search must not be
    // constrained by the folder currently being browsed.
    val allFolders = remember(state.tracks) {
        val paths = state.tracks.map { it.folderPath }
        val found = mutableListOf<FolderEntry>()
        var parents = listOf("")
        while (parents.isNotEmpty()) {
            val children = parents.flatMap { FolderBrowser.childFolders(paths, it) }
            if (children.isEmpty()) break
            found.addAll(children)
            parents = children.map { it.path }.distinct()
        }
        found.distinctBy { it.path }
    }
    val directTracks = if (query.isBlank()) {
        FolderBrowser.tracksInFolder(state.tracks, state.currentFolder) { it.folderPath }
    } else {
        state.tracks.filter { track ->
            track.title.contains(query, true) || track.name.contains(query, true) ||
                track.artist.contains(query, true) || track.album.contains(query, true) ||
                track.folderPath.contains(query, true)
        }
    }
    val folderTreeTracks = if (state.currentFolder.isBlank()) state.tracks else state.tracks.filter {
        it.folderPath == state.currentFolder || it.folderPath.startsWith("${state.currentFolder}/")
    }
    val folders = if (query.isBlank()) {
        FolderBrowser.childFolders(state.tracks.map { it.folderPath }, state.currentFolder)
    } else {
        allFolders.filter { it.name.contains(query, true) || it.path.contains(query, true) }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Your library", fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Text(state.libraryName, color = NsscMuted, fontSize = 11.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = onPickFolder) {
                Icon(Icons.Rounded.CreateNewFolder, "Choose music folder")
            }
            IconButton(onClick = onRescan,
                enabled = state.libraryName != "No music folder selected" && !state.scanning) {
                Icon(Icons.Rounded.Refresh, "Rescan folder")
            }
        }
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            placeholder = { Text("Search tracks and folders", color = NsscMuted) },
            leadingIcon = { Icon(Icons.Rounded.Search, null, tint = NsscMuted) },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { searchQuery = "" }) {
                        Icon(Icons.Rounded.Close, "Clear search", tint = NsscMuted)
                    }
                }
            },
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = NsscAccent,
                unfocusedBorderColor = NsscSurfaceHigh,
                focusedContainerColor = NsscSurface,
                unfocusedContainerColor = NsscSurface,
                cursorColor = NsscAccent
            )
        )
        if (state.tracks.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = onShuffleAll, modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = NsscAccent,
                        contentColor = MaterialTheme.colorScheme.onPrimary),
                    shape = RoundedCornerShape(14.dp)) {
                    Icon(Icons.Rounded.Shuffle, null)
                    Spacer(Modifier.width(7.dp))
                    Text("Shuffle all")
                }
                OutlinedButton(onClick = { onFolderPlay(state.currentFolder, false) },
                    modifier = Modifier.weight(1f), shape = RoundedCornerShape(14.dp),
                    enabled = folderTreeTracks.isNotEmpty()) {
                    Icon(Icons.Rounded.PlayArrow, null)
                    Spacer(Modifier.width(7.dp))
                    Text("Play folder")
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onExportPlaylist, modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp), enabled = state.queueSize > 0 || state.currentTrack != null) {
                    Icon(Icons.Rounded.FileUpload, null)
                    Spacer(Modifier.width(6.dp))
                    Text("Export queue")
                }
            }
        }
        if (state.scanning) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 12.dp),
                color = NsscAccent)
            Text(state.scanMessage, color = NsscMuted, fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
        }
        if (state.currentFolder.isNotBlank()) {
            TextButton(onClick = {
                onFolderClick(state.currentFolder.substringBeforeLast('/', ""))
            }, modifier = Modifier.padding(start = 12.dp)) {
                Icon(Icons.Rounded.ArrowBack, null)
                Spacer(Modifier.width(5.dp))
                Text(state.currentFolder.substringAfterLast('/'))
            }
        }
        if (state.tracks.isEmpty()) {
            EmptyLibrary(
                scanning = state.scanning,
                libraryName = state.libraryName,
                scanMessage = state.scanMessage,
                onPickFolder = onPickFolder,
                onRescan = onRescan
            )
        } else {
            LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (folders.isEmpty() && directTracks.isEmpty()) {
                    item {
                        Text(if (query.isBlank()) "No tracks or folders here." else "No matches across your scanned library.", color = NsscMuted,
                            modifier = Modifier.fillMaxWidth().padding(24.dp),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    }
                }
                items(folders, key = { "folder:${it.path}" }) { folder ->
                    val cover = state.tracks.firstOrNull {
                        (it.folderPath == folder.path || it.folderPath.startsWith("${folder.path}/")) &&
                            it.thumbnailArt != null
                    }?.thumbnailArt
                    FolderRow(folder, cover, onOpen = { onFolderClick(folder.path) },
                        onPlay = { onFolderPlay(folder.path, false) },
                        onShuffle = { onFolderPlay(folder.path, true) })
                }
                items(directTracks, key = { "track:${it.uri}" }) { track ->
                    TrackRow(track, isCurrent = state.currentTrack?.uri == track.uri,
                        onClick = { onTrackClick(track) }, onQueue = { onQueueTrack(track) })
                }
            }
        }
    }
}

@Composable
private fun FolderRow(folder: FolderEntry, cover: android.graphics.Bitmap?,
                      onOpen: () -> Unit, onPlay: () -> Unit, onShuffle: () -> Unit) {
    Surface(color = NsscSurface, shape = RoundedCornerShape(16.dp)) {
        Row(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Surface(color = NsscSurfaceHigh, shape = RoundedCornerShape(12.dp),
                modifier = Modifier.size(44.dp)) {
                if (cover != null) Image(cover.asImageBitmap(), null,
                    modifier = Modifier.fillMaxSize())
                else Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Folder, null, tint = NsscAccent)
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(folder.name, fontWeight = FontWeight.SemiBold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
                Text(buildString {
                    append("${folder.trackCount} tracks")
                    if (folder.childFolderCount > 0) append("  •  ${folder.childFolderCount} folders")
                }, color = NsscMuted, fontSize = 11.sp)
            }
            IconButton(onClick = onShuffle) {
                Icon(Icons.Rounded.Shuffle, "Shuffle this folder", tint = NsscMuted)
            }
            IconButton(onClick = onPlay) {
                Icon(Icons.Rounded.PlayArrow, "Play this folder", tint = NsscAccent)
            }
        }
    }
}

@Composable
private fun TrackRow(track: Track, isCurrent: Boolean, onClick: () -> Unit, onQueue: () -> Unit) {
    var menuExpanded by remember { mutableStateOf(false) }
    Surface(color = if (isCurrent) MaterialTheme.colorScheme.primaryContainer else NsscSurface,
        shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.padding(11.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(color = NsscSurfaceHigh, shape = RoundedCornerShape(10.dp),
                modifier = Modifier.size(42.dp)) {
                if (track.thumbnailArt != null) Image(track.thumbnailArt!!.asImageBitmap(), null)
                else Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.MusicNote, null, tint = NsscMuted)
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(track.title, fontWeight = FontWeight.Medium, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
                Text(track.artist, color = NsscMuted, fontSize = 11.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (isCurrent) Icon(Icons.Rounded.Equalizer, null, tint = NsscAccent)
            else Text(formatPlayerTime(track.durationMs), color = NsscMuted, fontSize = 11.sp)
            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(Icons.Rounded.MoreVert, contentDescription = "More options", tint = NsscMuted)
                }
                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                    DropdownMenuItem(
                        text = { Text("Add to queue") },
                        leadingIcon = { Icon(Icons.Rounded.QueueMusic, null) },
                        onClick = { menuExpanded = false; onQueue() }
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyLibrary(
    scanning: Boolean,
    libraryName: String,
    scanMessage: String,
    onPickFolder: () -> Unit,
    onRescan: () -> Unit
) {
    val folderSelected = libraryName != "No music folder selected"
    val failed = !scanning && scanMessage.startsWith("Scan failed")
    val title = when {
        scanning -> "Building your library"
        !folderSelected -> "Your music starts here"
        failed -> "Couldn't read this folder"
        else -> "No supported audio files found"
    }
    val description = when {
        scanning -> scanMessage.ifBlank { "NSSC is reading your music folder and checking album artwork." }
        !folderSelected -> "Choose a folder on your device. NSSC will organise its subfolders as playlists."
        failed -> "$scanMessage. Check that NSSC still has permission to access this folder, then try again."
        else -> "This folder was scanned, but no supported audio tracks were found. Try another folder or scan again."
    }
    Column(Modifier.fillMaxWidth().heightIn(min = 300.dp).padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        Icon(
            when {
                scanning -> Icons.Rounded.LibraryMusic
                failed -> Icons.Rounded.FolderOff
                else -> Icons.Rounded.FolderOpen
            },
            null, tint = NsscMuted, modifier = Modifier.size(64.dp)
        )
        Spacer(Modifier.height(16.dp))
        Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(description, color = NsscMuted, fontSize = 13.sp)
        if (scanning) {
            Spacer(Modifier.height(16.dp))
            LinearProgressIndicator(Modifier.fillMaxWidth(), color = NsscAccent)
        }
        Spacer(Modifier.height(18.dp))
        if (folderSelected) {
            Button(
                onClick = onRescan,
                enabled = !scanning,
                colors = ButtonDefaults.buttonColors(containerColor = NsscAccent,
                    contentColor = Color(0xFF17200D))
            ) { Text("Scan again") }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onPickFolder, enabled = !scanning) {
                Text("Choose another folder")
            }
        } else {
            Button(onClick = onPickFolder,
                colors = ButtonDefaults.buttonColors(containerColor = NsscAccent,
                    contentColor = Color(0xFF17200D))) { Text("Choose music folder") }
        }
    }
}

@Composable
private fun BluetoothScreen(
    state: PlayerUiState,
    onScan: () -> Unit,
    onConnect: (String) -> Unit,
    onDisconnect: () -> Unit
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
        .padding(horizontal = 20.dp, vertical = 8.dp)) {
        Text("Bluetooth transmitter", fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text("USB HCI → BTstack → Samsung Seamless Codec", color = NsscMuted, fontSize = 12.sp)
        Spacer(Modifier.height(12.dp))
        StatusCard("USB adapter", state.adapterName,
            if (state.adapterReady) "Ready" else "Connect your USB Bluetooth adapter",
            state.adapterReady)
        StatusCard("Bluetooth connection",
            if (state.sscReady) "Connected · SSC ready" else state.connectionStatus,
            when {
                state.sscReady -> "Audio is streaming to your earbuds"
                state.btstackReady -> "Ready to connect to a saved device or pair new earbuds"
                else -> state.bluetoothFlowStatus
            },
            state.connectionStatus.contains("connected", true) || state.sscReady)
        if (!state.savedDeviceAddress.isNullOrBlank()) {
            Surface(color = NsscSurface, shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Headphones, null, tint = NsscAccent,
                        modifier = Modifier.size(28.dp))
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        Text(state.savedDeviceName?.takeIf { it.isNotBlank() } ?: "Last used earbuds",
                            fontWeight = FontWeight.SemiBold, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                        Text("Saved device · reconnect without scanning",
                            color = NsscMuted, fontSize = 11.sp)
                    }
                    Button(
                        onClick = { state.savedDeviceAddress?.let(onConnect) },
                        enabled = state.adapterReady && state.btstackReady && !state.sscReady,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Icon(Icons.Rounded.Link, null)
                        Spacer(Modifier.width(5.dp))
                        Text("Reconnect")
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = onScan, modifier = Modifier.weight(1f),
                enabled = state.adapterReady && state.btstackReady,
                colors = ButtonDefaults.buttonColors(containerColor = NsscAccent,
                    contentColor = Color(0xFF17200D)), shape = RoundedCornerShape(14.dp)) {
                Icon(Icons.Rounded.BluetoothSearching, null)
                Spacer(Modifier.width(6.dp))
                Text(if (state.scanningBluetooth) "Stop scan" else "Scan")
            }
            OutlinedButton(onClick = onDisconnect, modifier = Modifier.weight(1f),
                enabled = state.sscReady ||
                    state.connectionStatus.contains("connected", true)) {
                Icon(Icons.Rounded.LinkOff, null)
                Spacer(Modifier.width(6.dp))
                Text("Disconnect")
            }
        }
        Text(state.bluetoothFlowStatus, color = NsscMuted, fontSize = 12.sp,
            modifier = Modifier.padding(vertical = 8.dp))
        if (state.discoveredDevices.isEmpty()) {
            Text(if (state.scanningBluetooth) "Searching nearby… Put new earbuds in pairing mode."
                else if (!state.savedDeviceAddress.isNullOrBlank())
                    "No new devices discovered. Use Reconnect above for your saved earbuds; pairing mode is only needed when adding a new device."
                else "No headphones discovered yet. Put new earbuds in pairing mode, then tap Scan.",
                color = NsscMuted, fontSize = 12.sp)
        } else {
            Text("NEARBY DEVICES", color = NsscMuted, fontSize = 10.sp,
                fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            state.discoveredDevices.forEach { device ->
                Surface(color = NsscSurface, shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Headphones, null, tint = NsscAccent,
                            modifier = Modifier.size(26.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(device.name.ifBlank { "Unknown Bluetooth device" },
                                fontWeight = FontWeight.SemiBold, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                            Text(
                                if (device.address == state.savedDeviceAddress) "Previously used device"
                                else "Available to pair",
                                color = NsscMuted, fontSize = 11.sp
                            )
                        }
                        Button(onClick = { onConnect(device.address) },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                            Text(if (device.address == state.savedDeviceAddress) "Connect" else "Pair & connect")
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(20.dp))
        HorizontalDivider(color = NsscSurfaceHigh)
        Spacer(Modifier.height(12.dp))
        Text("Pairing mode is only needed the first time. After a successful pairing, use Reconnect above; NSSC remembers the device address and its app-private Bluetooth bond.",
            color = NsscMuted, fontSize = 12.sp)
    }
}

@Composable
private fun PairingStep(number: String, instruction: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.Top
    ) {
        Surface(color = NsscSurfaceHigh, shape = CircleShape, modifier = Modifier.size(28.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Text(number, color = NsscAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.width(11.dp))
        Text(instruction, color = NsscText, fontSize = 13.sp, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun StatusCard(title: String, value: String, detail: String, ready: Boolean) {
    Surface(color = NsscSurface, shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (ready) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                null, tint = if (ready) NsscAccent else NsscMuted, modifier = Modifier.size(26.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold)
                Text(value, color = NsscText, fontSize = 13.sp)
                Text(detail, color = NsscMuted, fontSize = 11.sp)
            }
        }
    }
}

private fun formatPlayerTime(ms: Long): String {
    val total = (ms / 1000L).coerceAtLeast(0L)
    return "%d:%02d".format(total / 60L, total % 60L)
}
