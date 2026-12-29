package com.donnydon.musimax

import androidx.compose.ui.awt.ComposeWindow
import com.donnydon.musimax.TestPlayer.Companion.wav
import com.donnydon.musimax.ui.AppModel
import com.donnydon.musimax.ui.DesktopPlatform
import com.donnydon.musimax.ui.Screen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.swing.Swing
import java.awt.Component
import java.awt.Container
import java.awt.event.InputEvent
import java.awt.event.MouseEvent
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** A real window, opened where nobody sees it. */
class WindowTest {
    private val t = TestPlayer()

    @AfterTest
    fun close() = t.close()

    @Test
    fun clicksReachTheRailAndThePlayerBar() {
        repeat(3) { wav(File(t.music, "Song $it.wav"), ShortArray(44100 * 20)) }
        t.player.play(t.scan())
        t.await("playing") { it.isPlaying }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Swing)
        val platform = DesktopPlatform(t.c, scope)
        val model = AppModel(t.c.music, t.player, t.c.settings, platform, scope).also { platform.model = it }
        lateinit var window: ComposeWindow
        runBlocking(Dispatchers.Swing) {
            window = ComposeWindow()
            window.focusableWindowState = false
            window.setBounds(-5000, -5000, 1180, 780)
            window.setContent { WindowContent(model, platform) }
            window.isVisible = true
        }
        Thread.sleep(1500)
        fun canvas(c: Component): Component? = if (c.javaClass.name.contains("Skia") && c !is Container) c else (c as? Container)?.components?.firstNotNullOfOrNull(::canvas)
        val target = canvas(window.contentPane) ?: window.contentPane.getComponentAt(100, 100)
        println("Target ${target.javaClass.name} ${target.width}x${target.height}")
        fun click(x: Int, y: Int) {
            for ((id, mask) in listOf(MouseEvent.MOUSE_MOVED to 0, MouseEvent.MOUSE_PRESSED to InputEvent.BUTTON1_DOWN_MASK, MouseEvent.MOUSE_RELEASED to 0)) {
                java.awt.EventQueue.invokeAndWait { target.dispatchEvent(MouseEvent(target, id, System.currentTimeMillis(), mask, x, y, 1, false, if (mask == 0 && id == MouseEvent.MOUSE_MOVED) 0 else MouseEvent.BUTTON1)) }
                Thread.sleep(50)
            }
            Thread.sleep(300)
        }
        try {
            click(target.width / 2 + 38, target.height - 60)
            t.await("the pause") { !it.isPlaying }
            click(40, target.height - 40)
            assertEquals<Any?>(Screen.Settings, model.stack.last())
        } finally {
            runBlocking(Dispatchers.Swing) { window.dispose() }
        }
    }
}
