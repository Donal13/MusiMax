package com.donnydon.musimax

import com.donnydon.musimax.audio.SoundOut
import com.donnydon.musimax.data.db.TrackEntity
import com.donnydon.musimax.playback.PlayerState
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.sin

/** The whole app without its window, on a library of its own, playing to an output that records. */
class TestPlayer(private val rate: Int = 44100, val folder: File = Files.createTempDirectory("musimax").toFile()) {
    val music = File(folder, "music").apply { mkdirs() }
    private val outputs = ArrayList<SoundOut>()
    /** As if the chosen device were unplugged. */
    @Volatile var chosenIsAway = false
    val outputsOpened get() = outputs.size
    var c = start()
        private set
    val player get() = c.player
    val state: PlayerState get() = player.state.value

    private fun start() = DesktopContainer(File(folder, "data").apply { mkdirs() }) { SoundOut.silent(rate).also { it.standsIn = chosenIsAway; outputs += it } }

    /** Finds the songs in [music]. */
    fun scan(): List<TrackEntity> = runBlocking {
        withTimeout(60_000) {
            if (c.music.folders.filterNotNull().first().isEmpty()) c.music.addFolder(music.path, "music").join() else c.music.rescan().join()
            val n = c.db.tracks().all().count { !it.missing && it.playable }
            c.music.library.filterNotNull().first { it.tracks.size == n }.tracks.sortedBy { it.path + it.cueIndex }
        }
    }

    fun await(what: String, seconds: Int = 10, condition: (PlayerState) -> Boolean) = runBlocking {
        val end = System.nanoTime() + seconds * 1_000_000_000L
        while (!condition(state)) {
            check(System.nanoTime() < end) { "Still waiting: $what. Now ${state.copy(queue = emptyList())}, song ${state.track?.title}, at ${player.positionMs}" }
            kotlinx.coroutines.delay(5)
        }
    }

    /** What has been heard, left channel only. */
    fun heard(): FloatArray {
        val out = outputs.last()
        val all = out.captured()
        return FloatArray(all.size / 2) { all[it * 2] }
    }

    val underruns get() = outputs.sumOf { it.underruns }

    /** Closes the app and starts it again. [meanwhile] can change what is in its folder. */
    fun restart(meanwhile: (data: File) -> Unit = {}) {
        stop()
        meanwhile(File(folder, "data"))
        c = start()
    }

    /** Closes the app and removes its library, or every run would leave its music in the temporary folder. */
    fun close() {
        stop()
        folder.deleteRecursively()
    }

    private fun stop() = runBlocking {
        player.shutDown()
        c.db.close()
        c.scope.coroutineContext[kotlinx.coroutines.Job]!!.let { it.cancel(); it.join() }
    }

    companion object {
        /** A tone without a beginning or end: sample [i] of an endless recording. */
        fun tone(i: Int, hz: Double = 441.0, rate: Int = 44100) = (sin(2 * PI * hz * i / rate) * 12000).toInt().toShort()

        fun wav(file: File, samples: ShortArray, rate: Int = 44100) {
            val b = ByteBuffer.allocate(44 + samples.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            b.put("RIFF".toByteArray()).putInt(36 + samples.size * 4).put("WAVEfmt ".toByteArray())
            b.putInt(16).putShort(1).putShort(2).putInt(rate).putInt(rate * 4).putShort(4).putShort(16)
            b.put("data".toByteArray()).putInt(samples.size * 4)
            for (s in samples) b.putShort(s).putShort(s)
            file.parentFile.mkdirs()
            file.writeBytes(b.array())
        }
    }
}
