package com.donnydon.musimax.data.library

import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import com.donnydon.musimax.audio.Formats
import com.donnydon.musimax.audio.ProbeResult
import com.donnydon.musimax.audio.ReplayGain
import com.donnydon.musimax.audio.Text
import com.donnydon.musimax.data.db.Engine
import com.donnydon.musimax.data.db.FolderEntity
import com.donnydon.musimax.data.db.MusicDatabase
import com.donnydon.musimax.data.db.TrackEntity
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

data class ScanState(
    val running: Boolean = false,
    val done: Int = 0,
    val total: Int = 0,
    /** Folders that couldn't be read in the last scan. */
    val unreachable: List<String> = emptyList(),
)

/**
 * Finds the songs in the listener's folders. Files seen before aren't opened again unless their
 * size or date changed. A song that was moved or renamed is recognised, so it keeps its place in
 * playlists; one that is gone is only marked missing, in case it comes back.
 */
class Scanner(
    private val db: MusicDatabase,
    private val files: MusicFiles,
    private val io: CoroutineDispatcher,
    private val now: () -> Long,
) {
    private val _state = MutableStateFlow(ScanState())
    val state: StateFlow<ScanState> = _state.asStateFlow()
    private val lock = Mutex()

    /** With [everything], files are read again even if they look unchanged. */
    suspend fun scan(everything: Boolean = false) = lock.withLock {
        withContext(io) {
            val unreachable = ArrayList<String>()
            _state.value = ScanState(running = true)
            try {
                val listings = db.folders().all().mapNotNull { folder ->
                    try {
                        folder to files.list(folder)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        unreachable += folder.name
                        markMissing(db.tracks().inFolder(folder.id))
                        null
                    }
                }
                // First what is gone from every folder, so a song moved between them is recognised.
                val overlap = HashSet<String>()
                val found = listings.map { (folder, all) -> folder to Listing(all.filter { overlap.add(it.uri) }) }
                for ((folder, listing) in found) {
                    val present = listing.audio.mapTo(HashSet()) { it.uri }
                    markMissing(db.tracks().inFolder(folder.id).filter { it.uri !in present })
                }
                for ((folder, listing) in found) update(folder, listing, everything)
                files.deleteCoversExcept(db.tracks().all().mapNotNullTo(HashSet()) { it.cover })
            } finally {
                _state.value = ScanState(running = false, unreachable = unreachable)
            }
        }
    }

    suspend fun removeFolder(folder: FolderEntity) = lock.withLock {
        withContext(io) {
            val ids = db.tracks().inFolder(folder.id).map { it.id }
            db.useWriterConnection { c ->
                c.immediateTransaction {
                    ids.chunked(CHUNK).forEach {
                        db.playlists().deleteTracks(it)
                        db.stats().delete(it)
                        db.tracks().delete(it)
                    }
                    db.folders().delete(folder.id)
                }
            }
        }
    }

    private suspend fun markMissing(tracks: List<TrackEntity>) =
        tracks.filter { !it.missing }.map { it.id }.chunked(CHUNK).forEach { db.tracks().markMissing(it) }

    /** The files of a folder, sorted into kinds. */
    private class Listing(all: List<FoundFile>) {
        val audio = all.filter { it.extension in Formats.AUDIO_EXTENSIONS }
        private val lyrics = all.filter { it.extension == "lrc" }.plus(all.filter { it.extension == "txt" })
            .groupBy { it.dir to it.stem.lowercase() }
        val cues = all.filter { it.extension == "cue" }.groupBy { it.dir }
        private val pictures = all.filter { it.extension in Formats.IMAGE_EXTENSIONS }.groupBy { it.dir }

        fun lyricsOf(f: FoundFile): String? = lyrics[f.dir to f.stem.lowercase()]?.first()?.uri

        /** The picture that stands for a folder; for "Album/CD 1", also the one in "Album". */
        fun coverOf(dir: String): FoundFile? {
            fun best(d: String) = pictures[d]?.let { all ->
                all.filter { it.stem.lowercase() in COVER_NAMES }.minByOrNull { COVER_NAMES.indexOf(it.stem.lowercase()) }
                    ?: all.singleOrNull()
            }
            return best(dir) ?: if (MusicTags.discOf(dir.substringAfterLast('/')) > 0) best(dir.substringBeforeLast('/', "")) else null
        }
    }

    private suspend fun update(folder: FolderEntity, listing: Listing, everything: Boolean) {
        val known = db.tracks().inFolder(folder.id).groupBy { it.uri }
        val back = ArrayList<TrackEntity>()
        val fresh = listing.audio.filter { f ->
            val old = known[f.uri] ?: return@filter true
            val same = old.first().size == f.size && old.first().modified == f.modified
            val coverAppeared = old.first().playable && old.first().cover == null && listing.coverOf(f.dir) != null
            if (everything || !same || coverAppeared) return@filter true
            // Unchanged, but it may have returned, or its lyrics may have come or gone.
            val lyrics = listing.lyricsOf(f)
            old.filter { (it.missing && it.fingerprint.isNotEmpty()) || it.lyricsUri != lyrics }.forEach {
                back += it.copy(missing = false, lyricsUri = lyrics, hasLyrics = lyrics != null || (it.hasLyrics && it.lyricsUri == null))
            }
            false
        }
        if (back.isNotEmpty()) db.tracks().update(back)
        if (fresh.isEmpty()) return

        _state.value = _state.value.let { it.copy(total = it.total + fresh.size) }
        // On the first scan the files' own dates say more about what is new than today's does.
        val firstTime = known.isEmpty()
        val adrift = db.tracks().all().filter { it.missing && it.fingerprint.isNotEmpty() }.groupByTo(HashMap()) { it.fingerprint }
        val folderCovers = HashMap<String, String?>()
        for (dir in fresh.map { it.dir }.distinct()) {
            folderCovers[dir] = listing.coverOf(dir)?.let { files.read(it.uri, MAX_PICTURE) }?.let(::store)
        }
        // A few at a time: storage is the limit, not the processor. Saving as we go means an
        // interrupted scan picks up where it stopped.
        for (batch in fresh.chunked(BATCH)) {
            coroutineContext.ensureActive()
            val read = coroutineScope {
                batch.map { f -> async(io) { read(folder, f, listing, folderCovers[f.dir], if (firstTime) f.modified.coerceAtMost(now()) else now()) } }.awaitAll()
            }
            save(read, known, adrift)
            _state.value = _state.value.let { it.copy(done = it.done + batch.size) }
        }
    }

    private suspend fun save(read: List<List<TrackEntity>>, known: Map<String, List<TrackEntity>>, adrift: MutableMap<String, MutableList<TrackEntity>>) {
        val inserts = ArrayList<TrackEntity>()
        val updates = ArrayList<TrackEntity>()
        for (songs in read) {
            val old = known[songs.first().uri].orEmpty().associateBy { it.cueIndex }.toMutableMap()
            for (song in songs) {
                val before = old.remove(song.cueIndex)
                    // The last one, as removing it is cheap; which of several copies hardly matters.
                    ?: adrift[song.fingerprint]?.removeLastOrNull()
                if (before == null) inserts += song else updates += song.copy(id = before.id, addedAt = before.addedAt)
            }
            // For example songs of a cue sheet that is gone. The file itself is still there, so
            // without its fingerprint a song can't be taken for one that has returned.
            old.values.mapTo(updates) { it.copy(missing = true, fingerprint = "") }
        }
        db.useWriterConnection { c ->
            c.immediateTransaction {
                // Rows that change address go first: the address must be unique at every moment.
                if (updates.isNotEmpty()) db.tracks().update(updates)
                if (inserts.isNotEmpty()) db.tracks().insert(inserts)
            }
        }
    }

    // ---- Reading one file --------------------------------------------------------------------

    private fun read(folder: FolderEntity, f: FoundFile, listing: Listing, folderCover: String?, addedAt: Long): List<TrackEntity> {
        val probe = runCatching { files.probe(f.uri) }.getOrNull()
        val playable = probe != null && !probe.drmProtected && probe.decodable && probe.durationMs > 0
        if (probe == null || !playable) {
            return listOf(
                TrackEntity(
                    uri = f.uri, folderId = folder.id, path = f.path, size = f.size, modified = f.modified, fingerprint = "",
                    title = f.stem, durationMs = 0, addedAt = addedAt, playable = false,
                )
            )
        }
        val d = MusicTags.describe(f.path, probe.tags)
        val gain = ReplayGain.read(probe.tags)
        val lyrics = listing.lyricsOf(f)
        val embedded = if (probe.hasCover) runCatching { files.embeddedCover(f.uri) }.getOrNull()?.let(::store) else null
        val whole = TrackEntity(
            uri = f.uri, folderId = folder.id, path = f.path, size = f.size, modified = f.modified,
            fingerprint = fingerprint(f, probe, d),
            title = d.title, artist = d.artist, albumArtist = d.albumArtist, album = d.album, genre = d.genre,
            composer = d.composer, year = d.year, trackNo = d.trackNo, discNo = d.discNo, compilation = d.compilation,
            durationMs = probe.durationMs,
            codec = probe.codec,
            bitrate = probe.bitrate.takeIf { it > 0 } ?: (f.size * 8000 / probe.durationMs).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            vbr = probe.variableBitrate, sampleRate = probe.sampleRate, bitDepth = probe.bitDepth, channels = probe.channels,
            engine = Formats.engineFor(probe),
            trackGain = gain.trackGain, trackPeak = gain.trackPeak, albumGain = gain.albumGain, albumPeak = gain.albumPeak,
            cover = embedded ?: folderCover,
            hasLyrics = lyrics != null || Lyrics.inTags(probe.tags) != null, lyricsUri = lyrics,
            addedAt = addedAt,
        )
        val (sheet, songs) = cueFor(f, probe, listing) ?: return listOf(whole)
        return songs.mapIndexed { i, s ->
            val end = songs.getOrNull(i + 1)?.startMs ?: probe.durationMs
            whole.copy(
                cueIndex = s.number,
                fingerprint = "${whole.fingerprint}#${s.number}",
                title = s.title.ifEmpty { "Track ${s.number}" },
                artist = s.performer.ifEmpty { sheet.performer }.ifEmpty { whole.artist },
                albumArtist = sheet.performer.ifEmpty { whole.albumArtist.ifEmpty { whole.artist } },
                album = sheet.title.ifEmpty { whole.album }.ifEmpty { f.stem },
                genre = sheet.genre.ifEmpty { whole.genre },
                year = if (sheet.year > 0) sheet.year else whole.year,
                trackNo = s.number,
                startMs = s.startMs,
                endMs = if (i == songs.lastIndex) 0 else end,
                durationMs = end - s.startMs,
                // The file's measurements are of the whole album.
                trackGain = null, trackPeak = null,
                albumGain = whole.albumGain ?: whole.trackGain, albumPeak = whole.albumPeak ?: whole.trackPeak,
                hasLyrics = false, lyricsUri = null,
            )
        }
    }

    /** The songs a cue sheet finds in this file, if it finds more than one. */
    private fun cueFor(f: FoundFile, probe: ProbeResult, listing: Listing): Pair<CueSheet, List<CueTrack>>? {
        fun usable(sheet: CueSheet, file: CueFile?) = file?.tracks?.filter { it.startMs < probe.durationMs }
            ?.sortedBy { it.startMs }?.takeIf { it.size > 1 && it.distinctBy { t -> t.number }.size == it.size }?.let { sheet to it }

        probe.tags["cuesheet"]?.let { text ->
            val sheet = CueSheet.parse(text)
            usable(sheet, sheet.files.singleOrNull())?.let { return it }
        }
        for (cue in listing.cues[f.dir].orEmpty()) {
            val sheet = CueSheet.parse(Text.decode(files.read(cue.uri, MAX_TEXT) ?: continue))
            // The sheet may still name the .wav this was made from.
            val file = sheet.files.firstOrNull { it.name.equals(f.name, ignoreCase = true) }
                ?: sheet.files.singleOrNull()?.takeIf {
                    it.name.substringBeforeLast('.').equals(f.stem, ignoreCase = true) || cue.stem.equals(f.stem, ignoreCase = true)
                }
            usable(sheet, file)?.let { return it }
        }
        return null
    }

    /** Stores a picture under a name made from its contents, so equal pictures are kept once. */
    private fun store(picture: ByteArray): String? {
        var h = -3750763034362895579L // FNV-1a
        for (b in picture) h = (h xor (b.toLong() and 0xFF)) * 1099511628211L
        val name = "${h.toULong().toString(16)}-${picture.size.toString(16)}.jpg"
        return name.takeIf { files.hasCover(it) || files.saveCover(it, picture) }
    }

    private fun fingerprint(f: FoundFile, probe: ProbeResult, d: SongDetails) =
        "${f.size}|${probe.durationMs}|${d.title.lowercase()}|${d.artist.lowercase()}"

    companion object {
        private const val BATCH = 8
        /** SQLite allows only so many values in one statement. */
        private const val CHUNK = 500
        const val MAX_TEXT = 1_000_000
        private const val MAX_PICTURE = 30_000_000
        private val COVER_NAMES = listOf("cover", "folder", "front", "album", "albumart", "art")
    }
}
