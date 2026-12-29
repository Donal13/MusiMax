package com.donnydon.musimax.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.donnydon.musimax.audio.Formats
import com.donnydon.musimax.data.db.TrackEntity
import com.donnydon.musimax.data.library.Album
import com.donnydon.musimax.data.library.MusicTags
import com.donnydon.musimax.data.library.SmartList
import com.donnydon.musimax.playback.SleepState

/** Shows whichever sheet is open. */
@Composable
fun Sheets() {
    val app = LocalApp.current
    val sheet = app.sheet ?: return
    val close = { app.sheet = null }
    BackCloses(close)
    if (app.platform.desktop != null) when (sheet) {
        is Sheet.Song -> return PointerMenu(close) { SongMenu(sheet.track, sheet.extra, close) }
        is Sheet.OfAlbum -> return PointerMenu(close) { AlbumMenu(sheet.album, close) }
        else -> Unit
    }
    ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        when (sheet) {
            is Sheet.Song -> SongMenu(sheet.track, sheet.extra, close)
            is Sheet.OfAlbum -> AlbumMenu(sheet.album, close)
            is Sheet.AddToPlaylist -> AddToPlaylist(sheet.trackIds, close)
            is Sheet.Details -> Details(sheet.track)
            Sheet.Queue -> Queue(close)
            Sheet.Sleep -> Sleep(close)
        }
    }
}

/** A menu where the mouse is, as computers have them. */
@Composable
private fun PointerMenu(close: () -> Unit, content: @Composable () -> Unit) {
    val at = LocalApp.current.pointer
    val place = remember(at) {
        object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize) = IntOffset(
                at.x.coerceAtMost(windowSize.width - popupContentSize.width).coerceAtLeast(0),
                at.y.coerceAtMost(windowSize.height - popupContentSize.height).coerceAtLeast(0),
            )
        }
    }
    Popup(place, close, PopupProperties(focusable = true)) {
        Surface(Modifier.padding(8.dp).width(360.dp), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 8.dp) {
            Box(Modifier.padding(top = 8.dp)) { content() }
        }
    }
}

@Composable
private fun SongMenu(track: TrackEntity, extra: Pair<String, () -> Unit>?, close: () -> Unit) {
    val app = LocalApp.current
    val stats by app.music.stats.collectAsState()
    val library by app.music.library.collectAsState()
    val favourite = (stats[track.id]?.favouriteAt ?: 0) > 0
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        SongRow(track, playing = false, onClick = {}, trailing = {
            IconButton({ app.music.toggleFavourite(track.id) }) {
                Icon(if (favourite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, if (favourite) "Remove from favourites" else "Add to favourites", tint = MaterialTheme.colorScheme.primary)
            }
        })
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        MenuRow(Icons.Rounded.SkipNext, "Play next") { close(); app.playNext(listOf(track)) }
        MenuRow(Icons.AutoMirrored.Rounded.QueueMusic, "Add to queue") { close(); app.addToQueue(listOf(track)) }
        MenuRow(Icons.AutoMirrored.Rounded.PlaylistAdd, "Add to playlist") { app.sheet = Sheet.AddToPlaylist(listOf(track.id)) }
        library?.albumOf(track)?.let { a -> MenuRow(Icons.Rounded.Album, "Go to album") { app.open(Screen.Album(a.key)) } }
        for (name in MusicTags.split(track.artist)) {
            if (library?.artist(name) != null) MenuRow(Icons.Rounded.Person, "Go to $name") { app.open(Screen.Artist(name)) }
        }
        if (extra != null) MenuRow(Icons.Rounded.RemoveCircleOutline, extra.first) { close(); extra.second() }
        if (app.stack.last() == Screen.Smart(SmartList.RECENTLY_ADDED)) {
            val album = library?.albumOf(track)
            MenuRow(Icons.Rounded.RemoveCircleOutline, if (album != null) "Remove album from Recently added" else "Remove from Recently added") {
                close()
                app.removeFromNew(album?.title ?: track.title, album?.tracks ?: listOf(track))
            }
        }
        MenuRow(Icons.Rounded.Info, "Details") { app.sheet = Sheet.Details(track) }
    }
}

