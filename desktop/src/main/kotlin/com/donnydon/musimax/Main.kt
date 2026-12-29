package com.donnydon.musimax

import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.draganddrop.dragData
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.application
import com.donnydon.musimax.system.LinuxMedia
import com.donnydon.musimax.system.NativeSystem
import com.donnydon.musimax.system.SingleInstance
import com.donnydon.musimax.system.WindowsMedia
import com.donnydon.musimax.ui.App
import com.donnydon.musimax.ui.AppModel
import com.donnydon.musimax.ui.DesktopPlatform
import com.donnydon.musimax.ui.LinuxLook
import com.donnydon.musimax.ui.MiniWindow
import com.donnydon.musimax.ui.TitleBarColors
import com.donnydon.musimax.ui.VisualsScreen
import com.donnydon.musimax.ui.WindowPlace
import com.donnydon.musimax.ui.appIcon
import com.donnydon.musimax.ui.shortcut
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.awt.AWTEvent
import java.awt.Dimension
import java.awt.Toolkit
import java.awt.event.MouseEvent
import java.io.File
import java.net.URI
import javax.swing.SwingUtilities

fun main() {
    val data = NativeSystem.dataFolder()
    val startedAgain = Channel<Unit>(Channel.CONFLATED)
    if (!SingleInstance.claim(data) { startedAgain.trySend(Unit) }) return

    val c = DesktopContainer(data)
    val placeFile = File(data, "window.json")
    val place = WindowPlace.read(placeFile)
    val state = place.window()
    val size = state.size
    val miniState = place.miniWindow()
    val miniStart = miniState.position
    // Runs after the window has closed, and also when the user logs out.
    Runtime.getRuntime().addShutdownHook(Thread {
        place.after(state, miniState.position.takeIf { it != miniStart }).save(placeFile)
        runBlocking { withTimeoutOrNull(3_000) { c.player.shutDown() } }
        NativeSystem.leave()
    })
    // Picks up songs added since last time. Known files aren't opened again.
    c.music.rescan()

    application {
        val scope = rememberCoroutineScope()
        val platform = remember { DesktopPlatform(c, scope) }
        val model = remember { AppModel(c.music, c.player, c.settings, platform, scope).also { platform.model = it } }
        var mini by remember { mutableStateOf(false) }
        var windowed by remember { mutableStateOf(state.placement) }
        platform.onMini = {
            platform.visualsOpen = false
            mini = true
        }
        platform.outOfSight = { state.isMinimized }
        // Full screen is only for the visuals.
        LaunchedEffect(platform.fullScreen) {
            if (platform.fullScreen) windowed = state.placement
            if (platform.fullScreen || state.placement == WindowPlacement.Fullscreen) state.placement = if (platform.fullScreen) WindowPlacement.Fullscreen else windowed
        }
        LaunchedEffect(Unit) {
            if (!NativeSystem.windows) LinuxMedia(c.player, c.music, c.settings, c.scope, { startedAgain.trySend(Unit) }, { scope.launch { exitApplication() } }).connect()
        }

        Window(
            ::exitApplication, state, visible = !mini, title = "MusiMax", icon = appIcon(),
            onPreviewKeyEvent = { shortcut(it, model, platform) },
            // Only what nothing in the window wanted: open sheets and dialogs close themselves.
            onKeyEvent = { it.key == Key.Escape && it.type == KeyEventType.KeyDown && platform.back() },
        ) {
            LaunchedEffect(Unit) {
                window.minimumSize = Dimension((420 * LinuxLook.zoom).toInt(), (520 * LinuxLook.zoom).toInt())
                platform.window = window.windowHandle
                mouseBack(window, platform)
                if (!NativeSystem.windows && !place.maximized) {
                    // Java guesses how wide the window's frame will be, and makes up for a wrong guess inside the window.
                    delay(300)
                    window.setSize(size.width.value.toInt(), size.height.value.toInt())
                }
                if (NativeSystem.windows) WindowsMedia(c.player, c.music).connect(window.windowHandle, c.scope)
                for (again in startedAgain) {
                    mini = false
                    state.isMinimized = false
                    window.toFront()
                    window.requestFocus()
                }
            }
            TitleBarColors(model, window)
            WindowContent(model, platform)
        }
        if (mini) MiniWindow(model, miniState, { mini = false }, ::exitApplication)
    }
}

@Composable
fun WindowContent(model: AppModel, platform: DesktopPlatform) =
    LinuxLook.Apply {
        Box(Modifier.fillMaxSize().folderDrop(platform)) {
            App(model)
            if (platform.visualsOpen) VisualsScreen(model, platform)
        }
    }

/** Lets the mouse's back button go back. Compose only knows five buttons, and on Linux Java counts turning the wheel sideways as two. */
private fun mouseBack(window: java.awt.Window, platform: DesktopPlatform) {
    val button = if (NativeSystem.windows) 4 else 6
    Toolkit.getDefaultToolkit().addAWTEventListener({ e ->
        if (e is MouseEvent && e.id == MouseEvent.MOUSE_PRESSED && e.button == button && SwingUtilities.getWindowAncestor(e.component) == window) platform.back()
    }, AWTEvent.MOUSE_EVENT_MASK)
}

/** Folders can be dropped onto the window to add them. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun Modifier.folderDrop(platform: DesktopPlatform): Modifier {
    val target = remember {
        object : DragAndDropTarget {
            override fun onDrop(event: DragAndDropEvent): Boolean {
                val files = (event.dragData() as? DragData.FilesList)?.readFiles().orEmpty().map { File(URI(it)) }
                val folders = files.map { if (it.isDirectory) it else it.parentFile }.distinct()
                folders.forEach(platform::add)
                return folders.isNotEmpty()
            }
        }
    }
    return dragAndDropTarget({ it.dragData() is DragData.FilesList }, target)
}
