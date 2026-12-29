package com.donnydon.musimax.system

import com.donnydon.musimax.data.MusicRepository
import com.donnydon.musimax.playback.DesktopPlayer
import com.donnydon.musimax.playback.PlayerState
import com.donnydon.musimax.playback.RepeatMode
import com.donnydon.musimax.ui.Format
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import java.util.concurrent.Executors

/** Media keys, headset buttons and the panel with the current song, all of which Windows offers as one. */
class WindowsMedia(private val player: DesktopPlayer, private val music: MusicRepository) {
    // Windows wants to hear everything from one thread.
    private val thread = Executors.newSingleThreadExecutor { Thread(it, "Media keys").apply { isDaemon = true } }.asCoroutineDispatcher()

    fun connect(window: Long, scope: CoroutineScope) {
        WindowsNative.commands = ::command
        scope.launch(thread) {
            if (!WindowsNative.nativeConnect(window)) return@launch
            var shown: Any? = null
            player.state.collect { s ->
                val track = s.track
                val song = track?.let { listOf(it.title, Format.artist(it), it.album, it.cover) }
                if (song != shown) {
                    shown = song
                    if (track != null) WindowsNative.nativeSong(track.title, Format.artist(track), track.album, music.coverPath(track))
                }
                WindowsNative.nativeState(
                    status = if (track == null) 0 else if (s.isPlaying) 3 else 4,
                    hasNext = s.upNext.isNotEmpty() || s.repeat == RepeatMode.ALL,
                    shuffle = s.shuffle,
                    repeat = when (s.repeat) { RepeatMode.OFF -> 0; RepeatMode.ONE -> 1; RepeatMode.ALL -> 2 },
                    positionMs = s.positionMs, durationMs = track?.durationMs ?: 0,
                )
            }
        }
    }

    private fun command(kind: Int, value: Long) {
        when (kind) {
            0 -> when (value.toInt()) {
                0 -> player.resume()
                1, 2 -> player.pause()
                6 -> player.next()
                7 -> player.previous()
            }
            1 -> player.seekTo(value)
            2 -> player.setShuffle(value.toInt() and 0xFF != 0)
            3 -> player.setRepeat(when (value.toInt()) { 1 -> RepeatMode.ONE; 2 -> RepeatMode.ALL; else -> RepeatMode.OFF })
        }
    }
}
