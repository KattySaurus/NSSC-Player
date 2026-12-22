package com.ssc.transmitter

/**
 * Small, dependency-free M3U/M3U8 codec.
 *
 * Paths are relative to the selected SAF music-folder root. This keeps exported
 * playlists portable when the same folder tree is selected again on Android.
 */
internal object M3uPlaylist {
    data class Entry(
        val path: String,
        val title: String? = null,
        val durationMs: Long? = null
    )

    fun parse(text: String): List<Entry> {
        val entries = mutableListOf<Entry>()
        var pendingTitle: String? = null
        var pendingDuration: Long? = null
        text.lineSequence().forEach { raw ->
            val line = raw.removePrefix("\uFEFF").trim()
            if (line.isEmpty()) return@forEach
            if (line.startsWith("#EXTINF:", ignoreCase = true)) {
                val payload = line.substringAfter(':')
                val comma = payload.indexOf(',')
                val duration = (if (comma >= 0) payload.substring(0, comma) else payload)
                    .trim().toDoubleOrNull()
                pendingDuration = duration?.takeIf { it >= 0.0 }?.let { (it * 1000.0).toLong() }
                pendingTitle = if (comma >= 0) payload.substring(comma + 1).trim()
                    .takeIf { it.isNotEmpty() } else null
                return@forEach
            }
            if (line.startsWith("#")) return@forEach
            entries += Entry(line, pendingTitle, pendingDuration)
            pendingTitle = null
            pendingDuration = null
        }
        return entries
    }

    fun encode(tracks: List<Track>): String = buildString {
        appendLine("#EXTM3U")
        tracks.forEach { track ->
            val durationSeconds = if (track.durationMs > 0L) track.durationMs / 1000L else -1L
            append("#EXTINF:")
            append(durationSeconds)
            append(',')
            appendLine(track.title.ifBlank { track.name })
            val relative = listOf(track.folderPath, track.name)
                .filter { it.isNotBlank() }.joinToString("/")
            appendLine(relative)
        }
    }

    fun resolve(entries: List<Entry>, tracks: List<Track>): List<Track> {
        val byUri = tracks.associateBy { it.uri.toString() }
        val byPath = tracks.associateBy { normalizePath(it.folderPath, it.name) }
        val resolved = mutableListOf<Track>()
        val seen = HashSet<String>()
        entries.forEach { entry ->
            val path = entry.path.trim()
            val track = byUri[path] ?: byPath[normalizePath(path)]
            if (track != null && seen.add(track.uri.toString())) resolved += track
        }
        return resolved
    }

    private fun normalizePath(path: String): String =
        path.replace('\\', '/')
            .trim()
            .removePrefix("./")
            .trimStart('/')
            .split('/')
            .filter { it.isNotBlank() && it != "." }
            .joinToString("/") { it.lowercase() }

    private fun normalizePath(folder: String, name: String): String =
        normalizePath(if (folder.isBlank()) name else "$folder/$name")
}
