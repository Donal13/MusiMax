package com.donnydon.musimax

import android.content.ComponentName
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.session.MediaBrowser
import androidx.media3.session.SessionToken
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.donnydon.musimax.audio.FfmpegDataSource
import com.donnydon.musimax.audio.Formats
import com.donnydon.musimax.audio.GainMode
import com.donnydon.musimax.audio.NativeAudio
import com.donnydon.musimax.audio.ReplayGain
import com.donnydon.musimax.data.db.Engine
import com.donnydon.musimax.data.db.TrackEntity
import com.donnydon.musimax.data.library.Library
import com.donnydon.musimax.playback.PlaybackService
import com.donnydon.musimax.playback.PlayerState
import com.donnydon.musimax.playback.RepeatMode
import com.donnydon.musimax.playback.SleepState
import com.donnydon.musimax.playback.await
import com.donnydon.musimax.ui.MainActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import kotlin.math.abs

/**
 * Plays the music in the app's own library, so first add the folder from tools/test-music in the
 * app on the device.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class PlaybackTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val c = (context.applicationContext as MusiMaxApp).container
    private val player = c.player
    private lateinit var lib: Library
    private lateinit var screen: ActivityScenario<MainActivity>

    @get:Rule
    val limit: Timeout = Timeout.seconds(80)

    @Before
    fun load() = runBlocking {
        // Since Android 15 only an app that is on screen, or already playing, may start to play.
        screen = ActivityScenario.launch(MainActivity::class.java)
        lib = c.music.loadedLibrary()
        assumeTrue("Add the test music first", lib.tracks.size > 20)
    }

    @After
    fun stop() = runBlocking {
        withContext(Dispatchers.Main) {
            player.setShuffle(false)
            player.setRepeat(RepeatMode.OFF)
            player.clear()
        }
        state { it.queue.isEmpty() }
        screen.close()
    }

    private suspend fun state(what: (PlayerState) -> Boolean): PlayerState = withTimeout(5_000) { player.state.first(what) }
    private suspend fun position(): Long = withContext(Dispatchers.Main) { player.live!!.position() }
    private suspend fun reach(ms: Long) = withTimeout(5_000) { while (position() < ms) delay(10) }
    private fun album(title: String) = lib.albums.first { it.title == title }.tracks
    private fun titles(s: PlayerState) = s.queue.map { it.track.title }

    /** With SONGS=part-of-a-path before the script's name, only the songs whose path has that in it. */
    @Test
    fun everySongPlaysToItsEnd() = runBlocking {
        val failed = ArrayList<String>()
        val part = InstrumentationRegistry.getArguments().getString("songs", "")
        val songs = lib.tracks.filter { part in it.path }
        assertTrue("No songs with $part in their path", songs.isNotEmpty())
        for (t in songs) {
            player.play(listOf(t))
            val started = withTimeoutOrNull(4_000) {
                state { it.track?.id == t.id && it.isPlaying }
                reach(150)
                player.seekTo(t.durationMs - 400)
                state { !it.isPlaying }
            }
            val error = player.state.value.error
            if (started == null || error != null) failed += "${t.path} #${t.cueIndex} ${t.engine} at ${position()} of ${t.durationMs}: $error"
        }
        assertEquals("", failed.joinToString("\n"))
    }

    /**
     * Songs that follow each other take exactly as long as they should: no pause in between. With
     * SONGS=part-of-a-path, each of those followed by itself.
     */
    @Test
    fun songsJoinWithoutAGap() = runBlocking {
        val report = ArrayList<String>()
        val part = InstrumentationRegistry.getArguments().getString("songs", "")
        val pairs = if (part.isNotEmpty()) lib.tracks.filter { part in it.path }.map { it to it } else
            listOf("Harbour Lights", "Velvet Hours", "Tidal Suite", "Live at the Foundry").map { album(it)[0] to album(it)[1] } +
                lib.tracks.first { it.codec.startsWith("wma") }.let { it to it }
        for ((one, two) in pairs) {
            player.play(listOf(one, two))
            state { it.track?.id == one.id && it.index == 0 && it.isPlaying }
            player.seekTo(one.durationMs - 2_500)
            reach(one.durationMs - 2_200)
            val from = position()
            val began = SystemClock.elapsedRealtime()
            state { it.index == 1 }
            reach(1_200)
            val music = one.durationMs - from + position()
            val gap = SystemClock.elapsedRealtime() - began - music
            Log.i("PlaybackTest", "${one.path} gap=$gap")
            if (abs(gap) > 90) report += "${one.path}: $gap ms"
        }
        assertEquals("", report.joinToString("\n"))
    }

    /** What FFmpeg makes of a song, from this many bytes of sound on. */
    private fun pcm(t: TrackEntity, from: Int = 0): ByteArray {
        val source = FfmpegDataSource(context)
        source.open(DataSpec(FfmpegDataSource.wrap(t), if (from == 0) 0L else 80L + from, C.LENGTH_UNSET.toLong()))
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(32 * 1024)
        while (true) {
            val n = source.read(buffer, 0, buffer.size)
            if (n < 0) break
            out.write(buffer, 0, n)
        }
        source.close()
        return out.toByteArray().let { if (from == 0) it.copyOfRange(80, it.size) else it }
    }

    /** Starting late in a song gives the rest of it. For lossless files that is the very same sound, to the sample. */
    @Test
    fun seekingWithFfmpegIsExact() {
        val part = InstrumentationRegistry.getArguments().getString("songs", "")
        val report = ArrayList<String>()
        for (t in lib.tracks.filter { it.engine == Engine.FFMPEG && part in it.path }) {
            val whole = pcm(t)
            val second = (whole.size / (t.durationMs / 1000.0)).toInt()
            val from = (whole.size - second / 2) / 1024 * 1024
            val began = SystemClock.elapsedRealtime()
            val rest = pcm(t, from)
            val took = SystemClock.elapsedRealtime() - began
            val extra = (rest.size - (whole.size - from)) * 1000L / second
            val length = whole.size * 1000L / second - t.durationMs
            // Lossy formats land on one of their own blocks, which are longest in Speex files.
            val allowed = when {
                t.codec == "wmalossless" -> 200
                Formats.isLossless(t.codec) -> 0
                t.codec == "speex" -> 1_000
                else -> 150
            }
            if (abs(extra) > allowed || took > 700) report += "${t.path}: $extra ms too much after a seek, which took $took ms"
            else if (allowed == 0 && !rest.contentEquals(whole.copyOfRange(from, whole.size))) report += "${t.path}: other sound after a seek"
            Log.i("PlaybackTest", "${t.path} ${t.codec} extra=$extra took=$took length=$length")
        }
        assertEquals("", report.joinToString("\n"))
    }

    @Test
    fun cueSheetSongsAddUpToTheRecording() {
        val parts = album("Tidal Suite")
        assertEquals(listOf("Ebb", "Slack Water", "Flood"), parts.map { it.title })
        val whole = ByteArrayOutputStream()
        NativeAudio.openDecoder(context, Uri.parse(parts[0].uri))!!.use { d ->
            val buffer = ByteArray(32 * 1024)
            while (true) {
                val n = d.read(buffer, 0, buffer.size)
                if (n <= 0) break
                whole.write(buffer, 0, n)
            }
        }
        assertArrayEquals(whole.toByteArray(), parts.map(::pcm).reduce { a, b -> a + b })
    }

    @Test
    fun theQueueDoesAsItIsTold() = runBlocking {
        val five = album("Harbour Lights")
        val extra = album("Glass Gardens").take(2)
        player.play(five, 1)
        state { it.index == 1 && it.isPlaying }
        player.playNext(extra)
        assertEquals(listOf("Low Tide", "Harbour Lights") + extra.map { it.title } + five.drop(2).map { it.title }, titles(state { it.queue.size == 7 }))
        player.move(6, 2)
        assertEquals("Northern Line", titles(state { it.queue[2].track.title == "Northern Line" })[2])
        player.remove(2)
        state { it.queue.size == 6 }

        // Shuffling starts from the current song and loses nothing.
        player.setShuffle(true)
        val shuffled = state { it.shuffle && it.index == 0 }
        assertEquals("Harbour Lights", shuffled.track!!.title)
        assertEquals(6, shuffled.queue.map { it.uid }.toSet().size)
        player.playNext(five.takeLast(1))
        assertEquals("Northern Line", state { it.queue.size == 7 }.queue[1].track.title)
        player.addToQueue(five.take(1))
        assertEquals("Low Tide", state { it.queue.size == 8 }.queue[7].track.title)
        player.move(7, 1)
        assertEquals(listOf("Low Tide", "Northern Line"), titles(state { it.queue[1].track.title == "Low Tide" }).subList(1, 3))
        player.next()
        state { it.index == 1 && it.track?.title == "Low Tide" }
        player.skipTo(5)
        state { it.index == 5 }
        player.setShuffle(false)
        assertEquals("Low Tide", titles(state { !it.shuffle }).first())
    }

    @Test
    fun volumeLevellingFollowsTheSong() = runBlocking {
        val before = c.settings.current()
        c.settings.update { it.copy(gainMode = GainMode.TRACK, gainPreampDb = 0f) }
        try {
            c.settings.state.first { it.gainMode == GainMode.TRACK }
            val songs = album("Harbour Lights").take(2)
            player.play(songs)
            for (t in songs) {
                state { it.track?.id == t.id && it.isPlaying }
                reach(300)
                assertEquals(ReplayGain.factor(t, GainMode.TRACK, 0f, 0f), c.sound.gain, 0.0001f)
                player.next()
            }
        } finally {
            c.settings.update { before }
        }
    }

    /** The timer can be set to whole minutes, so this puts it close to its end by hand. */
    @Test
    fun theSleepTimerStopsTheMusic() = runBlocking {
        val before = c.settings.current()
        val song = album("Harbour Lights")[0]
        try {
            for (finish in listOf(false, true)) {
                c.settings.update { it.copy(sleepFinishSong = finish) }
                c.settings.state.first { it.sleepFinishSong == finish }
                player.play(listOf(song, song))
                state { it.isPlaying }
                reach(300)
                withContext(Dispatchers.Main) { c.playerState.value = c.playerState.value.copy(sleep = SleepState.Countdown(1_200)) }
                if (finish) {
                    state { it.sleep == SleepState.EndOfSong }
                    assertTrue(player.state.value.isPlaying)
                    player.seekTo(song.durationMs - 700)
                }
                val end = state { !it.isPlaying }
                assertEquals(0, end.index)
                state { it.sleep == SleepState.Off }
                assertEquals(1f, withContext(Dispatchers.Main) { player.live!!.exo.volume })
                if (finish) assertTrue("position ${position()}", position() > song.durationMs - 300)
            }
        } finally {
            c.settings.update { before }
        }
    }

    /** What a car sees: folders to walk through, and a song that brings the rest of its list. */
    @Test
    fun aCarCanBrowseAndPlay() = runBlocking {
        withContext(Dispatchers.Main) {
            val browser = MediaBrowser.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java))).buildAsync().await(context)
            try {
                suspend fun children(id: String) = browser.getChildren(id, 0, 100, null).await(context).value!!
                val root = browser.getLibraryRoot(null).await(context).value!!
                val top = children(root.mediaId)
                val albums = children(top.first { it.mediaMetadata.title == context.getString(R.string.albums) }.mediaId)
                assertEquals(lib.albums.map { it.title }, albums.map { it.mediaMetadata.title.toString() })
                for (folder in top.filter { it.mediaMetadata.isBrowsable == true }) assertTrue(folder.mediaId, children(folder.mediaId).isNotEmpty())

                val songs = children(albums.first { it.mediaMetadata.title == "Neon Arcade" }.mediaId)
                assertTrue(songs.size > 2)
                // The cover has to be readable by another app.
                val cover = songs[1].mediaMetadata.artworkUri!!
                context.contentResolver.openInputStream(cover)!!.use { assertTrue(it.read() >= 0) }

                browser.setMediaItem(MediaItem.Builder().setMediaId(songs[1].mediaId).build())
                browser.prepare()
                browser.play()
                val s = state { it.queue.size == songs.size && it.isPlaying }
                assertEquals(songs.map { it.mediaMetadata.title.toString() }, titles(s))
                assertEquals(1, s.index)

                browser.setMediaItem(MediaItem.Builder().setRequestMetadata(MediaItem.RequestMetadata.Builder().setSearchQuery("the paper lanterns").build()).build())
                assertEquals(5, state { it.track?.artist == "The Paper Lanterns" }.queue.size)
            } finally {
                browser.release()
            }
        }
    }

    @Test
    fun theQueueComesBack() = runBlocking {
        val songs = album("Neon Arcade")
        player.play(songs, 2)
        state { it.index == 2 && it.isPlaying }
        player.setRepeat(RepeatMode.ALL)
        player.setShuffle(true)
        val before = titles(state { it.shuffle && it.index == 0 && it.repeat == RepeatMode.ALL })
        player.seekTo(9_000)
        reach(9_000)
        player.toggle()
        state { !it.isPlaying }
        delay(300)
        withContext(Dispatchers.Main) { player.release() }
        context.stopService(android.content.Intent(context, com.donnydon.musimax.playback.PlaybackService::class.java))
        withTimeout(5_000) { while (withContext(Dispatchers.Main) { player.live } != null) delay(20) }
        c.playerState.value = PlayerState()
        // What the widget shows while nothing runs.
        delay(300)
        assertEquals(before, titles(c.lastState()))

        withContext(Dispatchers.Main) { player.connect() }
        val after = state { it.queue.isNotEmpty() && it.shuffle }
        assertEquals(before, titles(after))
        assertEquals(songs[2].title, after.track!!.title)
        assertEquals(RepeatMode.ALL, after.repeat)
        assertTrue("position ${position()}", position() in 8_900..10_500)
    }
}
