package com.donnydon.musimax.playback

import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.wav.WavExtractor
import kotlin.math.abs

/**
 * Reads the WAV stream of an FFmpeg song. Its length is declared before anything is decoded, so for
 * some formats it is only an estimate, on the long side. After the last song of a queue the player
 * would wait in silence until that much time has passed. So once the end of the sound has been
 * read, this gives the player the real length.
 */
@UnstableApi
class MeasuringWavExtractor : Extractor {
    private val wav = WavExtractor()
    private var output: ExtractorOutput? = null
    private var declared: SeekMap? = null

    override fun init(output: ExtractorOutput) {
        this.output = output
        wav.init(object : ExtractorOutput by output {
            override fun seekMap(seekMap: SeekMap) {
                declared = seekMap
                output.seekMap(seekMap)
            }
        })
    }

    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int {
        val result = wav.read(input, seekPosition)
        if (result == Extractor.RESULT_END_OF_INPUT) correct(input.position)
        return result
    }

    private fun correct(end: Long) {
        val map = declared ?: return
        // The sound's bytes run evenly with time, so two known points give the time of any other.
        val first = map.getSeekPoints(0).first
        val last = map.getSeekPoints(map.durationUs).first
        if (last.position <= first.position || end <= first.position) return
        val length = (last.timeUs.toDouble() * (end - first.position) / (last.position - first.position)).toLong()
        if (abs(length - map.durationUs) < 1_000) return
        val corrected = object : SeekMap {
            override fun isSeekable() = map.isSeekable
            override fun getDurationUs() = length
            override fun getSeekPoints(timeUs: Long) = map.getSeekPoints(timeUs)
        }
        declared = corrected
        output?.seekMap(corrected)
    }

    override fun sniff(input: ExtractorInput): Boolean = wav.sniff(input)
    override fun seek(position: Long, timeUs: Long) = wav.seek(position, timeUs)
    override fun release() = wav.release()
}
