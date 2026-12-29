package com.donnydon.musimax.data.db

import androidx.room.AutoMigration
import androidx.room.ConstructedBy
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.RoomDatabaseConstructor
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers

/** Entity changes need a version bump and a migration: people's playlists must survive updates. */
@Database(
    entities = [
        FolderEntity::class, TrackEntity::class, StatsEntity::class,
        PlaylistEntity::class, PlaylistItemEntity::class, QueueEntity::class,
    ],
    version = 2,
    autoMigrations = [AutoMigration(from = 1, to = 2)],
)
@ConstructedBy(MusicDatabaseConstructor::class)
abstract class MusicDatabase : RoomDatabase() {
    abstract fun folders(): FolderDao
    abstract fun tracks(): TrackDao
    abstract fun stats(): StatsDao
    abstract fun playlists(): PlaylistDao
    abstract fun queue(): QueueDao

    companion object {
        const val FILE_NAME = "musimax.db"

        /** Finishes a builder the platform made. The same SQLite is bundled everywhere. */
        fun open(builder: Builder<MusicDatabase>): MusicDatabase = builder
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.Default)
            .build()
    }
}

// Room generates the actual objects.
@Suppress("NO_ACTUAL_FOR_EXPECT", "KotlinNoActualForExpect")
expect object MusicDatabaseConstructor : RoomDatabaseConstructor<MusicDatabase> {
    override fun initialize(): MusicDatabase
}
