package com.donnydon.musimax.playback

import android.content.ComponentName
import android.content.Context
import androidx.core.content.ContextCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.donnydon.musimax.data.db.TrackEntity
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * The screens' hold on the playback service. The connection keeps the service alive while a
 * screen is visible; commands go straight to the player, which lives in the same process.
 */
@UnstableApi
class AndroidMusicPlayer(
    private val context: Context,
    private val scope: CoroutineScope,
    override val state: StateFlow<PlayerState>,
) : MusicPlayer {
    /** The live player while the service runs. Main thread only. */
    var live: QueuePlayer? = null

    private var future: ListenableFuture<MediaController>? = null

    fun connect() {
        if (future != null) return
        future = controller(context)
    }

    fun release() {
        future?.let { MediaController.releaseFuture(it) }
        future = null
    }

    private fun run(block: (QueuePlayer) -> Unit) {
        scope.launch {
            connect()
            val f = future ?: return@launch
            if (runCatching { f.await(context) }.isFailure) {
                if (future === f) future = null
                return@launch
            }
            val p = live ?: return@launch
            p.restored.await()
            block(p)
        }
    }

    override fun positions(): Flow<Long> = flow {
        while (true) {
            emit(live?.takeIf { it.exo.mediaItemCount > 0 }?.position() ?: state.value.positionMs)
            delay(200)
        }
    }

    override fun play(tracks: List<TrackEntity>, startIndex: Int, shuffle: Boolean?) = run { it.play(tracks, startIndex, shuffle) }
    override fun playNext(tracks: List<TrackEntity>) = run { it.playNext(tracks) }
    override fun addToQueue(tracks: List<TrackEntity>) = run { it.addToQueue(tracks) }
    override fun toggle() = run { it.toggle() }
    override fun next() = run { it.next() }
    override fun previous() = run { it.previous() }
    override fun seekTo(positionMs: Long) = run { it.seekTo(positionMs) }
    override fun skipTo(index: Int) = run { it.skipTo(index) }
    override fun move(from: Int, to: Int) = run { it.move(from, to) }
    override fun remove(index: Int) = run { it.remove(index) }
    override fun clear() = run { it.clear() }
    override fun setShuffle(on: Boolean) = run { it.setShuffle(on) }
    override fun setRepeat(mode: RepeatMode) = run { it.setRepeat(mode) }
    override fun startSleepTimer(minutes: Int) = run { it.startSleepTimer(minutes) }
    override fun sleepAfterSong() = run { it.sleepAfterSong() }
    override fun cancelSleepTimer() = run { it.cancelSleepTimer() }

    companion object {
        fun controller(context: Context): ListenableFuture<MediaController> =
            MediaController.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java))).buildAsync()
    }
}

/** Awaits a Guava future without blocking. */
suspend fun <T> ListenableFuture<T>.await(context: Context): T = suspendCancellableCoroutine { cont ->
    addListener({
        try {
            cont.resume(get())
        } catch (e: Exception) {
            cont.resumeWithException(e.cause ?: e)
        }
    }, ContextCompat.getMainExecutor(context))
}
