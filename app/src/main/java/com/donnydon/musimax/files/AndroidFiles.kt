package com.donnydon.musimax.files

import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.core.graphics.scale
import com.donnydon.musimax.audio.NativeAudio
import com.donnydon.musimax.audio.ProbeResult
import com.donnydon.musimax.data.db.FolderEntity
import com.donnydon.musimax.data.library.FoundFile
import com.donnydon.musimax.data.library.MusicFiles
import kotlinx.coroutines.ensureActive
import java.io.File
import kotlin.coroutines.coroutineContext

/** Files in the folders the listener picked, through Android's document tree. */
class AndroidFiles(private val context: Context) : MusicFiles {
    private val resolver get() = context.contentResolver
    private val covers = File(context.filesDir, "covers").apply { mkdirs() }

    override suspend fun list(folder: FolderEntity): List<FoundFile> {
        val tree = Uri.parse(folder.uri)
        val found = ArrayList<FoundFile>()
        val pending = ArrayDeque(listOf(DocumentsContract.getTreeDocumentId(tree) to ""))
        while (pending.isNotEmpty()) {
            coroutineContext.ensureActive()
            val (docId, path) = pending.removeFirst()
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
            val cursor = resolver.query(children, COLUMNS, null, null, null) ?: throw IllegalStateException("No answer for $path")
            cursor.use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(1) ?: continue
                    if (name.startsWith(".")) continue
                    val childPath = if (path.isEmpty()) name else "$path/$name"
                    if (c.getString(2) == Document.MIME_TYPE_DIR) {
                        pending += c.getString(0) to childPath
                    } else {
                        val uri = DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
                        found += FoundFile(uri.toString(), childPath, c.longOrZero(3), c.longOrZero(4))
                    }
                }
            }
        }
        return found
    }

    private fun Cursor.longOrZero(column: Int) = if (isNull(column)) 0L else getLong(column)

    override fun probe(uri: String): ProbeResult? = NativeAudio.probe(context, Uri.parse(uri))
    override fun embeddedCover(uri: String): ByteArray? = NativeAudio.cover(context, Uri.parse(uri))

    override fun read(uri: String, limit: Int): ByteArray? = runCatching {
        resolver.openInputStream(Uri.parse(uri))?.use { input ->
            val data = input.readNBytesCompat(limit + 1)
            data.takeIf { it.size <= limit }
        }
    }.getOrNull()

    private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (out.size() < max) {
            val n = read(buffer, 0, minOf(buffer.size, max - out.size()))
            if (n < 0) break
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    override fun saveCover(name: String, picture: ByteArray): Boolean {
        val bitmap = decode(picture) ?: return false
        // Written aside first, so another thread never sees half a picture.
        val part = File.createTempFile("cover", null, context.cacheDir)
        part.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        return part.renameTo(File(covers, name)).also { if (!it) part.delete() }
    }

    private fun decode(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val largest = maxOf(bounds.outWidth, bounds.outHeight)
        if (largest <= 0) return null
        var sample = 1
        while (largest / (sample * 2) >= COVER_SIZE) sample *= 2
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val scale = COVER_SIZE.toFloat() / maxOf(bitmap.width, bitmap.height)
        if (scale >= 1f) return bitmap
        return bitmap.scale((bitmap.width * scale).toInt().coerceAtLeast(1), (bitmap.height * scale).toInt().coerceAtLeast(1))
    }

    override fun hasCover(name: String) = File(covers, name).exists()
    override fun coverPath(name: String): String = File(covers, name).path

    override fun deleteCoversExcept(names: Set<String>) {
        covers.listFiles()?.filter { it.name !in names }?.forEach { it.delete() }
    }

    private companion object {
        const val COVER_SIZE = 1000
        val COLUMNS = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED,
        )
    }
}
