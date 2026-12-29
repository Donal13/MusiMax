package com.donnydon.musimax.audio

import kotlinx.serialization.Serializable
import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Everything the listener can change about the sound. */
@Serializable
data class SoundSettings(
    val equalizer: Boolean = false,
    /** Gain of each of [SoundProcessor.BANDS], in dB. */
    val bands: List<Float> = List(SoundProcessor.BANDS.size) { 0f },
    val preampDb: Float = 0f,
    /** Extra low end, in dB. */
    val bassDb: Float = 0f,
    /** -1 is left only, 1 is right only. */
    val balance: Float = 0f,
    val mono: Boolean = false,
)

/**
 * Equalizer, bass, balance, volume levelling and a limiter that keeps the result from clipping.
 * Written here rather than using the platform's effects, so it sounds the same on every device.
 *
 * [settings] and [gain] may be set from any thread; [process] belongs to the audio thread.
 */
class SoundProcessor {
    @Volatile var settings = SoundSettings()

    /** Volume levelling for the current song, as a factor. */
    @Volatile var gain = 1f

    private var rate = 0
    private var channels = 0
    private var applied: SoundSettings? = null
    private var filters: Array<Biquad> = emptyArray()
    private var left = 1f
    private var right = 1f
    private var preamp = 1f
    private var smoothGain = -1f
    private var reduction = 1f

    /** Nothing to do: the sound passes through untouched. */
    val isIdle: Boolean
        get() {
            val s = settings
            return gain == 1f && (smoothGain == 1f || smoothGain < 0f) && !s.equalizer && s.balance == 0f && !s.mono
        }

    fun configure(sampleRate: Int, channelCount: Int) {
        rate = sampleRate
        channels = channelCount
        applied = null
        reset()
    }

    /** Forgets the sound so far, after a seek. */
    fun reset() {
        filters.forEach { it.reset() }
        reduction = 1f
        smoothGain = -1f
    }

    /** Changes [frames] frames of interleaved samples, where 1.0 is full scale, in place. */
    fun process(samples: FloatArray, frames: Int) {
        val s = settings
        if (s != applied) apply(s)
        val target = gain
        if (smoothGain < 0f) smoothGain = target
        // A new gain is reached over some 20 ms, so it never clicks.
        val glide = 1f - exp(-1f / (0.02f * rate))
        val release = 1f - exp(-1f / (0.15f * rate))
        var i = 0
        repeat(frames) {
            smoothGain += (target - smoothGain) * glide
            if (abs(target - smoothGain) < 1e-5f) smoothGain = target
            if (s.mono && channels == 2) {
                val m = (samples[i] + samples[i + 1]) * 0.5f
                samples[i] = m
                samples[i + 1] = m
            }
            var peak = 0f
            for (c in 0 until channels) {
                var x = samples[i + c] * smoothGain * preamp
                for (f in filters) x = f.next(x, c)
                if (channels == 2) x *= if (c == 0) left else right
                samples[i + c] = x
                peak = max(peak, abs(x))
            }
            // Down at once, back up slowly.
            val wanted = if (peak > CEILING) CEILING / peak else 1f
            reduction = if (wanted < reduction) wanted else reduction + (wanted - reduction) * release
            if (reduction < 0.99999f) for (c in 0 until channels) samples[i + c] *= reduction
            i += channels
        }
    }

    private fun apply(s: SoundSettings) {
        val wanted = ArrayList<Biquad>()
        if (s.equalizer) {
            s.bands.forEachIndexed { b, db ->
                val f = BANDS.getOrNull(b) ?: return@forEachIndexed
                if (abs(db) >= 0.05f && f < rate * 0.45f) wanted += Biquad(channels).peak(f, db, rate)
            }
            if (s.bassDb >= 0.05f) wanted += Biquad(channels).lowShelf(90f, s.bassDb, rate)
        }
        // While a slider moves the filters stay the same in number, and keep their history.
        if (wanted.size == filters.size) wanted.forEachIndexed { i, f -> f.continueFrom(filters[i]) }
        filters = wanted.toTypedArray()
        preamp = if (s.equalizer) dbToFactor(s.preampDb) else 1f
        left = if (s.balance > 0) 1f - s.balance else 1f
        right = if (s.balance < 0) 1f + s.balance else 1f
        applied = s
    }

