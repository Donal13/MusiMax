package com.donnydon.musimax.playback

import android.content.Context
import android.os.Handler
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Timeline
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.MediaSource
import com.donnydon.musimax.audio.SoundProcessor
import com.donnydon.musimax.data.db.TrackEntity
import java.nio.ByteBuffer

/** Runs the shared [SoundProcessor] inside the player. */
@UnstableApi
class SoundAudioProcessor(private val sound: SoundProcessor) : BaseAudioProcessor() {
    private var samples = FloatArray(0)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        // Always active: switching the equalizer on then takes effect at once, without a break.
        return inputAudioFormat
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        if (inputAudioFormat.sampleRate > 0) sound.configure(inputAudioFormat.sampleRate, inputAudioFormat.channelCount)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytes = inputBuffer.remaining()
        if (bytes == 0) return
        val out = replaceOutputBuffer(bytes)
        if (sound.isIdle) {
            out.put(inputBuffer)
        } else {
            val n = bytes / 2
            if (samples.size < n) samples = FloatArray(n)
            for (i in 0 until n) samples[i] = inputBuffer.short / 32768f
            sound.process(samples, n / inputAudioFormat.channelCount)
            for (i in 0 until n) out.putShort(Math.round(samples[i] * 32768f).coerceIn(-32768, 32767).toShort())
        }
        out.flip()
    }
}

/**
 * An audio renderer that knows which song each buffer belongs to. The next song is decoded before
 * the current one ends, so volume levelling has to change with the sound, not with the display.
 */
@UnstableApi
private class SongAwareRenderer(
    context: Context,
    selector: MediaCodecSelector,
    fallback: Boolean,
    handler: Handler,
    listener: AudioRendererEventListener,
    sink: AudioSink,
    private val sound: SoundProcessor,
    private val gainOf: (TrackEntity) -> Float,
) : MediaCodecAudioRenderer(context, MediaCodecAdapter.Factory.getDefault(context), selector, fallback, handler, listener, sink) {
    /** Songs by the time offset of their stream, which is different for each. */
    private val songs = LinkedHashMap<Long, TrackEntity>()

    override fun onStreamChanged(formats: Array<out Format>, startPositionUs: Long, offsetUs: Long, mediaPeriodId: MediaSource.MediaPeriodId) {
        val timeline = timeline
        val period = timeline.getIndexOfPeriod(mediaPeriodId.periodUid)
        if (period != C.INDEX_UNSET) {
            val window = timeline.getPeriod(period, Timeline.Period()).windowIndex
            val entry = timeline.getWindow(window, Timeline.Window()).mediaItem.localConfiguration?.tag as? QueueEntry
            if (entry != null) songs[offsetUs] = entry.track
            while (songs.size > 8) songs.remove(songs.keys.first())
        }
        super.onStreamChanged(formats, startPositionUs, offsetUs, mediaPeriodId)
    }

    override fun processOutputBuffer(
        positionUs: Long, elapsedRealtimeUs: Long, codec: MediaCodecAdapter?, buffer: ByteBuffer?, bufferIndex: Int, bufferFlags: Int,
        sampleCount: Int, bufferPresentationTimeUs: Long, isDecodeOnlyBuffer: Boolean, isLastBuffer: Boolean, format: Format,
    ): Boolean {
        songs[outputStreamOffsetUs]?.let { sound.gain = gainOf(it) }
        return super.processOutputBuffer(
            positionUs, elapsedRealtimeUs, codec, buffer, bufferIndex, bufferFlags,
            sampleCount, bufferPresentationTimeUs, isDecodeOnlyBuffer, isLastBuffer, format,
        )
    }
}

@UnstableApi
class SoundRenderersFactory(
    context: Context,
    private val sound: SoundProcessor,
    private val gainOf: (TrackEntity) -> Float,
) : DefaultRenderersFactory(context) {
    init {
        setEnableDecoderFallback(true)
    }

    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean): AudioSink =
        DefaultAudioSink.Builder(context).setAudioProcessors(arrayOf(SoundAudioProcessor(sound))).build()

    override fun buildAudioRenderers(
        context: Context, extensionRendererMode: Int, mediaCodecSelector: MediaCodecSelector, enableDecoderFallback: Boolean,
        audioSink: AudioSink, eventHandler: Handler, eventListener: AudioRendererEventListener, out: ArrayList<Renderer>,
    ) {
        out += SongAwareRenderer(context, mediaCodecSelector, enableDecoderFallback, eventHandler, eventListener, audioSink, sound, gainOf)
    }
}
