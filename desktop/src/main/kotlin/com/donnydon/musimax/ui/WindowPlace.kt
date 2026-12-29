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

/** Where the windows were and how large, so they open there again. */
@Serializable
data class WindowPlace(
    val x: Int? = null, val y: Int? = null, val width: Int = 1180, val height: Int = 780, val maximized: Boolean = false,
    val miniX: Int? = null, val miniY: Int? = null,
) {
    fun window() = WindowState(
        placement = if (maximized) WindowPlacement.Maximized else WindowPlacement.Floating,
        position = position(x, y, width) ?: WindowPosition(Alignment.Center), size = DpSize(width.dp, height.dp),
    )

    fun miniWindow() = WindowState(position = position(miniX, miniY, MINI.width.value.toInt()) ?: WindowPosition(Alignment.BottomEnd), size = MINI)

    /** Null if there is none, or if it is out of sight, for example because a second screen has gone. */
    private fun position(x: Int?, y: Int?, width: Int): WindowPosition? {
        if (x == null || y == null) return null
        val top = Rectangle(x + 40, y, (width - 80).coerceAtLeast(1), 30)
        val screens = GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.map { it.defaultConfiguration.bounds }
        return WindowPosition(x.dp, y.dp).takeIf { screens.any { it.intersection(top).run { width > 80 && height > 10 } } }
    }

    /** With where the windows are now. */
    fun after(window: WindowState, mini: WindowState): WindowPlace {
        val at = window.position
        val small = mini.position.takeIf { it is WindowPosition.Absolute }
        val place = copy(miniX = small?.x?.value?.toInt() ?: miniX, miniY = small?.y?.value?.toInt() ?: miniY, maximized = window.placement == WindowPlacement.Maximized)
        // A maximized window says nothing about how large it was before.
        return if (place.maximized || at !is WindowPosition.Absolute) place
        else place.copy(x = at.x.value.toInt(), y = at.y.value.toInt(), width = window.size.width.value.toInt(), height = window.size.height.value.toInt())
    }

    fun save(file: File) {
        runCatching { file.writeText(Settings.json.encodeToString(this)) }
    }

    companion object {
        private val MINI = DpSize(380.dp, 92.dp)
        fun read(file: File): WindowPlace = runCatching { Settings.json.decodeFromString<WindowPlace>(file.readText()) }.getOrNull() ?: WindowPlace()
    }
}
