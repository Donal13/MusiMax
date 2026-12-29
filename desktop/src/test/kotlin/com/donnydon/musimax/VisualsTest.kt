package com.donnydon.musimax

import com.donnydon.musimax.visuals.NativeVisuals
import com.donnydon.musimax.visuals.PresetOrder
import com.donnydon.musimax.visuals.Presets
import com.donnydon.musimax.visuals.Visuals
import org.jetbrains.skia.Data
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The visuals, where there are any. They need a graphics card with OpenGL 3.3. */
class VisualsTest {
    private val folder = Visuals.folder

    @Test
    fun theOrderGoesBothWays() {
        val names = List(20) { "$it" }
        val o = PresetOrder(names, "7", Random(1))
        assertEquals("7", o.current)
        val there = List(5) { o.move(1) }
        assertEquals(there.dropLast(1).reversed() + "7", List(5) { o.move(-1) })
        assertEquals(names.toSet(), List(20) { o.move(1) }.toSet(), "Each comes once a round")
        assertTrue(PresetOrder(names, "gone").current in names)
    }

    @Test
    fun allPresetsCanBeRead() {
        Presets(File(folder ?: return, "presets.zip")).use { p ->
            assertTrue(p.all.size > 9_000 && p.classics.size > 500, "${p.all.size} presets, ${p.classics.size} from Winamp")
            assertEquals(p.all.size, p.all.toSet().size)
            for (name in p.all.shuffled(Random(2)).take(300) + p.all.first() + p.all.last()) {
                val text = p.read(name).toString(Charsets.ISO_8859_1)
                assertTrue("[preset00]" in text && "fDecay" in text && '\u0000' !in text, name)
            }
            assertEquals("Flexi - truly soulful spiral", Presets.title("Winamp/Flexi - truly soulful spiral.milk"))
        }
    }

    /** A handful of them; tools/projectm/presets.py says how to try them all. */
    @Test
    fun presetsLoad() {
        val textures = File(folder ?: return, "textures")
        val failed = ArrayList<String>()
        thread {
            val handle = NativeVisuals.open(textures)
            println(NativeVisuals.nativeCard().decodeToString())
            val picture = Data.makeUninitialized(320 * 180 * 4)
            Presets(File(folder, "presets.zip")).use { p ->
                for (name in p.all.shuffled().take(60)) {
                    val problem = NativeVisuals.nativeLoad(handle, p.read(name), 0.0, 30.0)
                    if (problem.isNotEmpty()) failed += "$name: ${problem.decodeToString()}"
                    NativeVisuals.nativeFrame(handle, 320, 180, FloatArray(1152), 576, picture.writableData())
                }
            }
            NativeVisuals.nativeClose(handle)
        }.join()
        assertEquals(emptyList(), failed)
    }

    @Test
    fun theyMoveToTheSoundAndChange() {
        var at = 0
        val hear = { out: FloatArray, n: Int ->
            for (i in 0 until n) { out[2 * i] = (sin(2 * PI * 110 * at / 44100) * 0.6).toFloat(); out[2 * i + 1] = out[2 * i]; at++ }
            n
        }
        val v = Visuals(folder ?: return, hear, { true }, Visuals.Choice(classics = true, locked = true))
        fun await(what: String, condition: () -> Boolean) {
            val end = System.nanoTime() + 15_000_000_000
            while (!condition()) {
                assertNull(v.problem)
                check(System.nanoTime() < end) { "Still waiting: $what" }
                v.draw(640, 360)
                Thread.sleep(8)
            }
        }
        try {
            await("a picture") { v.picture != null }
            val first = v.preset
            assertTrue(first.startsWith("Winamp/"))
            val seen = v.picture
            await("the next picture") { v.picture !== seen }
            v.next()
            await("another preset") { v.preset != first }
            val second = v.preset
            v.previous()
            await("the first again") { v.preset == first }
            v.next()
            await("the second again") { v.preset == second }
            // It goes on by itself, but only when it isn't locked.
            repeat(100) { v.draw(640, 360); Thread.sleep(12) }
            assertEquals(second, v.preset)
            v.choose(Visuals.Choice(classics = true, seconds = 1))
            await("a third by itself") { v.preset != second && v.preset != first }
            v.choose(Visuals.Choice(classics = false, locked = true))
            assertEquals(640 to 360, v.picture!!.let { it.width to it.height })
            // As large as asked for, up to what makes sense.
            while (v.picture!!.width == 640) { v.draw(3840, 2160); Thread.sleep(8) }
            assertTrue(v.picture!!.run { width * height in 900_000..5_000_000 && abs(width * 9 - height * 16) < 30 }, "${v.picture!!.width}x${v.picture!!.height}")
            repeat(60) { v.draw(3840, 2160); Thread.sleep(8) }
            println("%.1f ms per picture".format(v.cost))
            save(v.picture!!, "50 visual")
        } finally {
            v.close()
            v.join()
        }
        assertNotEquals("", v.preset)
    }

    private fun save(p: Visuals.Picture, name: String) {
        val pixels = org.jetbrains.skia.Bitmap().apply { allocPixels(p.image.imageInfo); p.image.readPixels(this, 0, 0) }.readPixels()!!
        val out = BufferedImage(p.width, p.height, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until p.height) for (x in 0 until p.width) {
            val i = ((p.height - 1 - y) * p.width + x) * 4
            out.setRGB(x, y, (pixels[i + 2].toInt() and 255 shl 16) or (pixels[i + 1].toInt() and 255 shl 8) or (pixels[i].toInt() and 255))
        }
        ImageIO.write(out, "png", File("build/screens").apply { mkdirs() }.resolve("$name.png"))
    }
}
