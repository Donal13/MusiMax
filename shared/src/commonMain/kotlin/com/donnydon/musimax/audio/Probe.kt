package com.donnydon.musimax.audio

import com.donnydon.musimax.data.db.Engine

/** What FFmpeg found out about one file. Tag names are lower case. */
data class ProbeResult(
    val format: String,
    val codec: String,
    val durationMs: Long,
    val sampleRate: Int = 0,
    val channels: Int = 0,
    val bitrate: Int = 0,
    val bitDepth: Int = 0,
    val variableBitrate: Boolean = false,
    val drmProtected: Boolean = false,
    val decodable: Boolean = true,
    val hasCover: Boolean = false,
    val tags: Map<String, String> = emptyMap(),
) {
    companion object {
        /** Reads the bridge's answer: names and values, each a 4-byte length and then the text. */
        fun parse(bytes: ByteArray): ProbeResult {
            val fields = HashMap<String, String>()
            val tags = LinkedHashMap<String, String>()
            var at = 0
            fun text(): String {
                var n = 0
                repeat(4) { n = (n shl 8) or (bytes[at++].toInt() and 0xFF) }
                return Text.decode(bytes.copyOfRange(at, at + n)).also { at += n }
            }
            while (at < bytes.size) {
                val key = text()
                val value = text()
                if (key.startsWith("tag:")) {
                    val name = key.removePrefix("tag:").trim().lowercase()
                    if (value.isNotBlank()) tags[name] = value.trim()
                } else {
                    fields[key] = value
                }
            }
            fun int(name: String) = fields[name]?.toLongOrNull()?.coerceIn(0, Int.MAX_VALUE.toLong())?.toInt() ?: 0
            return ProbeResult(
                format = fields["format"].orEmpty(),
                codec = fields["codec"].orEmpty(),
                durationMs = fields["durationMs"]?.toLongOrNull() ?: 0,
                sampleRate = int("sampleRate"),
                channels = int("channels"),
                bitrate = int("bitrate"),
                bitDepth = int("bitDepth"),
                variableBitrate = fields["vbr"] == "1",
                drmProtected = fields["protected"] == "1",
                decodable = fields["decodable"] == "1",
                hasCover = fields["cover"] == "1",
                tags = tags,
            )
        }
    }
}

object Text {
    // What Windows-1252 has where Latin-1 has control characters.
    private const val HIGH = "€\u0081‚ƒ„…†‡ˆ‰Š‹Œ\u008DŽ\u008F\u0090‘’“”•–—˜™š›œ\u009DžŸ"

    /** Old tags, lyrics and cue sheets are often in the Windows code page rather than UTF-8. */
    fun decode(data: ByteArray): String {
        fun at(i: Int) = data[i].toInt() and 0xFF
        if (data.size >= 2) {
            val little = at(0) == 0xFF && at(1) == 0xFE
            if (little || (at(0) == 0xFE && at(1) == 0xFF)) {
                val chars = CharArray((data.size - 2) / 2) { i ->
                    val a = at(2 + i * 2)
                    val b = at(3 + i * 2)
                    (if (little) (b shl 8) or a else (a shl 8) or b).toChar()
                }
                return chars.concatToString()
            }
        }
        val utf8 = data.decodeToString()
        if ('\uFFFD' !in utf8) return utf8.removePrefix("\uFEFF")
        return CharArray(data.size) { i -> at(i).let { if (it in 0x80..0x9F) HIGH[it - 0x80] else it.toChar() } }
            .concatToString()
    }
}

object Formats {
    /** File types the library scan picks up. */
    val AUDIO_EXTENSIONS: Set<String> = setOf(
        "mp3", "mp2", "mp1", "mpga", "m4a", "m4b", "m4p", "mp4", "aac", "adts", "3gp", "3ga", "caf",
        "ogg", "oga", "opus", "spx", "flac", "wav", "wave", "w64", "rf64", "aif", "aiff", "aifc", "au", "snd",
        "wma", "asf", "xwma", "mka", "webm", "ape", "wv", "mpc", "mp+", "mpp", "tta", "tak", "shn", "alac",
        "ac3", "eac3", "ec3", "dts", "dtshd", "thd", "amr", "awb", "ra", "rm", "ram", "oma", "aa3", "qcp",
        "dsf", "dff", "voc",
    )
    val IMAGE_EXTENSIONS: Set<String> = setOf("jpg", "jpeg", "png", "webp")

    /**
     * Containers and codecs, by FFmpeg's names, that every supported Android version plays well.
     * Anything else goes to FFmpeg, as does a file Android trips over.
     */
    private val nativePairs: Map<String, Set<String>> = mapOf(
        "mp3" to setOf("mp3"),
        "mov" to setOf("aac", "mp3", "flac", "opus"),
        "ogg" to setOf("vorbis", "opus", "flac"),
        "flac" to setOf("flac"),
        "wav" to setOf("pcm_s16le", "pcm_u8", "pcm_s24le", "pcm_f32le"),
        "matroska" to setOf("aac", "mp3", "vorbis", "opus", "flac"),
    )

    fun engineFor(probe: ProbeResult): Engine {
        // FFmpeg names some containers as lists, such as "mov,mp4,m4a,3gp,3g2,mj2".
        val native = probe.codec in nativePairs[probe.format.substringBefore(',')].orEmpty() && probe.channels in 1..2
        return if (native) Engine.NATIVE else Engine.FFMPEG
    }

    fun extension(name: String): String = name.substringAfterLast('.', "").lowercase()

    private val lossless = setOf("flac", "alac", "ape", "wavpack", "tta", "tak", "shorten", "truehd", "mlp", "wmalossless", "als")

    fun isLossless(codec: String) = codec in lossless || codec.startsWith("pcm_") || codec.startsWith("dsd_")
}
