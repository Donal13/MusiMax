package com.donnydon.musimax

import com.donnydon.musimax.audio.GainMode
import com.donnydon.musimax.audio.ReplayGain
import com.donnydon.musimax.audio.SoundProcessor
import com.donnydon.musimax.audio.SoundSettings
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SoundTest {
    private val rate = 48_000

    private fun tone(freq: Float, level: Float, frames: Int = rate) =
        FloatArray(frames * 2) { i -> (sin(2 * PI * freq * (i / 2) / rate) * level).toFloat() }

    /** Change in level, in dB, once the filters have settled. */
    private fun change(p: SoundProcessor, freq: Float, level: Float = 0.05f, channel: Int = 0): Double {
        p.configure(rate, 2)
        val x = tone(freq, level)
        val before = rms(x, channel)
        p.process(x, rate)
        return 20 * log10(rms(x, channel) / before)
    }

    private fun rms(x: FloatArray, channel: Int): Double {
        var sum = 0.0
        for (f in rate / 2 until rate) sum += x[f * 2 + channel].toDouble().let { it * it }
        return sqrt(sum / (rate / 2))
    }

    private fun eq(vararg db: Pair<Int, Float>, bass: Float = 0f, preamp: Float = 0f) = SoundProcessor().apply {
        settings = SoundSettings(equalizer = true, bands = List(10) { i -> db.toMap()[i] ?: 0f }, bassDb = bass, preampDb = preamp)
    }

    @Test
    fun aBandChangesItsOwnFrequencyAndLittleElse() {
        assertEquals(6.0, change(eq(5 to 6f), 1000f), 0.1)
        assertEquals(-9.0, change(eq(5 to -9f), 1000f), 0.1)
        assertEquals(0.0, change(eq(5 to 6f), 60f), 0.1)
        assertEquals(0.0, change(eq(5 to 6f), 12_000f), 0.2)
    }

    @Test
    fun bassAndPreamp() {
        assertEquals(6.0, change(eq(bass = 6f), 25f), 0.5)
        assertEquals(0.0, change(eq(bass = 6f), 2000f), 0.1)
        assertEquals(-4.0, change(eq(preamp = -4f), 700f), 0.05)
    }

    @Test
    fun flatIsExact() {
        val p = SoundProcessor()
        assertTrue(p.isIdle)
        p.configure(rate, 2)
        val x = tone(440f, 0.9f)
        val y = x.copyOf()
        p.process(y, rate)
        assertTrue(x.contentEquals(y))
    }

    @Test
    fun loudSettingsNeverClip() {
        val p = eq(*(0..9).map { it to 12f }.toTypedArray(), bass = 12f, preamp = 12f)
        p.gain = 2f
        p.configure(rate, 2)
        val x = tone(100f, 1f)
        p.process(x, rate)
        assertTrue(x.all { abs(it) <= 0.99f })
        assertTrue(rms(x, 0) > 0.5)
    }

    @Test
    fun balanceAndMono() {
        val p = SoundProcessor().apply { settings = SoundSettings(balance = 0.5f) }
        assertEquals(-6.02, change(p, 500f, channel = 0), 0.05)
        assertEquals(0.0, change(p, 500f, channel = 1), 0.05)
        val mono = SoundProcessor().apply { settings = SoundSettings(mono = true); configure(rate, 2) }
        val x = floatArrayOf(0.4f, 0.2f, -0.2f, 0.2f)
        mono.process(x, 2)
        assertEquals(listOf(0.3f, 0.3f, 0f, 0f), x.map { (it * 1000).toInt() / 1000f })
    }

    @Test
    fun gainChangesGlide() {
        val p = SoundProcessor().apply { gain = 1f; configure(rate, 2) }
        p.process(FloatArray(200) { 0.5f }, 100)
        p.gain = 0.25f
        val x = FloatArray(rate) { 0.5f }
        p.process(x, rate / 2)
        assertTrue(x[0] > 0.49f, "no jump")
        assertEquals(0.125f, x.last(), 0.001f)
        assertTrue((2 until x.size step 2).all { abs(x[it] - x[it - 2]) < 0.001f })
    }

    @Test
    fun replayGain() {
        val v = ReplayGain.read(mapOf("replaygain_track_gain" to "-6.02 dB", "replaygain_track_peak" to "0,98", "r128_album_gain" to "-2560"))
        assertEquals(-6.02f, v.trackGain)
        assertEquals(0.98f, v.trackPeak)
        assertEquals(-5f, v.albumGain)
        val quiet = track("q", trackGain = 6.02f, trackPeak = 0.8f, albumGain = -6.02f)
        assertEquals(1f, ReplayGain.factor(quiet, GainMode.OFF, 3f, 0f))
        assertEquals(1.25f, ReplayGain.factor(quiet, GainMode.TRACK, 0f, 0f), 0.001f)
        assertEquals(0.5f, ReplayGain.factor(quiet, GainMode.ALBUM, 0f, 0f), 0.001f)
        assertEquals(0.5f, ReplayGain.factor(track("none"), GainMode.TRACK, 0f, -6.02f), 0.001f)
    }
}
