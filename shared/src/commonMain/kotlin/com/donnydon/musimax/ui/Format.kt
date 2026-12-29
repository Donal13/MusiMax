package com.donnydon.musimax.ui

import com.donnydon.musimax.audio.Formats
import com.donnydon.musimax.data.db.TrackEntity
import kotlin.math.abs
import kotlin.math.roundToInt

object Format {
    /** 3:07 or 1:02:45. */
    fun clock(ms: Long): String {
        val s = ms.coerceAtLeast(0) / 1000
        val sec = (s % 60).toString().padStart(2, '0')
        return if (s >= 3600) "${s / 3600}:${(s / 60 % 60).toString().padStart(2, '0')}:$sec" else "${s / 60}:$sec"
    }

    /** "48 min" or "3 h 20 min". */
    fun length(ms: Long): String {
        val min = (ms + 30_000) / 60_000
        return if (min >= 60) "${min / 60} h ${min % 60} min" else "${min.coerceAtLeast(1)} min"
    }

    fun songs(n: Int) = if (n == 1) "1 song" else "$n songs"
    fun albums(n: Int) = if (n == 1) "1 album" else "$n albums"

    fun db(v: Float): String {
        val tenths = (v * 10).roundToInt()
        return "${if (tenths > 0) "+" else if (tenths < 0) "−" else ""}${abs(tenths) / 10}.${abs(tenths) % 10} dB"
    }

    fun size(bytes: Long) = if (bytes < 1_000_000) "${bytes / 1000} kB" else "${bytes / 1_000_000}.${bytes / 100_000 % 10} MB"

    fun artist(t: TrackEntity) = t.artist.ifEmpty { t.albumArtist }.replace(";", ",").ifEmpty { "Unknown artist" }

    private val codecs = mapOf("wavpack" to "WavPack", "vorbis" to "Vorbis", "opus" to "Opus", "wmav2" to "WMA", "wmav1" to "WMA", "wmapro" to "WMA Pro", "wmalossless" to "WMA Lossless", "ape" to "Monkey's Audio", "musepack7" to "Musepack", "musepack8" to "Musepack")

    fun codec(name: String) = codecs[name] ?: when {
        name.startsWith("pcm_") -> "PCM"
        name.startsWith("dsd_") -> "DSD"
        else -> name.uppercase()
    }

    fun khz(rate: Int) = if (rate % 1000 == 0) "${rate / 1000} kHz" else "${rate / 1000}.${rate % 1000 / 100} kHz"

    /** "FLAC · 24-bit · 96 kHz" or "MP3 · 192 kbps". */
    fun quality(t: TrackEntity): String = listOfNotNull(
        codec(t.codec),
        if (Formats.isLossless(t.codec)) t.bitDepth.takeIf { it > 0 }?.let { "$it-bit" } else "${(t.bitrate + 500) / 1000} kbps",
        khz(t.sampleRate).takeIf { Formats.isLossless(t.codec) },
    ).joinToString(" · ")
}
