package com.donnydon.musimax.ui

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.scale
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import com.donnydon.musimax.BuildConfig
import com.donnydon.musimax.MusiMaxApp
import com.donnydon.musimax.data.Playlist
import com.donnydon.musimax.data.library.Scanner
import com.donnydon.musimax.data.settings.Settings
import com.donnydon.musimax.widget.PlayerWidgetReceiver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@UnstableApi
class MainActivity : ComponentActivity(), Platform {
    private val c get() = (application as MusiMaxApp).container
    private lateinit var model: AppModel
    private var exporting: String? = null

    private val folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            val id = DocumentsContract.getTreeDocumentId(uri)
            c.music.addFolder(uri.toString(), id.substringAfterLast('/').substringAfterLast(':').ifEmpty { "Storage" })
        }
    }
    private val playlistPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) attempt("That file can't be read") {
            val data = withContext(Dispatchers.IO) { c.files.read(uri.toString(), Scanner.MAX_TEXT) } ?: error("Too large")
            val (found, all) = c.music.importM3u(nameOf(uri).substringBeforeLast('.'), data)
            model.say(if (found == 0) "None of its songs are in your library" else "Found $found of $all songs")
        }
    }
    private val playlistSaver = registerForActivityResult(ActivityResultContracts.CreateDocument("audio/x-mpegurl")) { save(it, "Playlist saved") }
    private val backupSaver = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { save(it, "Backup saved") }
    private val backupPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) attempt("That isn't a MusiMax backup") {
            val data = withContext(Dispatchers.IO) { c.files.read(uri.toString(), 100_000_000) } ?: error("Too large")
            val r = c.backup.restore(data.decodeToString())
            model.say("Restored ${if (r.playlists == 1) "1 playlist" else "${r.playlists} playlists"}" + if (r.notFound > 0) ". Not in your library: ${Format.songs(r.notFound)}" else "")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        model = AppModel(c.music, c.player, c.settings, this, lifecycleScope)
        if (savedInstanceState == null) {
            model.playerOpen = intent?.action == ACTION_PLAYER
            // Picks up songs added since last time. Known files aren't opened again.
            c.music.rescan()
        } else {
            savedInstanceState.getString(STACK)?.let { text ->
                runCatching { Settings.json.decodeFromString<List<Screen>>(text) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let {
                    model.stack.clear()
                    model.stack.addAll(it)
                }
            }
            model.playerOpen = savedInstanceState.getBoolean(PLAYER)
        }
        setContent {
            val settings by c.settings.state.collectAsState()
            val dark = isDark(settings)
            DisposableEffect(dark) {
                // The app's theme can differ from the system's, so the bars have to follow the app.
                val style = if (dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                enableEdgeToEdge(style, style)
                onDispose { }
            }
            App(model)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == ACTION_PLAYER) model.playerOpen = true
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STACK, Settings.json.encodeToString(model.stack.toList()))
        outState.putBoolean(PLAYER, model.playerOpen)
    }

    override fun onStart() {
        super.onStart()
        c.player.connect()
    }

    override fun onStop() {
        c.player.release()
        super.onStop()
    }

    // ---- Platform ----------------------------------------------------------------------------

    override val version: String get() = BuildConfig.VERSION_NAME
    // Starts in the Music folder: left alone the picker starts at the top, which Android doesn't let anyone choose.
    override fun addFolder() = folderPicker.launch(DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Music"))
    override fun importPlaylist() = playlistPicker.launch(arrayOf("*/*"))
    override fun openBackup() = backupPicker.launch(arrayOf("application/json", "application/octet-stream"))

    override fun exportPlaylist(playlist: Playlist) {
        exporting = c.music.exportM3u(playlist)
        playlistSaver.launch("${playlist.name}.m3u8")
    }

    override fun saveBackup() = attempt("The backup failed") {
        exporting = c.backup.create()
        backupSaver.launch("MusiMax backup.json")
    }

    private fun save(uri: Uri?, done: String) {
        val text = exporting ?: return
        exporting = null
        if (uri != null) attempt("The file can't be written") {
            withContext(Dispatchers.IO) { contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray()) } }
            model.say(done)
        }
    }

    private fun attempt(failure: String, block: suspend () -> Unit) {
        lifecycleScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("MainActivity", failure, e)
                model.say(failure)
            }
        }
    }

    private fun nameOf(uri: Uri): String = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "Playlist"

    override val addWidget: (() -> Unit)?
        get() {
            val widgets = AppWidgetManager.getInstance(this)
            if (!widgets.isRequestPinAppWidgetSupported) return null
            return { widgets.requestPinAppWidget(ComponentName(this, PlayerWidgetReceiver::class.java), null, null) }
        }

    override fun pixels(path: String): IntArray? {
        val full = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = 8 }) ?: return null
        val small = full.scale(48, 48)
        return IntArray(48 * 48).also { small.getPixels(it, 0, 48, 0, 0, 48, 48) }
    }

    @Composable
    override fun systemColors(dark: Boolean): ColorScheme? {
        if (Build.VERSION.SDK_INT < 31) return null
        val context = LocalContext.current
        return if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    }

    @Composable
    override fun OnBack(enabled: Boolean, action: () -> Unit) = BackHandler(enabled, action)

    companion object {
        const val ACTION_PLAYER = "musimax.open.player"
        private const val STACK = "stack"
        private const val PLAYER = "player"

        fun playerIntentFor(context: Context): Intent = Intent(context, MainActivity::class.java)
            .setAction(ACTION_PLAYER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

        fun playerIntent(context: Context): PendingIntent = PendingIntent.getActivity(
            context, 0, playerIntentFor(context), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