@Composable
private fun AlbumMenu(album: Album, close: () -> Unit) {
    val app = LocalApp.current
    val stats by app.music.stats.collectAsState()
    val library by app.music.library.collectAsState()
    // Offered only where it changes something: an album of years ago isn't on the list anyway.
    val isNew = remember(album, library, stats) {
        library?.let { lib -> lib.newAlbums(stats).take(15).any { it.key == album.key } || SmartList.RECENTLY_ADDED.tracks(lib, stats).any { lib.albumOf(it)?.key == album.key } } ?: false
    }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(album.cover, Modifier.size(48.dp), icon = Icons.Rounded.Album)
            Column(Modifier.padding(horizontal = 14.dp)) {
                Text(album.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(album.artist, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        MenuRow(Icons.Rounded.PlayArrow, "Play") { close(); app.player.play(album.tracks) }
        MenuRow(Icons.Rounded.SkipNext, "Play next") { close(); app.playNext(album.tracks) }
        MenuRow(Icons.AutoMirrored.Rounded.QueueMusic, "Add to queue") { close(); app.addToQueue(album.tracks) }
        MenuRow(Icons.AutoMirrored.Rounded.PlaylistAdd, "Add to playlist") { app.sheet = Sheet.AddToPlaylist(album.tracks.map { it.id }) }
        if (library?.artist(album.artist) != null) MenuRow(Icons.Rounded.Person, "Go to ${album.artist}") { app.open(Screen.Artist(album.artist)) }
        if (isNew) MenuRow(Icons.Rounded.RemoveCircleOutline, "Remove from Recently added") { close(); app.removeFromNew(album.title, album.tracks) }
    }
}

@Composable
private fun AddToPlaylist(ids: List<Long>, close: () -> Unit) {
    val app = LocalApp.current
    val lists by app.music.playlists.collectAsState()
    var naming by remember { mutableStateOf(false) }
    Text("Add ${if (ids.size == 1) "song" else Format.songs(ids.size)} to", Modifier.padding(horizontal = 24.dp, vertical = 8.dp), style = MaterialTheme.typography.titleLarge)
    LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
        item { MenuRow(Icons.Rounded.Add, "New playlist") { naming = true } }
        items(lists, key = { it.id }) { p ->
            MenuRow(Icons.AutoMirrored.Rounded.QueueMusic, p.name) {
                app.music.addToPlaylist(p.id, ids)
                app.say("Added to ${p.name}")
                close()
            }
        }
    }
    if (naming) NameDialog("New playlist", "", "Create", onDone = { name ->
        app.launch { app.music.createPlaylist(name, ids) }
        app.say("Added to $name")
        close()
    }, onClose = { naming = false })
}

@Composable
private fun Details(t: TrackEntity) {
    val app = LocalApp.current
    val stats by app.music.stats.collectAsState()
    val s = stats[t.id]
    Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 32.dp)) {
        Text(t.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(12.dp))
        @Composable
        fun line(name: String, value: String?) {
            if (value.isNullOrBlank()) return
            Row(Modifier.padding(vertical = 5.dp)) {
                Text(name, Modifier.width(112.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(value, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            }
        }
        line("Artist", t.artist.replace(";", ","))
        line("Album", t.album)
        line("Album artist", t.albumArtist)
        line("Composer", t.composer)
        line("Genre", t.genre.replace(";", ","))
        line("Year", t.year.takeIf { it > 0 }?.toString())
        line("Track", t.trackNo.takeIf { it > 0 }?.let { n -> if (t.discNo > 0) "$n on disc ${t.discNo}" else "$n" })
        line("Length", Format.clock(t.durationMs))
        line("Format", Format.quality(t))
        if (Formats.isLossless(t.codec)) line("Bitrate", "${(t.bitrate + 500) / 1000} kbps")
        line("Channels", when (t.channels) { 1 -> "Mono"; 2 -> "Stereo"; else -> "${t.channels}" })
        line("Volume tags", listOfNotNull(t.trackGain?.let { "song ${Format.db(it)}" }, t.albumGain?.let { "album ${Format.db(it)}" }).joinToString(", "))
        line("Played", s?.playCount?.takeIf { it > 0 }?.let { if (it == 1) "Once" else "$it times" })
        line("File", t.path + if (t.cueIndex > 0) " (track ${t.cueIndex} of the cue sheet)" else "")
        line("Size", Format.size(t.size))
    }
}

@Composable
private fun Sleep(close: () -> Unit) {
    val app = LocalApp.current
    val state by app.player.state.collectAsState()
    val settings by app.settings.state.collectAsState()
    var minutes by remember { mutableFloatStateOf(settings.sleepMinutes.toFloat()) }
    Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 32.dp)) {
        Text("Sleep timer", style = MaterialTheme.typography.titleLarge)
        val status = when (val s = state.sleep) {
            SleepState.Off -> null
            SleepState.EndOfSong -> "Stops after this song"
            is SleepState.Countdown -> "Stops in ${Format.clock(s.remainingMs)}" + if (settings.sleepFinishSong) ", after the song" else ""
        }
        if (status != null) {
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(status, Modifier.weight(1f), color = MaterialTheme.colorScheme.primary)
                TextButton({ app.player.cancelSleepTimer(); close() }) { Text("Turn off") }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text("${minutes.toInt()} minutes", style = MaterialTheme.typography.headlineMedium)
        Slider(minutes, { minutes = (it / 5).toInt() * 5f }, valueRange = 5f..120f)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Let the last song finish", Modifier.weight(1f))
            Switch(settings.sleepFinishSong, { v -> app.change { it.copy(sleepFinishSong = v) } })
        }
        Spacer(Modifier.height(16.dp))
        Button({
            app.change { it.copy(sleepMinutes = minutes.toInt()) }
            app.player.startSleepTimer(minutes.toInt())
            close()
        }, Modifier.fillMaxWidth()) { Text("Start") }
        OutlinedButton({ app.player.sleepAfterSong(); close() }, Modifier.fillMaxWidth()) { Text("Stop after this song") }
    }
}

