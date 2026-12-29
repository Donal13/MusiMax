package com.donnydon.musimax

import com.donnydon.musimax.TestPlayer.Companion.tone
import com.donnydon.musimax.TestPlayer.Companion.wav
import com.donnydon.musimax.playback.RepeatMode
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** One long tone is cut into songs. Played after each other they have to be that tone again. */
class GaplessTest {
    private lateinit var t: TestPlayer

    @AfterTest
    fun close() = t.close()

    private fun cut(vararg lengths: Int) {
        var at = 0
        lengths.forEachIndexed { n, length ->
            wav(File(t.music, "0$n.wav"), ShortArray(length) { tone(at + it) })
            at += length
        }
    }

    private fun playAll() {
        t.player.play(t.scan(), 0, false)
        t.await("the first song") { it.isPlaying }
        t.await("the end") { !it.isPlaying }
    }

    /** Where the sound starts: the first sample of the tone is 0, so the one before that which isn't. */
    private fun FloatArray.start() = indexOfFirst { it != 0f } - 1

    @Test
    fun songsJoinToTheSample() {
        t = TestPlayer()
        // One shorter than what is written ahead, and one that ends halfway a chunk.
        cut(50_000, 3_001, 40_007)
        playAll()
        val heard = t.heard()
        val from = heard.start()
        for (i in 0 until 93_008) assertEquals(tone(i) / 32768f, heard[from + i], 1e-6f, "Sample $i")
        assertTrue(heard.drop(from + 93_008).all { it == 0f })
    }

    @Test
    fun songsJoinWhenResampled() {
        t = TestPlayer(rate = 48000)
        cut(50_000, 40_000, 30_000)
        playAll()
        val heard = t.heard()
        val from = heard.indexOfFirst { abs(it) > 0.01f }
        val n = 120_000L * 48000 / 44100
        // Find the exact phase, then every sample has to fit it. The edges ring a little.
        fun off(shift: Double) = (2_000 until n.toInt() - 2_000).maxOf { abs(heard[from + it] - sin(2 * PI * 441 * (it + shift) / 48000).toFloat() * 12000 / 32768) }
        val best = (0..400).map { it / 20.0 - 10 }.minBy { s -> (2_000 until 3_000).maxOf { abs(heard[from + it] - sin(2 * PI * 441 * (it + s) / 48000).toFloat() * 12000 / 32768) } }
        assertTrue(off(best) < 0.004f, "Off by ${off(best)}")
    }

    @Test
    fun aCueSheetsSongsJoinAndARepeatingSongDoesToo() {
        t = TestPlayer()
        wav(File(t.music, "album.wav"), ShortArray(44100 * 3) { tone(it) })
        File(t.music, "album.cue").writeText(
            "FILE \"album.wav\" WAVE\n  TRACK 01 AUDIO\n    TITLE \"One\"\n    INDEX 01 00:00:00\n  TRACK 02 AUDIO\n    TITLE \"Two\"\n    INDEX 01 00:01:20\n",
        )
        val songs = t.scan()
        assertEquals(listOf("One", "Two"), songs.map { it.title })
        t.player.play(songs)
        t.await("the second song") { it.track?.title == "Two" }
        t.await("the end") { !it.isPlaying }
        val heard = t.heard()
        val from = heard.start()
        for (i in 0 until 44100 * 3) assertEquals(tone(i) / 32768f, heard[from + i], 1e-6f, "Sample $i")
    }

    @Test
    fun aRepeatingSongJoinsItself() {
        t = TestPlayer()
        cut(44_100)
        t.player.setRepeat(RepeatMode.ONE)
        t.player.play(t.scan())
        t.await("the first song") { it.isPlaying }
        Thread.sleep(2_600)
        t.player.toggle()
        t.await("the pause") { !it.isPlaying }
        Thread.sleep(200)
        val heard = t.heard()
        val from = heard.start()
        for (i in 0 until 44_100 * 2) assertEquals(tone(i) / 32768f, heard[from + i], 1e-6f, "Sample $i")
    }
}
