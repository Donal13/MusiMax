package com.donnydon.musimax.playback

import android.os.SystemClock
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ShuffleOrder
import com.donnydon.musimax.AppContainer
import com.donnydon.musimax.data.db.Engine
import com.donnydon.musimax.data.db.QueueEntity
import com.donnydon.musimax.data.db.TrackEntity
import com.donnydon.musimax.data.settings.ResumePoint
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.random.Random

/**
 * The queue on top of ExoPlayer. ExoPlayer's playlist holds the songs in the order they were
 * added, and its shuffle order says how they play; everything public here counts in playing
 * order. Lives in the playback service, on the main thread.
 */
@UnstableApi
class QueuePlayer(val exo: ExoPlayer, private val c: AppContainer, private val scope: CoroutineScope) : Player.Listener {
    private val state = c.playerState
    private var nextUid = 1L
    private var ticker: Job? = null
    private var saveJob: Job? = null
    private var queueChanged = false
    private var failures = 0

    // Listening to the current song, for the play counts.
    private var countedUid = -1L
    private var listenedMs = 0L
    private var counted = false

    /** Done once the queue of last time is back. */
    val restored = CompletableDeferred<Unit>()

    init {
        exo.addListener(this)
        scope.launch {
            try {
                restore()
            } finally {
                restored.complete(Unit)
            }
        }
    }

    private suspend fun restore() {
        val rows = c.db.queue().all()
        val point = c.settings.resumePoint()
        val lib = c.music.loadedLibrary()
        // Something may already have been asked to play.
        if (exo.mediaItemCount > 0) return
        val kept = rows.filter { it.trackId in lib.byId }
        if (kept.isEmpty()) return
        val current = kept.indexOfFirst { it.position == point.index }
        exo.setMediaItems(
            kept.map { MediaItems.queued(newEntry(lib.byId.getValue(it.trackId))) },
            current.coerceAtLeast(0), if (current >= 0) point.positionMs else 0,
        )
        if (point.shuffle) {
            // Places in shuffled order, closed up where songs have gone.
            setOrder(kept.indices.sortedBy { kept[it].shufflePosition }.toIntArray())
            exo.shuffleModeEnabled = true
        }
        exo.repeatMode = point.repeat.toExo()
        exo.prepare()
    }

    fun release() {
        saveNow()
        ticker?.cancel()
        exo.removeListener(this)
        state.value = state.value.copy(isPlaying = false, positionMs = exo.currentPosition, sleep = SleepState.Off)
    }

    fun newEntry(t: TrackEntity) = QueueEntry(nextUid++, t)
    private fun entryAt(place: Int) = exo.getMediaItemAt(place).localConfiguration?.tag as QueueEntry

    // ---- Order -------------------------------------------------------------------------------

    /** Places in ExoPlayer's playlist, in playing order. */
    private fun order(): IntArray {
        val n = exo.mediaItemCount
        if (!exo.shuffleModeEnabled) return IntArray(n) { it }
        val shuffle = exo.shuffleOrder
        val out = IntArray(n)
        var at = shuffle.firstIndex
        for (i in 0 until n) {
            out[i] = at
            at = shuffle.getNextIndex(at)
        }
        return out
    }

    private fun setOrder(order: IntArray) = exo.setShuffleOrder(ShuffleOrder.DefaultShuffleOrder(order, Random.nextLong()))

    /** True while the order is ours, so the listener below doesn't shuffle again. */
    private var settingOrder = false

    fun setShuffle(on: Boolean) {
        exo.shuffleModeEnabled = on
    }

