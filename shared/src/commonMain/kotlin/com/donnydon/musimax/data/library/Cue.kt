package com.donnydon.musimax.data.library

data class CueTrack(val number: Int, val title: String, val performer: String, val startMs: Long)

data class CueFile(val name: String, val tracks: List<CueTrack>)

/** A cue sheet: where the songs start in a recording of a whole album. */
data class CueSheet(
    val title: String,
    val performer: String,
    val genre: String,
    val year: Int,
    val files: List<CueFile>,
) {
    companion object {
        private val line = Regex("""^\s*(\S+)\s+(.*?)\s*$""")
        private val time = Regex("""^(\d+):(\d{1,2}):(\d{1,2})$""")

        fun parse(text: String): CueSheet {
            var title = ""
            var performer = ""
            var genre = ""
            var year = 0
            val files = ArrayList<Pair<String, MutableList<CueTrack>>>()
            var number = 0
            var trackTitle = ""
            var trackPerformer = ""
            for (raw in text.lineSequence()) {
                val (word, rest) = line.find(raw)?.destructured ?: continue
                when (word.uppercase()) {
                    "FILE" -> {
                        files += name(rest) to ArrayList()
                        number = 0
                    }
                    "TRACK" -> {
                        number = rest.substringBefore(' ').toIntOrNull() ?: 0
                        trackTitle = ""
                        trackPerformer = ""
                    }
                    "TITLE" -> if (number > 0) trackTitle = unquote(rest) else title = unquote(rest)
                    "PERFORMER" -> if (number > 0) trackPerformer = unquote(rest) else performer = unquote(rest)
                    "REM" -> when (rest.substringBefore(' ').uppercase()) {
                        "GENRE" -> genre = unquote(rest.substringAfter(' ', ""))
                        "DATE" -> year = MusicTags.year(rest)
                    }
                    "INDEX" -> {
                        val (index, at) = rest.split(Regex("\\s+"), limit = 2).takeIf { it.size == 2 } ?: continue
                        val (m, s, f) = time.find(at)?.destructured ?: continue
                        if (index.toIntOrNull() != 1 || number == 0) continue
                        val start = m.toLong() * 60_000 + s.toLong() * 1000 + f.toLong() * 1000 / 75
                        files.lastOrNull()?.second?.add(CueTrack(number, trackTitle, trackPerformer, start))
                    }
                }
            }
            return CueSheet(title, performer, genre, year, files.map { CueFile(it.first, it.second) })
        }

        private fun unquote(s: String) = s.trim().removeSurrounding("\"").trim()

        /** `"Album.flac" WAVE` or `Album.flac WAVE`. */
        private fun name(rest: String): String {
            val s = rest.trim()
            val name = if (s.startsWith('"')) s.drop(1).substringBefore('"') else s.substringBeforeLast(' ')
            return name.replace('\\', '/').substringAfterLast('/')
        }
    }
}
