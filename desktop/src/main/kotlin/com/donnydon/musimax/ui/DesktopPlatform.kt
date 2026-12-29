package com.donnydon.musimax.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import com.donnydon.musimax.DesktopContainer
import com.donnydon.musimax.audio.SoundOut
import com.donnydon.musimax.data.Playlist
import com.donnydon.musimax.data.library.Scanner
import com.donnydon.musimax.files.DesktopFiles
import com.donnydon.musimax.system.NativeSystem
import com.donnydon.musimax.system.WindowsNative
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** What the screens ask of Windows and Linux. */
class DesktopPlatform(private val c: DesktopContainer, private val scope: CoroutineScope) : Platform, Desktop {
    lateinit var model: AppModel
    var onMini: () -> Unit = {}

    override val desktop: Desktop get() = this
    override fun showMini() = onMini()
    override suspend fun outputs(): List<String> = withContext(Dispatchers.IO) { SoundOut.devices() }

    /** The window that dialogs belong to. */
    var window = 0L

    fun positionMs() = c.player.positionMs

    override val version: String = System.getProperty("musimax.version") ?: "test"
    override val addWidget: (() -> Unit)? = null

    override fun addFolder() = attempt("That folder can't be read") {
        val music = File(System.getProperty("user.home"), "Music").path
        pick(WindowsNative.FOLDER, "Choose a folder with music", folder = music)?.let { add(it) }
    }

    /** Adds a folder, or says why there is no need to. */
    fun add(folder: File) {
        val path = folder.absoluteFile.normalize()
        val known = c.music.folders.value.orEmpty().firstOrNull { path.startsWith(File(it.uri)) }
        if (known != null) return model.say(if (File(known.uri) == path) "You've already added this folder" else "Already found through “${known.name}”")
        c.music.addFolder(path.path, path.name.ifEmpty { path.path })
    }

    override fun importPlaylist() = attempt("That file can't be read") {
        val file = pick(WindowsNative.OPEN, "Import a playlist", types = PLAYLISTS) ?: return@attempt
        val data = withContext(Dispatchers.IO) { c.files.read(file.path, Scanner.MAX_TEXT) } ?: error("Too large")
        val (found, all) = c.music.importM3u(file.nameWithoutExtension, data)
        model.say(if (found == 0) "None of its songs are in your library" else "Found $found of $all songs")
    }

    override fun exportPlaylist(playlist: Playlist) = attempt("The file can't be written") {
        val text = c.music.exportM3u(playlist)
        save("Export the playlist", playlist.name.replace(Regex("[\\\\/:*?\"<>|]"), "_") + ".m3u8", PLAYLISTS, text, "Playlist saved")
    }

    override fun saveBackup() = attempt("The backup failed") {
        save("Save a backup", "MusiMax backup.json", BACKUPS, c.backup.create(), "Backup saved")
    }

    override fun openBackup() = attempt("That isn't a MusiMax backup") {
        val file = pick(WindowsNative.OPEN, "Restore a backup", types = BACKUPS) ?: return@attempt
        val data = withContext(Dispatchers.IO) { c.files.read(file.path, 100_000_000) } ?: error("Too large")
        model.say(c.backup.restore(data.decodeToString()).summary)
    }

    private suspend fun save(title: String, name: String, types: String, text: String, done: String) {
        val file = pick(WindowsNative.SAVE, title, name, types) ?: return
        withContext(Dispatchers.IO) { file.writeText(text) }
        model.say(done)
    }

    private var asking = false

    private suspend fun pick(kind: Int, title: String, name: String = "", types: String = "", folder: String = ""): File? {
        if (asking) return null
        asking = true
        return try {
            withContext(Dispatchers.IO) {
                if (NativeSystem.windows) WindowsNative.nativePick(kind, window, title, name, types, folder)?.let(::File) else null
            }
        } finally {
            asking = false
        }
    }

    private fun attempt(failure: String, block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                System.err.println("$failure: $e")
                model.say(failure)
            }
        }
    }

    override fun pixels(path: String): IntArray? = DesktopFiles.pixels(path)

    @Composable
    override fun systemColors(dark: Boolean): ColorScheme? = null

    // ---- Going back --------------------------------------------------------------------------

    private class Back(var enabled: Boolean, var action: () -> Unit)
    private val backs = ArrayList<Back>()

    /** Escape, Alt+Left, or a mouse's back button. What appeared last goes first. */
    fun back(): Boolean = backs.lastOrNull { it.enabled }?.let { it.action(); true } ?: false

    @Composable
    override fun OnBack(enabled: Boolean, action: () -> Unit) {
        val back = remember { Back(enabled, action) }
        SideEffect {
            back.enabled = enabled
            back.action = action
        }
        DisposableEffect(back) {
            backs += back
            onDispose { backs -= back }
        }
    }

    private companion object {
        const val PLAYLISTS = "Playlists|*.m3u8;*.m3u"
        const val BACKUPS = "Backups|*.json"
    }
}
