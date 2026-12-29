package com.donnydon.musimax.data.library

/** One line. [timeMs] is null when the lyrics have no times. */
data class LyricLine(val timeMs: Long?, val text: String)

data class Lyrics(val lines: List<LyricLine>) {
    val synced: Boolean get() = lines.firstOrNull()?.timeMs != null

    /** The line being sung, or -1 before the first. */
    fun lineAt(positionMs: Long): Int = if (synced) lines.indexOfLast { it.timeMs!! <= positionMs } else -1

    companion object {
        private val stamp = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
        private val wordStamp = Regex("""<\d{1,3}:\d{1,2}(?:[.:]\d{1,3})?>""")
        private val header = Regex("""^\[([a-zA-Z#]+):(.*)]$""")

        /** Understands LRC files and plain text. Returns null if there is nothing to show. */
        fun parse(text: String): Lyrics? {
            val timed = ArrayList<LyricLine>()
            val plain = ArrayList<LyricLine>()
            var offset = 0L
            for (raw in text.lineSequence()) {
                val line = raw.trim()
                val head = header.find(line)
                if (head != null) {
                    if (head.groupValues[1].equals("offset", ignoreCase = true)) {
                        offset = head.groupValues[2].trim().removePrefix("+").toLongOrNull() ?: 0
                    }
                    continue
                }
                var rest = line
                val times = ArrayList<Long>()
                while (true) {
                    val m = stamp.matchAt(rest, 0) ?: break
                    val (min, sec, frac) = m.destructured
                    times += min.toLong() * 60_000 + sec.toLong() * 1000 + frac.padEnd(3, '0').toLong()
                    rest = rest.substring(m.range.last + 1).trimStart()
                }
                val words = rest.replace(wordStamp, "").trim()
                // A positive offset means the words should appear sooner.
                times.forEach { timed += LyricLine((it - offset).coerceAtLeast(0), words) }
                if (times.isEmpty()) plain += LyricLine(null, words)
            }
            if (timed.isNotEmpty()) return Lyrics(timed.sortedBy { it.timeMs })
            val body = plain.dropWhile { it.text.isEmpty() }.dropLastWhile { it.text.isEmpty() }
            return if (body.isEmpty()) null else Lyrics(body)
        }

        /** Lyrics stored in a file's tags. FFmpeg adds the language to the name: "lyrics-eng". */
        fun inTags(tags: Map<String, String>): String? {
            fun find(name: String) = tags.entries.firstOrNull { it.key == name || it.key.startsWith("$name-") }?.value
            val found = listOfNotNull(find("syncedlyrics"), find("lyrics"), find("unsyncedlyrics"), find("uslt"))
            return found.firstOrNull { stamp.containsMatchIn(it) } ?: found.firstOrNull()
        }
    }
}
