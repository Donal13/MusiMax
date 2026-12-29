package com.donnydon.musimax.audio

import java.io.File

/** The app's native library, which comes with the program. */
internal object NativeLibrary {
    val windows = System.getProperty("os.name").startsWith("Windows")

    init {
        val folder = System.getProperty("compose.application.resources.dir") ?: error("No resources folder")
        System.load(File(folder, if (windows) "musimax.dll" else "libmusimax.so").absolutePath)
    }

    fun load() = Unit
}

/** The bundled FFmpeg: reads tags and decodes everything the desktop plays. */
object NativeAudio {
    init {
        NativeLibrary.load()
    }

    private fun open(path: String): Int? = nativeOpenFile(systemName(path)).takeIf { it >= 0 }

    /** A path as the system wants it, ending in a zero. */
    private fun systemName(path: String): ByteArray {
        if (!NativeLibrary.windows) return "$path\u0000".toByteArray()
        val long = when {
            path.length < 248 || path.startsWith("\\\\?\\") -> path
            path.startsWith("\\\\") -> "\\\\?\\UNC\\" + path.drop(2)
            else -> "\\\\?\\$path"
        }
        return "$long\u0000".toByteArray(Charsets.UTF_16LE)
    }

    /** A file's format and tags, or null if it holds no audio we understand. */
    fun probe(path: String): ProbeResult? = open(path)?.let(::nativeProbe)?.let(ProbeResult::parse)

    /** The artwork embedded in a file, as the original JPEG or PNG. */
    fun cover(path: String): ByteArray? = open(path)?.let(::nativeCover)

    fun openDecoder(path: String): Decoder? = open(path)?.let { nativeOpen(it, true) }?.takeIf { it != 0L }?.let { Decoder(it) }

    /** Decodes a file to floats, mono or stereo, at its own sample rate. Not thread-safe; close when done. */
    class Decoder internal constructor(private var handle: Long) : AutoCloseable {
        val sampleRate = nativeSampleRate(handle)
        val channels = nativeChannels(handle)

        fun seek(sample: Long): Boolean = nativeSeek(handle, sample)

        /** Returns the number of frames read, 0 at the end, or -1 if nothing in the file could be decoded. */
        fun read(samples: FloatArray, frames: Int): Int = nativeReadFloats(handle, samples, frames)

        override fun close() {
            if (handle != 0L) nativeClose(handle)
            handle = 0
        }
    }

    private external fun nativeOpenFile(name: ByteArray): Int

    // Each of these takes ownership of the file descriptor.
    private external fun nativeProbe(fd: Int): ByteArray?
    private external fun nativeCover(fd: Int): ByteArray?
    private external fun nativeOpen(fd: Int, asFloat: Boolean): Long

    private external fun nativeSampleRate(handle: Long): Int
    private external fun nativeChannels(handle: Long): Int
    private external fun nativeSeek(handle: Long, sample: Long): Boolean
    private external fun nativeReadFloats(handle: Long, samples: FloatArray, frames: Int): Int
    private external fun nativeClose(handle: Long)
}
