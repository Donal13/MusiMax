package com.donnydon.musimax.playback

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorsFactory
import com.donnydon.musimax.BuildConfig
import com.donnydon.musimax.audio.FfmpegDataSource
import com.donnydon.musimax.data.db.Engine
import com.donnydon.musimax.data.db.TrackEntity
import java.io.File

/** Names for what other apps can browse and play. A song is named with the list it was found in. */
object MediaIds {
    const val ROOT = "root"
    const val SHUFFLE_ALL = "shuffle"
    const val PLAYLISTS = "playlists"
    const val ALBUMS = "albums"
    const val ARTISTS = "artists"
    const val SONGS = "songs"
    private const val SONG = "|song:"

    fun song(parent: String, id: Long) = "$parent$SONG$id"
    fun songId(mediaId: String): Long? = mediaId.substringAfterLast(SONG, "").toLongOrNull()
    fun parentOf(mediaId: String): String = mediaId.substringBeforeLast(SONG)
}

@UnstableApi
object MediaItems {
    lateinit var appContext: Context
    lateinit var coverPath: (String) -> String

    private fun metadata(t: TrackEntity) = MediaMetadata.Builder()
        .setTitle(t.title)
        .setArtist(t.artist.ifEmpty { t.albumArtist })
        .setAlbumTitle(t.album.ifEmpty { null })
        .setAlbumArtist(t.albumArtist.ifEmpty { null })
        .setGenre(t.genre.ifEmpty { null })
        .setTrackNumber(t.trackNo.takeIf { it > 0 })
        .setDiscNumber(t.discNo.takeIf { it > 0 })
        .setReleaseYear(t.year.takeIf { it > 0 })
        .setDurationMs(t.durationMs)
        .setArtworkUri(coverUri(t.cover))
        .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
        .setIsPlayable(true)
        .setIsBrowsable(false)
        .build()

    /** A song in the queue, for the player. */
    fun queued(entry: QueueEntry): MediaItem {
        val t = entry.track
        // Songs from a cue sheet always go through FFmpeg, which can cut them out exactly.
        val ffmpeg = t.engine == Engine.FFMPEG || t.cueIndex > 0
        return MediaItem.Builder()
            .setMediaId(MediaIds.song("queue", t.id))
            .setUri(if (ffmpeg) FfmpegDataSource.wrap(t) else Uri.parse(t.uri))
            .setTag(entry)
            .setMediaMetadata(metadata(t))
            .build()
    }

    /** A song in a list, for a car. */
    fun listed(parent: String, t: TrackEntity): MediaItem =
        MediaItem.Builder().setMediaId(MediaIds.song(parent, t.id)).setMediaMetadata(metadata(t)).build()

    fun folder(id: String, title: String, subtitle: String? = null, cover: String? = null, type: Int = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED, playable: Boolean = false): MediaItem =
        MediaItem.Builder().setMediaId(id).setMediaMetadata(
            MediaMetadata.Builder().setTitle(title).setSubtitle(subtitle).setArtist(subtitle).setArtworkUri(coverUri(cover))
                .setMediaType(type).setIsPlayable(playable).setIsBrowsable(!playable).build()
        ).build()

    fun coverUri(cover: String?): Uri? = cover?.let {
        FileProvider.getUriForFile(appContext, "${BuildConfig.APPLICATION_ID}.covers", File(coverPath(it)))
    }
}

/** Picks the decoder for each song, and the way to seek in it. */
@UnstableApi
class MusicSourceFactory(private val context: Context) : MediaSource.Factory {
    private val files = DefaultDataSource.Factory(context)

    private val standard = ProgressiveMediaSource.Factory(files, DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true))

    /** MP3s with a variable bitrate. Media3 asks for the extractor on its loading thread. */
    private val indexed = ProgressiveMediaSource.Factory(files, object : ExtractorsFactory {
        override fun createExtractors(): Array<Extractor> = DefaultExtractorsFactory().createExtractors()

        override fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> =
            Mp3Index.of(context, uri)?.let { arrayOf(IndexedMp3Extractor(it)) } ?: createExtractors()
    })

    private val ffmpeg = ProgressiveMediaSource.Factory(FfmpegDataSource.Factory(context), ExtractorsFactory { arrayOf(MeasuringWavExtractor()) })

    override fun createMediaSource(mediaItem: MediaItem): MediaSource {
        val config = mediaItem.localConfiguration
        val track = (config?.tag as? QueueEntry)?.track
        val factory = when {
            FfmpegDataSource.isWrapped(config?.uri) -> ffmpeg
            track != null && track.codec == "mp3" && track.vbr -> indexed
            else -> standard
        }
        return factory.createMediaSource(mediaItem)
    }

    override fun getSupportedTypes(): IntArray = intArrayOf(C.CONTENT_TYPE_OTHER)

    // Local files need neither DRM nor retry rules.
    override fun setDrmSessionManagerProvider(provider: DrmSessionManagerProvider): MediaSource.Factory = this
    override fun setLoadErrorHandlingPolicy(policy: LoadErrorHandlingPolicy): MediaSource.Factory = this
}
