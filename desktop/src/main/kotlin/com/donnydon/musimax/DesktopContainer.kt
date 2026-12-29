package com.donnydon.musimax

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import com.donnydon.musimax.audio.SoundOut
import com.donnydon.musimax.audio.SoundProcessor
import com.donnydon.musimax.data.Backup
import com.donnydon.musimax.data.MusicRepository
import com.donnydon.musimax.data.db.MusicDatabase
import com.donnydon.musimax.data.library.Scanner
import com.donnydon.musimax.data.settings.AppSettings
import com.donnydon.musimax.data.settings.Settings
import com.donnydon.musimax.files.DesktopFiles
import com.donnydon.musimax.playback.DesktopPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File

/** Hand-wired app-wide objects. [data] is the folder for the library, playlists and settings. */
class DesktopContainer(data: File, openOutput: (AppSettings) -> SoundOut? = { SoundOut.open(it.output) ?: SoundOut.open()?.apply { standsIn = true } }) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val db = MusicDatabase.open(Room.databaseBuilder<MusicDatabase>(File(data, MusicDatabase.FILE_NAME).path))
    val settings = Settings(PreferenceDataStoreFactory.create(scope = scope) { File(data, "settings.preferences_pb") }, scope)
    val files = DesktopFiles(data)
    val music = MusicRepository(
        db, files, Scanner(db, files, Dispatchers.IO, System::currentTimeMillis), settings, scope, Dispatchers.IO, System::currentTimeMillis,
    )
    val backup = Backup(db, settings)
    val player = DesktopPlayer(db, music, settings, SoundProcessor(), scope, openOutput)
}
