package com.donnydon.musimax.ui

import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import com.donnydon.musimax.data.settings.Settings
import kotlinx.serialization.Serializable
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import java.io.File

/**
 * Where the windows were and how large, so they open there again. It is saved while the program ends,
 * when nothing may ask for the screen any more: Windows wouldn't answer. That goes for default values too.
 */
@Serializable
data class WindowPlace(
    val x: Int? = null, val y: Int? = null, val width: Int? = null, val height: Int? = null, val maximized: Boolean = false,
    val miniX: Int? = null, val miniY: Int? = null,
) {
    fun window(): WindowState {
        val size = DpSize((width ?: first(1180, screen.width)).dp, (height ?: first(780, screen.height)).dp)
        return WindowState(
            placement = if (maximized) WindowPlacement.Maximized else WindowPlacement.Floating,
            position = position(x, y, size) ?: WindowPosition(Alignment.Center), size = size,
        )
    }

    fun miniWindow() = WindowState(position = position(miniX, miniY, MINI) ?: corner(), size = MINI)

    private fun corner() = screen.run { WindowPosition((x + width).dp - MINI.width, (y + height).dp - MINI.height) }

    /** Null if there is none, or if it is out of sight, for example because a second screen has gone. */
    private fun position(x: Int?, y: Int?, size: DpSize): WindowPosition? {
        if (x == null || y == null) return null
        val top = Rectangle(x + 40, y, (size.width.value.toInt() - 80).coerceAtLeast(1), 30)
        val screens = GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.map { it.defaultConfiguration.bounds }
        return WindowPosition(x.dp, y.dp).takeIf { screens.any { it.intersection(top).run { width > 80 && height > 10 } } }
    }

    /** With where the window is now, and [mini] if that has moved. */
    fun after(window: WindowState, mini: WindowPosition?): WindowPlace {
        // Closed while the visuals filled the screen: it opens as it did last time.
        if (window.placement == WindowPlacement.Fullscreen) return copy(miniX = mini?.x?.value?.toInt() ?: miniX, miniY = mini?.y?.value?.toInt() ?: miniY)
        val at = window.position
        val place = copy(miniX = mini?.x?.value?.toInt() ?: miniX, miniY = mini?.y?.value?.toInt() ?: miniY, maximized = window.placement == WindowPlacement.Maximized)
        // A maximized window says nothing about how large it was before.
        return if (place.maximized || at !is WindowPosition.Absolute) place
        else place.copy(x = at.x.value.toInt(), y = at.y.value.toInt(), width = window.size.width.value.toInt(), height = window.size.height.value.toInt())
    }

    fun save(file: File) {
        runCatching { file.writeText(Settings.json.encodeToString(this)) }
    }

    companion object {
        private val MINI = DpSize(380.dp, 92.dp) * LinuxLook.zoom

        /** The part of the screen that no panels cover. */
        private val screen: Rectangle get() = GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds

        /** How large the window is the very first time. */
        private fun first(size: Int, most: Int) = minOf((size * LinuxLook.zoom).toInt(), most * 9 / 10)

        fun read(file: File): WindowPlace = runCatching { Settings.json.decodeFromString<WindowPlace>(file.readText()) }.getOrNull() ?: WindowPlace()
    }
}
