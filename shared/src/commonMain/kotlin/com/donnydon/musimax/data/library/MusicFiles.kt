package com.donnydon.musimax.data.library

import com.donnydon.musimax.audio.ProbeResult
import com.donnydon.musimax.data.db.FolderEntity

/** A file found in one of the listener's folders. [path] is relative to that folder. */
data class FoundFile(val uri: String, val path: String, val size: Long, val modified: Long) {
    val name get() = path.substringAfterLast('/')
    val dir get() = path.substringBeforeLast('/', "")
    val stem get() = name.substringBeforeLast('.')
    val extension get() = name.substringAfterLast('.', "").lowercase()
}

/**
 * How the scanner and the screens reach files. Android goes through its document tree, the
 * desktop straight to disk. Music files are only ever read.
 */
interface MusicFiles {
    /** Every file below a folder. Throws when it can't be read, for example when its card is out. */
    suspend fun list(folder: FolderEntity): List<FoundFile>

    /** Null if this holds no audio we understand. */
    fun probe(uri: String): ProbeResult?
    fun embeddedCover(uri: String): ByteArray?

    /** The contents of a small file, or null if it can't be read or is over [limit] bytes. */
    fun read(uri: String, limit: Int): ByteArray?

    /** Stores a picture, scaled down, in the app's own folder. False if it isn't one. */
    fun saveCover(name: String, picture: ByteArray): Boolean
    fun hasCover(name: String): Boolean
    fun coverPath(name: String): String
    fun deleteCoversExcept(names: Set<String>)
}
