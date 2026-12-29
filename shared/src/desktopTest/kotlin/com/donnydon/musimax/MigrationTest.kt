package com.donnydon.musimax

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.donnydon.musimax.data.db.MusicDatabase
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** Opens libraries as older versions left them. */
class MigrationTest {
    /** An empty database as version [version] made it, from the schema that was exported then. */
    private fun old(version: Int, file: File, fill: List<String>) {
        val schema = Json.parseToJsonElement(File("schemas/com.donnydon.musimax.data.db.MusicDatabase/$version.json").readText()).jsonObject["database"]!!.jsonObject
        BundledSQLiteDriver().open(file.path).use { db ->
            for (e in schema["entities"]!!.jsonArray.map { it.jsonObject }) {
                val table = e["tableName"]!!.jsonPrimitive.content
                val indices = e["indices"]?.jsonArray.orEmpty().map { it.jsonObject }
                (listOf(e) + indices).forEach { db.execSQL(it["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table)) }
            }
            schema["setupQueries"]!!.jsonArray.forEach { db.execSQL(it.jsonPrimitive.content) }
            fill.forEach { db.execSQL(it) }
            db.execSQL("PRAGMA user_version = $version")
        }
    }

    @Test
    fun whatTheListenerAddedSurvives() = runBlocking {
        val file = File.createTempFile("musimax", ".db").apply { delete() }
        try {
            old(1, file, listOf(
                "INSERT INTO stats (trackId, favouriteAt, playCount, skipCount, lastPlayedAt) VALUES (7, 100, 3, 1, 200)",
                "INSERT INTO playlists (id, name, createdAt, updatedAt) VALUES (1, 'Mix', 1, 1)",
                "INSERT INTO playlist_items (playlistId, trackId, position) VALUES (1, 7, 0)",
            ))
            val db = MusicDatabase.open(Room.databaseBuilder<MusicDatabase>(file.path))
            val s = db.stats().all().single()
            assertEquals(listOf(7L, 100L, 3L, 1L, 200L), listOf(s.trackId, s.favouriteAt, s.playCount.toLong(), s.skipCount.toLong(), s.lastPlayedAt))
            assertEquals(false, s.notNew)
            assertEquals(listOf(7L), db.playlists().items(db.playlists().all().single().id).map { it.trackId })
            db.stats().change(listOf(7, 8)) { it.copy(notNew = true) }
            assertEquals(listOf(3, 0), db.stats().all().sortedBy { it.trackId }.map { it.playCount })
            db.close()
        } finally {
            file.parentFile.listFiles { f -> f.name.startsWith(file.name) }?.forEach { it.delete() }
        }
    }
}
