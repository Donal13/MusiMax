package com.donnydon.musimax.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.*
import androidx.compose.material3.DropdownMenu
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun Cover(cover: String?, modifier: Modifier, corner: Dp = 8.dp, icon: ImageVector = Icons.Rounded.MusicNote) {
    val path = LocalApp.current.music.coverPath(cover)
    Box(
        modifier.clip(RoundedCornerShape(corner)).background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        if (path == null) {
            Icon(icon, null, Modifier.fillMaxSize(0.45f), tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f))
        } else {
            AsyncImage(path, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
}

/** On a computer, says what a button does when the mouse rests on it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Tip(text: String, content: @Composable () -> Unit) {
    if (LocalApp.current.platform.desktop == null) return content()
    TooltipBox(TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above), { PlainTooltip { Text(text) } }, rememberTooltipState(), content = content)
}

/** For the other mouse button. */
fun Modifier.onRightClick(action: () -> Unit): Modifier = pointerInput(action) {
    awaitPointerEventScope {
        while (true) {
            val e = awaitPointerEvent()
            if (e.type == PointerEventType.Press && e.buttons.isSecondaryPressed) {
                e.changes.forEach { it.consume() }
                action()
            }
        }
    }
}

@Composable
fun BackButton() {
    val app = LocalApp.current
    IconButton(onClick = { app.back() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
}

@Composable
fun Heading(text: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 20.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        action?.invoke()
    }
}

/** The Play and Shuffle pair above a list of songs. */
@Composable
fun PlayButtons(onPlay: () -> Unit, onShuffle: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(onPlay, Modifier.weight(1f).height(48.dp)) {
            Icon(Icons.Rounded.PlayArrow, null)
            Spacer(Modifier.width(8.dp))
            Text("Play")
        }
        FilledTonalButton(onShuffle, Modifier.weight(1f).height(48.dp)) {
            Icon(Icons.Rounded.Shuffle, null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("Shuffle")
        }
    }
}

@Composable
fun Empty(icon: ImageVector, title: String, text: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Column(
        modifier.fillMaxSize().padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.size(88.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Spacer(Modifier.height(20.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        if (action != null) {
            Spacer(Modifier.height(20.dp))
            action()
        }
    }
}

@Composable
fun MenuRow(icon: ImageVector, text: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 24.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(20.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** For what lies over a screen: going back closes it, and not the screen behind it. */
@Composable
fun BackCloses(close: () -> Unit) = LocalApp.current.platform.OnBack(true, close)

@Composable
fun Menu(open: Boolean, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    if (open) BackCloses(close)
    DropdownMenu(open, close, content = content)
}

@Composable
fun NameDialog(title: String, initial: String, confirm: String, onDone: (String) -> Unit, onClose: () -> Unit) {
    var name by remember { mutableStateOf(initial) }
    BackCloses(onClose)
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = { OutlinedTextField(name, { name = it }, Modifier.typing(), label = { Text("Name") }, singleLine = true) },
        confirmButton = {
            TextButton({ onClose(); onDone(name.trim()) }, enabled = name.isNotBlank()) { Text(confirm) }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}

@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, onConfirm: () -> Unit, onClose: () -> Unit) {
    BackCloses(onClose)
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton({ onClose(); onConfirm() }) { Text(confirm) } },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}

/** What the scroller needs to know of a list or a grid. */
private class Scrolled(val state: ScrollableState, val total: () -> Int, val shown: () -> Int, val first: () -> Int, val go: suspend (Int) -> Unit)

@Composable
fun BoxScope.FastScroller(state: LazyListState, bottom: Dp, label: (Int) -> String) = FastScroller(
    remember(state) { Scrolled(state, { state.layoutInfo.totalItemsCount }, { state.layoutInfo.visibleItemsInfo.size }, { state.firstVisibleItemIndex }) { state.scrollToItem(it) } },
    bottom, label,
)

@Composable
fun BoxScope.FastScroller(state: LazyGridState, bottom: Dp, label: (Int) -> String) = FastScroller(
    remember(state) { Scrolled(state, { state.layoutInfo.totalItemsCount }, { state.layoutInfo.visibleItemsInfo.size }, { state.firstVisibleItemIndex }) { state.scrollToItem(it) } },
    bottom, label,
)

/** A handle at the edge of a long list, with a bubble that shows the letter you are at. */
@Composable
private fun BoxScope.FastScroller(list: Scrolled, bottom: Dp, label: (Int) -> String) {
    val total by remember { derivedStateOf { list.total() } }
    val shown by remember { derivedStateOf { list.shown() } }
    if (total < 40 || shown == 0 || total <= shown) return
    var height by remember { mutableIntStateOf(1) }
    var dragging by remember { mutableStateOf(false) }
    val currentLabel by rememberUpdatedState(label)
    val scope = rememberCoroutineScope()
    val fraction by remember { derivedStateOf { list.first().toFloat() / (list.total() - list.shown()).coerceAtLeast(1) } }
    var visible by remember { mutableStateOf(false) }
    val mouse = remember { MutableInteractionSource() }
    val hovered by mouse.collectIsHoveredAsState()
    LaunchedEffect(list.state.isScrollInProgress, dragging, hovered) {
        if (list.state.isScrollInProgress || dragging || hovered) visible = true else {
            delay(1_200)
            visible = false
        }
    }
    Box(
        Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(bottom = bottom).width(28.dp).onSizeChanged { height = it.height.coerceAtLeast(1) }
            .hoverable(mouse)
            .pointerInput(Unit) {
                fun go(y: Float) {
                    val last = (list.total() - 1).coerceAtLeast(0)
                    scope.launch { list.go((y / height * last).roundToInt().coerceIn(0, last)) }
                }
                detectVerticalDragGestures(
                    onDragStart = { dragging = true; go(it.y) }, onDragEnd = { dragging = false }, onDragCancel = { dragging = false },
                ) { change, _ -> go(change.position.y) }
            },
    ) {
        AnimatedVisibility(visible, Modifier.align(Alignment.TopEnd), enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.graphicsLayer { translationY = fraction.coerceIn(0f, 1f) * (height - 48.dp.toPx()) }.padding(end = 4.dp)) {
                Box(Modifier.size(6.dp, 48.dp).background(if (dragging) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape))
            }
        }
    }
    if (dragging) {
        val text = currentLabel(list.first())
        Surface(Modifier.align(Alignment.Center), shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.primary, shadowElevation = 6.dp) {
            Text(text, Modifier.padding(horizontal = 28.dp, vertical = 14.dp), style = MaterialTheme.typography.displaySmall)
        }
    }
}

/** Lets the rows of a list be dragged into another order by a handle. */
class Reorder(private val list: LazyListState, private val onDrop: (from: Int, to: Int) -> Unit) {
    var key by mutableStateOf<Any?>(null)
        private set
    var offset by mutableFloatStateOf(0f)
        private set

    /** The order while dragging, as indices into the original one. Null when nothing is dragged. */
    var order by mutableStateOf<List<Int>?>(null)
        private set
    private var start = -1

    fun begin(itemKey: Any, index: Int, count: Int) {
        key = itemKey
        start = index
        offset = 0f
        order = List(count) { it }
    }

    /** [first] is the list position of the first row that can be dragged. */
    fun drag(by: Float, first: Int): Float {
        offset += by
        val items = list.layoutInfo.visibleItemsInfo
        val me = items.firstOrNull { it.key == key } ?: return 0f
        val middle = me.offset + offset + me.size / 2
        val over = items.firstOrNull { it.key != key && it.index >= first && middle.toInt() in it.offset..(it.offset + it.size) }
        val now = order
        if (over != null && now != null) {
            val from = me.index - first
            val to = over.index - first
            if (from in now.indices && to in now.indices) {
                order = now.toMutableList().apply { add(to, removeAt(from)) }
                offset += me.offset - over.offset
            }
        }
        // How far to scroll when held near an edge.
        val top = me.offset + offset
        val view = list.layoutInfo
        return when {
            top < view.viewportStartOffset -> -14f
            top + me.size > view.viewportEndOffset -> 14f
            else -> 0f
        }
    }

    fun end() {
        val to = order?.indexOf(start) ?: -1
        if (to >= 0 && to != start) onDrop(start, to)
        // The new order arrives from the player or database in a moment; keep showing ours until then.
        key = null
        offset = 0f
    }

    fun settled() {
        if (key == null) order = null
    }
}

@Composable
fun Modifier.dragHandle(reorder: Reorder, list: LazyListState, key: Any, index: Int, count: Int, first: Int): Modifier {
    val scope = rememberCoroutineScope()
    val at by rememberUpdatedState(index)
    val n by rememberUpdatedState(count)
    return pointerInput(key) {
        awaitEachGesture {
            val down = awaitFirstDown()
            down.consume()
            reorder.begin(key, at, n)
            drag(down.id) { change ->
                val dy = change.position.y - change.previousPosition.y
                change.consume()
                val scroll = reorder.drag(dy, first)
                if (scroll != 0f) scope.launch { list.scrollBy(scroll) }
            }
            reorder.end()
        }
    }
}

@Composable
fun LazyItemScope.draggedItem(reorder: Reorder, key: Any): Modifier =
    if (reorder.key == key) Modifier.zIndex(1f).graphicsLayer { translationY = reorder.offset; shadowElevation = 12f } else Modifier.animateItem()
