package com.donnydon.musimax.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.loadImageBitmap
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowState
import com.donnydon.musimax.system.NativeSystem
import com.donnydon.musimax.system.WindowsNative
import kotlinx.coroutines.delay

private val icon by lazy { BitmapPainter(loadImageBitmap(WindowPlace::class.java.getResourceAsStream("/musimax.png")!!)) }
fun appIcon(): Painter = icon

/** Gives the title bar the app's background colour. */
@Composable
fun TitleBarColors(app: AppModel, window: ComposeWindow) {
    if (!NativeSystem.windows) return
    val settings by app.settings.state.collectAsState()
    MusiMaxTheme(settings, app.platform) {
        val color = MaterialTheme.colorScheme.background.toArgb()
        val dark = isDark(settings)
        LaunchedEffect(color, dark) { WindowsNative.nativeTitleBar(window.windowHandle, dark, color) }
    }
}

/** Keyboard shortcuts. True if this was one. */
fun shortcut(e: KeyEvent, app: AppModel, platform: DesktopPlatform): Boolean {
    val down = e.type == KeyEventType.KeyDown
    val ctrl = e.isCtrlPressed && !e.isAltPressed
    val plain = !e.isCtrlPressed && !e.isAltPressed && !e.isShiftPressed
    val player = app.player
    fun act(block: () -> Unit): Boolean {
        if (down) block()
        return true
    }
    fun seek(ms: Long) = act { player.seekTo(platform.positionMs() + ms) }
    fun volume(change: Float) = act { app.change { it.copy(volume = (it.volume + change).coerceIn(0f, 1f)) } }
    return when {
        ctrl && e.key == Key.F -> act { app.openMain(Screen.Search) }
        ctrl && e.key == Key.M -> act { platform.showMini() }
        ctrl && e.key == Key.DirectionUp -> volume(0.05f)
        ctrl && e.key == Key.DirectionDown -> volume(-0.05f)
        e.isAltPressed && e.key == Key.DirectionLeft -> act { platform.back() }
        plain && platform.visualKey(e.key) != null -> act(platform.visualKey(e.key)!!)
        app.typing -> false
        ctrl && e.key == Key.DirectionRight -> act { player.next() }
        ctrl && e.key == Key.DirectionLeft -> act { player.previous() }
        e.isShiftPressed && e.key == Key.DirectionRight -> seek(10_000)
        e.isShiftPressed && e.key == Key.DirectionLeft -> seek(-10_000)
        plain && e.key == Key.Spacebar -> act { player.toggle() }
        plain && e.key == Key.V && platform.visuals != null -> act(platform.visuals)
        else -> false
    }
}

/** A small player that stays on top of other windows. */
@Composable
fun MiniWindow(app: AppModel, state: WindowState, onFull: () -> Unit, onQuit: () -> Unit) {
    val place = remember { state.position }
    Window(
        onQuit, state, title = "MusiMax", icon = appIcon(), undecorated = true, resizable = false, alwaysOnTop = true,
        onPreviewKeyEvent = { e ->
            val back = e.key == Key.Escape || e.key == Key.M && e.isCtrlPressed
            if (back && e.type == KeyEventType.KeyDown) onFull()
            back || shortcut(e, app, app.platform as DesktopPlatform)
        },
    ) {
        LaunchedEffect(Unit) {
            if (NativeSystem.windows) return@LaunchedEffect WindowsNative.nativeRoundCorners(window.windowHandle)
            // Some window managers' first messages make Java move a window without a frame to the corner of the screen.
            repeat(20) {
                delay(20)
                if (state.position != place) {
                    state.position = place
                    return@LaunchedEffect
                }
            }
        }
        val settings by app.settings.state.collectAsState()
        LinuxLook.Apply {
            CompositionLocalProvider(LocalApp provides app) {
                MusiMaxTheme(settings, app.platform) {
                    // Around the area to drag by and not in it, where it would keep the presses to itself.
                    Box(Modifier.pointerInput(Unit) { detectTapGestures(onDoubleTap = { onFull() }) }) { WindowDraggableArea { MiniContent(app, onFull) } }
                }
            }
        }
    }
}

@Composable
fun MiniContent(app: AppModel, onFull: () -> Unit) {
    val state by app.player.state.collectAsState()
    val settings by app.settings.state.collectAsState()
    val stats by app.music.stats.collectAsState()
    val track = state.track
    CoverTheme(track?.cover, settings) {
        val colors = MaterialTheme.colorScheme
        Surface(Modifier.fillMaxSize(), color = colors.secondaryContainer) {
            Column {
                Row(Modifier.weight(1f).padding(start = 10.dp, end = 4.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
                    Cover(track?.cover, Modifier.size(66.dp), 10.dp)
                    Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                        Text(track?.title ?: "Nothing playing", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                        if (track != null) Text(Format.artist(track), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                    }
                    if (track != null) {
                        val favourite = (stats[track.id]?.favouriteAt ?: 0) > 0
                        IconButton({ app.music.toggleFavourite(track.id) }, Modifier.size(32.dp)) {
                            Icon(if (favourite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, if (favourite) "Remove from favourites" else "Add to favourites", Modifier.size(20.dp))
                        }
                    }
                    IconButton({ app.player.previous() }, Modifier.size(36.dp)) { Icon(Icons.Rounded.SkipPrevious, "Previous") }
                    FilledIconButton({ app.player.toggle() }, Modifier.size(42.dp)) {
                        Icon(if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (state.isPlaying) "Pause" else "Play")
                    }
                    IconButton({ app.player.next() }, Modifier.size(36.dp)) { Icon(Icons.Rounded.SkipNext, "Next") }
                    IconButton(onFull, Modifier.size(32.dp)) { Icon(Icons.Rounded.OpenInFull, "Large window", Modifier.size(18.dp)) }
                }
                SeekLine(app, track?.durationMs ?: 0)
            }
        }
    }
}

/** The progress along the bottom edge. A click goes there. */
@Composable
private fun SeekLine(app: AppModel, durationMs: Long) {
    val position by rememberProgress(0, durationMs)
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.fillMaxWidth().height(10.dp).pointerInput(durationMs) {
            detectTapGestures { app.player.seekTo((it.x / size.width * durationMs).toLong()) }
        },
        contentAlignment = Alignment.BottomStart,
    ) {
        Box(Modifier.fillMaxWidth().height(5.dp).background(colors.onSecondaryContainer.copy(alpha = 0.15f)))
        Box(Modifier.fillMaxWidth((position.toFloat() / durationMs.coerceAtLeast(1)).coerceIn(0f, 1f)).height(5.dp).background(colors.primary))
    }
}
