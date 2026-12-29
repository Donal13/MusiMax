package com.donnydon.musimax.data.library

/** A song's details, from its tags or, failing those, from its file and folder names. */
data class SongDetails(
    val title: String,
    val artist: String,
    val albumArtist: String,
    val album: String,
    val genre: String,
    val composer: String,
    val year: Int,
    val trackNo: Int,
    val discNo: Int,
    val compilation: Boolean,
)

object MusicTags {
    private val yearPattern = Regex("""\b(1[89]\d\d|20\d\d)\b""")
    private val numbered = Regex("""^(?:(\d)[-.])?(\d{1,3})(?:\s*[-–._)]\s*|\s+)(\S.*)$""")
    private val discFolder = Regex("""^(?:cd|dis[ck]|disco)[\s_\-.]*(\d{1,2})\b.*$""", RegexOption.IGNORE_CASE)
    private val junk = Regex("""^(?:<?unknown>?(?: artist| album| title)?|untitled|track\s*\d+)$""", RegexOption.IGNORE_CASE)

    fun year(text: String?): Int = text?.let { yearPattern.find(it)?.value?.toInt() } ?: 0

    /** The leading number of "3", "03/12" or "3 of 12". */
    fun number(text: String?): Int = text?.trim()?.takeWhile { it.isDigit() }?.take(4)?.toIntOrNull() ?: 0

    /** The disc number a folder such as "CD 2" stands for, or 0. */
    fun discOf(folder: String): Int = discFolder.find(folder.trim())?.groupValues?.get(1)?.toInt() ?: 0

    /** Several values in one tag: "Queen; David Bowie". */
    fun split(value: String): List<String> =
        value.split(';', '\u0000').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    fun describe(path: String, tags: Map<String, String>): SongDetails {
        fun tag(vararg names: String) = names.firstNotNullOfOrNull { n -> tags[n]?.trim()?.takeIf { it.isNotEmpty() && !junk.matches(it) } }.orEmpty()
        val dirs = path.split('/').dropLast(1)
        val stem = path.substringAfterLast('/').substringBeforeLast('.')

        var title = tag("title")
        var artist = tag("artist", "performer", "author")
        var trackNo = number(tags["track"] ?: tags["tracknumber"])
        var discNo = number(tags["disc"] ?: tags["discnumber"])
        var named = ""
        if (title.isEmpty()) {
            // "01 - Artist - Title", "1-05 Title" or just "Title".
            var name = if (' ' in stem) stem else stem.replace('_', ' ')
            numbered.find(name)?.let { m ->
                if (trackNo == 0) trackNo = m.groupValues[2].toInt()
                if (discNo == 0) discNo = m.groupValues[1].toIntOrNull() ?: 0
                name = m.groupValues[3]
            }
            if (" - " in name) {
                named = name.substringBefore(" - ").trim()
                if (artist.isEmpty()) artist = named
                name = name.substringAfter(" - ").trim()
            }
            title = name.trim().ifEmpty { stem }
        }
        if (discNo == 0) discNo = dirs.lastOrNull()?.let(::discOf) ?: 0

        // Untagged files in Artist/Album folders.
        val albumDirs = dirs.dropLastWhile { discOf(it) > 0 }
        val inAlbumDir = tag("album").isEmpty() && tag("title").isEmpty() && albumDirs.size >= 2 &&
            // A file named after another artist than its folder is in a folder of all sorts.
            (named.isEmpty() || Library.fold(named) == Library.fold(albumDirs[albumDirs.size - 2]))
        val album = tag("album").ifEmpty { if (inAlbumDir) albumDirs.last() else "" }
        if (artist.isEmpty() && inAlbumDir) artist = albumDirs[albumDirs.size - 2]

        return SongDetails(
            title = title,
            artist = artist,
            albumArtist = tag("album_artist", "albumartist", "album artist"),
            album = album,
            genre = tag("genre"),
            composer = tag("composer"),
            year = year(tag("originaldate", "originalyear").ifEmpty { tag("date", "year", "tyer", "tdrc") }),
            trackNo = trackNo,
            discNo = discNo,
            compilation = tags["compilation"]?.trim() == "1" || tags["tcmp"]?.trim() == "1",
        )
    }
}
