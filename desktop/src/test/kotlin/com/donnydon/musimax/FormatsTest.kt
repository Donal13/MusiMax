package com.donnydon.musimax

import com.donnydon.musimax.audio.Formats
import com.donnydon.musimax.audio.NativeAudio
import java.io.File
import java.util.stream.Collectors
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Real files, from the folder in MUSIMAX_TEST_MUSIC: each is decoded to its end, and again from
 * several places, which has to give the same sound as playing up to there. WMA only knows roughly
 * where it is. Files called "broken" have to be refused.
 */
class FormatsTest {
    private val files = System.getenv("MUSIMAX_TEST_MUSIC")?.let(::File)?.walk()
        ?.filter { it.isFile && it.extension.lowercase() in Formats.AUDIO_EXTENSIONS }?.toList().orEmpty()

    @Test
    fun everyFileDecodesToItsEndAndSeeksExactly() {
        val results = files.parallelStream().map { it to check(it) }.collect(Collectors.toList())
        results.sortedBy { it.first.path }.forEach { (f, r) -> println("${if (r.ok) "ok  " else "BAD "} ${f.name}: ${r.text}") }
        assertEquals(emptyList(), results.filter { !it.second.ok }.map { it.first.name })
    }

    private class Result(val ok: Boolean, val text: String)

    private fun check(f: File): Result {
        val probe = NativeAudio.probe(f.path) ?: return Result(f.name.startsWith("broken"), "not recognised")
        if (probe.drmProtected || !probe.decodable) return Result(true, "can't be played, and says so")
        val began = System.nanoTime()
        val whole = NativeAudio.openDecoder(f.path)?.use { d -> decode(d, Int.MAX_VALUE) to d } ?: return Result(false, "doesn't open")
        val took = (System.nanoTime() - began) / 1_000_000
        val (samples, d) = whole
        val frames = samples.size / d.channels
        val ms = frames * 1000L / d.sampleRate
        if (abs(ms - probe.durationMs) > 120) return Result(false, "${probe.durationMs} ms announced, $ms ms decoded")
        var worst = 0.0
        for (part in listOf(0.1, 0.37, 0.5, 0.83, 0.21)) {
            val at = (frames * part).toInt()
            val n = minOf(d.sampleRate / 4, frames - at)
            val again = NativeAudio.openDecoder(f.path)!!.use { s ->
                // Not from the start, as a listener wouldn't either.
                s.read(FloatArray(2000 * s.channels), 2000)
                assertTrue(s.seek(at.toLong()))
                decode(s, n)
            }
            val room = if (probe.format == "asf") d.sampleRate * 15 / 100 else 0
            worst = maxOf(worst, (-room..room).minOf { shift ->
                // A short piece tells whether it is worth comparing all.
                val from = (at + shift) * d.channels
                if (room > 0 && difference(samples, from, again.copyOf(400)) > 0.1) 1.0 else difference(samples, from, again)
            })
        }
        return Result(worst < 0.02, "$ms ms, ${d.sampleRate} Hz × ${d.channels}, decoded in $took ms, seeking differs by ${"%.5f".format(worst)}")
    }

    private fun decode(d: NativeAudio.Decoder, frames: Int): FloatArray {
        val parts = ArrayList<FloatArray>()
        var left = frames
        while (left > 0) {
            val buffer = FloatArray(minOf(left, 16_384) * d.channels)
            val n = d.read(buffer, buffer.size / d.channels)
            if (n <= 0) break
            parts += buffer.copyOf(n * d.channels)
            left -= n
        }
        val all = FloatArray(parts.sumOf { it.size })
        var at = 0
        for (p in parts) {
            p.copyInto(all, at)
            at += p.size
        }
        return all
    }

    /** The error's loudness, relative to that of the sound itself. */
    private fun difference(whole: FloatArray, from: Int, part: FloatArray): Double {
        if (part.isEmpty()) return 1.0
        var error = 0.0
        var sound = 0.0
        for (i in part.indices) {
            val a = whole.getOrElse(from + i) { 0f }.toDouble()
            error += (a - part[i]) * (a - part[i])
            sound += a * a
        }
        return if (sound < 1e-9 * part.size) sqrt(error / part.size) else sqrt(error / sound)
    }
}
