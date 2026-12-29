package com.donnydon.musimax.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.donnydon.musimax.data.library.Lyrics
import com.donnydon.musimax.playback.PlayerState
import com.donnydon.musimax.playback.RepeatMode
import com.donnydon.musimax.playback.SleepState
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.abs

/** The bar above the navigation: what is playing, and the way to the full player. */
@Composable
fun MiniPlayer(state: PlayerState, modifier: Modifier = Modifier) {
    val app = LocalApp.current
    val track = state.track ?: return
    val settings by app.settings.state.collectAsState()
    val position by remember { app.player.positions() }.collectAsState(state.positionMs)
    CoverTheme(track.cover, settings) {
        Surface(
            modifier.fillMaxWidth().padding(horizontal = 8.dp).pointerInput(Unit) {
                var moved = 0f
                detectVerticalDragGestures(onDragStart = { moved = 0f }, onDragEnd = { if (moved < -40f) app.playerOpen = true }) { _, dy -> moved += dy }
            },
            shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.secondaryContainer,
        ) {
            Column(Modifier.clickable { app.playerOpen = true }) {
                Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Cover(track.cover, Modifier.size(44.dp), 12.dp)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                        Text(Format.artist(track), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                    }
                    IconButton({ app.player.toggle() }) { Icon(if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (state.isPlaying) "Pause" else "Play") }
                    IconButton({ app.player.next() }) { Icon(Icons.Rounded.SkipNext, "Next") }
                }
                val part = position.toFloat() / track.durationMs.coerceAtLeast(1)
                Box(Modifier.fillMaxWidth().height(3.dp).background(MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.15f))) {
                    Box(Modifier.fillMaxWidth(part.coerceIn(0f, 1f)).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
                }
            }
        }
    }
}

@Composable
fun PlayerScreen() {
    val app = LocalApp.current
    val state by app.player.state.collectAsState()
    val settings by app.settings.state.collectAsState()
    val track = state.track
    LaunchedEffect(track == null) { if (track == null) app.playerOpen = false }
    if (track == null) return
    var showLyrics by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }

    CoverTheme(track.cover, settings) {
        val colors = MaterialTheme.colorScheme
        Surface(Modifier.fillMaxSize(), color = colors.background, contentColor = colors.onBackground) {
            BoxWithConstraints(
                Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(colors.primaryContainer.copy(alpha = 0.75f), colors.background.copy(alpha = 0f))))
                    .safeDrawingPadding(),
            ) {
                val wide = maxWidth > maxHeight
                val picture: @Composable (Modifier) -> Unit = { m ->
                    AnimatedContent(showLyrics, m, transitionSpec = { fadeIn() togetherWith fadeOut() }) { lyrics ->
                        if (lyrics) LyricsView(state) else Covers(state)
                    }
                }
                Column(Modifier.fillMaxSize()) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 8.dp).pointerInput(Unit) {
                            var moved = 0f
                            detectVerticalDragGestures(onDragStart = { moved = 0f }, onDragEnd = { if (moved > 60f) app.playerOpen = false }) { _, dy -> moved += dy }
                        }, verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton({ app.playerOpen = false }) { Icon(Icons.Rounded.KeyboardArrowDown, "Close player") }
                        Text(track.album, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        IconButton({ app.sheet = Sheet.Song(track) }) { Icon(Icons.Rounded.MoreVert, "More") }
                    }
                    if (wide) {
                        Row(Modifier.fillMaxSize().padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            picture(Modifier.weight(1f).fillMaxHeight())
                            Column(Modifier.weight(1f).padding(horizontal = 24.dp).widthIn(max = 520.dp)) { Controls(state, showLyrics) { showLyrics = !showLyrics } }
                        }
                    } else {
                        picture(Modifier.weight(1f).fillMaxWidth())
                        Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 12.dp)) { Controls(state, showLyrics) { showLyrics = !showLyrics } }
                    }
                }
            }
        }
    }
}

/** The covers of the queue, side by side. Swiping changes the song. */
@Composable
private fun Covers(state: PlayerState) {
    val app = LocalApp.current
    val pager = rememberPagerState(initialPage = state.index.coerceAtLeast(0)) { state.queue.size }
    val dragged by pager.interactionSource.collectIsDraggedAsState()
    var swiped by remember { mutableStateOf(false) }
    val now by rememberUpdatedState(state)
    LaunchedEffect(dragged) { if (dragged) swiped = true }
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage to pager.isScrollInProgress }.collectLatest { (page, moving) ->
            if (!moving && swiped) {
                swiped = false
                if (page != now.index) app.player.skipTo(page)
            }
        }
    }
    LaunchedEffect(state.index, state.queue) {
        val to = state.index
        if (to < 0 || dragged || pager.currentPage == to) return@LaunchedEffect
        if (abs(pager.currentPage - to) == 1) pager.animateScrollToPage(to) else pager.scrollToPage(to)
    }
    HorizontalPager(pager, Modifier.fillMaxSize(), key = { state.queue.getOrNull(it)?.uid ?: it }) { page ->
        val scale by animateFloatAsState(if (state.isPlaying || page != state.index) 1f else 0.9f)
        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            BoxWithConstraints(contentAlignment = Alignment.Center) {
                val side = minOf(maxWidth, maxHeight, 520.dp)
                Cover(state.queue.getOrNull(page)?.track?.cover, Modifier.size(side).graphicsLayer { scaleX = scale; scaleY = scale }, 28.dp)
            }
        }
    }
}