    /** A second-order filter, after Robert Bristow-Johnson's Audio EQ Cookbook. */
    private class Biquad(channels: Int) {
        private var b0 = 1.0
        private var b1 = 0.0
        private var b2 = 0.0
        private var a1 = 0.0
        private var a2 = 0.0
        private var z1 = DoubleArray(channels)
        private var z2 = DoubleArray(channels)

        fun peak(freq: Float, db: Float, rate: Int) = apply {
            val a = 10.0.pow(db / 40.0)
            val w = 2 * PI * freq / rate
            val alpha = sin(w) / (2 * Q)
            set(1 + alpha * a, -2 * cos(w), 1 - alpha * a, 1 + alpha / a, -2 * cos(w), 1 - alpha / a)
        }

        fun lowShelf(freq: Float, db: Float, rate: Int) = apply {
            val a = 10.0.pow(db / 40.0)
            val w = 2 * PI * freq / rate
            val c = cos(w)
            val k = 2 * sqrt(a) * sin(w) / 2 * sqrt(2.0)
            set(
                a * ((a + 1) - (a - 1) * c + k), 2 * a * ((a - 1) - (a + 1) * c), a * ((a + 1) - (a - 1) * c - k),
                (a + 1) + (a - 1) * c + k, -2 * ((a - 1) + (a + 1) * c), (a + 1) + (a - 1) * c - k,
            )
        }

        private fun set(b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) {
            this.b0 = b0 / a0
            this.b1 = b1 / a0
            this.b2 = b2 / a0
            this.a1 = a1 / a0
            this.a2 = a2 / a0
        }

        fun next(x: Float, c: Int): Float {
            val y = b0 * x + z1[c]
            z1[c] = b1 * x - a1 * y + z2[c]
            z2[c] = b2 * x - a2 * y
            return y.toFloat()
        }

        fun continueFrom(other: Biquad) {
            if (other.z1.size == z1.size) {
                z1 = other.z1
                z2 = other.z2
            }
        }

        fun reset() {
            z1.fill(0.0)
            z2.fill(0.0)
        }
    }

    companion object {
        /** Centre of each equalizer band, in Hz. */
        val BANDS = listOf(31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f)
        const val MAX_DB = 12f
        private const val Q = 1.41
        private const val CEILING = 0.989f // -0.1 dB

        fun dbToFactor(db: Float): Float = 10f.pow(db / 20f)

        val PRESETS: List<Pair<String, List<Float>>> = listOf(
            "Flat" to listOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
            "Rock" to listOf(5f, 4f, 3f, 1f, -1f, -1f, 1f, 3f, 4f, 4f),
            "Pop" to listOf(-1f, 1f, 3f, 4f, 3f, 1f, 0f, -1f, -1f, -1f),
            "Jazz" to listOf(3f, 2f, 1f, 2f, -1f, -1f, 0f, 1f, 2f, 3f),
            "Classical" to listOf(4f, 3f, 2f, 1f, -1f, -1f, 0f, 2f, 3f, 4f),
            "Electronic" to listOf(5f, 4f, 1f, 0f, -2f, 1f, 1f, 2f, 4f, 5f),
            "Hip-hop" to listOf(5f, 5f, 2f, 3f, -1f, -1f, 1f, 0f, 2f, 3f),
            "Metal" to listOf(4f, 3f, 0f, -1f, -2f, 0f, 2f, 4f, 4f, 3f),
            "Acoustic" to listOf(3f, 3f, 2f, 1f, 1f, 1f, 2f, 2f, 2f, 1f),
            "Vocal" to listOf(-3f, -2f, -1f, 1f, 3f, 4f, 3f, 2f, 0f, -1f),
            "More bass" to listOf(6f, 5f, 4f, 2f, 0f, 0f, 0f, 0f, 0f, 0f),
            "More treble" to listOf(0f, 0f, 0f, 0f, 0f, 1f, 2f, 4f, 5f, 6f),
            "Small speakers" to listOf(-6f, -2f, 3f, 4f, 2f, 0f, 1f, 2f, 1f, 0f),
        )
    }
}
