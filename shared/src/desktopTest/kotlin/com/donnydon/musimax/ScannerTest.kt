package com.donnydon.musimax

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import com.donnydon.musimax.audio.ProbeResult
import com.donnydon.musimax.data.Backup
import com.donnydon.musimax.data.MusicRepository
import com.donnydon.musimax.data.db.FolderEntity
import com.donnydon.musimax.data.db.MusicDatabase
import com.donnydon.musimax.data.db.TrackEntity
import com.donnydon.musimax.data.library.FoundFile
import com.donnydon.musimax.data.library.MusicFiles
import com.donnydon.musimax.data.library.Scanner
import com.donnydon.musimax.data.settings.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.util.Collections
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The scanner against a pretend disk and a real database. */
class ScannerTest {
    private class Disk : MusicFiles {
        class Entry(val data: ByteArray, val probe: ProbeResult? = null, val cover: ByteArray? = null, val modified: Long = 1)

        val files = LinkedHashMap<String, Entry>()
        val probed: MutableList<String> = Collections.synchronizedList(ArrayList())
        val covers: MutableSet<String> = Collections.synchronizedSet(HashSet())
        var ejected = false

        fun song(path: String, vararg tags: Pair<String, String>, ms: Long = 200_000, size: Int = 1000 + path.length, cover: ByteArray? = null, modified: Long = 1) {
            files[path] = Entry(ByteArray(size), ProbeResult("flac", "flac", ms, 44100, 2, hasCover = cover != null, tags = tags.toMap()), cover, modified)
        }

        fun text(path: String, text: String) { files[path] = Entry(text.encodeToByteArray()) }

        override suspend fun list(folder: FolderEntity): List<FoundFile> {
            if (ejected) throw IllegalStateException("gone")
            return files.filterKeys { it.startsWith(folder.uri) }.map { (p, e) -> FoundFile(p, p.removePrefix(folder.uri + "/"), e.data.size.toLong(), e.modified) }
        }

        override fun probe(uri: String): ProbeResult? { probed += uri; return files[uri]?.probe }
        override fun embeddedCover(uri: String) = files[uri]?.cover
        override fun read(uri: String, limit: Int) = files[uri]?.data
        override fun saveCover(name: String, picture: ByteArray) = covers.add(name)
        override fun hasCover(name: String) = name in covers
        override fun coverPath(name: String) = name
        override fun deleteCoversExcept(names: Set<String>) { covers.retainAll(names) }
    }

    private val disk = Disk()
    private val db = MusicDatabase.open(Room.inMemoryDatabaseBuilder<MusicDatabase>())
    private val scope = CoroutineScope(Job() + Dispatchers.Default)
    private val scanner = Scanner(db, disk, Dispatchers.IO) { 5000 }
    private val store = File.createTempFile("musimax", ".preferences_pb").apply { delete(); deleteOnExit() }
    private val settings = Settings(PreferenceDataStoreFactory.create(scope = scope) { store }, scope)
    private val repo = MusicRepository(db, disk, scanner, settings, scope, Dispatchers.IO) { 5000 }

    @AfterTest
    fun close() {
        scope.cancel()
        db.close()
        store.delete()
    }

    private fun test(block: suspend () -> Unit) = runBlocking {
        withTimeout(6_000) {
            db.folders().insert(FolderEntity(uri = "m", name = "Music"))
            block()
        }
    }

    private suspend fun shown(): List<TrackEntity> = db.tracks().observe().first().sortedBy { it.path + it.cueIndex }

    @Test
    fun onlyNewAndChangedFilesAreOpened() = test {
        disk.song("m/a.flac", "title" to "A")
        disk.song("m/b.flac", "title" to "B")
        disk.files["m/broken.mp3"] = Disk.Entry(ByteArray(3))
        disk.text("m/notes.pdf", "x")
        scanner.scan()
        assertEquals(listOf("A", "B"), shown().map { it.title })
        assertEquals(3, disk.probed.size)
        val id = shown()[0].id
        disk.probed.clear()
        scanner.scan()
        assertTrue(disk.probed.isEmpty())
        disk.song("m/a.flac", "title" to "A2", modified = 2)
        scanner.scan()
        assertEquals(listOf("m/a.flac"), disk.probed.toList())
        assertEquals("A2" to id, shown()[0].title to shown()[0].id)
    }

    @Test
    fun movedSongsKeepTheirPlace() = test {
        disk.song("m/a.flac", "title" to "A", size = 77)
        scanner.scan()
        val before = shown().single()
        repo.toggleFavourite(before.id).join()
        disk.files.clear()
        disk.song("m/new/place.flac", "title" to "A", size = 77)
        scanner.scan()
        assertEquals("new/place.flac" to before.id, shown().single().path to shown().single().id)
        assertEquals(1, db.tracks().all().size)
        assertTrue(db.stats().get(before.id)!!.favouriteAt > 0)
    }

    @Test
    fun anEjectedCardLosesNothing() = test {
        disk.song("m/a.flac", "title" to "A")
        scanner.scan()
        val id = shown().single().id
        disk.ejected = true
        scanner.scan()
        assertTrue(shown().isEmpty())
        assertEquals(listOf("Music"), scanner.state.value.unreachable)
        disk.ejected = false
        disk.probed.clear()
        scanner.scan()
        assertEquals(id, shown().single().id)
        assertTrue(disk.probed.isEmpty())
    }

