package com.donnydon.musimax.audio

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.donnydon.musimax.data.db.TrackEntity
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Presents a song FFmpeg can decode as one WAV file, so the player seeks in it by byte position.
 * A song from a cue sheet is cut out exactly to the sample, which lets it run into the next one
 * without a gap.
 */
@UnstableApi
class FfmpegDataSource(private val context: Context) : BaseDataSource(/* isNetwork = */ false) {
    private var decoder: NativeAudio.PcmDecoder? = null
    private var uri: Uri? = null
    private var header = ByteArray(0)
    private var headerAt = 0
    private var skipBytes = 0
    /** Bytes until the song ends, when that is before the file does. */
    private var left = Long.MAX_VALUE
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        val source = dataSpec.uri.getQueryParameter("src")?.let(Uri::parse) ?: throw IOException("Not an FFmpeg address")
        fun number(name: String) = dataSpec.uri.getQueryParameter(name)?.toLongOrNull() ?: 0
        val d = try {
            NativeAudio.openDecoder(context, source)
        } catch (e: SecurityException) {
            throw IOException("No access to $source", e)
        } ?: throw IOException("FFmpeg can't open $source")
        decoder = d

        fun samples(ms: Long) = ms * d.sampleRate / 1000
        val start = samples(number("start"))
        val exact = d.exactLength.takeIf { it > 0 && number("exact") == 1L }
        val length = when {
            number("end") > 0 -> samples(number("end")) - start
            exact != null -> exact - start
            // The scan's length, plus a little in case it is short. MeasuringWavExtractor corrects it at the end.
            else -> samples((number("ms").takeIf { it > 0 } ?: (d.durationMs - number("start"))) + SLACK_MS)
        }.coerceAtLeast(1)
        header = wavHeader(d.sampleRate, d.channels, length)

        val into = (dataSpec.position - header.size).coerceAtLeast(0)
        headerAt = dataSpec.position.coerceAtMost(header.size.toLong()).toInt()
        skipBytes = (into % d.frameBytes).toInt()
        val first = into / d.frameBytes
        left = (length - first).coerceAtLeast(0) * d.frameBytes
        if (start + first > 0 && !d.seek(start + first)) throw IOException("Can't seek in $source")
        opened = true
        transferStarted(dataSpec)
        return dataSpec.length.takeIf { it != C.LENGTH_UNSET.toLong() } ?: C.LENGTH_UNSET.toLong()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (headerAt < header.size) {
            val n = minOf(length, header.size - headerAt)
            header.copyInto(buffer, offset, headerAt, headerAt + n)
            headerAt += n
            bytesTransferred(n)
            return n
        }
        val d = decoder ?: throw IOException("Closed")
        while (skipBytes > 0) {
            val n = d.read(ByteArray(skipBytes), 0, skipBytes)
            if (n <= 0) break
            skipBytes -= n
            left -= n
        }
        if (left <= 0) return C.RESULT_END_OF_INPUT
        val n = d.read(buffer, offset, minOf(length.toLong(), left).toInt())
        if (n < 0) throw IOException("FFmpeg couldn't decode any audio")
        if (n == 0) {
            left = 0
            return C.RESULT_END_OF_INPUT
        }
        left -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        uri = null
        decoder?.close()
        decoder = null
        if (opened) {
            opened = false
            transferEnded()
        }
    }

    class Factory(private val context: Context) : DataSource.Factory {
        override fun createDataSource(): DataSource = FfmpegDataSource(context)
    }

    companion object {
        private const val SCHEME = "musimax-pcm"
        private const val HEADER_BYTES = 12 + 36 + 24 + 8
        private const val SLACK_MS = 2_000L

        fun wrap(t: TrackEntity): Uri = Uri.Builder().scheme(SCHEME).authority("file")
            .appendQueryParameter("src", t.uri)
            .appendQueryParameter("start", t.startMs.toString())
            .appendQueryParameter("end", t.endMs.toString())
            .appendQueryParameter("ms", t.durationMs.toString())
            .appendQueryParameter("exact", if (Formats.isLossless(t.codec)) "1" else "0")
            .build()

        fun isWrapped(uri: Uri?): Boolean = uri?.scheme == SCHEME

        /** An RF64 header: WAV with 64-bit sizes, so long recordings pass WAV's 4 GB limit. */
        internal fun wavHeader(sampleRate: Int, channels: Int, samples: Long): ByteArray {
            val frameBytes = channels * 2
            val dataSize = samples * frameBytes
            val b = ByteBuffer.allocate(HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN)
            fun tag(s: String) = b.put(s.toByteArray(Charsets.US_ASCII))
            tag("RF64"); b.putInt(-1); tag("WAVE")
            tag("ds64"); b.putInt(28)
            b.putLong(HEADER_BYTES - 8 + dataSize)
            b.putLong(dataSize)
            b.putLong(samples)
            b.putInt(0)
            tag("fmt "); b.putInt(16)
            b.putShort(1); b.putShort(channels.toShort())
            b.putInt(sampleRate); b.putInt(sampleRate * frameBytes)
            b.putShort(frameBytes.toShort()); b.putShort(16)
            tag("data"); b.putInt(-1)
            return b.array()
        }
    }
}
