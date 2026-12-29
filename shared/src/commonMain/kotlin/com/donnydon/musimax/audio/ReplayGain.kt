package com.donnydon.musimax.audio

import com.donnydon.musimax.data.db.TrackEntity

enum class GainMode { OFF, TRACK, ALBUM }

/** Evens out the volume between songs, using the measurements in their tags. */
object ReplayGain {
    data class Values(val trackGain: Float?, val trackPeak: Float?, val albumGain: Float?, val albumPeak: Float?)

    fun read(tags: Map<String, String>): Values {
        fun db(name: String) = tags[name]?.lowercase()?.replace("db", "")?.replace(',', '.')?.trim()?.toFloatOrNull()
            ?.takeIf { it in -60f..60f }
        fun peak(name: String) = tags[name]?.replace(',', '.')?.trim()?.toFloatOrNull()?.takeIf { it > 0f && it < 100f }
        // Opus counts in 1/256 dB, and from a reference 5 dB lower.
        fun r128(name: String) = tags[name]?.trim()?.toIntOrNull()?.let { it / 256f + 5f }?.takeIf { it in -60f..60f }
        return Values(
            db("replaygain_track_gain") ?: r128("r128_track_gain"), peak("replaygain_track_peak"),
            db("replaygain_album_gain") ?: r128("r128_album_gain"), peak("replaygain_album_peak"),
        )
    }

    /** The volume factor for a song. Songs without measurements only get [untaggedDb]. */
    fun factor(track: TrackEntity, mode: GainMode, preampDb: Float, untaggedDb: Float): Float {
        if (mode == GainMode.OFF) return 1f
        val album = mode == GainMode.ALBUM
        val gain = (if (album) track.albumGain ?: track.trackGain else track.trackGain ?: track.albumGain)
            ?: return SoundProcessor.dbToFactor(untaggedDb.coerceAtMost(0f))
        val peak = if (album) track.albumPeak ?: track.trackPeak else track.trackPeak ?: track.albumPeak
        val factor = SoundProcessor.dbToFactor(gain + preampDb)
        // Never louder than the song's own peak allows.
        return if (peak != null && peak * factor > 1f) 1f / peak else factor
    }
}
