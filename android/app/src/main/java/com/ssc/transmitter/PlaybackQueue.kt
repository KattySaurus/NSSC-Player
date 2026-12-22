package com.ssc.transmitter

import kotlin.random.Random

/** Scope of the next-track shuffle bag. */
enum class ShuffleScope { OFF, FOLDER, LIBRARY }

/**
 * Generic deterministic queue so the ordering rules can be unit-tested
 * without Android framework objects. Shuffle happens once per queue build.
 */
class PlaybackQueue<T>(
    private val keyOf: (T) -> String,
    private val folderOf: (T) -> String
) {
    private val items = mutableListOf<T>()
    private var cursor = -1
    val shuffleScope: ShuffleScope get() = activeScope
    private var activeScope = ShuffleScope.OFF

    @Synchronized
    fun start(source: List<T>, startIndex: Int = 0,
              scope: ShuffleScope = ShuffleScope.OFF,
              random: Random = Random.Default): T? {
        if (source.isEmpty() || startIndex !in source.indices) {
            clear()
            return null
        }
        val selected = source[startIndex]
        val selectedFolder = folderOf(selected)
        val eligible = when (scope) {
            ShuffleScope.OFF, ShuffleScope.LIBRARY -> source.toList()
            ShuffleScope.FOLDER -> if (selectedFolder.isBlank()) source.toList()
                else source.filter { folderOf(it) == selectedFolder ||
                    folderOf(it).startsWith("$selectedFolder/") }
        }
        if (eligible.isEmpty()) {
            clear()
            return null
        }
        items.clear()
        when (scope) {
            ShuffleScope.OFF -> {
                items.addAll(eligible)
                cursor = items.indexOfFirst { keyOf(it) == keyOf(selected) }
            }
            ShuffleScope.LIBRARY -> {
                // Shuffle the complete library as one pool. Do not group or
                // interleave tracks by their source folder/playlist.
                items.addAll(eligible.shuffled(random))
                cursor = 0
            }
            ShuffleScope.FOLDER -> {
                // Keep the explicitly selected track first, then shuffle the
                // rest of the selected folder's recursive track pool.
                items += selected
                items.addAll(eligible.filterNot { keyOf(it) == keyOf(selected) }.shuffled(random))
                cursor = 0
            }
        }
        activeScope = scope
        return current()
    }

    @Synchronized
    fun startFolder(source: List<T>, folderPath: String, shuffle: Boolean = false,
                    random: Random = Random.Default): T? {
        val folderTracks = if (folderPath.isBlank()) source.toList() else source.filter {
            folderOf(it) == folderPath || folderOf(it).startsWith("$folderPath/")
        }
        if (folderTracks.isEmpty()) {
            clear()
            return null
        }
        if (!shuffle) return start(folderTracks, 0, ShuffleScope.OFF, random)
        items.clear()
        // Shuffle every track, including the first one discovered by the scan.
        items.addAll(folderTracks.shuffled(random))
        cursor = 0
        activeScope = ShuffleScope.FOLDER
        return current()
    }

    @Synchronized fun current(): T? = items.getOrNull(cursor)

    @Synchronized
    fun next(): T? {
        if (cursor < 0 || cursor + 1 >= items.size) return null
        cursor++
        return current()
    }

    @Synchronized
    fun previous(): T? {
        if (cursor <= 0) return null
        cursor--
        return current()
    }

    @Synchronized
    fun skipTo(index: Int): T? {
        if (index !in items.indices) return null
        cursor = index
        return current()
    }

    /** Upcoming tracks, excluding the current track and consumed history. */
    @Synchronized fun upcomingSnapshot(): List<T> =
        if (cursor < 0) items.toList() else items.drop(cursor + 1)

    /** Start the first queued item when the queue was built before playback. */
    @Synchronized fun startQueuedIfIdle(): T? {
        if (cursor < 0 && items.isNotEmpty()) cursor = 0
        return current()
    }

    /** Append without disturbing the current track or existing order. */
    @Synchronized fun enqueue(track: T) { items.add(track) }

    @Synchronized fun removeUpcoming(index: Int): T? {
        val actualIndex = cursor + 1 + index
        if (index < 0 || actualIndex !in items.indices) return null
        return items.removeAt(actualIndex)
    }

    @Synchronized fun moveUpcoming(fromIndex: Int, toIndex: Int): Boolean {
        val count = if (cursor < 0) items.size else items.size - cursor - 1
        if (fromIndex !in 0 until count || toIndex !in 0 until count) return false
        val base = cursor + 1
        val moved = items.removeAt(base + fromIndex)
        items.add(base + toIndex, moved)
        return true
    }

    /** Restore a previously persisted queue without rebuilding or reshuffling it. */
    @Synchronized
    fun restore(restoredItems: List<T>, restoredCursor: Int,
                scope: ShuffleScope = ShuffleScope.OFF) {
        items.clear()
        items.addAll(restoredItems)
        cursor = if (restoredCursor in items.indices) restoredCursor else -1
        activeScope = if (items.isEmpty()) ShuffleScope.OFF else scope
    }

    @Synchronized fun snapshot(): List<T> = items.toList()
    @Synchronized fun currentIndex(): Int = cursor

    @Synchronized
    fun clear() {
        items.clear()
        cursor = -1
        activeScope = ShuffleScope.OFF
    }
}

data class FolderEntry(
    val path: String,
    val name: String,
    val trackCount: Int,
    val childFolderCount: Int
)

/** Pure path-based folder hierarchy helpers. */
object FolderBrowser {
    fun <T> tracksInFolder(tracks: List<T>, folderPath: String,
                           folderOf: (T) -> String): List<T> =
        tracks.filter { folderOf(it) == folderPath }

    /** Immediate child folders only; nested paths are not flattened. */
    fun childFolders(folderPaths: List<String>, parentPath: String = ""): List<FolderEntry> {
        val prefix = if (parentPath.isBlank()) "" else "$parentPath/"
        val childNames = folderPaths.asSequence()
            .filter { it.startsWith(prefix) && it.length > prefix.length }
            .map { it.removePrefix(prefix).substringBefore('/') }
            .filter { it.isNotBlank() }
            .distinct()
            .sorted()
            .toList()

        return childNames.map { name ->
            val path = if (parentPath.isBlank()) name else "$parentPath/$name"
            val descendants = folderPaths.filter { it == path || it.startsWith("$path/") }
            FolderEntry(
                path = path,
                name = name,
                trackCount = folderPaths.count { it == path },
                childFolderCount = descendants.asSequence()
                    .filter { it.startsWith("$path/") }
                    .map { it.removePrefix("$path/").substringBefore('/') }
                    .distinct().count()
            )
        }
    }
}
