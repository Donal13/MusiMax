package com.donnydon.musimax.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** Which decoder plays a file. */
enum class Engine {
    /** The platform's own decoders. */
    NATIVE,

    /** The bundled FFmpeg. */
    FFMPEG,
}

/** A folder the listener added. [uri] is a document tree on Android and a path on desktop. */
@Entity(tableName = "folders", indices = [Index("uri", unique = true)])
data class FolderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uri: String,
    val name: String,
)

/**
 * One song: usually a whole file, or part of one when a cue sheet divides it. Everything here
 * comes from the file. What the listener adds lives in [StatsEntity], so a rescan can't touch it.
 */
@Entity(
    tableName = "tracks",
    indices = [Index("uri", "cueIndex", unique = true), Index("folderId"), Index("fingerprint")],
)
data class TrackEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uri: String,
    /** 0 for a whole file, otherwise the track's number in the cue sheet. */
    val cueIndex: Int = 0,
    val folderId: Long,
    /** Path below the added folder, with forward slashes. */
    val path: String,
    val size: Long,
    val modified: Long,
    /** Recognises the same file after it was moved or renamed. */
    val fingerprint: String,

    val title: String,
    val artist: String = "",
    val albumArtist: String = "",
    val album: String = "",
    val genre: String = "",
    val composer: String = "",
    val year: Int = 0,
    val trackNo: Int = 0,
    val discNo: Int = 0,
    val compilation: Boolean = false,

    val durationMs: Long,
    /** Where the song starts and ends in its file. An [endMs] of 0 means the end of the file. */
    val startMs: Long = 0,
    val endMs: Long = 0,

    val codec: String = "",
    val bitrate: Int = 0,
    val vbr: Boolean = false,
    val sampleRate: Int = 0,
    val bitDepth: Int = 0,
    val channels: Int = 0,
    val engine: Engine = Engine.NATIVE,

    /** ReplayGain in dB and as a linear peak, or null when the file has none. */
    val trackGain: Float? = null,
    val trackPeak: Float? = null,
    val albumGain: Float? = null,
    val albumPeak: Float? = null,

    /** File name in the covers folder. Songs with the same picture share one file. */
    val cover: String? = null,
    /** Whether there are words in the file's tags or in a file next to it. */
    val hasLyrics: Boolean = false,
    /** The .lrc or .txt file with the words, if there is one. */
    val lyricsUri: String? = null,
    /** False for files no decoder can read. They are remembered so each scan needn't try again. */
    val playable: Boolean = true,
    val addedAt: Long,
    /** The file is gone, or its card is out. Kept so playlists and counts survive. */
    val missing: Boolean = false,
)

/** What the listener has done with a song. */
@Entity(tableName = "stats")
data class StatsEntity(
    @PrimaryKey val trackId: Long,
    /** When it was marked as a favourite, or 0. */
    val favouriteAt: Long = 0,
    val playCount: Int = 0,
    val skipCount: Int = 0,
    val lastPlayedAt: Long = 0,
    /** Taken off "Recently added". */
    @ColumnInfo(defaultValue = "0") val notNew: Boolean = false,
)

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(tableName = "playlist_items", indices = [Index("playlistId", "position"), Index("trackId")])
data class PlaylistItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val playlistId: Long,
    val trackId: Long,
    val position: Int,
)

/** The play queue, saved so it is still there after a restart. */
@Entity(tableName = "queue")
data class QueueEntity(
    @PrimaryKey val position: Int,
    val trackId: Long,
    /** Place in the shuffled order. */
    val shufflePosition: Int,
)