@Composable
private fun LyricsView(state: PlayerState) {
    val app = LocalApp.current
    val track = state.track ?: return
    val loaded by produceState<Pair<Boolean, Lyrics?>>(false to null, track.id) { value = true to app.music.lyrics(track) }
    val lyrics = loaded.second
    if (lyrics == null) {
        if (loaded.first) Empty(Icons.Rounded.Lyrics, "No lyrics", "Put an .lrc or .txt file with the same name next to the song, or add lyrics to its tags.")
        return
    }
    val position by remember { app.player.positions() }.collectAsState(state.positionMs)
    val line = lyrics.lineAt(position + 150)
    val list = rememberLazyListState()
    val dragged by list.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(line) { if (line >= 0 && !dragged) list.animateScrollToItem((line - 3).coerceAtLeast(0)) }
    LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(horizontal = 28.dp, vertical = 32.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        itemsIndexed(lyrics.lines) { i, l ->
            val here = i == line
            val alpha by animateFloatAsState(if (!lyrics.synced || here) 1f else 0.45f)
            Text(
                l.text.ifEmpty { if (lyrics.synced) "♪" else "" },
                Modifier.fillMaxWidth().then(l.timeMs?.let { t -> Modifier.clip(RoundedCornerShape(8.dp)).clickable { app.player.seekTo(t) } } ?: Modifier).graphicsLayer { this.alpha = alpha },
                style = if (lyrics.synced) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.bodyLarge,
                fontWeight = if (lyrics.synced) FontWeight.SemiBold else FontWeight.Normal,
                color = if (here) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground,
            )
        }
    }
}

@Composable
private fun Controls(state: PlayerState, lyricsShown: Boolean, onLyrics: () -> Unit) {
    val app = LocalApp.current
    val track = state.track ?: return
    val colors = MaterialTheme.colorScheme
    val stats by app.music.stats.collectAsState()
    val library by app.music.library.collectAsState()
    val favourite = (stats[track.id]?.favouriteAt ?: 0) > 0
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(track.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                Format.artist(track), Modifier.clip(RoundedCornerShape(6.dp)).clickable(library?.artist(track.artist) != null) { app.open(Screen.Artist(track.artist)) },
                style = MaterialTheme.typography.titleMedium, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton({ app.music.toggleFavourite(track.id) }) {
            Icon(if (favourite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, if (favourite) "Remove from favourites" else "Add to favourites", Modifier.size(28.dp), tint = if (favourite) colors.primary else colors.onSurfaceVariant)
        }
    }

    val position by remember { app.player.positions() }.collectAsState(state.positionMs)
    var seeking by remember(track.id) { mutableStateOf<Float?>(null) }
    // After letting go, the old position must not flash up before the player has moved.
    LaunchedEffect(position) { seeking?.let { s -> if (abs(s - position) < 1_500) seeking = null } }
    val shown = seeking ?: position.toFloat()
    Slider(
        shown.coerceIn(0f, track.durationMs.toFloat()), { seeking = it }, Modifier.padding(top = 8.dp),
        valueRange = 0f..track.durationMs.coerceAtLeast(1).toFloat(), onValueChangeFinished = { seeking?.let { app.player.seekTo(it.toLong()) } },
    )
    Row {
        Text(Format.clock(shown.toLong()), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
        Text(Format.quality(track), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant.copy(alpha = 0.7f), textAlign = TextAlign.Center)
        Text(Format.clock(track.durationMs), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
    }

    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        ToggleIcon(Icons.Rounded.Shuffle, if (state.shuffle) "Turn shuffle off" else "Turn shuffle on", state.shuffle) { app.player.setShuffle(!state.shuffle) }
        IconButton({ app.player.previous() }, Modifier.size(56.dp)) { Icon(Icons.Rounded.SkipPrevious, "Previous", Modifier.size(40.dp)) }
        val corner by animateFloatAsState(if (state.isPlaying) 26f else 38f)
        FilledIconButton({ app.player.toggle() }, Modifier.size(76.dp), shape = RoundedCornerShape(corner.dp)) {
            Icon(if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (state.isPlaying) "Pause" else "Play", Modifier.size(40.dp))
        }
        IconButton({ app.player.next() }, Modifier.size(56.dp)) { Icon(Icons.Rounded.SkipNext, "Next", Modifier.size(40.dp)) }
        ToggleIcon(
            if (state.repeat == RepeatMode.ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
            when (state.repeat) { RepeatMode.OFF -> "Repeat the queue"; RepeatMode.ALL -> "Repeat this song"; RepeatMode.ONE -> "Turn repeat off" },
            state.repeat != RepeatMode.OFF,
        ) { app.player.setRepeat(state.repeat.next()) }
    }

    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        ToggleIcon(Icons.Rounded.Lyrics, if (lyricsShown) "Hide lyrics" else "Show lyrics", lyricsShown, onLyrics)
        Row(verticalAlignment = Alignment.CenterVertically) {
            ToggleIcon(Icons.Rounded.Bedtime, "Sleep timer", state.sleep != SleepState.Off) { app.sheet = Sheet.Sleep }
            (state.sleep as? SleepState.Countdown)?.let { Text(Format.clock(it.remainingMs), style = MaterialTheme.typography.labelMedium, color = colors.primary) }
        }
        val sound by app.settings.state.collectAsState()
        ToggleIcon(Icons.Rounded.Equalizer, "Equalizer", sound.sound.equalizer) { app.open(Screen.Equalizer) }
        ToggleIcon(Icons.AutoMirrored.Rounded.QueueMusic, "Queue", false) { app.sheet = Sheet.Queue }
    }
}

@Composable
private fun ToggleIcon(icon: ImageVector, label: String, on: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    IconButton(onClick) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, label, tint = if (on) colors.primary else colors.onSurfaceVariant)
            if (on) Box(Modifier.align(Alignment.BottomCenter).offset(y = 7.dp).size(4.dp).background(colors.primary, CircleShape))
        }
    }
}
