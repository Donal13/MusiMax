package com.donnydon.musimax.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface FolderDao {
    @Query("SELECT * FROM folders ORDER BY name COLLATE NOCASE")
    fun observe(): Flow<List<FolderEntity>>

    @Query("SELECT * FROM folders ORDER BY id")
    suspend fun all(): List<FolderEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(folder: FolderEntity): Long

    @Query("DELETE FROM folders WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface TrackDao {
    @Query("SELECT * FROM tracks WHERE missing = 0 AND playable = 1")
    fun observe(): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks")
    suspend fun all(): List<TrackEntity>

    @Query("SELECT * FROM tracks WHERE folderId = :folderId")
    suspend fun inFolder(folderId: Long): List<TrackEntity>

    @Query("SELECT * FROM tracks WHERE id = :id")
    suspend fun get(id: Long): TrackEntity?

    @Insert
    suspend fun insert(tracks: List<TrackEntity>): List<Long>

    @Update
    suspend fun update(tracks: List<TrackEntity>)

    @Query("UPDATE tracks SET engine = :engine WHERE uri = :uri")
    suspend fun setEngine(uri: String, engine: Engine)

    @Query("UPDATE tracks SET missing = 1 WHERE id IN (:ids)")
    suspend fun markMissing(ids: List<Long>)

    @Query("DELETE FROM tracks WHERE id IN (:ids)")
    suspend fun delete(ids: List<Long>)
}

@Dao
interface StatsDao {
    @Query("SELECT * FROM stats")
    fun observe(): Flow<List<StatsEntity>>

    @Query("SELECT * FROM stats")
    suspend fun all(): List<StatsEntity>

    @Query("SELECT * FROM stats WHERE trackId = :trackId")
    suspend fun get(trackId: Long): StatsEntity?

    @Upsert
    suspend fun upsert(stats: List<StatsEntity>)

    @Query("DELETE FROM stats WHERE trackId IN (:trackIds)")
    suspend fun delete(trackIds: List<Long>)

    /** Changes one song's row, creating it if there is none. */
    @Transaction
    suspend fun change(trackId: Long, block: (StatsEntity) -> StatsEntity) {
        upsert(listOf(block(get(trackId) ?: StatsEntity(trackId))))
    }

    @Transaction
    suspend fun change(trackIds: List<Long>, block: (StatsEntity) -> StatsEntity) {
        val now = all().associateBy { it.trackId }
        upsert(trackIds.map { block(now[it] ?: StatsEntity(it)) })
    }
}

@Dao
interface PlaylistDao {
    @Query("SELECT * FROM playlists ORDER BY name COLLATE NOCASE")
    fun observe(): Flow<List<PlaylistEntity>>

    @Query("SELECT * FROM playlist_items ORDER BY playlistId, position")
    fun observeItems(): Flow<List<PlaylistItemEntity>>

    @Query("SELECT * FROM playlists ORDER BY name COLLATE NOCASE")
    suspend fun all(): List<PlaylistEntity>

    @Query("SELECT * FROM playlist_items WHERE playlistId = :id ORDER BY position")
    suspend fun items(id: Long): List<PlaylistItemEntity>

    @Insert
    suspend fun insert(playlist: PlaylistEntity): Long

    @Query("UPDATE playlists SET name = :name, updatedAt = :now WHERE id = :id")
    suspend fun rename(id: Long, name: String, now: Long)

    @Query("UPDATE playlists SET updatedAt = :now WHERE id = :id")
    suspend fun touch(id: Long, now: Long)

    @Query("DELETE FROM playlists WHERE id = :id")
    suspend fun deletePlaylist(id: Long)

    @Query("DELETE FROM playlist_items WHERE playlistId = :id")
    suspend fun clear(id: Long)

    @Query("DELETE FROM playlist_items WHERE trackId IN (:trackIds)")
    suspend fun deleteTracks(trackIds: List<Long>)

    @Insert
    suspend fun insertItems(items: List<PlaylistItemEntity>)

    /** Stores the playlist's songs in this order, replacing what was there. */
    @Transaction
    suspend fun setTracks(id: Long, trackIds: List<Long>, now: Long) {
        clear(id)
        insertItems(trackIds.mapIndexed { i, t -> PlaylistItemEntity(playlistId = id, trackId = t, position = i) })
        touch(id, now)
    }

    @Transaction
    suspend fun delete(id: Long) {
        clear(id)
        deletePlaylist(id)
    }
}

@Dao
interface QueueDao {
    @Query("SELECT * FROM queue ORDER BY position")
    suspend fun all(): List<QueueEntity>

    @Query("DELETE FROM queue")
    suspend fun clear()

    @Insert
    suspend fun insert(items: List<QueueEntity>)

    @Transaction
    suspend fun replace(items: List<QueueEntity>) {
        clear()
        insert(items)
    }
}
