package com.donnydon.musimax.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.donnydon.musimax.data.Playlist
import com.donnydon.musimax.data.db.TrackEntity
import com.donnydon.musimax.data.library.Album
import com.donnydon.musimax.data.library.Artist
import com.donnydon.musimax.data.library.Library
import com.donnydon.musimax.data.library.SmartList
import com.donnydon.musimax.data.settings.AlbumSort
import com.donnydon.musimax.data.settings.TrackSort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

val SmartList.icon: ImageVector
    get() = when (this) {
        SmartList.FAVOURITES -> Icons.Rounded.Favorite
        SmartList.RECENTLY_ADDED -> Icons.Rounded.NewReleases
        SmartList.RECENTLY_PLAYED -> Icons.Rounded.History
        SmartList.MOST_PLAYED -> Icons.Rounded.Whatshot
        SmartList.NEVER_PLAYED -> Icons.Rounded.Explore
    }

// ---- Home ------------------------------------------------------------------------------------

@Composable
fun HomeScreen(library: Library, padding: PaddingValues) {
    val app = LocalApp.current
    val stats by app.music.stats.collectAsState()
    val recentAlbums = remember(library, stats) { library.newAlbums(stats).take(15) }
    val played = remember(library, stats) { SmartList.RECENTLY_PLAYED.tracks(library, stats) }
    val playedAlbums = remember(library, played) { played.mapNotNull(library::albumOf).distinctBy { it.key }.take(15) }
    val most = remember(library, stats) { SmartList.MOST_PLAYED.tracks(library, stats).take(6) }
    val state by app.player.state.collectAsState()

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 16.dp)) {
        item {
            Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("MusiMax", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                if (!LocalSettingsInRail.current) IconButton({ app.open(Screen.Settings) }) { Icon(Icons.Rounded.Settings, "Settings") }
            }
        }
        item {
            Card(
                onClick = { app.player.play(library.tracks, -1, shuffle = true) }, Modifier.fillMaxWidth().padding(16.dp),
                shape = RoundedCornerShape(24.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primary),
            ) {
                Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Shuffle everything", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                        Text("${Format.songs(library.tracks.size)} · ${Format.albums(library.albums.size)}", style = MaterialTheme.typography.bodyMedium)
                    }
                    Icon(Icons.Rounded.Shuffle, null, Modifier.size(32.dp))
                }
            }
        }
        item {
            FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), maxItemsInEachRow = 2) {
                listOf(SmartList.FAVOURITES, SmartList.RECENTLY_ADDED, SmartList.RECENTLY_PLAYED, SmartList.MOST_PLAYED).forEach { s ->
                    Surface({ app.open(Screen.Smart(s)) }, Modifier.weight(1f), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(s.icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                            Text(s.title, Modifier.padding(start = 12.dp), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        if (playedAlbums.isNotEmpty()) item { AlbumShelf("Listen again", playedAlbums) }
        item { AlbumShelf("New in your library", recentAlbums) }
        if (most.isNotEmpty()) {
            item { Heading("Your top songs") }
            items(most, key = { it.id }) { t ->
                SongRow(t, playing = t.id == state.track?.id, onClick = { app.player.play(most, most.indexOf(t)) }) { SongMenuButton(t) }
            }
        }
    }
}

@Composable
private fun AlbumShelf(title: String, albums: List<Album>) {
    if (albums.isEmpty()) return
    val app = LocalApp.current
    Heading(title)
    val row = rememberLazyListState()
    // New albums go in front, and should be seen there.
    LaunchedEffect(albums.first().key) { if (!row.isScrollInProgress) row.scrollToItem(0) }
    val mouse = remember { MutableInteractionSource() }
    val hovered by mouse.collectIsHoveredAsState()
    val scope = rememberCoroutineScope()
    Box(Modifier.hoverable(mouse)) {
        LazyRow(state = row, contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(albums, key = { it.key }) { a -> AlbumCard(a, Modifier.width(140.dp)) { app.open(Screen.Album(a.key)) } }
        }
        // A finger pushes the row; a mouse needs something to click.
        @Composable
        fun arrow(back: Boolean, shown: Boolean) = AnimatedVisibility(
            hovered && shown, Modifier.align(if (back) Alignment.CenterStart else Alignment.CenterEnd).padding(horizontal = 8.dp).padding(bottom = 40.dp), fadeIn(), fadeOut(),
        ) {
            FilledIconButton(
                { scope.launch { row.animateScrollBy(row.layoutInfo.viewportSize.width * if (back) -0.8f else 0.8f) } },
                colors = IconButtonDefaults.filledIconButtonColors(MaterialTheme.colorScheme.inverseSurface, MaterialTheme.colorScheme.inverseOnSurface),
            ) { Icon(if (back) Icons.Rounded.ChevronLeft else Icons.Rounded.ChevronRight, if (back) "Back" else "Further") }
        }
        arrow(true, row.canScrollBackward)
        arrow(false, row.canScrollForward)
    }
}

@Composable
private fun AlbumCard(a: Album, modifier: Modifier, onClick: () -> Unit) {
    val app = LocalApp.current
    val menu = { app.sheet = Sheet.OfAlbum(a) }
    Column(modifier.clip(RoundedCornerShape(14.dp)).onRightClick(menu).combinedClickable(onLongClick = menu, onClick = onClick)) {
        Cover(a.cover, Modifier.fillMaxWidth().aspectRatio(1f), 14.dp, Icons.Rounded.Album)
        Text(a.title, Modifier.padding(top = 8.dp, start = 2.dp), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(a.artist, Modifier.padding(start = 2.dp, bottom = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ---- Library ---------------------------------------------------------------------------------

private val tabs = listOf("Songs", "Albums", "Artists", "Genres", "Folders")

@Composable
fun LibraryScreen(library: Library, padding: PaddingValues) {
    val app = LocalApp.current
    val settings by app.settings.state.collectAsState()
    val pager = rememberPagerState(initialPage = 1) { tabs.size }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp).height(48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Library", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            when (pager.currentPage) {
                0 -> SortMenu(TrackSort.entries, { it.title }, settings.trackSort, settings.trackSortDown) { s, d -> app.change { it.copy(trackSort = s, trackSortDown = d) } }
                1 -> {
                    SortMenu(AlbumSort.entries, { it.title }, settings.albumSort, settings.albumSortDown) { s, d -> app.change { it.copy(albumSort = s, albumSortDown = d) } }
                    IconButton({ app.change { it.copy(albumGrid = !it.albumGrid) } }) {
                        Icon(if (settings.albumGrid) Icons.Rounded.ViewAgenda else Icons.Rounded.GridView, if (settings.albumGrid) "Show as list" else "Show as grid")
                    }
                }
            }
        }
        PrimaryScrollableTabRow(pager.currentPage, edgePadding = 8.dp, containerColor = MaterialTheme.colorScheme.background) {
            tabs.forEachIndexed { i, t -> Tab(pager.currentPage == i, { scope.launch { pager.animateScrollToPage(i) } }, text = { Text(t) }) }
        }
        val bottom = PaddingValues(bottom = padding.calculateBottomPadding())
        HorizontalPager(pager, Modifier.weight(1f)) { page ->
            when (page) {
                0 -> Songs(library, settings.trackSort, settings.trackSortDown, bottom)
                1 -> Albums(library, settings.albumSort, settings.albumSortDown, settings.albumGrid, bottom)
                2 -> Artists(library, bottom)
                3 -> Genres(library, bottom)
                else -> FolderList(library, null, "", bottom)
            }
        }
    }
}

@Composable
private fun <T> SortMenu(all: List<T>, title: (T) -> String, now: T, down: Boolean, onChange: (T, Boolean) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton({ open = true }) { Icon(Icons.AutoMirrored.Rounded.Sort, "Sort") }
        Menu(open, { open = false }) {
            all.forEach { s ->
                DropdownMenuItem({ Text(title(s)) }, { open = false; onChange(s, if (s == now) !down else false) }, trailingIcon = {
                    if (s == now) Icon(if (down) Icons.Rounded.ArrowDownward else Icons.Rounded.ArrowUpward, if (down) "Descending" else "Ascending")
                })
            }
        }
    }
}

private fun initial(text: String) = Library.sortKey(text).firstOrNull()?.let { if (it.isLetter()) it.uppercase() else "#" } ?: "#"

@Composable
private fun Songs(library: Library, sort: TrackSort, down: Boolean, padding: PaddingValues) {
    val app = LocalApp.current
    val tracks by produceState(if (sort == TrackSort.TITLE && !down) library.tracks else emptyList(), library, sort, down) {
        value = withContext(Dispatchers.Default) {
            val sorted = when (sort) {
                TrackSort.TITLE -> library.tracks
                TrackSort.ARTIST -> library.tracks.sortedBy { Library.sortKey(it.artist) }
                TrackSort.ALBUM -> library.tracks.sortedWith(compareBy({ Library.sortKey(it.album) }, { it.discNo }, { it.trackNo }))
                TrackSort.ADDED -> library.tracks.sortedByDescending { it.addedAt }
                TrackSort.YEAR -> library.tracks.sortedByDescending { it.year }
                TrackSort.LENGTH -> library.tracks.sortedBy { it.durationMs }
            }
            if (down) sorted.reversed() else sorted
        }
    }
    SongList(tracks, padding = padding, headerCount = 1, scrollLabel = {
        when (sort) {
            TrackSort.ARTIST -> initial(it.artist)
            TrackSort.ALBUM -> initial(it.album)
            TrackSort.YEAR -> if (it.year > 0) "${it.year}" else "–"
            TrackSort.LENGTH -> Format.clock(it.durationMs)
            else -> initial(it.title)
        }
    }) {
        item { PlayButtons({ app.player.play(tracks) }, { app.player.play(tracks, -1, true) }, Modifier.padding(16.dp)) }
    }
}

@Composable
private fun Albums(library: Library, sort: AlbumSort, down: Boolean, grid: Boolean, padding: PaddingValues) {
    val app = LocalApp.current
    val albums = remember(library, sort, down) {
        val sorted = when (sort) {
            AlbumSort.TITLE -> library.albums
            AlbumSort.ARTIST -> library.albums.sortedBy { Library.sortKey(it.artist) }
            AlbumSort.YEAR -> library.albums.sortedByDescending { it.year }
            AlbumSort.ADDED -> library.albums.sortedByDescending { it.addedAt }
        }
        if (down) sorted.reversed() else sorted
    }
    val label = { i: Int ->
        albums.getOrNull(i)?.let {
            when (sort) {
                AlbumSort.ARTIST -> initial(it.artist)
                AlbumSort.YEAR -> if (it.year > 0) "${it.year}" else "–"
                else -> initial(it.title)
            }
        } ?: ""
    }
    if (grid) {
        val state = rememberLazyGridState()
        Box(Modifier.fillMaxSize()) {
            LazyVerticalGrid(
                GridCells.Adaptive(150.dp), state = state, contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, padding.calculateBottomPadding() + 16.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                items(albums, key = { it.key }) { a -> AlbumCard(a, Modifier.animateItem()) { app.open(Screen.Album(a.key)) } }
            }
            FastScroller(state, padding.calculateBottomPadding(), label)
        }
    } else {
        val state = rememberLazyListState()
        Box(Modifier.fillMaxSize()) {
            LazyColumn(state = state, contentPadding = PaddingValues(bottom = padding.calculateBottomPadding() + 16.dp)) {
                items(albums, key = { it.key }) { a -> AlbumRow(a) }
            }
            FastScroller(state, padding.calculateBottomPadding(), label)
        }
    }
}

@Composable
private fun Row2(title: String, subtitle: String, onClick: () -> Unit, onMenu: (() -> Unit)? = null, trailing: @Composable () -> Unit = {}, picture: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().then(if (onMenu != null) Modifier.onRightClick(onMenu) else Modifier).combinedClickable(onClick = onClick, onLongClick = onMenu).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        picture()
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing()
    }
}

@Composable
private fun AlbumRow(a: Album) {
    val app = LocalApp.current
    Row2(a.title, a.artist + if (a.year > 0) " · ${a.year}" else "", { app.open(Screen.Album(a.key)) }, { app.sheet = Sheet.OfAlbum(a) }) { Cover(a.cover, Modifier.size(56.dp), icon = Icons.Rounded.Album) }
}

@Composable
private fun ArtistRow(a: Artist) {
    val app = LocalApp.current
    val albums = a.albums.size + a.appearsOn.size
    Row2(a.name, listOfNotNull(Format.albums(albums).takeIf { albums > 0 }, Format.songs(a.tracks.size)).joinToString(" · "), { app.open(Screen.Artist(a.name)) }) {
        Cover(a.cover, Modifier.size(52.dp), 26.dp, Icons.Rounded.Person)
    }
}

@Composable
private fun Artists(library: Library, padding: PaddingValues) {
    val state = rememberLazyListState()
    Box(Modifier.fillMaxSize()) {
        LazyColumn(state = state, contentPadding = PaddingValues(top = 8.dp, bottom = padding.calculateBottomPadding() + 16.dp)) {
            items(library.artists, key = { it.name }) { ArtistRow(it) }
        }
        FastScroller(state, padding.calculateBottomPadding()) { i -> library.artists.getOrNull(i)?.let { initial(it.name) } ?: "" }
    }
}

@Composable
private fun Genres(library: Library, padding: PaddingValues) {
    val app = LocalApp.current
    if (library.genres.isEmpty()) return Empty(Icons.Rounded.Category, "No genres", "None of your songs has a genre in its tags.")
    LazyColumn(contentPadding = PaddingValues(top = 8.dp, bottom = padding.calculateBottomPadding() + 16.dp)) {
        items(library.genres, key = { it.name }) { g ->
            Row2(g.name, Format.songs(g.tracks.size), { app.open(Screen.Genre(g.name)) }) {
                Cover(g.tracks.firstNotNullOfOrNull { it.cover }, Modifier.size(52.dp), icon = Icons.Rounded.Category)
            }
        }
    }
}

/** What is directly in a folder. With no [folderId], the folders the listener added. */
@Composable
private fun FolderList(library: Library, folderId: Long?, path: String, padding: PaddingValues) {
    val app = LocalApp.current
    val roots by app.music.folders.collectAsState()
    if (folderId == null) {
        LazyColumn(contentPadding = PaddingValues(top = 8.dp, bottom = padding.calculateBottomPadding() + 16.dp)) {
            items(roots.orEmpty(), key = { it.id }) { f ->
                val n = remember(library, f) { library.tracks.count { it.folderId == f.id } }
                Row2(f.name, Format.songs(n), { app.open(Screen.Folder(f.id, "")) }) { FolderIcon() }
            }
        }
        return
    }
    val prefix = if (path.isEmpty()) "" else "$path/"
    val inside = remember(library, folderId, path) {
        library.tracks.filter { it.folderId == folderId && it.path.startsWith(prefix) }.sortedWith(compareBy({ it.path.lowercase() }, { it.cueIndex }))
    }
    val folders = remember(inside) {
        inside.filter { '/' in it.path.removePrefix(prefix) }.groupBy { it.path.removePrefix(prefix).substringBefore('/') }.toList()
    }
    val here = remember(inside) { inside.filter { '/' !in it.path.removePrefix(prefix) } }
    SongList(here, padding = padding) {
        if (inside.isNotEmpty()) item { PlayButtons({ app.player.play(inside) }, { app.player.play(inside, -1, true) }, Modifier.padding(16.dp)) }
        items(folders, key = { "dir:${it.first}" }) { (name, songs) ->
            Row2(name, Format.songs(songs.size), { app.open(Screen.Folder(folderId, prefix + name)) }) { FolderIcon() }
        }
    }
}

@Composable
private fun FolderIcon(size: Dp = 48.dp) = Box(Modifier.size(size), contentAlignment = Alignment.Center) {
    Icon(Icons.Rounded.Folder, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.primary)
}

// ---- One album, artist, genre or folder ------------------------------------------------------

@Composable
fun DetailBar(title: String, padding: PaddingValues, actions: @Composable RowScope.() -> Unit = {}, content: @Composable (PaddingValues) -> Unit) {
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) }, navigationIcon = { BackButton() }, actions = actions,
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
        )
        content(PaddingValues(bottom = padding.calculateBottomPadding()))
    }
}

