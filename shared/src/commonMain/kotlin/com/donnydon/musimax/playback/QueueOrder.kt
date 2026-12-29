package com.donnydon.musimax.playback

import kotlin.random.Random

/**
 * Sums for a shuffled queue. An order lists places in the queue in the sequence they play:
 * `[2, 0, 1]` plays the third song first.
 */
object QueueOrder {
    /** A random order that starts with [first], the song that is playing. */
    fun shuffled(size: Int, first: Int, random: Random = Random.Default): IntArray {
        val rest = (0 until size).filter { it != first }.shuffled(random)
        return if (first in 0 until size) intArrayOf(first) + rest else rest.toIntArray()
    }

    /** The order after [count] songs were added to the queue at [at], to be played straight after [current]. */
    fun insertedAfter(order: IntArray, current: Int, at: Int, count: Int): IntArray {
        val moved = order.map { if (it >= at) it + count else it }
        val now = if (current >= at) current + count else current
        val place = moved.indexOf(now) + 1
        return (moved.subList(0, place) + (at until at + count) + moved.subList(place, moved.size)).toIntArray()
    }

    /** The order after the song at [from] in the playing sequence was dragged to [to]. */
    fun moved(order: IntArray, from: Int, to: Int): IntArray =
        order.toMutableList().apply { add(to, removeAt(from)) }.toIntArray()

    /** Whether this lists every place exactly once. A saved order may not, if songs have gone. */
    fun isValid(order: IntArray, size: Int): Boolean =
        order.size == size && order.toSet().size == size && order.all { it in 0 until size }
}
