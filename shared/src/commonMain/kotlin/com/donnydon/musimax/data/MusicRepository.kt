package com.donnydon.musimax.data

import com.donnydon.musimax.audio.Text
import com.donnydon.musimax.data.db.FolderEntity
import com.donnydon.musimax.data.db.MusicDatabase
import com.donnydon.musimax.data.db.PlaylistEntity
import com.donnydon.musimax.data.db.StatsEntity
import com.donnydon.musimax.data.db.TrackEntity
import com.donnydon.musimax.data.library.Library
import com.donnydon.musimax.data.library.Lyrics
import com.donnydon.musimax.data.library.M3u
import com.donnydon.musimax.data.library.MusicFiles
import com.donnydon.musimax.data.library.Scanner
import com.donnydon.musimax.data.settings.Settings
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class Playlist(val id: Long, val name: String, val tracks: List<TrackEntity>)

/** The collection as the screens see it, and everything they can change about it. */
class MusicRepository(
    private val db: MusicDatabase,
    private val files: MusicFiles,
    val scanner: Scanner,
    settings: Settings,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val now: () -> Long,
) {
    /** Null until it has been read from the database. */
    val library: StateFlow<Library?> = combine(
        db.tracks().observe(), settings.state.filter { it.loaded }.map { it.minSeconds }.distinctUntilChanged(),
    ) { tracks, min -> tracks.filter { it.durationMs >= min * 1000L } }
        // While a scan adds songs quickly, only the latest state is worth arranging.
        .conflate().map { Library(it) }
        .stateIn(scope, SharingStarted.Eagerly, null)

    val stats: StateFlow<Map<Long, StatsEntity>> = db.stats().observe().map { all -> all.associateBy { it.trackId } }
        .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    val folders: StateFlow<List<FolderEntity>?> = db.folders().observe().stateIn(scope, SharingStarted.Eagerly, null)

    val playlists: StateFlow<List<Playlist>> = combine(
        db.playlists().observe(), db.playlists().observeItems(), library,
    ) { lists, items, lib ->
        val byList = items.groupBy { it.playlistId }
        lists.map { p -> Playlist(p.id, p.name, byList[p.id].orEmpty().mapNotNull { lib?.byId?.get(it.trackId) }) }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    suspend fun loadedLibrary(): Library = library.filter { it != null }.first()!!

    fun coverPath(track: TrackEntity?): String? = coverPath(track?.cover)
    fun coverPath(cover: String?): String? = cover?.let(files::coverPath)

    fun isFavourite(trackId: Long): Flow<Boolean> = stats.map { (it[trackId]?.favouriteAt ?: 0) > 0 }.distinctUntilChanged()

    // ---- Folders -----------------------------------------------------------------------------

    fun rescan(everything: Boolean = false) = scope.launch { scanner.scan(everything) }

    fun addFolder(uri: String, name: String) = scope.launch {
        db.folders().insert(FolderEntity(uri = uri, name = name))
        scanner.scan()
    }

    fun removeFolder(folder: FolderEntity) = scope.launch { scanner.removeFolder(folder) }

    // ---- Listening ---------------------------------------------------------------------------

    fun toggleFavourite(trackId: Long) = scope.launch {
        db.stats().change(trackId) { it.copy(favouriteAt = if (it.favouriteAt > 0) 0 else now()) }
    }

    fun setFavourite(trackIds: List<Long>, on: Boolean) = scope.launch {
        db.stats().change(trackIds) { it.copy(favouriteAt = if (!on) 0 else if (it.favouriteAt > 0) it.favouriteAt else now()) }
    }

    /** Whether songs may show up under "Recently added". */
    fun setNew(trackIds: List<Long>, on: Boolean) = scope.launch { db.stats().change(trackIds) { it.copy(notNew = !on) } }

    fun countPlay(trackId: Long) = scope.launch {
        db.stats().change(trackId) { it.copy(playCount = it.playCount + 1, lastPlayedAt = now()) }
    }

    fun countSkip(trackId: Long) = scope.launch { db.stats().change(trackId) { it.copy(skipCount = it.skipCount + 1) } }

    suspend fun lyrics(track: TrackEntity): Lyrics? = withContext(io) {
        track.lyricsUri?.let { files.read(it, Scanner.MAX_TEXT) }?.let { Lyrics.parse(Text.decode(it)) }
            ?: if (track.hasLyrics) runCatching { files.probe(track.uri) }.getOrNull()?.let { Lyrics.inTags(it.tags) }?.let(Lyrics::parse) else null
    }

    // ---- Playlists ---------------------------------------------------------------------------

    suspend fun createPlaylist(name: String, trackIds: List<Long> = emptyList()): Long {
        val id = db.playlists().insert(PlaylistEntity(name = name, createdAt = now(), updatedAt = now()))
        if (trackIds.isNotEmpty()) db.playlists().setTracks(id, trackIds, now())
        return id
    }

    fun renamePlaylist(id: Long, name: String) = scope.launch { db.playlists().rename(id, name, now()) }
    fun deletePlaylist(id: Long) = scope.launch { db.playlists().delete(id) }

    fun addToPlaylist(id: Long, trackIds: List<Long>) = scope.launch { change(id) { it + trackIds } }

    /** Moves or removes by place among the songs shown, which leaves out missing ones. */
    fun moveInPlaylist(id: Long, from: Int, to: Int) = scope.launch {
        changeShown(id) { it.toMutableList().apply { add(to, removeAt(from)) } }
    }

    fun removeFromPlaylist(id: Long, place: Int) = scope.launch {
        changeShown(id) { it.toMutableList().apply { removeAt(place) } }
    }

    private suspend fun change(id: Long, block: (List<Long>) -> List<Long>) =
        db.playlists().setTracks(id, block(db.playlists().items(id).map { it.trackId }), now())

    private suspend fun changeShown(id: Long, block: (List<Long>) -> List<Long>) = change(id) { all ->
        val lib = library.value ?: return@change all
        val shown = all.filter { it in lib.byId }
        // Songs that are missing now go to the end rather than being lost.
        block(shown) + all.filter { it !in lib.byId }
    }

    /** Makes a playlist from an M3U file. Returns how many of its songs were found, and out of how many. */
    suspend fun importM3u(name: String, data: ByteArray): Pair<Int, Int> {
        val entries = M3u.parse(Text.decode(data))
        val found = withContext(io) { M3u.match(entries, loadedLibrary().tracks) }
        if (found.isNotEmpty()) createPlaylist(name, found.map { it.id })
        return found.size to entries.size
    }

    fun exportM3u(playlist: Playlist): String = M3u.write(playlist.tracks) { it.path }
}
