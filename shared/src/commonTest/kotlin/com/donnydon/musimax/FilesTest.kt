package com.donnydon.musimax

import com.donnydon.musimax.audio.ProbeResult
import com.donnydon.musimax.audio.Text
import com.donnydon.musimax.data.library.CueSheet
import com.donnydon.musimax.data.library.Lyrics
import com.donnydon.musimax.data.library.M3u
import com.donnydon.musimax.playback.QueueOrder
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FilesTest {
    @Test
    fun cueSheet() {
        val cue = CueSheet.parse(
            """
            REM GENRE "Progressive Rock"
            REM DATE 1973
            PERFORMER "Pink Floyd"
            TITLE "The Dark Side of the Moon"
            FILE "C:\rips\Dark Side.flac" WAVE
              TRACK 01 AUDIO
                TITLE "Speak to Me"
                INDEX 01 00:00:00
              TRACK 02 AUDIO
                TITLE "Breathe"
                PERFORMER "Someone Else"
                INDEX 00 01:05:10
                INDEX 01 01:07:45
            """.trimIndent()
        )
        assertEquals(listOf("The Dark Side of the Moon", "Pink Floyd", "Progressive Rock"), listOf(cue.title, cue.performer, cue.genre))
        assertEquals(1973, cue.year)
        val file = cue.files.single()
        assertEquals("Dark Side.flac", file.name)
        assertEquals(listOf(0L, 67_600L), file.tracks.map { it.startMs })
        assertEquals(listOf("", "Someone Else"), file.tracks.map { it.performer })
    }

    @Test
    fun syncedLyrics() {
        val l = Lyrics.parse("[ti:Song]\n[offset:+500]\n[00:12.50][01:00.5]Chorus\n[00:05]<00:05.10>First <00:06.00>line\n[00:20.123]")!!
        assertTrue(l.synced)
        assertEquals(listOf(4_500L, 12_000L, 19_623L, 60_000L), l.lines.map { it.timeMs })
        assertEquals("First line", l.lines[0].text)
        assertEquals(-1, l.lineAt(0))
        assertEquals(1, l.lineAt(15_000))
    }

    @Test
    fun plainLyrics() {
        val l = Lyrics.parse("\n[Chorus]\nLa la\n\nLa\n\n")!!
        assertFalse(l.synced)
        assertEquals(listOf("[Chorus]", "La la", "", "La"), l.lines.map { it.text })
        assertNull(Lyrics.parse(" \n\n"))
        assertEquals("[00:01.00]x", Lyrics.inTags(mapOf("lyrics-eng" to "[00:01.00]x", "unsyncedlyrics" to "x")))
    }

    @Test
    fun playlistsFromOtherDevices() {
        val a = track("Intro", path = "Muse/Absolution/01 Intro.mp3")
        val b = track("Intro", path = "The xx/xx/01 Intro.mp3")
        val c = track("Café", path = "Café.flac")
        val entries = M3u.parse("\uFEFF#EXTM3U\r\n#EXTINF:22,x\r\nD:\\Music\\The XX\\xx\\01 Intro.mp3\r\n../Muse/Absolution/01 Intro.mp3\nfile:///m/Caf%C3%A9.flac\nmissing.mp3")
        assertEquals(listOf(b, a, c), M3u.match(entries, listOf(a, b, c)))
        assertEquals(listOf(a, c), M3u.match(M3u.parse(M3u.write(listOf(a, c)) { it.path }), listOf(a, b, c)))
    }

    @Test
    fun oldTextIsReadable() {
        assertEquals("Björk", Text.decode("Björk".encodeToByteArray()))
        assertEquals("Björk’s", Text.decode(byteArrayOf(0x42, 0x6A, 0xF6.toByte(), 0x72, 0x6B, 0x92.toByte(), 0x73)))
        assertEquals("Hi", Text.decode(byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x48, 0, 0x69, 0)))
    }

    @Test
    fun probeAnswer() {
        fun put(s: String) = s.encodeToByteArray().let { byteArrayOf(0, 0, 0, it.size.toByte()) + it }
        val bytes = listOf("codec", "flac", "durationMs", "1234", "bitDepth", "24", "decodable", "1", "tag:TITLE", "Söng ", "tag:x", " ").map(::put).reduce { a, b -> a + b }
        val p = ProbeResult.parse(bytes)
        assertEquals(listOf<Any>("flac", 1234L, 24, true), listOf(p.codec, p.durationMs, p.bitDepth, p.decodable))
        assertEquals(mapOf("title" to "Söng"), p.tags)
    }

    @Test
    fun shuffledQueues() {
        val order = QueueOrder.shuffled(50, first = 7, random = Random(1))
        assertEquals(7, order[0])
        assertTrue(QueueOrder.isValid(order, 50))
        // Two songs added at the end of the queue, to play straight after the one at place 0.
        assertContentEquals(intArrayOf(2, 0, 3, 4, 1), QueueOrder.insertedAfter(intArrayOf(2, 0, 1), current = 0, at = 3, count = 2))
        // The same, but put in the middle, which moves the later ones along.
        assertContentEquals(intArrayOf(3, 0, 1, 2), QueueOrder.insertedAfter(intArrayOf(2, 0, 1), current = 0, at = 1, count = 1))
        assertContentEquals(intArrayOf(1, 2, 0), QueueOrder.moved(intArrayOf(0, 1, 2), 0, 2))
        assertFalse(QueueOrder.isValid(intArrayOf(0, 0, 1), 3))
        assertContentEquals(intArrayOf(), QueueOrder.shuffled(0, -1))
    }
}
