package com.donnydon.musimax.playback

import android.content.Context
import android.net.Uri
import android.util.LruCache
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ForwardingExtractor
import androidx.media3.extractor.ForwardingExtractorOutput
import androidx.media3.extractor.ForwardingTrackOutput
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.SeekPoint
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.mp3.Mp3Extractor
import com.donnydon.musimax.audio.NativeAudio

/** Where each second of an MP3 file starts. Times are in microseconds. */
class Mp3Index(points: LongArray) {
    private val times = LongArray(points.size / 2) { points[2 * it] }
    private val positions = LongArray(points.size / 2) { points[2 * it + 1] }
    val durationUs = times.last()

    /** The last point at or before a time. The final pair marks the end, so it is never used. */
    fun pointFor(timeUs: Long): SeekPoint {
        val found = times.binarySearch(timeUs)
        val i = (if (found >= 0) found else -found - 2).coerceIn(0, maxOf(times.size - 2, 0))
        return SeekPoint(times[i], positions[i])
    }

    fun timeAt(position: Long): Long? = positions.binarySearch(position).takeIf { it >= 0 }?.let { times[it] }

    companion object {
        /** Indexing means reading the whole file, so recent songs are remembered. */
        private val cache = LruCache<Uri, Mp3Index>(40)

        fun of(context: Context, uri: Uri): Mp3Index? =
            cache.get(uri) ?: NativeAudio.mp3Index(context, uri)?.let(::Mp3Index)?.also { cache.put(uri, it) }
    }
}

/**
 * Media3's MP3 reader, but seeking by an exact index. Lyrics in a file with a
 * variable bitrate would otherwise drift after a seek.
 */
@UnstableApi
class IndexedMp3Extractor(private val index: Mp3Index) : ForwardingExtractor(Mp3Extractor()) {
    // After a seek Media3 estimates the time; this is how far off that is.
    private var landedAtUs = C.TIME_UNSET
    private var shiftUs = 0L

    override fun init(output: ExtractorOutput) = super.init(object : ForwardingExtractorOutput(output) {
        override fun track(id: Int, type: Int): TrackOutput = object : ForwardingTrackOutput(super.track(id, type)) {
            override fun durationUs(durationUs: Long) = super.durationUs(index.durationUs)

            override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
                if (landedAtUs != C.TIME_UNSET) {
                    shiftUs = landedAtUs - timeUs
                    landedAtUs = C.TIME_UNSET
                }
                super.sampleMetadata(timeUs + shiftUs, flags, size, offset, cryptoData)
            }
        }

        override fun seekMap(seekMap: SeekMap) = super.seekMap(object : SeekMap {
            override fun isSeekable() = true
            override fun getDurationUs() = index.durationUs

            override fun getSeekPoints(timeUs: Long) = SeekMap.SeekPoints(index.pointFor(timeUs))
        })
    })

    override fun seek(position: Long, timeUs: Long) {
        landedAtUs = index.timeAt(position) ?: 0
        shiftUs = 0
        super.seek(position, timeUs)
    }

    override fun getUnderlyingImplementation(): Extractor = this
}
