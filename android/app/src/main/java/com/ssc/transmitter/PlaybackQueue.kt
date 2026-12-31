package com.ssc.transmitter

import kotlin.random.Random

/** Scope of the next-track shuffle bag. */
enum class ShuffleScope { OFF, FOLDER, LIBRARY }

/**
 * Generic queue with a distinct manual queue. In normal playback manual items
 * follow the selected folder's automatic order; in shuffle they are promoted
 * ahead of the automatic, non-repeating shuffle bag.
 */
class PlaybackQueue<T>(
    private val keyOf: (T) -> String,
    private val folderOf: (T) -> String
) {
    // Current/history plus the automatic upcoming sequence.
    private val items = mutableListOf<T>()
    // Manual additions remain separate until consumed, so Shuffle All can
    // preserve them even when the current queue was built in normal mode.
    private val manualQueue = mutableListOf<T>()
    // Original automatic positions let removing a queued item restore it to the
    // playlist instead of silently deleting it from automatic playback.
    private val manualOriginalPositions = mutableMapOf<String, Int>()
    private var cursor = -1
    // Absolute index of the first automatic item in shuffle mode.
    private var manualBoundaryIndex = -1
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

        // Preserve explicit queue entries when starting another track or playlist,
        // regardless of whether shuffle is enabled.
        val queued = pendingManualItems()
        items.clear()
        manualQueue.clear()
        manualOriginalPositions.clear()
        when (scope) {
            ShuffleScope.OFF -> {
                items.addAll(eligible)
                cursor = items.indexOfFirst { keyOf(it) == keyOf(selected) }
                val queuedForLater = queued.filterNot { keyOf(it) == keyOf(selected) }
                manualQueue.addAll(queuedForLater)
                queuedForLater.mapNotNull { track ->
                    val index = items.indexOfFirst { keyOf(it) == keyOf(track) }
                    if (index > cursor) track to index else null
                }.sortedByDescending { it.second }.forEach { (track, index) ->
                    manualOriginalPositions[keyOf(track)] = index
                    items.removeAt(index)
                }
            }
            ShuffleScope.LIBRARY -> {
                val manualKeys = queued.map { keyOf(it) }.toSet()
                // Do not choose a manually queued item as the random current
                // track, or it would play twice (current, then queued).
                val shuffled = eligible.filterNot { keyOf(it) in manualKeys }.shuffled(random)
                val first = shuffled.firstOrNull() ?: queued.firstOrNull() ?: selected
                val manualAfterCurrent = queued.filterNot { keyOf(it) == keyOf(first) }
                items += first
                items.addAll(manualAfterCurrent)
                items.addAll(shuffled.filter { keyOf(it) != keyOf(first) })
                cursor = 0
            }
            ShuffleScope.FOLDER -> {
                val first = eligible.filterNot { candidate ->
                    queued.any { keyOf(it) == keyOf(candidate) }
                }.shuffled(random).firstOrNull() ?: selected
                val manualAfterCurrent = queued.filterNot { keyOf(it) == keyOf(first) }
                val manualKeys = manualAfterCurrent.map { keyOf(it) }.toSet()
                items += first
                items.addAll(manualAfterCurrent)
                items.addAll(eligible.filter {
                    keyOf(it) != keyOf(first) && keyOf(it) !in manualKeys
                }.shuffled(random))
                cursor = 0
            }
        }
        activeScope = scope
        manualBoundaryIndex = if (scope == ShuffleScope.OFF) -1
            else cursor + 1 + queued.count { keyOf(it) != keyOf(items.first()) }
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
        val queued = pendingManualItems()
        val manualKeys = queued.map { keyOf(it) }.toSet()
        val shuffled = folderTracks.filterNot { keyOf(it) in manualKeys }.shuffled(random)
        val first = shuffled.firstOrNull() ?: queued.firstOrNull() ?: folderTracks.first()
        val manualAfterCurrent = queued.filterNot { keyOf(it) == keyOf(first) }
        val manualAfterKeys = manualAfterCurrent.map { keyOf(it) }.toSet()
        items.clear()
        manualQueue.clear()
        manualOriginalPositions.clear()
        items += first
        items.addAll(manualAfterCurrent)
        items.addAll(shuffled.filter {
            keyOf(it) != keyOf(first) && keyOf(it) !in manualAfterKeys
        })
        cursor = 0
        activeScope = ShuffleScope.FOLDER
        manualBoundaryIndex = cursor + 1 + manualAfterCurrent.size
        return current()
    }

    /** Return pending manual items in their current playback order. */
    private fun pendingManualItems(): List<T> =
        if (activeScope == ShuffleScope.OFF) manualQueue.toList()
        else if (manualBoundaryIndex > (cursor + 1).coerceAtLeast(0)) {
            val start = (cursor + 1).coerceAtLeast(0)
            items.subList(start, manualBoundaryIndex.coerceAtMost(items.size)).toList()
        }
        else emptyList()

    @Synchronized fun current(): T? = items.getOrNull(cursor)

    @Synchronized
    fun next(): T? {
        if (activeScope == ShuffleScope.OFF && manualQueue.isNotEmpty()) {
            val queued = manualQueue.removeAt(0)
            manualOriginalPositions.remove(keyOf(queued))
            val insertAt = (cursor + 1).coerceIn(0, items.size)
            items.add(insertAt, queued)
            cursor = insertAt
            return current()
        }
        if (cursor + 1 < items.size) {
            cursor++
            return current()
        }
        if (manualQueue.isNotEmpty()) {
            items.add(manualQueue.removeAt(0))
            cursor++
            return current()
        }
        return null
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

    /** Full playback order, including automatic tracks and explicit additions. */
    @Synchronized fun upcomingSnapshot(): List<T> {
        val automatic = if (cursor < 0) items.toList() else items.drop(cursor + 1)
        return if (activeScope == ShuffleScope.OFF) manualQueue.toList() + automatic
            else automatic
    }

    /** Only tracks explicitly added by the user; automatic playlist tracks stay out of the queue UI. */
    @Synchronized fun manualUpcomingSnapshot(): List<T> =
        if (activeScope == ShuffleScope.OFF) manualQueue.toList()
        else if (manualBoundaryIndex > (cursor + 1).coerceAtLeast(0)) {
            val start = (cursor + 1).coerceAtLeast(0)
            items.subList(start, manualBoundaryIndex.coerceAtMost(items.size)).toList()
        } else emptyList()

    /** Start the first queued item when the queue was built before playback. */
    @Synchronized fun startQueuedIfIdle(): T? {
        if (cursor < 0) {
            if (items.isEmpty() && manualQueue.isNotEmpty()) {
                val first = manualQueue.removeAt(0)
                manualOriginalPositions.remove(keyOf(first))
                items.add(first)
            }
            if (items.isNotEmpty()) cursor = 0
        }
        return current()
    }

    @Synchronized fun enqueue(track: T) {
        if (activeScope == ShuffleScope.OFF) {
            val key = keyOf(track)
            if (manualQueue.any { keyOf(it) == key }) return
            val automaticIndex = (cursor + 1).coerceAtLeast(0) until items.size
            val index = automaticIndex.firstOrNull { keyOf(items[it]) == key }
            if (index != null) {
                // Account for earlier queued items already removed from the
                // automatic list so restoration preserves the original order.
                val originalIndex = index + manualOriginalPositions.values.count { it <= index }
                manualOriginalPositions[key] = originalIndex
                items.removeAt(index)
            }
            manualQueue.add(track)
            return
        }
        val boundary = manualBoundaryIndex.coerceIn(cursor + 1, items.size)
        var index = items.lastIndex
        while (index >= boundary) {
            if (keyOf(items[index]) == keyOf(track)) items.removeAt(index)
            index--
        }
        items.add(boundary, track)
        manualBoundaryIndex = boundary + 1
    }

    @Synchronized fun removeUpcoming(index: Int): T? {
        if (index < 0) return null
        if (activeScope == ShuffleScope.OFF) {
            val removed = manualQueue.getOrNull(index) ?: return null
            manualQueue.removeAt(index)
            val originalIndex = manualOriginalPositions.remove(keyOf(removed))
            if (originalIndex != null) {
                items.add(originalIndex.coerceIn((cursor + 1).coerceAtLeast(0), items.size), removed)
            }
            return removed
        }
        val actualIndex = (cursor + 1).coerceAtLeast(0) + index
        if (actualIndex !in items.indices || actualIndex >= manualBoundaryIndex) return null
        manualBoundaryIndex--
        return items.removeAt(actualIndex)
    }

    /** Reorders only explicit queue entries, never the automatic playlist/shuffle bag. */
    @Synchronized fun moveUpcoming(fromIndex: Int, toIndex: Int): Boolean {
        val manual = manualUpcomingSnapshot().toMutableList()
        if (fromIndex !in manual.indices || toIndex !in manual.indices) return false
        val moved = manual.removeAt(fromIndex)
        manual.add(toIndex, moved)
        if (activeScope == ShuffleScope.OFF) {
            manualQueue.clear()
            manualQueue.addAll(manual)
        } else {
            val base = (cursor + 1).coerceAtLeast(0)
            repeat(manualUpcomingCount()) { items.removeAt(base) }
            items.addAll(base, manual)
            manualBoundaryIndex = base + manual.size
        }
        return true
    }

    /** Restore without rebuilding or reshuffling the saved order. */
    @Synchronized
    fun restore(restoredItems: List<T>, restoredCursor: Int,
                scope: ShuffleScope = ShuffleScope.OFF,
                restoredManualUpcomingCount: Int = 0,
                restoredManualBoundaryIndex: Int = -1) {
        items.clear()
        manualQueue.clear()
        manualOriginalPositions.clear()
        activeScope = if (restoredItems.isEmpty()) ShuffleScope.OFF else scope
        if (activeScope == ShuffleScope.OFF) {
            val manualCount = restoredManualUpcomingCount.coerceIn(0, restoredItems.size)
            items.addAll(restoredItems.dropLast(manualCount))
            manualQueue.addAll(restoredItems.takeLast(manualCount))
            cursor = if (restoredCursor in items.indices) restoredCursor else -1
            manualBoundaryIndex = -1
        } else {
            items.addAll(restoredItems)
            cursor = if (restoredCursor in items.indices) restoredCursor else -1
            val upcomingCount = if (cursor < 0) items.size else items.size - cursor - 1
            manualBoundaryIndex = when {
                restoredManualBoundaryIndex >= 0 ->
                    restoredManualBoundaryIndex.coerceIn(0, items.size)
                restoredManualUpcomingCount > 0 ->
                    (if (cursor < 0) 0 else cursor + 1) +
                        restoredManualUpcomingCount.coerceIn(0, upcomingCount)
                else -> if (cursor >= 0) cursor + 1 else -1
            }
        }
    }

    @Synchronized fun snapshot(): List<T> =
        if (activeScope == ShuffleScope.OFF) items.toList() + manualQueue else items.toList()

    @Synchronized fun currentIndex(): Int = cursor

    @Synchronized fun manualUpcomingCount(): Int =
        if (activeScope == ShuffleScope.OFF) manualQueue.size
        else if (manualBoundaryIndex < 0) 0
        else (manualBoundaryIndex - (cursor + 1).coerceAtLeast(0)).coerceIn(0,
            items.size - (cursor + 1).coerceAtLeast(0))

    @Synchronized fun manualBoundaryIndex(): Int = manualBoundaryIndex

    @Synchronized
    fun clear() {
        items.clear()
        manualQueue.clear()
        manualOriginalPositions.clear()
        cursor = -1
        manualBoundaryIndex = -1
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
