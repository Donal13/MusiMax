package com.donnydon.musimax.ui

import androidx.compose.animation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.donnydon.musimax.data.library.Library

private class Destination(val screen: Screen, val title: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)

private val main = listOf(
    Destination(Screen.Home, "Home", Icons.Rounded.Home),
    Destination(Screen.Library, "Library", Icons.Rounded.LibraryMusic),
    Destination(Screen.Playlists, "Playlists", Icons.AutoMirrored.Rounded.QueueMusic),
    Destination(Screen.Search, "Search", Icons.Rounded.Search),
)

@Composable
fun App(app: AppModel) {
    val settings by app.settings.state.collectAsState()
    if (!settings.loaded) return
    CompositionLocalProvider(LocalApp provides app) {
        MusiMaxTheme(settings, app.platform) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                val library by app.music.library.collectAsState()
                val folders by app.music.folders.collectAsState()
                val lib = library
                when {
                    lib == null || folders == null -> Unit
                    folders!!.isEmpty() -> Welcome()
                    else -> Main(lib)
                }
            }
        }
    }
}

@Composable
private fun Welcome() {
    val app = LocalApp.current
    Empty(Icons.Rounded.LibraryMusic, "Where is your music?", "Pick the folder your songs are in. MusiMax finds everything in it and below, and never changes a file.", Modifier.safeDrawingPadding()) {
        Button({ app.platform.addFolder() }) { Text("Choose a folder") }
    }
}

@Composable
private fun Main(library: Library) {
    val app = LocalApp.current
    val state by app.player.state.collectAsState()
    val scan by app.music.scanner.state.collectAsState()
    val screen = app.stack.last()
    val saved = rememberSaveableStateHolder()
    app.platform.OnBack(app.stack.size > 1 && !app.playerOpen) { app.back() }
    LaunchedEffect(state.error) { state.error?.let(app::say) }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 700.dp
        Row(Modifier.fillMaxSize()) {
            if (wide) NavigationRail {
                Spacer(Modifier.weight(1f))
                main.forEach { d -> NavigationRailItem(app.stack.getOrNull(1) == d.screen || (d.screen == Screen.Home && app.stack.size == 1), { app.openMain(d.screen) }, { Icon(d.icon, null) }, label = { Text(d.title) }) }
                Spacer(Modifier.weight(1f))
            }
            Scaffold(
                Modifier.weight(1f), containerColor = MaterialTheme.colorScheme.background,
                snackbarHost = { SnackbarHost(app.messages) },
                bottomBar = {
                    Column {
                        if (scan.running && scan.total > 0) LinearProgressIndicator({ scan.done.toFloat() / scan.total }, Modifier.fillMaxWidth())
                        MiniPlayer(state, if (wide) Modifier.navigationBarsPadding().padding(bottom = 8.dp) else Modifier.padding(bottom = 8.dp))
                        if (!wide) NavigationBar {
                            main.forEach { d ->
                                NavigationBarItem(app.stack.getOrNull(1) == d.screen || (d.screen == Screen.Home && app.stack.size == 1), { app.openMain(d.screen) }, { Icon(d.icon, null) }, label = { Text(d.title) })
                            }
                        }
                    }
                },
            ) { padding ->
                AnimatedContent(screen, transitionSpec = { fadeIn() togetherWith fadeOut() }) { s ->
                    saved.SaveableStateProvider(s.toString()) { Show(s, library, scan.running, padding) }
                }
            }
        }
        AnimatedVisibility(app.playerOpen && state.track != null, enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
            app.platform.OnBack(app.playerOpen) { app.back() }
            PlayerScreen()
        }
        Sheets()
    }
}

@Composable
private fun Show(screen: Screen, library: Library, scanning: Boolean, padding: PaddingValues) {
    val app = LocalApp.current
    if (library.tracks.isEmpty() && screen != Screen.Settings && screen != Screen.Equalizer) {
        if (scanning) return Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
            CircularProgressIndicator()
            Text("Looking for music…", Modifier.padding(top = 16.dp))
        }
        return Empty(Icons.Rounded.MusicOff, "No music found", "None of your folders has songs MusiMax can play.", Modifier.padding(padding)) {
            Button({ app.open(Screen.Settings) }) { Text("Music folders") }
        }
    }
    val lists by app.music.playlists.collectAsState()
    when (screen) {
        Screen.Home -> HomeScreen(library, padding)
        Screen.Library -> LibraryScreen(library, padding)
        Screen.Playlists -> PlaylistsScreen(library, padding)
        Screen.Search -> SearchScreen(library, padding)
        Screen.Settings -> SettingsScreen(padding)
        Screen.Equalizer -> EqualizerScreen(padding)
        is Screen.Album -> AlbumScreen(library.albumByKey[screen.key], library, padding)
        is Screen.Artist -> ArtistScreen(library.artist(screen.name), padding)
        is Screen.Genre -> GenreScreen(screen.name, library, padding)
        is Screen.Folder -> FolderScreen(screen, library, padding)
        is Screen.Smart -> SmartScreen(screen.list, library, padding)
        is Screen.UserPlaylist -> PlaylistScreen(lists.firstOrNull { it.id == screen.id }, padding)
    }
}