    // Also called when a car or watch turns shuffle on.
    override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
        if (shuffleModeEnabled && !settingOrder && restored.isCompleted && exo.mediaItemCount > 0) {
            setOrder(QueueOrder.shuffled(exo.mediaItemCount, exo.currentMediaItemIndex))
        }
        queueChanged = true
    }

    // ---- Commands ----------------------------------------------------------------------------

    fun play(tracks: List<TrackEntity>, startIndex: Int, shuffle: Boolean?) {
        if (tracks.isEmpty()) return
        val shuffled = shuffle ?: exo.shuffleModeEnabled
        // A shuffled list starts with a song of its own, unless one was picked.
        val first = if (shuffled && startIndex < 0) Random.nextInt(tracks.size) else startIndex.coerceIn(tracks.indices)
        failures = 0
        exo.setMediaItems(tracks.map { MediaItems.queued(newEntry(it)) }, first, 0)
        settingOrder = true
        if (shuffled) setOrder(QueueOrder.shuffled(tracks.size, first))
        exo.shuffleModeEnabled = shuffled
        settingOrder = false
        exo.prepare()
        exo.play()
    }

    fun playNext(tracks: List<TrackEntity>) {
        if (exo.mediaItemCount == 0) return play(tracks, 0, false)
        val before = order()
        val current = exo.currentMediaItemIndex
        exo.addMediaItems(current + 1, tracks.map { MediaItems.queued(newEntry(it)) })
        if (exo.shuffleModeEnabled) setOrder(QueueOrder.insertedAfter(before, current, current + 1, tracks.size))
    }

    fun addToQueue(tracks: List<TrackEntity>) {
        if (exo.mediaItemCount == 0) return play(tracks, 0, false)
        val before = order()
        exo.addMediaItems(tracks.map { MediaItems.queued(newEntry(it)) })
        if (exo.shuffleModeEnabled) setOrder(before + (before.size until before.size + tracks.size).toList())
    }

    fun skipTo(index: Int) {
        val place = order().getOrNull(index) ?: return
        noteSkip()
        exo.seekTo(place, 0)
        resume()
    }

    fun move(from: Int, to: Int) {
        val order = order()
        if (from !in order.indices || to !in order.indices || from == to) return
        if (exo.shuffleModeEnabled) setOrder(QueueOrder.moved(order, from, to)) else exo.moveMediaItem(from, to)
        queueChanged = true
        publish()
    }

    fun remove(index: Int) {
        order().getOrNull(index)?.let { exo.removeMediaItem(it) }
    }

    fun clear() {
        exo.stop()
        exo.clearMediaItems()
    }

    fun toggle() {
        if (exo.playWhenReady && exo.playbackState != Player.STATE_IDLE && exo.playbackState != Player.STATE_ENDED) exo.pause() else resume()
    }

    fun resume() {
        failures = 0
        if (exo.mediaItemCount == 0) {
            // Pressing play with nothing queued plays everything.
            scope.launch { play(c.music.loadedLibrary().tracks, -1, true) }
            return
        }
        if (exo.playbackState == Player.STATE_IDLE) exo.prepare()
        if (exo.playbackState == Player.STATE_ENDED) order().firstOrNull()?.let { exo.seekTo(it, 0) }
        exo.play()
    }

    fun next() {
        noteSkip()
        if (exo.hasNextMediaItem()) exo.seekToNextMediaItem() else if (exo.repeatMode == Player.REPEAT_MODE_OFF) exo.pause()
    }

    fun previous() = exo.seekToPrevious()
    fun seekTo(positionMs: Long) = exo.seekTo(positionMs)

    fun setRepeat(mode: RepeatMode) {
        exo.repeatMode = mode.toExo()
    }

    // ---- Sleep timer -------------------------------------------------------------------------

    fun startSleepTimer(minutes: Int) = setSleep(SleepState.Countdown(minutes * 60_000L))
    fun sleepAfterSong() = setSleep(SleepState.EndOfSong)
    fun cancelSleepTimer() = setSleep(SleepState.Off)

    private fun setSleep(s: SleepState) {
        exo.volume = 1f
        exo.pauseAtEndOfMediaItems = s == SleepState.EndOfSong
        state.value = state.value.copy(sleep = s)
    }

    private fun countDown(passedMs: Long) {
        val s = state.value.sleep as? SleepState.Countdown ?: return
        val left = s.remainingMs - passedMs
        when {
            left > 0 -> {
                state.value = state.value.copy(sleep = SleepState.Countdown(left))
                if (!c.settings.state.value.sleepFinishSong) exo.volume = (left / FADE_MS.toFloat()).coerceIn(0.03f, 1f)
            }
            c.settings.state.value.sleepFinishSong -> sleepAfterSong()
            else -> {
                exo.pause()
                cancelSleepTimer()
            }
        }
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) cancelSleepTimer()
    }

    // ---- Events ------------------------------------------------------------------------------

    override fun onEvents(player: Player, events: Player.Events) {
        if (events.contains(Player.EVENT_TIMELINE_CHANGED)) queueChanged = true
        publish()
        if (events.containsAny(
                Player.EVENT_TIMELINE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
                Player.EVENT_REPEAT_MODE_CHANGED, Player.EVENT_POSITION_DISCONTINUITY,
            )
        ) saveSoon()
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        ticker?.cancel()
        if (isPlaying) ticker = scope.launch { tick() } else saveSoon()
    }

    private suspend fun CoroutineScope.tick() {
        var last = SystemClock.elapsedRealtime()
        var ticks = 0
        while (isActive) {
            delay(TICK_MS)
            val now = SystemClock.elapsedRealtime()
            countListening(now - last)
            countDown(now - last)
            last = now
            if (++ticks % 10 == 0) {
                publish()
                saveSoon()
            }
        }
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        // Playing the same song again counts again.
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) countedUid = -1
    }

    private fun countListening(ms: Long) {
        val entry = state.value.queue.getOrNull(state.value.index) ?: return
        if (entry.uid != countedUid) {
            countedUid = entry.uid
            listenedMs = 0
            counted = false
        }
        failures = 0
        listenedMs += ms
        // A song counts as played after half of it, or four minutes of a long one.
        if (!counted && listenedMs >= minOf(entry.track.durationMs / 2, 240_000)) {
            counted = true
            c.music.countPlay(entry.track.id)
        }
    }

    private fun noteSkip() {
        val entry = state.value.queue.getOrNull(state.value.index) ?: return
        if (entry.uid == countedUid && !counted && listenedMs > 1_000) c.music.countSkip(entry.track.id)
    }

    override fun onPlayerError(error: PlaybackException) {
        val entry = state.value.queue.getOrNull(state.value.index) ?: return
        val place = exo.currentMediaItemIndex
        Log.w(TAG, "Can't play ${entry.track.path}", error)
        val unreachable = error.errorCode == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ||
            error.errorCode == PlaybackException.ERROR_CODE_IO_NO_PERMISSION
        if (entry.track.engine == Engine.NATIVE && entry.track.cueIndex == 0 && !unreachable) {
            // Android gave up on this file; FFmpeg is more forgiving. Remember that it needs it.
            c.scope.launch { c.db.tracks().setEngine(entry.track.uri, Engine.FFMPEG) }
            val order = order()
            val position = exo.currentPosition
            exo.replaceMediaItem(place, MediaItems.queued(entry.copy(track = entry.track.copy(engine = Engine.FFMPEG))))
            if (exo.shuffleModeEnabled) setOrder(order)
            exo.seekTo(place, position)
            exo.prepare()
            return
        }
        state.value = state.value.copy(error = if (unreachable) "“${entry.track.title}” is no longer there" else "Can't play “${entry.track.title}”")
        // Go on with the next song, but not through a whole queue of broken ones.
        if (++failures < MAX_FAILURES && exo.hasNextMediaItem()) {
            exo.seekToNextMediaItem()
            exo.prepare()
        } else {
            exo.pause()
        }
    }

    // ---- State -------------------------------------------------------------------------------

    private fun publish() {
        val old = state.value
        val order = order()
        val queue = if (queueChanged || old.queue.size != order.size) order.map(::entryAt) else old.queue
        queueChanged = false
        val index = if (order.isEmpty()) -1 else order.indexOf(exo.currentMediaItemIndex)
        state.value = old.copy(
            queue = queue,
            index = index,
            isPlaying = exo.playWhenReady && (exo.playbackState == Player.STATE_READY || exo.playbackState == Player.STATE_BUFFERING),
            positionMs = position(),
            shuffle = exo.shuffleModeEnabled,
            repeat = exo.repeatMode.toRepeat(),
            error = if (exo.isPlaying && failures == 0) null else old.error,
        )
    }

    /** Never past the end: the WAV stream of an FFmpeg song can claim to be a little longer. */
    fun position(): Long {
        val length = state.value.track?.durationMs ?: 0
        return exo.currentPosition.coerceAtLeast(0).let { if (length > 0) it.coerceAtMost(length) else it }
    }

    private var savedQueue: List<QueueEntry>? = null
    private var savedShuffle = false

    private fun saveSoon() {
        if (!restored.isCompleted || saveJob?.isActive == true) return
        saveJob = scope.launch {
            delay(1_000)
            saveNow()
        }
    }

    private fun saveNow() {
        if (!restored.isCompleted) return
        val s = state.value
        val order = order()
        val point = ResumePoint(exo.currentMediaItemIndex, position(), s.shuffle, s.repeat)
        val rows = if (s.queue !== savedQueue || s.shuffle != savedShuffle) {
            savedQueue = s.queue
            savedShuffle = s.shuffle
            order.mapIndexed { i, place -> QueueEntity(place, entryAt(place).track.id, i) }
        } else {
            null
        }
        c.scope.launch(c.saving) {
            if (rows != null) c.db.queue().replace(rows)
            c.settings.setResumePoint(point)
        }
    }

    companion object {
        private const val TAG = "QueuePlayer"
        private const val TICK_MS = 500L
        private const val FADE_MS = 15_000L
        private const val MAX_FAILURES = 5

        private fun RepeatMode.toExo() = when (this) {
            RepeatMode.OFF -> Player.REPEAT_MODE_OFF
            RepeatMode.ALL -> Player.REPEAT_MODE_ALL
            RepeatMode.ONE -> Player.REPEAT_MODE_ONE
        }

        private fun Int.toRepeat() = when (this) {
            Player.REPEAT_MODE_ALL -> RepeatMode.ALL
            Player.REPEAT_MODE_ONE -> RepeatMode.ONE
            else -> RepeatMode.OFF
        }
    }
}
