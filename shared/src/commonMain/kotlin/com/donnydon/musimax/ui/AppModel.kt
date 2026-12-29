package com.donnydon.musimax.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.IntOffset
import com.donnydon.musimax.data.MusicRepository
import com.donnydon.musimax.data.Playlist
import com.donnydon.musimax.data.db.TrackEntity
import com.donnydon.musimax.data.library.Album
import com.donnydon.musimax.data.library.SmartList
import com.donnydon.musimax.data.settings.AppSettings
import com.donnydon.musimax.data.settings.Settings
import com.donnydon.musimax.playback.MusicPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable
sealed interface Screen {
    @Serializable data object Home : Screen
    @Serializable data object Library : Screen
    @Serializable data object Playlists : Screen
    @Serializable data object Search : Screen
    @Serializable data object Settings : Screen
    @Serializable data object Equalizer : Screen
    @Serializable data class Album(val key: String) : Screen
    @Serializable data class Artist(val name: String) : Screen
    @Serializable data class Genre(val name: String) : Screen
    @Serializable data class Folder(val folderId: Long, val path: String) : Screen
    @Serializable data class UserPlaylist(val id: Long) : Screen
    @Serializable data class Smart(val list: SmartList) : Screen
}

/** What is open on top of the screens. */
sealed interface Sheet {
    data class Song(val track: TrackEntity, val extra: Pair<String, () -> Unit>? = null) : Sheet
    data class OfAlbum(val album: Album) : Sheet
    data class AddToPlaylist(val trackIds: List<Long>) : Sheet
    data class Details(val track: TrackEntity) : Sheet
    data object Queue : Sheet
    data object Sleep : Sheet
}

/** What only a computer has. */
interface Desktop {
    /** The names of the devices sound can go to. */
    suspend fun outputs(): List<String>

    /** Swaps the window for a small one that stays on top of others. */
    fun showMini()

    /** Opens the visuals. Null where there are none. */
    val visuals: (() -> Unit)?
}

/** What the screens ask of the system they run on. */
interface Platform {
    /** Null on a phone or tablet. */
    val desktop: Desktop?

    /** Lets the listener pick a folder with music, then adds it. */
    fun addFolder()
    fun importPlaylist()
    fun exportPlaylist(playlist: Playlist)
    fun saveBackup()
    fun openBackup()

    /** Offers to put the widget on the home screen. Null where there is none. */
    val addWidget: (() -> Unit)?

    /** The picture's pixels as ARGB, shrunk to a few thousand. */
    fun pixels(path: String): IntArray?

    /** The system's own colours, where it has them. */
    @Composable fun systemColors(dark: Boolean): ColorScheme?
    @Composable fun OnBack(enabled: Boolean, action: () -> Unit)
    val version: String
}

/** Everything the screens share: the data, the player, and where we are. */
class AppModel(
    val music: MusicRepository,
    val player: MusicPlayer,
    val settings: Settings,
    val platform: Platform,
    private val scope: CoroutineScope,
) {
    val stack = mutableStateListOf<Screen>(Screen.Home)
    var playerOpen by mutableStateOf(false)
    var sheet by mutableStateOf<Sheet?>(null)
    val messages = SnackbarHostState()

    /** Where the mouse was last pressed, for menus. */
    var pointer = IntOffset.Zero

    /** Something is being typed, so letters aren't keyboard shortcuts. */
    var typing by mutableStateOf(false)

    fun open(screen: Screen) {
        playerOpen = false
        sheet = null
        if (stack.last() != screen) stack += screen
    }

    /** Switches to one of the main screens. Back returns to Home before leaving the app. */
    fun openMain(screen: Screen) {
        stack.clear()
        stack += Screen.Home
        if (screen != Screen.Home) stack += screen
    }

    fun back() {
        if (playerOpen) playerOpen = false else if (stack.size > 1) stack.removeAt(stack.lastIndex)
    }

    fun change(block: (AppSettings) -> AppSettings) {
        scope.launch { settings.update(block) }
    }

    fun say(text: String, undo: (() -> Unit)? = null) {
        scope.launch {
            messages.currentSnackbarData?.dismiss()
            val answer = messages.showSnackbar(text, if (undo != null) "Undo" else null, duration = if (undo != null) SnackbarDuration.Long else SnackbarDuration.Short)
            if (answer == SnackbarResult.ActionPerformed) undo?.invoke()
        }
    }

    fun launch(block: suspend () -> Unit) {
        scope.launch { block() }
    }

    fun playNext(tracks: List<TrackEntity>) {
        player.playNext(tracks)
        say(if (tracks.size == 1) "Plays next" else "${tracks.size} songs play next")
    }

    /** They stay in the library, only not among what is new. */
    fun removeFromNew(name: String, tracks: List<TrackEntity>) {
        val ids = tracks.map { it.id }.filter { music.stats.value[it]?.notNew != true }
        music.setNew(ids, false)
        say("“$name” removed from Recently added") { music.setNew(ids, true) }
    }

    fun addToQueue(tracks: List<TrackEntity>) {
        player.addToQueue(tracks)
        say(if (tracks.size == 1) "Added to the queue" else "${tracks.size} songs added to the queue")
    }
}

/** For text fields: tells [AppModel.typing]. */
fun Modifier.typing(): Modifier = composed {
    val app = LocalApp.current
    DisposableEffect(Unit) { onDispose { app.typing = false } }
    onFocusChanged { app.typing = it.isFocused }
}

val LocalApp = staticCompositionLocalOf<AppModel> { error("No app") }
