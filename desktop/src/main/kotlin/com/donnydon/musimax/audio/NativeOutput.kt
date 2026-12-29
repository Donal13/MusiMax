package com.donnydon.musimax.audio

/**
 * A stream to the sound card that takes stereo floats at any rate. Places in it count frames at
 * the device's [rate] since it was opened. One thread at a time, apart from [volume].
 */
class SoundOut private constructor(private var handle: Long) : AutoCloseable {
    /** What the device runs at. */
    val rate = NativeOutput.nativeRate(handle)

    /** The place that is being heard. */
    val played: Long get() = NativeOutput.nativePlayed(handle)

    /** How many frames can be written now. */
    val space: Int get() = NativeOutput.nativeSpace(handle)

    /** How often the sound ran out. */
    val underruns: Int get() = NativeOutput.nativeUnderruns(handle)

    /** False while stopped, and after the device has gone. */
    val running: Boolean get() = NativeOutput.nativeRunning(handle)

    /** True if the device asked for wasn't there, and this is the default one instead. */
    var standsIn = false

    var volume = 1f
        set(value) {
            field = value
            NativeOutput.nativeVolume(handle, value)
        }

    fun start(): Boolean = NativeOutput.nativeStart(handle)

    /** Fades out and stops. What was written stays for the next [start]. */
    fun stop() = NativeOutput.nativeStop(handle)

    /** Adds [frames] frames at [rate]. Leave room for them. Returns the place where they end. */
    fun write(samples: FloatArray, frames: Int, rate: Int): Long = NativeOutput.nativeWrite(handle, samples, frames, rate)

    /** Nothing follows: gives out the last samples held back for resampling. */
    fun finish(): Long = NativeOutput.nativeFinish(handle)

    /** Drops what hasn't been heard yet. Returns the place where the next sound will be. */
    fun flush(fadeIn: Boolean): Long = NativeOutput.nativeFlush(handle, fadeIn)

    /** For tests: everything a silent output has played. */
    fun captured(): FloatArray = NativeOutput.nativeCaptured(handle)

    /** For the visuals, from any thread: what is about to be heard, before the volume. Returns how many frames, 0 in silence. */
    @Synchronized
    fun peek(samples: FloatArray, frames: Int): Int = if (handle == 0L) 0 else NativeOutput.nativePeek(handle, samples, frames)

    @Synchronized
    override fun close() {
        if (handle != 0L) NativeOutput.nativeClose(handle)
        handle = 0
    }

    companion object {
        /** Opens a device by name, or the system's default. Null if there is no such device. */
        fun open(device: String = ""): SoundOut? =
            NativeOutput.nativeOpen(device.toByteArray(), false, 0).takeIf { it != 0L }?.let(::SoundOut)

        /** Plays to nowhere in real time, for tests. */
        fun silent(rate: Int): SoundOut = SoundOut(NativeOutput.nativeOpen(ByteArray(0), true, rate))

        fun devices(): List<String> = NativeOutput.nativeDevices().decodeToString().lines().filter { it.isNotEmpty() }.distinct()
    }
}

internal object NativeOutput {
    init {
        NativeLibrary.load()
    }

    external fun nativeDevices(): ByteArray
    external fun nativeOpen(name: ByteArray, silent: Boolean, silentRate: Int): Long
    external fun nativeRate(handle: Long): Int
    external fun nativePlayed(handle: Long): Long
    external fun nativeSpace(handle: Long): Int
    external fun nativeUnderruns(handle: Long): Int
    external fun nativeRunning(handle: Long): Boolean
    external fun nativeVolume(handle: Long, volume: Float)
    external fun nativeStart(handle: Long): Boolean
    external fun nativeStop(handle: Long)
    external fun nativeFlush(handle: Long, fadeIn: Boolean): Long
    external fun nativeFinish(handle: Long): Long
    external fun nativeWrite(handle: Long, samples: FloatArray, frames: Int, rate: Int): Long
    external fun nativePeek(handle: Long, samples: FloatArray, frames: Int): Int
    external fun nativeCaptured(handle: Long): FloatArray
    external fun nativeClose(handle: Long)
    external fun nativeLeave()
}
