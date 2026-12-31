package com.donnydon.musimax

import android.app.Application
import android.content.res.Configuration
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.media3.common.util.UnstableApi
import androidx.room.Room
import com.donnydon.musimax.audio.SoundProcessor
import com.donnydon.musimax.data.Backup
import com.donnydon.musimax.data.MusicRepository
import com.donnydon.musimax.data.db.MusicDatabase
import com.donnydon.musimax.data.library.Scanner
import com.donnydon.musimax.data.settings.Settings
import com.donnydon.musimax.files.AndroidFiles
import com.donnydon.musimax.playback.AndroidMusicPlayer
import com.donnydon.musimax.playback.MediaItems
import com.donnydon.musimax.playback.PlayerState
import com.donnydon.musimax.playback.QueueEntry
import com.donnydon.musimax.widget.WidgetUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import java.io.File

/** Hand-wired app-wide objects. One per process. */
@UnstableApi
class AppContainer(app: Application) {
    /** Work that should outlive any screen or service. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Saves one thing after another, so an older state never overwrites a newer one. */
    val saving = Dispatchers.IO.limitedParallelism(1)

    val db = MusicDatabase.open(Room.databaseBuilder<MusicDatabase>(app, app.getDatabasePath(MusicDatabase.FILE_NAME).path))
    val settings = Settings(
        PreferenceDataStoreFactory.create(scope = scope) { File(app.filesDir, "settings.preferences_pb") }, scope,
    )
    val files = AndroidFiles(app)
    val music = MusicRepository(
        db, files, Scanner(db, files, Dispatchers.IO, System::currentTimeMillis), settings, scope, Dispatchers.IO, System::currentTimeMillis,
    )
    val backup = Backup(db, settings)
    val sound = SoundProcessor()
    val playerState = MutableStateFlow(PlayerState())
    val player = AndroidMusicPlayer(app, MainScope(), playerState)

    init {
        MediaItems.appContext = app
        MediaItems.coverPath = files::coverPath
        scope.launch { widgetContent().collect { WidgetUpdater.update(app) } }
    }

    /**
     * Counts the changes to Android's own settings that the widget depends on, such as the size of
     * text and the wallpaper's colours. While Glance still holds a widget, asking for an update does
     * nothing: it's only drawn again for what it observes.
     */
    val systemChanges = MutableStateFlow(0)

    /** Changes whenever the widget should be drawn again. */
    private fun widgetContent() = combine(playerState, music.stats, settings.state.filter { it.loaded }) { p, stats, s ->
        val favourite = p.track?.let { (stats[it.id]?.favouriteAt ?: 0) > 0 }
        listOf(p.queue, p.index, p.isPlaying, p.shuffle, p.repeat, p.positionMs / 15_000, favourite, s.widgetOpacity, s.wallpaperColors, s.coverColors)
    }.distinctUntilChanged()

    /** The player's state, or what it was last time if the player isn't running. */
    suspend fun lastState(): PlayerState {
        playerState.value.takeIf { it.queue.isNotEmpty() }?.let { return it }
        val lib = music.loadedLibrary()
        val point = settings.resumePoint()
        val rows = db.queue().all()
        val inOrder = if (point.shuffle) rows.sortedBy { it.shufflePosition } else rows
        val kept = inOrder.filter { it.trackId in lib.byId }
        val index = kept.indexOfFirst { it.position == point.index }.coerceAtLeast(0)
        return PlayerState(
            // Negative, as these aren't the player's own entries yet.
            queue = kept.mapIndexed { i, r -> QueueEntry(-1L - i, lib.byId.getValue(r.trackId)) },
            index = if (kept.isEmpty()) -1 else index, positionMs = point.positionMs, shuffle = point.shuffle, repeat = point.repeat,
        )
    }
}

@UnstableApi
class MusiMaxApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        container.systemChanges.value++
        WidgetUpdater.update(this)
    }
}
