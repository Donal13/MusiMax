package com.donnydon.musimax

import com.donnydon.musimax.data.db.TrackEntity
import com.donnydon.musimax.playback.PlayQueue
import com.donnydon.musimax.playback.QueueEntry
import com.donnydon.musimax.playback.RepeatMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlayQueueTest {
    private fun entry(uid: Long) = QueueEntry(
        uid, TrackEntity(id = uid, uri = "$uid", folderId = 1, path = "$uid", size = 1, modified = 1, fingerprint = "", title = "$uid", durationMs = 1000, addedAt = 0),
    )
    private fun entries(range: IntRange) = range.map { entry(it.toLong()) }
    private fun queue(n: Int, first: Int = 0, shuffle: Boolean = false) = PlayQueue().of(entries(1..n), first, shuffle)
    private val PlayQueue.order get() = playing.map { it.uid.toInt() }

    @Test
    fun shuffleKeepsTheCurrentSongInFrontAndAllOthersOnce() {
        val q = queue(50, first = 7, shuffle = true)
        assertEquals(8, q.current!!.uid)
        assertEquals(0, q.index)
        assertEquals((1..50).toSet(), q.order.toSet())
        assertTrue(q.order != (1..50).toList())
        val back = q.at(20).shuffled(false)
        assertEquals((1..50).toList(), back.order)
        assertEquals(q.playing[20], back.current)
    }

    @Test
    fun playNextComesRightAfterTheCurrentSongInBothOrders() {
        val q = queue(5, first = 2, shuffle = true).insertNext(entries(10..11))
        assertEquals(listOf(3, 10, 11), q.order.take(3))
        assertEquals(listOf(1, 2, 3, 10, 11, 4, 5), q.shuffled(false).order)
        assertEquals(listOf(3, 10, 11), queue(5, 2).insertNext(entries(10..11)).order.subList(2, 5))
    }

    @Test
    fun movingAndRemovingKeepsTheCurrentSong() {
        val q = queue(5, first = 2)
        assertEquals(listOf(2, 3, 4, 5, 1), q.moved(0, 4).order)
        assertEquals(3, q.moved(0, 4).current!!.uid)
        assertEquals(3, q.without(0).current!!.uid)
        assertEquals(3, q.without(4).current!!.uid)
        // The current one makes way for the next; the last one for the one before.
        assertEquals(4, q.without(2).current!!.uid)
        assertEquals(4, queue(5, 4).without(4).current!!.uid)
        assertNull(queue(1).without(0).current)
    }

    @Test
    fun repeatDecidesWhatFollows() {
        val q = queue(3)
        assertEquals(2, q.after(1)!!.uid)
        assertNull(q.after(3))
        assertFalse(q.at(2).hasNext)
        val all = q.copy(repeat = RepeatMode.ALL)
        assertEquals(1, all.after(3)!!.uid)
        assertEquals(1, all.at(2).toNext().current!!.uid)
        assertEquals(3, all.toPrevious().current!!.uid)
        val one = q.copy(repeat = RepeatMode.ONE)
        assertEquals(1, one.after(1)!!.uid)
        // Pressing Next still goes on.
        assertEquals(2, one.toNext().current!!.uid)
    }

    @Test
    fun anEmptyQueueTakesSongs() {
        assertNull(PlayQueue().current)
        assertFalse(PlayQueue().hasNext)
        assertEquals(1, PlayQueue().append(entries(1..2)).current!!.uid)
        assertEquals(1, PlayQueue().insertNext(entries(1..2)).current!!.uid)
    }
}