@Composable
private fun Queue(close: () -> Unit) {
    val app = LocalApp.current
    val state by app.player.state.collectAsState()
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (state.index - 1).coerceAtLeast(0))
    val reorder = remember { Reorder(list) { from, to -> app.player.move(from, to) } }
    var naming by remember { mutableStateOf(false) }
    LaunchedEffect(state.queue) { reorder.settled() }
    Row(Modifier.padding(start = 24.dp, end = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Queue", style = MaterialTheme.typography.titleLarge)
            val left = state.upNext.sumOf { it.track.durationMs }
            Text(
                if (state.upNext.isEmpty()) Format.songs(state.queue.size) else "${state.index + 1} of ${state.queue.size} · ${Format.length(left)} to come",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton({ naming = true }) { Text("Save") }
        TextButton({ app.player.clear(); close(); app.playerOpen = false }) { Text("Clear") }
    }
    val shown = reorder.order?.mapNotNull { state.queue.getOrNull(it) } ?: state.queue
    LazyColumn(state = list, contentPadding = PaddingValues(bottom = 24.dp)) {
        itemsIndexed(shown, key = { _, e -> e.uid }) { i, e ->
            Surface(draggedItem(reorder, e.uid), color = BottomSheetDefaults.ContainerColor) {
                SongRow(e.track, playing = e.uid == state.queue.getOrNull(state.index)?.uid, onClick = { app.player.skipTo(i) }, subtitle = Format.artist(e.track)) {
                    IconButton({ app.player.remove(i) }) { Icon(Icons.Rounded.Close, "Remove ${e.track.title}", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                    Box(Modifier.size(48.dp).dragHandle(reorder, list, e.uid, i, shown.size, 0), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.DragHandle, "Move ${e.track.title}", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
    if (naming) NameDialog("Save queue as playlist", "", "Save", onDone = { name ->
        app.launch { app.music.createPlaylist(name, state.queue.map { it.track.id }) }
        app.say("Saved as $name")
    }, onClose = { naming = false })
}
