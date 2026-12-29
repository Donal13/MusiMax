package com.donnydon.musimax.data.library

import com.donnydon.musimax.data.db.StatsEntity
import com.donnydon.musimax.data.db.TrackEntity

data class Album(
    /** Stays the same between scans, so it can be used in links. */
    val key: String,
    val title: String,
    val artist: String,
    val year: Int,
    /** In playing order. */
    val tracks: List<TrackEntity>,
) {
    val cover: String? = tracks.firstNotNullOfOrNull { it.cover }
    val durationMs: Long = tracks.sumOf { it.durationMs }
    val addedAt: Long = tracks.maxOf { it.addedAt }
    val discs: Int = tracks.map { it.discNo }.distinct().size
}

data class Artist(val name: String, val albums: List<Album>, val appearsOn: List<Album>, val tracks: List<TrackEntity>) {
    val cover: String? = (albums + appearsOn).firstNotNullOfOrNull { it.cover } ?: tracks.firstNotNullOfOrNull { it.cover }
}

data class Genre(val name: String, val tracks: List<TrackEntity>)

class SearchResults(val tracks: List<TrackEntity>, val albums: List<Album>, val artists: List<Artist>) {
    val isEmpty get() = tracks.isEmpty() && albums.isEmpty() && artists.isEmpty()
}

/** The whole collection, arranged for browsing. Built afresh when the songs change. */
class Library(tracks: List<TrackEntity>) {
    val tracks: List<TrackEntity> = tracks.sortedWith(compareBy({ sortKey(it.title) }, { it.artist }, { it.id }))
    val byId: Map<Long, TrackEntity> = tracks.associateBy { it.id }
    val albums: List<Album> = groupAlbums(tracks)
    val albumByKey: Map<String, Album> = albums.associateBy { it.key }
    val artists: List<Artist>
    val artistByName: Map<String, Artist>
    val genres: List<Genre>
    private val albumOfTrack: Map<Long, Album> =
        HashMap<Long, Album>().apply { albums.forEach { a -> a.tracks.forEach { put(it.id, a) } } }

