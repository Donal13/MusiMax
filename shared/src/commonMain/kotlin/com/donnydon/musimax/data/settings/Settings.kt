package com.donnydon.musimax.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.donnydon.musimax.audio.GainMode
import com.donnydon.musimax.audio.SoundSettings
import com.donnydon.musimax.playback.RepeatMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.Json
import okio.Path.Companion.toPath

enum class ThemeMode { SYSTEM, LIGHT, DARK }

enum class TrackSort(val title: String) { TITLE("Title"), ARTIST("Artist"), ALBUM("Album"), ADDED("Date added"), YEAR("Year"), LENGTH("Length") }

enum class AlbumSort(val title: String) { TITLE("Title"), ARTIST("Artist"), YEAR("Year"), ADDED("Date added") }

/** Every field needs a default, so settings saved by an older version can still be read. */
@Serializable
data class AppSettings(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    /** Pure black backgrounds in the dark theme, for OLED screens. */
    val black: Boolean = false,
    /** Colours from the wallpaper, on Android 12 and later. */
    val wallpaperColors: Boolean = false,
    /** The player takes its colours from the cover. */
    val coverColors: Boolean = true,

    val sound: SoundSettings = SoundSettings(),
    val gainMode: GainMode = GainMode.ALBUM,
    val gainPreampDb: Float = 0f,
    val gainUntaggedDb: Float = 0f,

    val trackSort: TrackSort = TrackSort.TITLE,
    val trackSortDown: Boolean = false,
    val albumSort: AlbumSort = AlbumSort.TITLE,
    val albumSortDown: Boolean = false,
    val albumGrid: Boolean = true,
    /** Leave out ringtones and jingles shorter than this. */
    val minSeconds: Int = 0,

    val sleepMinutes: Int = 30,
    val sleepFinishSong: Boolean = true,
    val widgetOpacity: Int = 100,

    /** The app's own volume, on desktop: 1 is all the way up. */
    val volume: Float = 1f,
    /** The sound device to play on, on desktop. Empty is the one the system uses. */
    val output: String = "",

    /** The visuals, on Windows: how long each stays, unless it is locked; only those Winamp had; and the last one. */
    val visualSeconds: Int = 30,
    val visualLocked: Boolean = false,
    val visualClassics: Boolean = false,
    val visual: String = "",

    /** False until the stored settings have been read. */
    @Transient val loaded: Boolean = false,
)

/** Where the music stopped. The queue itself is in the database. */
@Serializable
data class ResumePoint(
    val index: Int = 0,
    val positionMs: Long = 0,
    val shuffle: Boolean = false,
    val repeat: RepeatMode = RepeatMode.OFF,
)

class Settings(private val store: DataStore<Preferences>, scope: CoroutineScope) {
    private val main = stringPreferencesKey("settings")
    private val resume = stringPreferencesKey("resume")

    val state: StateFlow<AppSettings> = store.data.map { read(it[main]).copy(loaded = true) }
        .stateIn(scope, SharingStarted.Eagerly, AppSettings())

    /** The settings as stored. [state] can lag a moment behind a change, and starts with defaults. */
    suspend fun current(): AppSettings = read(store.data.first()[main]).copy(loaded = true)

    suspend fun update(change: (AppSettings) -> AppSettings) {
        store.edit { it[main] = json.encodeToString(change(read(it[main]))) }
    }

    suspend fun resumePoint(): ResumePoint =
        store.data.first()[resume]?.let { runCatching { json.decodeFromString<ResumePoint>(it) }.getOrNull() } ?: ResumePoint()

    suspend fun setResumePoint(point: ResumePoint) {
        store.edit { it[resume] = json.encodeToString(point) }
    }

    private fun read(text: String?): AppSettings =
        text?.let { runCatching { json.decodeFromString<AppSettings>(it) }.getOrNull() } ?: AppSettings()

    companion object {
        val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
        }

        const val FILE_NAME = "settings.preferences_pb"

        /**
         * The settings in the file at [path]. If that is damaged, for example by a power cut, they
         * start again with the defaults: without this the app could never be opened again.
         */
        fun open(path: String, scope: CoroutineScope) = Settings(
            PreferenceDataStoreFactory.createWithPath(ReplaceFileCorruptionHandler { emptyPreferences() }, scope = scope) { path.toPath() }, scope,
        )
    }
}
