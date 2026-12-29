package com.donnydon.musimax.visuals

import java.io.File
import java.util.zip.ZipFile
import kotlin.random.Random

/**
 * The presets that come with MusiMax, as `tools/projectm/presets.py` packs them. A name looks like a path, which says
 * where the preset is from. The archive holds the list of names, and the presets in groups with a zero between them.
 */
class Presets(archive: File) : AutoCloseable {
    private val zip = ZipFile(archive)
    val all: List<String> = part("names").decodeToString().split('\n')
    private val places = all.withIndex().associate { it.value to it.index }

    /** Those that Winamp had. */
    val classics: List<String> = all.filter { it.startsWith("Winamp/") }

    fun read(name: String): ByteArray {
        val at = places.getValue(name)
        val group = part("${at / GROUP}")
        var start = 0
        repeat(at % GROUP) { start = group.indexOf(0, start) + 1 }
        return group.copyOfRange(start, group.indexOf(0, start))
    }

    private fun part(name: String) = zip.getInputStream(zip.getEntry(name)).use { it.readBytes() }

    private fun ByteArray.indexOf(value: Byte, from: Int): Int {
        for (i in from until size) if (this[i] == value) return i
        return size
    }

    override fun close() = zip.close()

    companion object {
        private const val GROUP = 32

        /** What to show the listener. */
        fun title(name: String) = name.substringAfterLast('/').removeSuffix(".milk").trim()
    }
}

/** All of them in a random order, in which one can go forward and back. */
class PresetOrder(names: List<String>, first: String? = null, random: Random = Random) {
    private val order = names.shuffled(random).toMutableList().also { if (first != null && it.remove(first)) it.add(0, first) }
    private var at = 0
    val current: String get() = order[at]

    fun move(by: Int): String {
        at = (at + by).mod(order.size)
        return current
    }
}