    init {
        class Found(val name: String) {
            val own = ArrayList<Album>()
            val on = LinkedHashSet<Album>()
            val songs = ArrayList<TrackEntity>()
        }
        val found = LinkedHashMap<String, Found>()
        fun at(name: String) = found.getOrPut(name.lowercase()) { Found(name) }
        for (album in albums) {
            if (album.artist != VARIOUS) MusicTags.split(album.artist).forEach { at(it).own += album }
        }
        for (t in this.tracks) {
            for (name in MusicTags.split(t.artist.ifEmpty { t.albumArtist })) {
                val f = at(name)
                f.songs += t
                albumOf(t)?.let { if (it !in f.own) f.on += it }
            }
        }
        artists = found.values.map { f ->
            // Album artists without songs of their own still show what is on their albums.
            val songs = f.songs.ifEmpty { f.own.flatMap { it.tracks } }
            Artist(f.name, f.own.sortedWith(compareByDescending<Album> { it.year }.thenBy { sortKey(it.title) }), f.on.toList(), songs)
        }.sortedBy { sortKey(it.name) }
        artistByName = artists.associateBy { it.name.lowercase() }

        val byGenre = LinkedHashMap<String, Pair<String, ArrayList<TrackEntity>>>()
        for (t in this.tracks) for (g in t.genre.split(';', ',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()) {
            byGenre.getOrPut(g.lowercase()) { g to ArrayList() }.second += t
        }
        genres = byGenre.values.map { (name, songs) -> Genre(name, songs) }.sortedBy { sortKey(it.name) }
    }

    fun albumOf(track: TrackEntity): Album? = albumOfTrack[track.id]

    /** The newest first, without what was taken off "Recently added". */
    fun newAlbums(stats: Map<Long, StatsEntity>): List<Album> = albums
        .mapNotNull { a -> a.tracks.filter { stats[it.id]?.notNew != true }.maxOfOrNull { it.addedAt }?.let { a to it } }
        .sortedByDescending { it.second }.map { it.first }

    fun artist(name: String): Artist? = artistByName[name.lowercase()]

    /** Finds what contains every word, with matches at the start of a name first. */
    fun search(query: String): SearchResults {
        val words = fold(query).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return SearchResults(emptyList(), emptyList(), emptyList())
        fun matches(text: String) = words.all { it in text }
        fun rank(name: String): Int {
            val n = fold(name)
            return when {
                n.startsWith(words[0]) && matches(n) -> 0
                words.all { w -> n.startsWith(w) || " $w" in n } -> 1
                matches(n) -> 2
                else -> 3
            }
        }
        return SearchResults(
            tracks.filter { matches(fold("${it.title} ${it.artist} ${it.album} ${it.composer}")) }.sortedBy { rank(it.title) },
            albums.filter { matches(fold("${it.title} ${it.artist}")) }.sortedBy { rank(it.title) },
            artists.filter { matches(fold(it.name)) }.sortedBy { rank(it.name) },
        )
    }

    companion object {
        const val VARIOUS = "Various artists"
        val EMPTY = Library(emptyList())

        private const val ACCENTED = "àáâãäåāăąçćčďèéêëēěęìíîïīñńňòóôõöøōőùúûüūůűýÿžźżšśřťłğ"
        private const val PLAIN = "aaaaaaaaacccdeeeeeeeiiiiinnnoooooooouuuuuuuyyzzzssrtlg"

        /** Lower case and without accents, so "bjork" finds "Björk". */
        fun fold(text: String): String {
            val lower = text.lowercase()
            if (lower.all { it.code < 128 }) return lower
            return buildString(lower.length) {
                for (c in lower) append(ACCENTED.indexOf(c).let { if (it >= 0) PLAIN[it] else c })
            }
        }

        /** For sorting: "The Beatles" goes under B. */
        fun sortKey(name: String): String {
            val n = fold(name).trimStart { !it.isLetterOrDigit() }.ifEmpty { fold(name) }
            for (article in listOf("the ", "a ", "an ")) if (n.startsWith(article) && n.length > article.length) return n.removePrefix(article)
            return n
        }

        /** The folder of an album, looking past "CD 1" and the like. */
        private fun albumDir(t: TrackEntity): String =
            t.path.split('/').dropLast(1).dropLastWhile { MusicTags.discOf(it) > 0 }.joinToString("/")

        private fun groupAlbums(tracks: List<TrackEntity>): List<Album> = tracks.filter { it.album.isNotEmpty() }
            .groupBy { t ->
                val title = t.album.lowercase()
                // Without an album artist, the same title in another folder is another album.
                if (t.albumArtist.isNotEmpty()) "a:${t.albumArtist.lowercase()}|$title" else "d:${t.folderId}:${albumDir(t).lowercase()}|$title"
            }
            .map { (key, songs) ->
                val sorted = songs.sortedWith(
                    compareBy({ it.discNo.coerceAtLeast(1) }, { if (it.trackNo == 0) Int.MAX_VALUE else it.trackNo }, { it.path.lowercase() }, { it.startMs }),
                )
                val first = sorted.first()
                val artist = first.albumArtist.ifEmpty {
                    val names = songs.map { it.artist }.distinctBy { it.lowercase() }
                    // "Queen" and "Queen; David Bowie" is still a Queen album.
                    val shared = names.map { n -> MusicTags.split(n).map { it.lowercase() }.toSet() }.reduce { a, b -> a intersect b }
                    when {
                        names.size == 1 -> names[0]
                        shared.isNotEmpty() && songs.none { it.compilation } -> MusicTags.split(names[0]).first { it.lowercase() in shared }
                        else -> VARIOUS
                    }
                }
                val year = songs.mapNotNull { t -> t.year.takeIf { it > 0 } }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: 0
                Album(key, first.album, artist, year, sorted)
            }
            .sortedWith(compareBy({ sortKey(it.title) }, { it.artist }))
    }
}

/** Playlists that fill themselves. */
enum class SmartList(val title: String) {
    FAVOURITES("Favourites"),
    RECENTLY_ADDED("Recently added"),
    RECENTLY_PLAYED("Recently played"),
    MOST_PLAYED("Most played"),
    NEVER_PLAYED("Never played");

    fun tracks(library: Library, stats: Map<Long, StatsEntity>): List<TrackEntity> {
        fun ranked(limit: Int, by: (StatsEntity) -> Long) = stats.values.filter { by(it) > 0 }
            .sortedWith(compareByDescending(by).thenByDescending { it.lastPlayedAt })
            .asSequence().mapNotNull { library.byId[it.trackId] }.take(limit).toList()
        return when (this) {
            FAVOURITES -> ranked(Int.MAX_VALUE) { it.favouriteAt }
            RECENTLY_PLAYED -> ranked(200) { it.lastPlayedAt }
            MOST_PLAYED -> ranked(200) { it.playCount.toLong() }
            NEVER_PLAYED -> library.tracks.filter { (stats[it.id]?.playCount ?: 0) == 0 }
            RECENTLY_ADDED -> library.tracks.filter { stats[it.id]?.notNew != true }.sortedWith(
                compareByDescending<TrackEntity> { it.addedAt }.thenBy { it.album }.thenBy { it.discNo }.thenBy { it.trackNo },
            ).take(300)
        }
    }
}
