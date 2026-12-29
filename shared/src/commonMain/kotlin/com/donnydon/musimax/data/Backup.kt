package com.donnydon.musimax.data

import com.donnydon.musimax.data.db.MusicDatabase
import com.donnydon.musimax.data.db.PlaylistEntity
import com.donnydon.musimax.data.db.StatsEntity
import com.donnydon.musimax.data.db.TrackEntity
import com.donnydon.musimax.data.library.M3u
import com.donnydon.musimax.data.settings.AppSettings
import com.donnydon.musimax.data.settings.Settings
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

/**
 * Playlists, favourites, play counts and settings in one file. Songs are named by fingerprint
 * and path, so it can be restored on another device, once its folders have been scanned.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
private data class BackupFile(
    // What a backup is recognised by, so it has to be in the file although it's always the same.
    @EncodeDefault val musimax: Int = VERSION,
    val settings: AppSettings = AppSettings(),
    val songs: List<Song> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
) {
    @Serializable
    data class Song(
        val id: Long, val path: String, val fingerprint: String,
        val favouriteAt: Long = 0, val playCount: Int = 0, val skipCount: Int = 0, val lastPlayedAt: Long = 0, val notNew: Boolean = false,
    )

    @Serializable
    data class Playlist(val name: String, val createdAt: Long, val songs: List<Long>)

    companion object {
        const val VERSION = 1
    }
}

data class RestoreResult(val playlists: Int, val songs: Int, val notFound: Int) {
    val summary: String
        get() = "Restored ${when (playlists) { 0 -> "favourites and play counts"; 1 -> "1 playlist"; else -> "$playlists playlists" }}" + if (notFound > 0) ". Not in your library: ${if (notFound == 1) "1 song" else "$notFound songs"}" else ""
}

class Backup(private val db: MusicDatabase, private val settings: Settings) {
    suspend fun create(): String {
        val stats = db.stats().all().associateBy { it.trackId }
        val lists = db.playlists().all().map { p -> BackupFile.Playlist(p.name, p.createdAt, db.playlists().items(p.id).map { it.trackId }) }
        val used = stats.keys + lists.flatMap { it.songs }
        val songs = db.tracks().all().filter { it.id in used }.map { t ->
            val s = stats[t.id] ?: StatsEntity(t.id)
            BackupFile.Song(t.id, t.path, t.fingerprint, s.favouriteAt, s.playCount, s.skipCount, s.lastPlayedAt, s.notNew)
        }
        return Settings.json.encodeToString(BackupFile(settings = settings.current(), songs = songs, playlists = lists))
    }

    /** Adds what is in the backup to what is here. Throws if the file isn't a backup. */
    suspend fun restore(text: String): RestoreResult {
        // The first version left out "musimax".
        require(listOf("musimax", "playlists", "fingerprint").any { "\"$it\"" in text }) { "Not a MusiMax backup" }
        val file = Settings.json.decodeFromString<BackupFile>(text)
        require(file.musimax <= BackupFile.VERSION) { "Made by a newer version of MusiMax" }

        val tracks = db.tracks().all().filter { it.playable }
        val byPrint = tracks.groupBy { it.fingerprint }
        val here = HashMap<Long, TrackEntity>()
        for (s in file.songs) {
            val t = byPrint[s.fingerprint]?.let { same -> same.firstOrNull { it.path == s.path } ?: same.first() }
                ?: M3u.match(listOf(s.path), tracks).firstOrNull()
            if (t != null) here[s.id] = t
        }
        val stats = db.stats().all().associateBy { it.trackId }
        db.stats().upsert(
            file.songs.mapNotNull { s ->
                val id = here[s.id]?.id ?: return@mapNotNull null
                val old = stats[id] ?: StatsEntity(id)
                // The larger of the two, so restoring twice does no harm.
                StatsEntity(
                    id, maxOf(old.favouriteAt, s.favouriteAt), maxOf(old.playCount, s.playCount),
                    maxOf(old.skipCount, s.skipCount), maxOf(old.lastPlayedAt, s.lastPlayedAt), old.notNew || s.notNew,
                )
            }.distinctBy { it.trackId }
        )
        val existing = db.playlists().all().associateBy { it.name }
        for (p in file.playlists) {
            val id = existing[p.name]?.id ?: db.playlists().insert(PlaylistEntity(name = p.name, createdAt = p.createdAt, updatedAt = p.createdAt))
            val current = db.playlists().items(id).map { it.trackId }
            val restored = p.songs.mapNotNull { here[it]?.id }
            db.playlists().setTracks(id, restored + current.filter { it !in restored }, p.createdAt)
        }
        // How loud and on which speakers belongs to the computer, not to the listener.
        settings.update { file.settings.copy(volume = it.volume, output = it.output) }
        return RestoreResult(file.playlists.size, here.size, file.songs.size - here.size)
    }
}
