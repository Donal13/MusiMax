package com.donnydon.musimax.playback

import com.donnydon.musimax.data.db.TrackEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

enum class RepeatMode {
    OFF, ALL, ONE;

    fun next(): RepeatMode = entries[(ordinal + 1) % entries.size]
}

/** A song's place in the queue. [uid] tells apart two entries of the same song. */
data class QueueEntry(val uid: Long, val track: TrackEntity)

sealed interface SleepState {
    data object Off : SleepState

    /** Counts down while music plays. */
    data class Countdown(val remainingMs: Long) : SleepState

    /** Stops when the current song ends. */
    data object EndOfSong : SleepState
}

data class PlayerState(
    /** The queue in the order it will play. */
    val queue: List<QueueEntry> = emptyList(),
    val index: Int = -1,
    /** True while the listener wants music, including while it loads. */
    val isPlaying: Boolean = false,
    /** Refreshed every few seconds. Use [MusicPlayer.positions] to follow it. */
    val positionMs: Long = 0,
    val shuffle: Boolean = false,
    val repeat: RepeatMode = RepeatMode.OFF,
    val sleep: SleepState = SleepState.Off,
    val error: String? = null,
) {
    val track: TrackEntity? get() = queue.getOrNull(index)?.track
    val upNext: List<QueueEntry> get() = if (index < 0) emptyList() else queue.subList(index + 1, queue.size)
}

/** What the screens need from a player. Each platform brings its own. Places are in playing order. */
interface MusicPlayer {
    val state: StateFlow<PlayerState>

    /** The position in the current song, a few times a second while anyone is watching. */
    fun positions(): Flow<Long>

    /** Replaces the queue and plays. With [shuffle] null, shuffle stays as it is. */
    fun play(tracks: List<TrackEntity>, startIndex: Int = 0, shuffle: Boolean? = false)
    fun playNext(tracks: List<TrackEntity>)
    fun addToQueue(tracks: List<TrackEntity>)

    fun toggle()
    fun next()
    fun previous()
    fun seekTo(positionMs: Long)
    fun skipTo(index: Int)

    fun move(from: Int, to: Int)
    fun remove(index: Int)
    fun clear()

    fun setShuffle(on: Boolean)
    fun setRepeat(mode: RepeatMode)

    fun startSleepTimer(minutes: Int)
    fun sleepAfterSong()
    fun cancelSleepTimer()
}
