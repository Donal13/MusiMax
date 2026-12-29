package com.donnydon.musimax.data.library

import com.donnydon.musimax.data.db.TrackEntity

/** Playlist files, for swapping playlists with other players. */
object M3u {
    fun parse(text: String): List<String> = text.lineSequence().map { it.trim().removePrefix("\uFEFF") }
        .filter { it.isNotEmpty() && !it.startsWith("#") }.toList()

    fun write(tracks: List<TrackEntity>, pathOf: (TrackEntity) -> String): String = buildString {
        appendLine("#EXTM3U")
        for (t in tracks) {
            appendLine("#EXTINF:${t.durationMs / 1000},${listOf(t.artist, t.title).filter { it.isNotEmpty() }.joinToString(" - ")}")
            appendLine(pathOf(t))
        }
    }

    /**
     * Finds the songs a playlist means. Its paths come from another device, so they are compared
     * from the end: the song sharing the most of its path with the entry wins.
     */
    fun match(entries: List<String>, tracks: List<TrackEntity>): List<TrackEntity> {
        val byName = tracks.filter { it.cueIndex == 0 }.groupBy { it.path.substringAfterLast('/').lowercase() }
        return entries.mapNotNull { entry ->
            val parts = parts(entry)
            val name = parts.firstOrNull() ?: return@mapNotNull null
            byName[name]?.maxByOrNull { t -> parts(t.path).zip(parts).takeWhile { (a, b) -> a == b }.size }
        }
    }

    private fun parts(path: String): List<String> {
        val plain = if (path.startsWith("file:")) percentDecode(path.removePrefix("file:")) else path
        return plain.replace('\\', '/').lowercase().split('/').filter { it.isNotEmpty() && it != "." && it != ".." }.asReversed()
    }

    private fun percentDecode(s: String): String {
        val out = ArrayList<Byte>()
        var i = 0
        while (i < s.length) {
            val hex = if (s[i] == '%' && i + 2 < s.length) s.substring(i + 1, i + 3).toIntOrNull(16) else null
            if (hex != null) {
                out += hex.toByte()
                i += 3
            } else {
                s[i].toString().encodeToByteArray().forEach { out += it }
                i++
            }
        }
        return out.toByteArray().decodeToString()
    }
}
