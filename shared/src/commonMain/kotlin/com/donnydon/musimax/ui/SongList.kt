package com.donnydon.musimax.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.platform.LocalWindowInfo
import com.donnydon.musimax.data.db.TrackEntity

@Composable
fun SongRow(
    track: TrackEntity,
    playing: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    /** For the other mouse button. */
    onMenu: (() -> Unit)? = null,
    selected: Boolean = false,
    /** Shown in place of the cover, for albums. */
    number: String? = null,
    subtitle: String = Format.artist(track) + if (track.album.isNotEmpty()) " · ${track.album}" else "",
    trailing: @Composable () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().background(if (selected) colors.secondaryContainer else colors.background.copy(alpha = 0f))
            .then(if (onMenu != null) Modifier.onRightClick(onMenu) else Modifier)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            when {
                selected -> Icon(Icons.Rounded.CheckCircle, "Selected", tint = colors.primary)
                number != null && playing -> Icon(Icons.Rounded.GraphicEq, "Playing", tint = colors.primary)
                number != null -> Text(number, style = MaterialTheme.typography.titleMedium, color = colors.onSurfaceVariant)
                else -> {
                    Cover(track.cover, Modifier.fillMaxSize())
                    if (playing) Box(Modifier.fillMaxSize().background(colors.scrim.copy(alpha = 0.55f), RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.GraphicEq, "Playing", tint = androidx.compose.ui.graphics.Color.White)
                    }
                }
            }
        }
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(
                track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (playing) FontWeight.SemiBold else FontWeight.Normal, color = if (playing) colors.primary else colors.onSurface,
            )
            Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
        trailing()
    }
}

/** Which songs are picked for doing something with all of them. */
class Selection {
    val ids = mutableStateListOf<Long>()
    val active get() = ids.isNotEmpty()
    fun toggle(id: Long) { if (!ids.remove(id)) ids += id }
}

@Composable
fun SongMenuButton(track: TrackEntity, extra: Pair<String, () -> Unit>? = null) {
    val app = LocalApp.current
    IconButton({ app.sheet = Sheet.Song(track, extra) }) {
        Icon(Icons.Rounded.MoreVert, "More for ${track.title}", tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * A list of songs. Tapping one plays the list from there; holding one starts picking several.
 * Everything above the songs goes in [header].
 */
@Composable
fun SongList(
    tracks: List<TrackEntity>,
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    padding: PaddingValues = PaddingValues(),
    numbered: Boolean = false,
    scrollLabel: ((TrackEntity) -> String)? = null,
    headerCount: Int = 0,
    onRemove: ((Int) -> Unit)? = null,
    header: LazyListScope.() -> Unit = {},
) {
    val app = LocalApp.current
    val playing by app.player.state.collectAsState()
    val current = playing.track?.id
    val selection = remember { Selection() }
    val keys = LocalWindowInfo.current
    app.platform.OnBack(selection.active) { selection.ids.clear() }

    Box(modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 16.dp)) {
            header()
            itemsIndexed(tracks, key = if (onRemove == null) { _, t -> t.id } else null) { i, t ->
                if (numbered && t.discNo > 0 && tracks.last().discNo > 1 && (i == 0 || tracks[i - 1].discNo != t.discNo)) {
                    Text("Disc ${t.discNo}", Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                }
                val extra = onRemove?.let { "Remove from this playlist" to { it(i) } }
                SongRow(
                    t, playing = t.id == current, selected = t.id in selection.ids,
                    onMenu = { if (!selection.active) app.sheet = Sheet.Song(t, extra) },
                    onClick = { if (selection.active || keys.keyboardModifiers.isCtrlPressed) selection.toggle(t.id) else app.player.play(tracks, i) },
                    onLongClick = { selection.toggle(t.id) },
                    number = if (numbered) (if (t.trackNo > 0) t.trackNo else i + 1).toString() else null,
                    subtitle = if (numbered) "${Format.artist(t)} · ${Format.clock(t.durationMs)}" else Format.artist(t) + if (t.album.isNotEmpty()) " · ${t.album}" else "",
                ) {
                    if (!selection.active) SongMenuButton(t, extra)
                }
            }
        }
        if (scrollLabel != null) FastScroller(state, padding.calculateBottomPadding()) { tracks.getOrNull(it - headerCount)?.let(scrollLabel) ?: "" }
        if (selection.active) SelectionBar(tracks.filter { it.id in selection.ids }, tracks.size, Modifier.align(Alignment.BottomCenter).padding(bottom = padding.calculateBottomPadding()),
            onAll = { selection.ids.clear(); selection.ids.addAll(tracks.map { it.id }) }, onDone = { selection.ids.clear() })
    }
}

@Composable
private fun SelectionBar(picked: List<TrackEntity>, total: Int, modifier: Modifier, onAll: () -> Unit, onDone: () -> Unit) {
    val app = LocalApp.current
    Surface(modifier.padding(12.dp), shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.inverseSurface, shadowElevation = 6.dp) {
        Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onDone) { Icon(Icons.Rounded.Close, "Stop selecting") }
            Text("${picked.size}", Modifier.widthIn(min = 24.dp), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            if (picked.size < total) IconButton(onAll) { Icon(Icons.Rounded.SelectAll, "Select all") }
            IconButton({ app.player.play(picked); onDone() }) { Icon(Icons.Rounded.PlayArrow, "Play") }
            IconButton({ app.playNext(picked); onDone() }) { Icon(Icons.Rounded.SkipNext, "Play next") }
            IconButton({ app.addToQueue(picked); onDone() }) { Icon(Icons.AutoMirrored.Rounded.QueueMusic, "Add to queue") }
            IconButton({ app.sheet = Sheet.AddToPlaylist(picked.map { it.id }); onDone() }) { Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, "Add to playlist") }
            IconButton({ app.music.setFavourite(picked.map { it.id }, true); app.say("Added to favourites"); onDone() }) { Icon(Icons.Rounded.FavoriteBorder, "Add to favourites") }
        }
    }
}
