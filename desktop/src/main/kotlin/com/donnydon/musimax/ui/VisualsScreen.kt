package com.donnydon.musimax.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.donnydon.musimax.data.settings.AppSettings
import com.donnydon.musimax.data.settings.ThemeMode
import com.donnydon.musimax.visuals.Presets
import com.donnydon.musimax.visuals.Visuals
import kotlinx.coroutines.delay
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import java.awt.Point
import java.awt.Toolkit
import java.awt.image.BufferedImage

private val NO_POINTER by lazy { PointerIcon(Toolkit.getDefaultToolkit().createCustomCursor(BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB), Point(0, 0), "none")) }

/** What the listener chose, as the visuals want it. */
fun AppSettings.visualChoice() = Visuals.Choice(visualClassics, visualLocked, visualSeconds, visual)

/** The visuals across the whole window. The controls appear when the mouse moves. */
@Composable
fun VisualsScreen(app: AppModel, platform: DesktopPlatform) {
    val settings by app.settings.state.collectAsState()
    val state by app.player.state.collectAsState()
    val visuals = remember { platform.openVisuals(settings.visualChoice()) }
    DisposableEffect(visuals) { onDispose { platform.visualsClosed(visuals) } }
    platform.OnBack(true) { if (platform.fullScreen) platform.fullScreen = false else platform.visualsOpen = false }
    val focus = LocalFocusManager.current
    LaunchedEffect(Unit) { focus.clearFocus() }

    LaunchedEffect(settings.visualChoice()) { visuals.choose(settings.visualChoice()) }
    LaunchedEffect(visuals.preset) { if (visuals.preset.isNotEmpty()) app.change { it.copy(visual = visuals.preset) } }
    LaunchedEffect(visuals.problem) {
        visuals.problem?.let {
            platform.visualsOpen = false
            app.say("The visuals don't work on this computer: $it")
        }
    }

    var size by remember { mutableStateOf(IntSize.Zero) }
    LaunchedEffect(visuals) {
        var last = 0L
        // At most about 80 a second, also on faster screens.
        while (true) if (platform.outOfSight()) delay(200) else withFrameNanos { now ->
            if (now - last >= 12_000_000) {
                last = now
                visuals.draw(size.width, size.height)
            }
        }
    }
    LaunchedEffect(state.isPlaying) { while (state.isPlaying) { platform.keepScreenOn(); delay(20_000) } }

    // The controls stay while the mouse is on them.
    var stir by remember { mutableIntStateOf(0) }
    var shown by remember { mutableStateOf(true) }
    var menu by remember { mutableStateOf(false) }
    val over = remember { MutableInteractionSource() }
    val hovered by over.collectIsHoveredAsState()
    LaunchedEffect(stir, hovered, menu, visuals.preset, state.track?.id, settings.visualLocked) {
        shown = true
        delay(2_500)
        if (!hovered && !menu) shown = false
    }

    MusiMaxTheme(settings.copy(theme = ThemeMode.DARK), platform) {
        CompositionLocalProvider(LocalApp provides app, LocalContentColor provides Color.White) {
            Box(
                Modifier.fillMaxSize().background(Color.Black).onSizeChanged { size = it }
                    .pointerInput(Unit) {
                        var at = androidx.compose.ui.geometry.Offset.Unspecified
                        awaitPointerEventScope {
                            while (true) {
                                val e = awaitPointerEvent()
                                val p = e.changes.first().position
                                // Windows also reports a mouse that rests, whenever something under it changes.
                                if (e.type == PointerEventType.Press || e.type == PointerEventType.Move && p != at) stir++
                                at = p
                            }
                        }
                    }
                    .pointerInput(Unit) { detectTapGestures(onDoubleTap = { platform.fullScreen = !platform.fullScreen }) }
                    .then(if (shown) Modifier else Modifier.pointerHoverIcon(NO_POINTER)),
            ) {
                Show(visuals)
                AnimatedVisibility(shown, Modifier.align(Alignment.TopCenter), enter = fadeIn(), exit = fadeOut()) {
                    Row(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(SHADE, Color.Transparent))).hoverable(over).padding(8.dp), Arrangement.End) {
                        Button(if (platform.fullScreen) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen, if (platform.fullScreen) "Leave full screen" else "Full screen") { platform.fullScreen = !platform.fullScreen }
                        Button(Icons.Rounded.Close, "Close the visuals") { platform.visualsOpen = false }
                    }
                }
                AnimatedVisibility(shown, Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut()) {
                    BoxWithConstraints(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, SHADE))).hoverable(over).padding(start = 16.dp, end = 8.dp, top = 40.dp, bottom = 12.dp)) {
                        val song: @Composable (Modifier) -> Unit = { m -> Song(state, app, m) }
                        val choice: @Composable (Modifier) -> Unit = { m -> Chooser(app, visuals, settings, menu, { menu = it }, m) }
                        if (maxWidth >= 800.dp) Row(verticalAlignment = Alignment.CenterVertically) { song(Modifier.weight(1f)); choice(Modifier) }
                        else Column { choice(Modifier.fillMaxWidth()); song(Modifier.fillMaxWidth()) }
                    }
                }
            }
        }
    }
}

