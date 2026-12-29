package com.donnydon.musimax.playback

import kotlin.random.Random

/**
 * The songs that play, as a value: every change gives a new queue. [playing] is the order they
 * play in and [added] the order they were put in, which counts again once shuffle is off.
 */
data class PlayQueue(
    val added: List<QueueEntry> = emptyList(),
    val playing: List<QueueEntry> = added,
    /** The current song's place in [playing], or -1 if there are no songs. */
    val index: Int = if (playing.isEmpty()) -1 else 0,
    val shuffle: Boolean = false,
    val repeat: RepeatMode = RepeatMode.OFF,
) {
    val current: QueueEntry? get() = playing.getOrNull(index)

    /** Replaces the songs. With shuffle, [first] stays in front and the rest is mixed. */
    fun of(entries: List<QueueEntry>, first: Int, shuffle: Boolean, random: Random = Random.Default): PlayQueue {
        val q = copy(added = entries, playing = entries, index = if (entries.isEmpty()) -1 else first, shuffle = false)
        return if (shuffle) q.shuffled(true, random) else q
    }

    fun shuffled(on: Boolean, random: Random = Random.Default): PlayQueue {
        val now = current
        return when {
            on && now != null -> copy(playing = listOf(now) + added.filter { it.uid != now.uid }.shuffled(random), index = 0, shuffle = true)
            on -> copy(shuffle = true)
            else -> copy(playing = added, index = added.indexOfFirst { it.uid == now?.uid }, shuffle = false)
        }
    }

    fun insertNext(entries: List<QueueEntry>): PlayQueue {
        val place = added.indexOfFirst { it.uid == current?.uid } + 1
        return copy(added = added.withAll(place, entries), playing = playing.withAll(index + 1, entries), index = if (index < 0 && entries.isNotEmpty()) 0 else index)
    }

    fun append(entries: List<QueueEntry>) =
        copy(added = added + entries, playing = playing + entries, index = if (index < 0 && entries.isNotEmpty()) 0 else index)

    fun moved(from: Int, to: Int): PlayQueue {
        if (from !in playing.indices || to !in playing.indices || from == to) return this
        val order = playing.toMutableList().apply { add(to, removeAt(from)) }
        return copy(added = if (shuffle) added else order, playing = order, index = order.indexOfFirst { it.uid == current?.uid })
    }

    /** Without the song at [place]. If that was the current one, the next takes over. */
    fun without(place: Int): PlayQueue {
        val gone = playing.getOrNull(place) ?: return this
        val left = playing.filter { it.uid != gone.uid }
        return copy(
            added = added.filter { it.uid != gone.uid }, playing = left,
            index = (if (place < index) index - 1 else index).coerceAtMost(left.lastIndex),
        )
    }

    fun at(place: Int) = if (place in playing.indices) copy(index = place) else this

    /** What plays by itself after the song with this [uid]. */
    fun after(uid: Long): QueueEntry? {
        val place = playing.indexOfFirst { it.uid == uid }
        return if (repeat == RepeatMode.ONE) playing.getOrNull(place) else next(place)
    }

    /** What the Next button goes to. Unlike [after] it leaves a repeating song. */
    val hasNext: Boolean get() = next(index) != null
    val hasPrevious: Boolean get() = index > 0 || (repeat == RepeatMode.ALL && playing.isNotEmpty())
    fun toNext(): PlayQueue = next(index)?.let { n -> copy(index = playing.indexOfFirst { it.uid == n.uid }) } ?: this
    fun toPrevious(): PlayQueue = if (index > 0) copy(index = index - 1) else if (hasPrevious) copy(index = playing.lastIndex) else this

    private fun next(place: Int): QueueEntry? =
        if (place < 0) null else playing.getOrNull(place + 1) ?: if (repeat == RepeatMode.ALL) playing.first() else null

    private fun List<QueueEntry>.withAll(at: Int, entries: List<QueueEntry>) = subList(0, at) + entries + subList(at, size)
}
