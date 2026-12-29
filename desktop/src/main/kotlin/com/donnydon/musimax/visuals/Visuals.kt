package com.donnydon.musimax.visuals

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Data
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.LockSupport
import kotlin.concurrent.thread
import kotlin.math.sqrt

/**
 * The MilkDrop visuals. They are drawn on a thread of their own: OpenGL belongs to one thread, and
 * a preset that takes long to load must not hold up the window.
 */
class Visuals(
    private val folder: File,
    /** Fills in what is being heard, in stereo. Returns how much that is; 0 in silence. */
    private val hear: (FloatArray, Int) -> Int,
    private val playing: () -> Boolean,
    start: Choice,
) : AutoCloseable {
    /** What to show, and when to go on by itself. */
    data class Choice(val classics: Boolean = false, val locked: Boolean = false, val seconds: Int = 30, val preset: String = "")

    /** What can be drawn now. Its rows go from the bottom up. */
    class Picture(val image: Image, val width: Int, val height: Int)

    @Volatile private var choice = start

    /** The preset on show, and how many there are to choose from. */
    var preset by mutableStateOf("")
        private set
    var counts by mutableStateOf(0 to 0)
        private set
    var picture by mutableStateOf<Picture?>(null)
        private set

    /** Why there is nothing to see. */
    var problem by mutableStateOf<String?>(null)
        private set

    /** How long a picture took lately, in milliseconds. */
    @Volatile var cost = 0f
        private set

    private val commands = ConcurrentLinkedQueue<() -> Unit>()
    private val wanted = AtomicReference<Pair<Int, Int>?>()
    @Volatile private var closed = false

    // The thread's own.
    private lateinit var presets: Presets
    private lateinit var order: PresetOrder
    private var handle = 0L
    private var shownFor = 0L

    /** Graphics cards that can't keep up get a coarser picture. Each change of size starts the preset afresh, so it's rare. */
    private var coarser = 0
    private var waiting = 0f
    private var drawn = 0
    private val sound = FloatArray(SAMPLES * 2)

    private val worker = thread(name = "Visuals", isDaemon = true, block = ::run)

    /** Asks for the next picture, for a surface of this size. It appears in [picture]. */
    fun draw(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        wanted.set(width to height)
        LockSupport.unpark(worker)
    }

    fun next() = post { go(1, BLEND_SOON) }
    fun previous() = post { go(-1, BLEND_SOON) }

    fun choose(new: Choice) {
        val old = choice
        choice = new
        if (new.classics != old.classics) post {
            line(preset)
            if (order.current != preset) go(0, BLEND_SOON)
        }
        if (old.locked && !new.locked) post { shownFor = 0 }
    }

    private fun post(block: () -> Unit) {
        commands += block
        LockSupport.unpark(worker)
    }

    override fun close() {
        closed = true
        LockSupport.unpark(worker)
    }

    /** Waits until it has finished. */
    fun join() = worker.join(5_000)

    private fun run() {
        try {
            handle = NativeVisuals.open(File(folder, "textures"))
            presets = Presets(File(folder, "presets.zip"))
            counts = presets.all.size to presets.classics.size
            line(choice.preset)
            go(0, 0.0)
            var last = System.nanoTime()
            while (!closed) {
                while (true) (commands.poll() ?: break)()
                val size = wanted.getAndSet(null)
                if (size == null) {
                    LockSupport.parkNanos(100_000_000)
                    continue
                }
                val now = System.nanoTime()
                // Time stands still while nothing plays or nobody looks.
                if (playing()) shownFor += (now - last).coerceAtMost(200_000_000)
                last = now
                if (!choice.locked && shownFor > choice.seconds * 1_000_000_000L) go(1, BLEND)
                val scale = sqrt(MOST_PIXELS[coarser] / (size.first.toDouble() * size.second)).coerceAtMost(1.0)
                show((size.first * scale).toInt().coerceAtLeast(16), (size.second * scale).toInt().coerceAtLeast(16))
                cost += ((System.nanoTime() - now) / 1e6f - cost) * 0.05f
                drawn++
                if (drawn > 60 && waiting > 10 && coarser < MOST_PIXELS.lastIndex) {
                    coarser++
                    drawn = 0
                }
            }
        } catch (e: Throwable) {
            System.err.println("No visuals: $e")
            problem = e.message ?: e.toString()
        } finally {
            if (handle != 0L) NativeVisuals.nativeClose(handle)
            if (::presets.isInitialized) presets.close()
            picture = null
            buffers = emptyList()
        }
    }

    private fun line(first: String) {
        order = PresetOrder(if (choice.classics) presets.classics else presets.all, first)
    }

    /** Goes to another preset. Those that don't work are passed by. */
    private fun go(by: Int, blend: Double) {
        if (coarser > 0 && drawn > 60 && waiting < 3) coarser--
        drawn = 0
        var name = order.move(by)
        repeat(20) {
            val problem = NativeVisuals.nativeLoad(handle, presets.read(name), blend, choice.seconds.toDouble())
            if (problem.isEmpty()) {
                preset = name
                shownFor = 0
                return
            }
            System.err.println("Preset $name: ${problem.decodeToString()}")
            name = order.move(if (by < 0) -1 else 1)
        }
    }

    // ---- Pictures ----------------------------------------------------------------------------

    /** Memory for some pictures, used in turn: the window may still be drawing the last two. */
    private var buffers = emptyList<Data>()
    private var info = ImageInfo.makeUnknown(0, 0)
    private var turn = 0

    private fun show(width: Int, height: Int) {
        if (info.width != width || info.height != height) {
            info = ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.OPAQUE)
            buffers = List(BUFFERS) { Data.makeUninitialized(width * height * 4) }
        }
        val into = buffers[turn % BUFFERS]
        val waited = NativeVisuals.nativeFrame(handle, width, height, sound, hear(sound, SAMPLES), into.writableData())
        if (waited < 0) return
        waiting += (waited - waiting) * 0.05f
        turn++
        picture = Picture(Image.makeRaster(info, into, width * 4), width, height)
    }

    companion object {
        private const val SAMPLES = 576
        private const val BUFFERS = 4
        private val MOST_PIXELS = listOf(5_000_000.0, 2_300_000.0, 1_000_000.0)

        /** Seconds from one preset to the next: by itself, and when asked for. */
        private const val BLEND = 2.7
        private const val BLEND_SOON = 0.8

        /** Where the visuals' own files are. Null on systems that don't have them. */
        val folder: File? by lazy {
            System.getProperty("compose.application.resources.dir")?.let { File(it, "visuals") }?.takeIf { NativeVisuals.file.exists() && it.exists() }
        }
    }
}

/** projectM, in a library of its own. All calls come from the thread that opened it. */
object NativeVisuals {
    val file = File(System.getProperty("compose.application.resources.dir") ?: "", "musimax-visuals.dll")

    init {
        if (file.exists()) System.load(file.absolutePath)
    }

    /** Throws if this computer can't do it. */
    fun open(textures: File): Long = nativeOpen(textures.path.toByteArray())

    private external fun nativeOpen(textures: ByteArray): Long
    external fun nativeCard(): ByteArray

    /** Empty if the preset works, else what is wrong with it. */
    external fun nativeLoad(handle: Long, preset: ByteArray, blend: Double, seconds: Double): ByteArray

    /** Returns for how many milliseconds the graphics card was waited for, or -1 if there is no picture yet. */
    external fun nativeFrame(handle: Long, width: Int, height: Int, sound: FloatArray, samples: Int, out: Long): Float
    /** Keeps the screen on for now. */
    external fun nativeAwake()
    external fun nativeClose(handle: Long)
}
