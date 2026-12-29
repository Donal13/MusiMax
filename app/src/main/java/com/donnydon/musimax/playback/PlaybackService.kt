package com.donnydon.musimax.playback

import android.content.Intent
import android.os.Bundle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.donnydon.musimax.MusiMaxApp
import com.donnydon.musimax.R
import com.donnydon.musimax.audio.ReplayGain
import com.donnydon.musimax.data.db.TrackEntity
import com.donnydon.musimax.data.library.Library
import com.donnydon.musimax.data.library.SmartList
import com.donnydon.musimax.ui.MainActivity
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Plays in the background. Its media session drives the notification, the lock screen, headset
 * buttons, the widget and Android Auto. The screens run in the same process and use the
 * [QueuePlayer] directly.
 */
@UnstableApi
class PlaybackService : MediaLibraryService() {
    private val c get() = (application as MusiMaxApp).container
    private val scope = MainScope()
    private lateinit var player: QueuePlayer
    private var session: MediaLibrarySession? = null

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun onCreate() {
        super.onCreate()
        val renderers = SoundRenderersFactory(this, c.sound) { t ->
            val s = c.settings.state.value
            ReplayGain.factor(t, s.gainMode, s.gainPreampDb, s.gainUntaggedDb)
        }
        val exo = ExoPlayer.Builder(this, renderers)
            .setMediaSourceFactory(MusicSourceFactory(this))
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        player = QueuePlayer(exo, c, scope)
        c.player.live = player
        session = MediaLibrarySession.Builder(this, exo, Callback())
            .setSessionActivity(MainActivity.playerIntent(this))
            .build()
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this).build().apply { setSmallIcon(R.drawable.ic_stat_musimax) }
        )
        scope.launch { c.settings.state.map { it.sound }.distinctUntilChanged().collect { c.sound.settings = it } }
        scope.launch {
            val favourite = c.playerState.map { it.track?.id }.distinctUntilChanged()
                .flatMapLatest { id -> if (id == null) flowOf(false) else c.music.isFavourite(id) }
            combine(favourite, c.playerState.map { it.shuffle }.distinctUntilChanged()) { f, s -> f to s }
                .collect { (f, s) -> session?.setMediaButtonPreferences(buttons(f, s)) }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    override fun onDestroy() {
        player.release()
        c.player.live = null
        session?.release()
        session = null
        player.exo.release()
        scope.cancel()
        super.onDestroy()
    }

    private fun buttons(favourite: Boolean, shuffle: Boolean) = listOf(
        CommandButton.Builder(if (favourite) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED)
            .setSessionCommand(FAVOURITE)
            .setDisplayName(getString(if (favourite) R.string.remove_favourite else R.string.add_favourite))
            .setSlots(CommandButton.SLOT_OVERFLOW)
            .build(),
        CommandButton.Builder(if (shuffle) CommandButton.ICON_SHUFFLE_ON else CommandButton.ICON_SHUFFLE_OFF)
            .setSessionCommand(SHUFFLE)
            .setDisplayName(getString(if (shuffle) R.string.shuffle_off else R.string.shuffle_on))
            .setSlots(CommandButton.SLOT_OVERFLOW)
            .build(),
    )

    private fun <T> future(block: suspend () -> T): ListenableFuture<T> {
        val result = SettableFuture.create<T>()
        scope.launch {
            try {
                result.set(block())
            } catch (e: CancellationException) {
                result.cancel(false)
                throw e
            } catch (e: Exception) {
                result.setException(e)
            }
        }
        return result
    }

    private inner class Callback : MediaLibrarySession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult =
            MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(
                    MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon().add(FAVOURITE).add(SHUFFLE).build()
                )
                .build()

        override fun onCustomCommand(
            session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: Bundle,
        ): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                FAVOURITE.customAction -> c.playerState.value.track?.let { c.music.toggleFavourite(it.id) }
                SHUFFLE.customAction -> player.setShuffle(!c.playerState.value.shuffle)
                else -> return super.onCustomCommand(session, controller, customCommand, args)
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        // ---- Playing what others ask for -----------------------------------------------------

        override fun onAddMediaItems(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: List<MediaItem>,
        ): ListenableFuture<List<MediaItem>> = future {
            val lib = c.music.loadedLibrary()
            queued(mediaItems.mapNotNull { item -> MediaIds.songId(item.mediaId)?.let { lib.byId[it] } })
        }

        override fun onSetMediaItems(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: List<MediaItem>, startIndex: Int, startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = future {
            val lib = c.music.loadedLibrary()
            val one = mediaItems.singleOrNull()
            val query = one?.requestMetadata?.searchQuery
            val song = one?.let { MediaIds.songId(it.mediaId) }
            val (tracks, start) = when {
                query != null -> spoken(lib, query) to 0
                one?.mediaId == MediaIds.SHUFFLE_ALL -> lib.tracks.shuffled() to 0
                // A song picked from a list brings the rest of the list along.
                song != null -> children(lib, MediaIds.parentOf(one.mediaId)).let { all ->
                    val at = all.indexOfFirst { it.id == song }
                    if (at >= 0) all to at else listOfNotNull(lib.byId[song]) to 0
                }
                else -> mediaItems.mapNotNull { item -> MediaIds.songId(item.mediaId)?.let { lib.byId[it] } } to startIndex.coerceAtLeast(0)
            }
            require(tracks.isNotEmpty()) { "Nothing found to play" }
            MediaSession.MediaItemsWithStartPosition(queued(tracks), start.coerceIn(tracks.indices), startPositionMs)
        }

        override fun onPlaybackResumption(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo, isForPlayback: Boolean,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = future {
            player.restored.await()
            val exo = player.exo
            if (exo.mediaItemCount == 0) {
                MediaSession.MediaItemsWithStartPosition(queued(c.music.loadedLibrary().tracks.shuffled()), 0, 0)
            } else {
                MediaSession.MediaItemsWithStartPosition(
                    List(exo.mediaItemCount) { exo.getMediaItemAt(it) }, exo.currentMediaItemIndex, exo.currentPosition,
                )
            }
        }

        private fun queued(tracks: List<TrackEntity>) = tracks.map { MediaItems.queued(player.newEntry(it)) }

        /** "Play Queen": an artist or album with that name, else the songs that match. */
        private fun spoken(lib: Library, query: String): List<TrackEntity> {
            if (query.isBlank()) return lib.tracks.shuffled()
            val name = Library.fold(query)
            val found = lib.search(query)
            return found.artists.firstOrNull { Library.fold(it.name) == name }?.tracks?.shuffled()
                ?: found.albums.firstOrNull { Library.fold(it.title) == name }?.tracks
                ?: c.music.playlists.value.firstOrNull { Library.fold(it.name) == name }?.tracks
                ?: found.tracks
        }

        // ---- Android Auto and other browsers -------------------------------------------------

        override fun onGetLibraryRoot(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> =
            Futures.immediateFuture(LibraryResult.ofItem(MediaItems.folder(MediaIds.ROOT, getString(R.string.app_name)), params))

        override fun onGetItem(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> = future {
            val lib = c.music.loadedLibrary()
            val item = MediaIds.songId(mediaId)?.let { lib.byId[it] }?.let { MediaItems.listed(MediaIds.parentOf(mediaId), it) }
                ?: folders(lib, MediaIds.ROOT).firstOrNull { it.mediaId == mediaId }
            if (item != null) LibraryResult.ofItem(item, null) else LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE)
        }

        override fun onGetChildren(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String, page: Int, pageSize: Int, params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = future {
            val lib = c.music.loadedLibrary()
            val items = folders(lib, parentId).ifEmpty { children(lib, parentId).map { MediaItems.listed(parentId, it) } }
            LibraryResult.ofItemList(present(browser, items, page, pageSize), params)
        }

        private fun folders(lib: Library, parent: String): List<MediaItem> = when {
            parent == MediaIds.ROOT -> listOf(
                MediaItems.folder(MediaIds.SHUFFLE_ALL, getString(R.string.shuffle_all), type = MediaMetadata.MEDIA_TYPE_PLAYLIST, playable = true),
                MediaItems.folder(MediaIds.PLAYLISTS, getString(R.string.playlists), type = MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS),
                MediaItems.folder(MediaIds.ALBUMS, getString(R.string.albums), type = MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS),
                MediaItems.folder(MediaIds.ARTISTS, getString(R.string.artists), type = MediaMetadata.MEDIA_TYPE_FOLDER_ARTISTS),
            )
            parent == MediaIds.PLAYLISTS -> SmartList.entries.map {
                MediaItems.folder("smart:${it.name}", it.title, type = MediaMetadata.MEDIA_TYPE_PLAYLIST)
            } + c.music.playlists.value.map {
                MediaItems.folder("playlist:${it.id}", it.name, cover = it.tracks.firstNotNullOfOrNull { t -> t.cover }, type = MediaMetadata.MEDIA_TYPE_PLAYLIST)
            }
            parent == MediaIds.ALBUMS -> lib.albums.map { MediaItems.folder("album:${it.key}", it.title, it.artist, it.cover, MediaMetadata.MEDIA_TYPE_ALBUM) }
            parent == MediaIds.ARTISTS -> lib.artists.map { MediaItems.folder("artist:${it.name}", it.name, cover = it.cover, type = MediaMetadata.MEDIA_TYPE_ARTIST) }
            else -> emptyList()
        }

        private fun children(lib: Library, parent: String): List<TrackEntity> {
            val name = parent.substringAfter(':', "")
            return when (parent.substringBefore(':')) {
                "smart" -> SmartList.entries.firstOrNull { it.name == name }?.tracks(lib, c.music.stats.value)
                "playlist" -> c.music.playlists.value.firstOrNull { it.id.toString() == name }?.tracks
                "album" -> lib.albumByKey[name]?.tracks
                "artist" -> lib.artist(name)?.tracks
                "search" -> lib.search(name).tracks
                "queue" -> c.playerState.value.queue.map { it.track }
                else -> null
            }.orEmpty()
        }

        override fun onSearch(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, params: LibraryParams?,
        ): ListenableFuture<LibraryResult<Void>> = future {
            session.notifySearchResultChanged(browser, query, c.music.loadedLibrary().search(query).tracks.size, params)
            LibraryResult.ofVoid(params)
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, page: Int, pageSize: Int, params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = future {
            val found = c.music.loadedLibrary().search(query).tracks.map { MediaItems.listed("search:$query", it) }
            LibraryResult.ofItemList(present(browser, found, page, pageSize), params)
        }

        /** One page. Covers are private to the app, so a browser is given access to those it is shown. */
        private fun present(browser: MediaSession.ControllerInfo, items: List<MediaItem>, page: Int, size: Int): List<MediaItem> {
            val from = (page.toLong() * size).coerceAtMost(items.size.toLong()).toInt()
            return items.subList(from, (from.toLong() + size).coerceAtMost(items.size.toLong()).toInt()).onEach { item ->
                item.mediaMetadata.artworkUri?.let { uri ->
                    runCatching { grantUriPermission(browser.packageName, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                }
            }
        }
    }

    companion object {
        val FAVOURITE = SessionCommand("musimax.FAVOURITE", Bundle.EMPTY)
        val SHUFFLE = SessionCommand("musimax.SHUFFLE", Bundle.EMPTY)
    }
}
