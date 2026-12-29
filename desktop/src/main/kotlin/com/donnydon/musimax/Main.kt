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
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import com.donnydon.musimax.system.NativeSystem
import com.donnydon.musimax.system.SingleInstance
import com.donnydon.musimax.system.WindowsMedia
import com.donnydon.musimax.ui.App
import com.donnydon.musimax.ui.AppModel
import com.donnydon.musimax.ui.DesktopPlatform
import com.donnydon.musimax.ui.MiniWindow
import com.donnydon.musimax.ui.TitleBarColors
import com.donnydon.musimax.ui.WindowPlace
import com.donnydon.musimax.ui.appIcon
import com.donnydon.musimax.ui.shortcut
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.awt.Dimension
import java.io.File
import java.net.URI

fun main() {
    val data = NativeSystem.dataFolder()
    val startedAgain = Channel<Unit>(Channel.CONFLATED)
    if (!SingleInstance.claim(data) { startedAgain.trySend(Unit) }) return

    val c = DesktopContainer(data)
    val media = if (NativeSystem.windows) WindowsMedia(c.player, c.music) else null
    val placeFile = File(data, "window.json")
    val place = WindowPlace.read(placeFile)
    // Picks up songs added since last time. Known files aren't opened again.
    c.music.rescan()

    application {
        val scope = rememberCoroutineScope()
        val platform = remember { DesktopPlatform(c, scope) }
        val model = remember { AppModel(c.music, c.player, c.settings, platform, scope).also { platform.model = it } }
        var mini by remember { mutableStateOf(false) }
        val state = remember { place.window() }
        val miniState = remember { place.miniWindow() }
        val quit = {
            place.after(state, miniState).save(placeFile)
            runBlocking { withTimeoutOrNull(3_000) { c.player.shutDown() } }
            exitApplication()
        }
        platform.onMini = { mini = true }

        Window(
            quit, state, visible = !mini, title = "MusiMax", icon = appIcon(),
            onPreviewKeyEvent = { shortcut(it, model, platform) },
            // Only what nothing in the window wanted: open sheets and dialogs close themselves.
            onKeyEvent = { it.key == Key.Escape && it.type == KeyEventType.KeyDown && platform.back() },
        ) {
            LaunchedEffect(Unit) {
                window.minimumSize = Dimension(420, 520)
                platform.window = window.windowHandle
                media?.connect(window.windowHandle, c.scope)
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
        if (mini) MiniWindow(model, miniState, { mini = false }, quit)
    }
}

@Composable
fun WindowContent(model: AppModel, platform: DesktopPlatform) =
    Box(Modifier.fillMaxSize().mouseBack(platform).folderDrop(platform)) { App(model) }

@OptIn(ExperimentalComposeUiApi::class)
private fun Modifier.mouseBack(platform: DesktopPlatform) =
    onPointerEvent(PointerEventType.Press) { if (it.button == PointerButton.Back) platform.back() }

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