    @Test
    fun cueSheetsDivideAFile() = test {
        disk.song("m/x/Album.flac", "replaygain_track_gain" to "-3 dB", ms = 300_000)
        disk.text("m/x/Album.cue", "PERFORMER \"P\"\nTITLE \"T\"\nFILE \"Album.wav\" WAVE\nTRACK 01 AUDIO\nTITLE \"One\"\nINDEX 01 00:00:00\nTRACK 02 AUDIO\nTITLE \"Two\"\nINDEX 01 02:00:00")
        scanner.scan()
        val (one, two) = shown()
        assertEquals(listOf("One", "P", "T"), listOf(one.title, one.artist, one.album))
        assertEquals(listOf(0L, 120_000L, 120_000L), listOf(one.startMs, one.endMs, one.durationMs))
        assertEquals(listOf(120_000L, 0L, 180_000L), listOf(two.startMs, two.endMs, two.durationMs))
        assertEquals(-3f, two.albumGain)
        assertNull(two.trackGain)
        // Without the sheet it is one song again, and the parts are gone.
        disk.files.remove("m/x/Album.cue")
        scanner.scan(everything = true)
        assertEquals(listOf(0), shown().map { it.cueIndex })
        scanner.scan()
        assertEquals(listOf(0), shown().map { it.cueIndex })
    }

    @Test
    fun coversAndLyrics() = test {
        val art = byteArrayOf(1, 2, 3)
        disk.song("m/a/1.flac", "title" to "1", cover = art)
        disk.song("m/a/2.flac", "title" to "2", cover = art)
        disk.song("m/b/CD 1/3.flac", "title" to "3")
        scanner.scan()
        assertEquals(1, disk.covers.size)
        assertNull(shown()[2].cover)
        disk.files["m/b/Folder.JPG"] = Disk.Entry(byteArrayOf(9))
        disk.text("m/a/1.lrc", "[00:01.00]Hello")
        scanner.scan()
        assertEquals(2, disk.covers.size)
        assertTrue(shown()[2].cover != null)
        assertEquals("Hello", repo.lyrics(shown()[0])!!.lines.single().text)
        assertNull(repo.lyrics(shown()[1]))
        disk.files.remove("m/a/1.lrc")
        scanner.scan()
        assertEquals(false, shown()[0].hasLyrics)
    }

    @Test
    fun playlistsSurviveMissingSongs() = test {
        listOf("a", "b", "c").forEach { disk.song("m/$it.flac", "title" to it) }
        scanner.scan()
        val (a, b, c) = shown().map { it.id }
        val list = repo.createPlaylist("Mix", listOf(a, b, c, a))
        val gone = disk.files.remove("m/b.flac")!!
        scanner.scan()
        repo.library.first { it?.tracks?.size == 2 }
        repo.moveInPlaylist(list, 0, 1).join()
        assertEquals(listOf(c, a, a, b), db.playlists().items(list).map { it.trackId })
        repo.removeFromPlaylist(list, 1).join()
        disk.files["m/b.flac"] = gone
        scanner.scan()
        assertEquals(listOf(c, a, b), repo.playlists.first { it.singleOrNull()?.tracks?.size == 3 }.single().tracks.map { it.id })
    }

    @Test
    fun removingAFolderCleansUp() = test {
        disk.song("m/a.flac", cover = byteArrayOf(1))
        scanner.scan()
        repo.createPlaylist("Mix", shown().map { it.id })
        scanner.removeFolder(db.folders().all().single())
        scanner.scan()
        assertTrue(db.tracks().all().isEmpty() && db.playlists().items(1).isEmpty() && disk.covers.isEmpty())
    }

    @Test
    fun backupComesBackOnAnotherDevice() = test {
        disk.song("m/a.flac", "title" to "A")
        disk.song("m/b.flac", "title" to "B")
        scanner.scan()
        val (a, b) = shown().map { it.id }
        repo.createPlaylist("Mix", listOf(b, a))
        repo.toggleFavourite(a).join()
        repo.countPlay(b).join()
        settings.update { it.copy(widgetOpacity = 40) }
        val backup = Backup(db, settings)
        val text = backup.create()

        // Another device: the same songs in another place, with other numbers.
        scanner.removeFolder(db.folders().all().single())
        db.playlists().delete(1)
        settings.update { it.copy(widgetOpacity = 100) }
        val songs = disk.files.toMap()
        disk.files.clear()
        songs.entries.reversed().forEach { (p, e) -> disk.files[p.replace("m/", "card/Music/")] = e }
        db.folders().insert(FolderEntity(uri = "card", name = "Card"))
        scanner.scan()
        repeat(2) { assertEquals(0, backup.restore(text).notFound) }
        val titles = db.tracks().all().associate { it.id to it.title }
        val list = db.playlists().all().single()
        assertEquals(listOf("B", "A"), db.playlists().items(list.id).map { titles[it.trackId] })
        val stats = db.stats().all().associateBy { titles[it.trackId] }
        assertTrue(stats["A"]!!.favouriteAt > 0 && stats["B"]!!.playCount == 1)
        assertEquals(40, settings.state.first { it.widgetOpacity == 40 }.widgetOpacity)
        assertFailsWith<Exception> { backup.restore("{}") }
    }

    @Test
    fun backupWithoutPlaylistsIsRecognised() = test {
        disk.song("m/a.flac", "title" to "A")
        scanner.scan()
        val backup = Backup(db, settings)
        // Nothing in it yet but what it is.
        backup.restore(backup.create())
        repo.toggleFavourite(shown().single().id).join()
        val text = backup.create()
        repo.toggleFavourite(shown().single().id).join()
        assertEquals(0, backup.restore(text).notFound)
        assertTrue(db.stats().all().single().favouriteAt > 0)
        // As the first version wrote it.
        val old = text.replace("\"musimax\":1,", "")
        assertTrue(old != text)
        assertEquals(0, backup.restore(old).notFound)
    }
}
