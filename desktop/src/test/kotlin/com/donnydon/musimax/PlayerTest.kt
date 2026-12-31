package com.donnydon.musimax

import com.donnydon.musimax.TestPlayer.Companion.wav
import com.donnydon.musimax.data.settings.Settings
import com.donnydon.musimax.playback.RepeatMode
import com.donnydon.musimax.playback.SleepState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PlayerTest {
    private val t = TestPlayer()

    @AfterTest
    fun close() = t.close()

    /** Songs whose samples tell where they are: a slow rise from 0 to the top. */
    private fun songs(n: Int, seconds: Int = 20) = repeat(n) { s ->
        wav(File(t.music, "Song $s.wav"), ShortArray(44100 * seconds) { (it / (44.1 * seconds) * 32).toInt().toShort() })
    }

    private fun title() = t.state.track?.title

    @Test
    fun seekingLandsOnTheSampleAndPausingLosesNothing() {
        songs(1)
        t.player.play(t.scan())
        t.await("playing") { it.isPlaying && t.player.positionMs > 200 }
        t.player.seekTo(10_000)
        t.await("the new place") { t.player.positionMs in 10_050..15_000 }
        t.player.toggle()
        t.await("the pause") { !it.isPlaying }
        Thread.sleep(150)
        val at = t.player.positionMs
        Thread.sleep(300)
        assertEquals(at, t.player.positionMs)
        t.player.toggle()
        t.await("going on") { t.player.positionMs > at + 300 }
        t.player.toggle()
        t.await("the second pause") { !it.isPlaying }
        Thread.sleep(150)
        // Every sample from the new place on is the song's next one, only quieter during the fades
        // (8 ms each: after the seek, before and after the first pause, before the second).
        fun song(frame: Int) = frame / (44100 * 20f) * 32000 / 32768
        val start = 10 * 44100
        val heard = t.heard().filter { it != 0f }
        val after = heard.dropWhile { it < song(start) * 0.9f }
        assertTrue(after.isNotEmpty(), "The new place was never heard")
        val fade = 44100 * 8 / 1000
        val first = start + fade * 9 / 10
        val wrong = after.withIndex().filter { (i, v) -> abs(v - song(first + i)) > 0.0001f }
        assertTrue(wrong.size <= 4 * fade, "${wrong.size} samples are not where they should be, the first after ${wrong.firstOrNull()?.index}")
        assertTrue(wrong.all { (i, v) -> v < song(first + i) }, "Something was left out")
        assertEquals(t.player.positionMs / 20_000f * 32000 / 32768, after.max(), 0.003f)
    }

    @Test
    fun theButtonsGoThroughTheQueue() {
        songs(4)
        val all = t.scan()
        t.player.play(all, 1)
        t.await("song 1") { it.isPlaying && title() == "Song 1" }
        t.player.next()
        t.await("song 2") { title() == "Song 2" && it.isPlaying }
        t.player.previous()
        t.await("song 1 again") { title() == "Song 1" }
        t.player.seekTo(6_000)
        t.await("6 seconds") { t.player.positionMs >= 6_000 }
        t.player.previous()
        t.await("the start of song 1") { title() == "Song 1" && t.player.positionMs < 2_000 }
        t.player.playNext(listOf(all[3]))
        t.await("five songs") { it.queue.size == 5 && it.queue[2].track.title == "Song 3" }
        t.player.setShuffle(true)
        t.await("shuffle") { it.shuffle && it.index == 0 && title() == "Song 1" }
        t.player.setShuffle(false)
        t.await("the old order") { !it.shuffle && it.index == 1 }
        t.player.remove(1)
        t.await("the song after the removed one") { title() == "Song 3" && it.isPlaying && it.queue.size == 4 }
        t.player.skipTo(3)
        t.await("the last song") { it.index == 3 }
        t.player.next()
        t.await("the pause at the end") { !it.isPlaying }
        t.player.clear()
        t.await("nothing") { it.queue.isEmpty() && it.track == null }
    }

    @Test
    fun aChangeOfPlanReachesSongsAlreadyDecoded() {
        songs(1, seconds = 2)
        wav(File(t.music, "Wrong.wav"), ShortArray(44100) { -20000 })
        wav(File(t.music, "Right.wav"), ShortArray(44100) { 20000 })
        val all = t.scan().associateBy { it.title }
        t.player.play(listOf(all.getValue("Song 0"), all.getValue("Wrong")))
        // Close to the end the next song is written already, but not heard yet.
        t.await("nearly the end") { t.player.positionMs > 1_850 }
        t.player.remove(1)
        t.player.addToQueue(listOf(all.getValue("Right")))
        t.await("the right song") { title() == "Right" }
        t.await("the end") { !it.isPlaying }
        assertTrue(t.heard().none { it < 0f })
        assertTrue(t.heard().count { it > 0.6f } > 44_000)
    }

    @Test
    fun everythingIsStillThereAfterARestart() {
        songs(5)
        t.player.play(t.scan(), 2, true)
        t.await("playing") { it.isPlaying }
        t.player.setRepeat(RepeatMode.ALL)
        t.player.seekTo(7_000)
        t.await("7 seconds") { t.player.positionMs >= 7_000 && it.repeat == RepeatMode.ALL }
        val before = t.state.queue.map { it.track.title }
        t.restart()
        t.await("the queue") { it.queue.size == 5 }
        assertEquals(before, t.state.queue.map { it.track.title })
        assertEquals("Song 2", title())
        assertTrue(t.state.shuffle && !t.state.isPlaying && t.state.repeat == RepeatMode.ALL)
        assertTrue(t.player.positionMs in 7_000..8_500)
        t.player.toggle()
        t.await("going on") { it.isPlaying && t.player.positionMs > 7_300 }
    }

    @Test
    fun damagedSettingsCostNothingElse() {
        songs(3)
        val all = t.scan()
        runBlocking {
            t.c.music.toggleFavourite(all[1].id).join()
            t.c.settings.update { it.copy(minSeconds = 5) }
        }
        t.player.play(all)
        t.await("playing") { it.isPlaying }
        // As a power cut can leave it.
        t.restart { data -> File(data, Settings.FILE_NAME).let { it.writeBytes(ByteArray(it.length().toInt())) } }
        t.await("the queue") { it.queue.size == 3 }
        assertEquals(0, runBlocking { withTimeout(5_000) { t.c.settings.state.first { it.loaded } } }.minSeconds)
        assertEquals(all.map { it.id }, t.scan().map { it.id })
        assertTrue(runBlocking { t.c.db.stats().get(all[1].id) }!!.favouriteAt > 0)
        t.player.toggle()
        t.await("playing again") { it.isPlaying && t.player.positionMs > 200 }
    }

    @Test
    fun brokenAndMissingSongsAreSkipped() {
        songs(3, seconds = 3)
        val all = t.scan()
        File(all[1].uri).delete()
        t.player.play(all)
        t.await("playing") { it.isPlaying }
        t.player.seekTo(2_000)
        t.await("the message") { it.error != null }
        assertEquals("“Song 1” is no longer there", t.state.error)
        t.await("the song after it") { it.isPlaying && title() == "Song 2" }
        t.await("the message to go") { it.error == null }
    }

    @Test
    fun playsAndSkipsAreCounted() {
        songs(2, seconds = 3)
        val all = t.scan()
        t.player.play(all)
        t.await("song 1") { title() == "Song 1" }
        t.await("two seconds of it") { t.player.positionMs > 1_200 }
        t.player.previous()
        fun stats(i: Int) = runBlocking { t.c.db.stats().get(all[i].id) }
        t.await("the count") { stats(0)?.playCount == 1 }
        assertEquals(0, stats(1)?.playCount ?: 0)
        t.await("song 0 again") { title() == "Song 0" && t.player.positionMs > 1_100 }
        t.player.next()
        t.await("the skip") { stats(0)?.skipCount == 1 }
    }

    @Test
    fun theSleepTimerStopsAfterTheSong() {
        songs(2, seconds = 2)
        t.player.play(t.scan())
        t.await("playing") { it.isPlaying }
        t.player.sleepAfterSong()
        t.await("the stop", 5) { !it.isPlaying }
        assertEquals("Song 1", title())
        assertEquals(SleepState.Off, t.state.sleep)
        assertEquals(0, t.player.positionMs)
        t.player.toggle()
        t.await("the next song") { it.isPlaying && t.player.positionMs > 200 }
    }

    @Test
    fun volumeAndLevelling() {
        wav(File(t.music, "Even.wav"), ShortArray(44100 * 10) { 16384 })
        t.player.play(t.scan())
        t.await("playing") { t.player.positionMs > 500 }
        runBlocking { t.c.settings.update { it.copy(volume = 0.5f, gainUntaggedDb = -6f) } }
        val from = t.player.positionMs
        t.await("the change") { t.player.positionMs > from + 1_000 }
        t.player.toggle()
        t.await("the pause") { !it.isPlaying }
        Thread.sleep(150)
        val heard = t.heard().filter { it > 0.01f }
        assertEquals(0.5f, heard[10_000], 0.001f)
        // An eighth from the volume, and half from the levelling.
        assertEquals(0.5f * 0.125f * 0.501f, heard[heard.size - 2_000], 0.001f)
    }

    @Test
    fun anotherOutputGoesOnAtTheSamePlace() {
        songs(1)
        t.player.play(t.scan())
        t.await("some sound") { t.player.positionMs > 500 }
        t.chosenIsAway = true
        val before = t.player.positionMs
        runBlocking { t.c.settings.update { it.copy(output = "Headphones") } }
        t.await("the other output") { t.outputsOpened == 2 && t.player.positionMs > before + 300 }
        assertTrue(t.player.positionMs < before + 1_500)

        // Playing on after a pause looks for the chosen one again, until it is there.
        t.player.toggle()
        t.await("the pause") { !it.isPlaying }
        t.chosenIsAway = false
        Thread.sleep(200)
        val paused = t.player.positionMs
        t.player.toggle()
        t.await("the chosen output") { t.outputsOpened == 3 && t.player.positionMs > paused + 300 }
        assertTrue(t.player.positionMs < paused + 1_500)
        t.player.toggle()
        t.await("the pause") { !it.isPlaying }
        t.player.toggle()
        t.await("playing on") { it.isPlaying && t.player.positionMs > paused + 600 }
        assertEquals(3, t.outputsOpened)
    }

    @Test
    fun theLibraryIsReadFromDisk() = runBlocking {
        songs(2, seconds = 1)
        wav(File(t.music, "Ünïcode – 日本/Artist - Tïtle.wav"), ShortArray(44100) { 1 })
        wav(File(t.music, ".hidden/no.wav"), ShortArray(44100) { 1 })
        val deep = File(t.music, "very long name, ".repeat(6) + "1/" + "even longer name, ".repeat(6) + "2/" + "and on ".repeat(12) + "x.wav")
        wav(deep, ShortArray(44100) { 5000 })
        File(t.music, "notes.wav").writeText("This is no music")
        val all = t.scan()
        assertEquals(4, all.size)
        assertNotNull(all.firstOrNull { "日本" in it.path && '\\' !in it.path })
        val long = all.first { it.size == deep.length() && "long" in it.path }
        assertTrue(long.uri.length > 260)
        t.player.play(listOf(long))
        t.await("the song with the long name") { it.isPlaying && t.player.positionMs > 300 }
        assertFalse(t.c.music.stats.first().containsKey(-1))
    }
}
