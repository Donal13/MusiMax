package com.donnydon.musimax.audio

import android.content.Context
import android.net.Uri

/** The bundled FFmpeg: reads tags, and decodes formats Android can't play. */
object NativeAudio {
    init {
        System.loadLibrary("musimax")
    }

    private fun open(context: Context, uri: Uri): Int? = context.contentResolver.openFileDescriptor(uri, "r")?.detachFd()

    /** A file's format and tags, or null if it holds no audio we understand. */
    fun probe(context: Context, uri: Uri): ProbeResult? = open(context, uri)?.let(::nativeProbe)?.let(ProbeResult::parse)

    /** The artwork embedded in a file, as the original JPEG or PNG. */
    fun cover(context: Context, uri: Uri): ByteArray? = open(context, uri)?.let(::nativeCover)

    /** Pairs of time (microseconds) and byte position through an MP3 file. Reads all of it. */
    fun mp3Index(context: Context, uri: Uri): LongArray? = open(context, uri)?.let(::nativeMp3Index)

    fun openDecoder(context: Context, uri: Uri): PcmDecoder? =
        open(context, uri)?.let { nativeOpen(it, false) }?.takeIf { it != 0L }?.let { PcmDecoder(it) }

    /** Decodes a file to 16-bit PCM. Not thread-safe; close when done. */
    class PcmDecoder internal constructor(private var handle: Long) : AutoCloseable {
        val sampleRate = nativeSampleRate(handle)
        val channels = nativeChannels(handle)
        val durationMs = nativeDurationMs(handle)
        /** Length in samples where the file states it exactly, or 0. */
        val exactLength = nativeExactLength(handle)
        val frameBytes = channels * 2

        fun seek(sample: Long): Boolean = nativeSeek(handle, sample)

        /** Returns bytes read, 0 at the end, or -1 if nothing in the file could be decoded. */
        fun read(buffer: ByteArray, offset: Int, length: Int): Int = nativeRead(handle, buffer, offset, length)

        override fun close() {
            if (handle != 0L) nativeClose(handle)
            handle = 0
        }
    }

    // Each of these takes ownership of the file descriptor.
    private external fun nativeProbe(fd: Int): ByteArray?
    private external fun nativeCover(fd: Int): ByteArray?
    private external fun nativeMp3Index(fd: Int): LongArray?
    private external fun nativeOpen(fd: Int, asFloat: Boolean): Long

    private external fun nativeSampleRate(handle: Long): Int
    private external fun nativeChannels(handle: Long): Int
    private external fun nativeDurationMs(handle: Long): Long
    private external fun nativeExactLength(handle: Long): Long
    private external fun nativeSeek(handle: Long, sample: Long): Boolean
    private external fun nativeRead(handle: Long, buffer: ByteArray, offset: Int, length: Int): Int
    private external fun nativeClose(handle: Long)
}