private val SHADE = Color.Black.copy(alpha = 0.75f)

@Composable
private fun Show(visuals: Visuals) {
    // Each picture holds memory of the graphics card, which Java knows nothing of. So the ones before are let go here.
    val drawn = remember { ArrayDeque<Visuals.Picture>() }
    Canvas(Modifier.fillMaxSize()) {
        val p = visuals.picture ?: return@Canvas
        if (drawn.lastOrNull() !== p) {
            drawn.addLast(p)
            if (drawn.size > 4) drawn.removeFirst().image.close()
        }
        drawIntoCanvas {
            val canvas = it.nativeCanvas
            canvas.save()
            canvas.translate(0f, size.height)
            canvas.scale(1f, -1f)
            canvas.drawImageRect(p.image, Rect.makeWH(p.width.toFloat(), p.height.toFloat()), Rect.makeWH(size.width, size.height), SamplingMode.LINEAR, null, true)
            canvas.restore()
        }
    }
}

@Composable
private fun Song(state: com.donnydon.musimax.playback.PlayerState, app: AppModel, modifier: Modifier) {
    val track = state.track
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Button(Icons.Rounded.SkipPrevious, "Previous song") { app.player.previous() }
        Button(if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (state.isPlaying) "Pause" else "Play") { app.player.toggle() }
        Button(Icons.Rounded.SkipNext, "Next song") { app.player.next() }
        if (track != null) {
            Cover(track.cover, Modifier.padding(start = 8.dp).size(48.dp), 10.dp)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                Text(Format.artist(track), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.8f))
            }
        }
    }
}

/** Which preset is on, and the ways to another. */
@Composable
private fun Chooser(app: AppModel, visuals: Visuals, settings: AppSettings, menu: Boolean, onMenu: (Boolean) -> Unit, modifier: Modifier) {
    Row(modifier, Arrangement.End, Alignment.CenterVertically) {
        Button(Icons.Rounded.ChevronLeft, "Previous visual") { visuals.previous() }
        Text(
            Presets.title(visuals.preset), Modifier.weight(1f, fill = false).widthIn(max = 300.dp), maxLines = 2, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
        )
        Button(Icons.Rounded.ChevronRight, "Next visual") { visuals.next() }
        val locked = settings.visualLocked
        Button(if (locked) Icons.Rounded.Lock else Icons.Rounded.LockOpen, if (locked) "Go on to others" else "Stay on this visual", locked) { app.change { it.copy(visualLocked = !locked) } }
        Box {
            Button(Icons.Rounded.MoreVert, "Which visuals, and how long") { onMenu(true) }
            Menu(menu, { onMenu(false) }) {
                val (all, classics) = visuals.counts
                Pick("All ${"%,d".format(all)} visuals", !settings.visualClassics) { onMenu(false); app.change { it.copy(visualClassics = false) } }
                Pick("Only the $classics Winamp had", settings.visualClassics) { onMenu(false); app.change { it.copy(visualClassics = true) } }
                Text("A new one after", Modifier.padding(start = 12.dp, top = 12.dp, bottom = 4.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                for ((seconds, text) in TIMES) Pick(text, settings.visualSeconds == seconds) { onMenu(false); app.change { it.copy(visualSeconds = seconds, visualLocked = false) } }
            }
        }
    }
}

private val TIMES = listOf(15 to "15 seconds", 30 to "30 seconds", 60 to "1 minute", 180 to "3 minutes")

@Composable
private fun Pick(text: String, on: Boolean, onClick: () -> Unit) =
    DropdownMenuItem({ Text(text) }, onClick, trailingIcon = { if (on) Icon(Icons.Rounded.Check, "Chosen") })

@Composable
private fun Button(icon: ImageVector, label: String, on: Boolean = false, onClick: () -> Unit) = Tip(label) {
    IconButton(onClick) { Icon(icon, label, tint = if (on) MaterialTheme.colorScheme.primary else Color.White) }
}