@Composable
private fun MoreActions(tracks: List<TrackEntity>, extra: @Composable ColumnScope.(close: () -> Unit) -> Unit = {}) {
    val app = LocalApp.current
    var open by remember { mutableStateOf(false) }
    val close = { open = false }
    IconButton({ open = true }) { Icon(Icons.Rounded.MoreVert, "More") }
    Menu(open, close) {
        if (tracks.isNotEmpty()) {
            DropdownMenuItem({ Text("Play next") }, { close(); app.playNext(tracks) }, leadingIcon = { Icon(Icons.Rounded.SkipNext, null) })
            DropdownMenuItem({ Text("Add to queue") }, { close(); app.addToQueue(tracks) }, leadingIcon = { Icon(Icons.AutoMirrored.Rounded.QueueMusic, null) })
            DropdownMenuItem({ Text("Add to playlist") }, { close(); app.sheet = Sheet.AddToPlaylist(tracks.map { it.id }) }, leadingIcon = { Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, null) })
        }
        extra(close)
    }
}

@Composable
fun AlbumScreen(album: Album?, library: Library, padding: PaddingValues) {
    val app = LocalApp.current
    if (album == null) return Gone(padding)
    val settings by app.settings.state.collectAsState()
    CoverTheme(album.cover, settings) {
        Surface(color = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onBackground) {
            DetailBar("", padding, { MoreActions(album.tracks) }) { inner ->
                SongList(album.tracks, padding = inner, numbered = true) {
                    item {
                        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
                            if (maxWidth >= 520.dp) {
                                Row(Modifier.padding(bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Cover(album.cover, Modifier.size(200.dp), 24.dp, Icons.Rounded.Album)
                                    Column(Modifier.weight(1f).padding(start = 28.dp)) { AboutAlbum(album, library, Alignment.Start) }
                                }
                            } else {
                                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Cover(album.cover, Modifier.fillMaxWidth(0.68f).aspectRatio(1f), 24.dp, Icons.Rounded.Album)
                                    Spacer(Modifier.height(20.dp))
                                    AboutAlbum(album, library, Alignment.CenterHorizontally)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.AboutAlbum(album: Album, library: Library, side: Alignment.Horizontal) {
    val app = LocalApp.current
    val centred = side == Alignment.CenterHorizontally
    Text(
        album.title, Modifier.align(side), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
        textAlign = if (centred) TextAlign.Center else TextAlign.Start,
    )
    TextButton(
        { app.open(Screen.Artist(album.artist)) }, Modifier.align(side), enabled = library.artist(album.artist) != null,
        contentPadding = if (centred) ButtonDefaults.TextButtonContentPadding else PaddingValues(0.dp),
    ) {
        Text(album.artist, style = MaterialTheme.typography.titleMedium)
    }
    Text(
        listOfNotNull(album.year.takeIf { it > 0 }?.toString(), Format.songs(album.tracks.size), Format.length(album.durationMs)).joinToString(" · "),
        Modifier.align(side), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    PlayButtons({ app.player.play(album.tracks) }, { app.player.play(album.tracks, -1, true) }, Modifier.padding(vertical = 20.dp))
}

@Composable
fun ArtistScreen(artist: Artist?, padding: PaddingValues) {
    val app = LocalApp.current
    if (artist == null) return Gone(padding)
    DetailBar(artist.name, padding, { MoreActions(artist.tracks) }) { inner ->
        SongList(artist.tracks, padding = inner) {
            item { PlayButtons({ app.player.play(artist.tracks) }, { app.player.play(artist.tracks, -1, true) }, Modifier.padding(16.dp)) }
            if (artist.albums.isNotEmpty()) item { AlbumShelf("Albums", artist.albums) }
            if (artist.appearsOn.isNotEmpty()) item { AlbumShelf("Appears on", artist.appearsOn) }
            item { Heading("Songs") }
        }
    }
}

@Composable
fun GenreScreen(name: String, library: Library, padding: PaddingValues) {
    val app = LocalApp.current
    val tracks = library.genres.firstOrNull { it.name == name }?.tracks ?: return Gone(padding)
    DetailBar(name, padding, { MoreActions(tracks) }) { inner ->
        SongList(tracks, padding = inner) { item { PlayButtons({ app.player.play(tracks) }, { app.player.play(tracks, -1, true) }, Modifier.padding(16.dp)) } }
    }
}

@Composable
fun FolderScreen(screen: Screen.Folder, library: Library, padding: PaddingValues) {
    val roots by LocalApp.current.music.folders.collectAsState()
    val title = screen.path.substringAfterLast('/').ifEmpty { roots?.firstOrNull { it.id == screen.folderId }?.name ?: "" }
    DetailBar(title, padding) { FolderList(library, screen.folderId, screen.path, it) }
}

@Composable
private fun Gone(padding: PaddingValues) = DetailBar("", padding) {
    Empty(Icons.Rounded.SearchOff, "Not here any more", "Its files may have been moved, renamed or removed.")
}

// ---- Playlists -------------------------------------------------------------------------------

@Composable
fun PlaylistsScreen(library: Library, padding: PaddingValues) {
    val app = LocalApp.current
    val lists by app.music.playlists.collectAsState()
    val stats by app.music.stats.collectAsState()
    var naming by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 16.dp)) {
        item {
            Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Playlists", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                IconButton({ app.platform.importPlaylist() }) { Icon(Icons.Rounded.FileOpen, "Import a playlist file") }
                IconButton({ naming = true }) { Icon(Icons.Rounded.Add, "New playlist") }
            }
        }
        items(SmartList.entries, key = { it.name }) { s ->
            val n = remember(library, stats) { s.tracks(library, stats).size }
            Row2(s.title, Format.songs(n), { app.open(Screen.Smart(s)) }) {
                Surface(Modifier.size(52.dp), RoundedCornerShape(14.dp), MaterialTheme.colorScheme.primaryContainer) {
                    Box(contentAlignment = Alignment.Center) { Icon(s.icon, null) }
                }
            }
        }
        item { Heading("Yours") }
        if (lists.isEmpty()) item {
            Text(if (app.platform.desktop != null) "Make a playlist with +, or pick several songs anywhere with Ctrl + click and add them."
                else "Make a playlist with +, or hold a song anywhere to pick several and add them.", Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(lists, key = { it.id }) { p ->
            Row2(p.name, Format.songs(p.tracks.size) + if (p.tracks.isNotEmpty()) " · ${Format.length(p.tracks.sumOf { it.durationMs })}" else "", { app.open(Screen.UserPlaylist(p.id)) }) {
                Mosaic(p.tracks, Modifier.size(52.dp))
            }
        }
    }
    if (naming) NameDialog("New playlist", "", "Create", onDone = { name -> app.launch { app.open(Screen.UserPlaylist(app.music.createPlaylist(name))) } }, onClose = { naming = false })
}

/** Four covers from a list of songs, or one if there aren't four different ones. */
@Composable
private fun Mosaic(tracks: List<TrackEntity>, modifier: Modifier, corner: Dp = 10.dp) {
    val covers = remember(tracks) { tracks.asSequence().mapNotNull { it.cover }.distinct().take(4).toList() }
    if (covers.size < 4) return Cover(covers.firstOrNull(), modifier, corner, Icons.AutoMirrored.Rounded.QueueMusic)
    Column(modifier.clip(RoundedCornerShape(corner))) {
        covers.chunked(2).forEach { two -> Row(Modifier.weight(1f)) { two.forEach { Cover(it, Modifier.weight(1f).fillMaxHeight(), 0.dp) } } }
    }
}

@Composable
fun SmartScreen(list: SmartList, library: Library, padding: PaddingValues) {
    val app = LocalApp.current
    val stats by app.music.stats.collectAsState()
    val tracks = remember(library, stats, list) { list.tracks(library, stats) }
    val removed = remember(library, stats, list) { if (list == SmartList.RECENTLY_ADDED) library.tracks.filter { stats[it.id]?.notNew == true } else emptyList() }
    DetailBar(list.title, padding, {
        if (tracks.isNotEmpty() || removed.isNotEmpty()) MoreActions(tracks) { close ->
            if (removed.isNotEmpty()) DropdownMenuItem({ Text("Bring back ${Format.songs(removed.size)} you removed") }, { close(); app.music.setNew(removed.map { it.id }, true) }, leadingIcon = { Icon(Icons.Rounded.Restore, null) })
        }
    }) { inner ->
        if (tracks.isEmpty()) return@DetailBar Empty(
            list.icon, "Nothing here yet", when (list) {
                SmartList.FAVOURITES -> "Tap the heart on a song you love, and it shows up here."
                SmartList.NEVER_PLAYED -> "You have played every one of your songs."
                SmartList.RECENTLY_ADDED -> "Music you add to your folders shows up here."
                else -> "This list fills itself as you listen."
            },
        )
        SongList(tracks, padding = inner) {
            item { PlayButtons({ app.player.play(tracks) }, { app.player.play(tracks, -1, true) }, Modifier.padding(16.dp)) }
        }
    }
}

@Composable
fun PlaylistScreen(playlist: Playlist?, padding: PaddingValues) {
    val app = LocalApp.current
    if (playlist == null) return Gone(padding)
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var arranging by remember { mutableStateOf(false) }
    val tracks = playlist.tracks
    DetailBar(playlist.name, padding, {
        if (arranging) TextButton({ arranging = false }) { Text("Done") } else MoreActions(tracks) { close ->
            if (tracks.size > 1) DropdownMenuItem({ Text("Change order") }, { close(); arranging = true }, leadingIcon = { Icon(Icons.Rounded.SwapVert, null) })
            DropdownMenuItem({ Text("Rename") }, { close(); renaming = true }, leadingIcon = { Icon(Icons.Rounded.Edit, null) })
            if (tracks.isNotEmpty()) DropdownMenuItem({ Text("Export as M3U") }, { close(); app.platform.exportPlaylist(playlist) }, leadingIcon = { Icon(Icons.Rounded.SaveAlt, null) })
            DropdownMenuItem({ Text("Delete") }, { close(); deleting = true }, leadingIcon = { Icon(Icons.Rounded.Delete, null) })
        }
    }) { inner ->
        when {
            tracks.isEmpty() -> Empty(Icons.AutoMirrored.Rounded.PlaylistAdd, "An empty playlist", "Hold a song anywhere to pick several, then add them here.")
            arranging -> Arrange(playlist, inner)
            else -> SongList(tracks, padding = inner, onRemove = { app.music.removeFromPlaylist(playlist.id, it) }) {
                item {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Mosaic(tracks, Modifier.size(112.dp), 18.dp)
                        Column(Modifier.padding(start = 16.dp)) {
                            Text("${Format.songs(tracks.size)} · ${Format.length(tracks.sumOf { it.durationMs })}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    PlayButtons({ app.player.play(tracks) }, { app.player.play(tracks, -1, true) }, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                }
            }
        }
    }
    if (renaming) NameDialog("Rename playlist", playlist.name, "Rename", { app.music.renamePlaylist(playlist.id, it) }, { renaming = false })
    if (deleting) ConfirmDialog("Delete “${playlist.name}”?", "The songs themselves stay in your library.", "Delete", { app.back(); app.music.deletePlaylist(playlist.id) }, { deleting = false })
}

@Composable
private fun Arrange(playlist: Playlist, padding: PaddingValues) {
    val app = LocalApp.current
    val list = rememberLazyListState()
    val reorder = remember(playlist.id) { Reorder(list) { from, to -> app.music.moveInPlaylist(playlist.id, from, to) } }
    LaunchedEffect(playlist.tracks) { reorder.settled() }
    // A song can be in a playlist twice, so rows are told apart by which occurrence they are.
    val rows = remember(playlist.tracks) {
        val seen = HashMap<Long, Int>()
        playlist.tracks.map { t -> "${t.id}/${seen.merge(t.id)}" to t }
    }
    val shown = reorder.order?.mapNotNull { rows.getOrNull(it) } ?: rows
    LazyColumn(state = list, contentPadding = PaddingValues(bottom = padding.calculateBottomPadding() + 16.dp)) {
        items(shown.size, key = { shown[it].first }) { i ->
            val (key, t) = shown[i]
            Surface(draggedItem(reorder, key), color = MaterialTheme.colorScheme.background) {
                SongRow(t, playing = false, onClick = {}) {
                    Box(Modifier.size(48.dp).dragHandle(reorder, list, key, i, shown.size, 0), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.DragHandle, "Move ${t.title}")
                    }
                }
            }
        }
    }
}

private fun HashMap<Long, Int>.merge(id: Long): Int = ((this[id] ?: 0) + 1).also { this[id] = it }

// ---- Search ----------------------------------------------------------------------------------

@Composable
fun SearchScreen(library: Library, padding: PaddingValues) {
    val app = LocalApp.current
    var query by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    val state by app.player.state.collectAsState()
    val focus = remember { FocusRequester() }
    val found by produceState(library.search(query), library, query) { value = withContext(Dispatchers.Default) { library.search(query) } }
    LaunchedEffect(Unit) { if (query.isEmpty()) focus.requestFocus() }
    Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
        OutlinedTextField(
            query, { query = it }, Modifier.fillMaxWidth().padding(16.dp).focusRequester(focus).typing(), singleLine = true, shape = RoundedCornerShape(28.dp),
            placeholder = { Text("Songs, albums and artists") }, leadingIcon = { Icon(Icons.Rounded.Search, null) },
            trailingIcon = { if (query.isNotEmpty()) IconButton({ query = "" }) { Icon(Icons.Rounded.Close, "Clear") } },
        )
        if (query.isNotBlank() && found.isEmpty) return@Column Empty(Icons.Rounded.SearchOff, "Nothing found", "No song, album or artist matches “${query.trim()}”.")
        LazyColumn(contentPadding = PaddingValues(bottom = padding.calculateBottomPadding() + 16.dp)) {
            if (found.artists.isNotEmpty()) item { Heading("Artists") }
            items(found.artists.take(5), key = { "a:${it.name}" }) { ArtistRow(it) }
            if (found.albums.isNotEmpty()) item { AlbumShelf("Albums", found.albums.take(20)) }
            if (found.tracks.isNotEmpty()) item { Heading("Songs") }
            items(found.tracks.take(200), key = { it.id }) { t ->
                SongRow(t, playing = t.id == state.track?.id, onClick = { app.player.play(found.tracks, found.tracks.indexOf(t)) }) { SongMenuButton(t) }
            }
        }
    }
}
