package com.donnydon.musimax.files

import com.donnydon.musimax.audio.NativeAudio
import com.donnydon.musimax.audio.ProbeResult
import com.donnydon.musimax.data.db.FolderEntity
import com.donnydon.musimax.data.library.FoundFile
import com.donnydon.musimax.data.library.MusicFiles
import kotlinx.coroutines.ensureActive
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.MipmapMode
import java.io.File
import java.io.IOException
import java.nio.file.AccessDeniedException
import java.nio.file.FileSystemLoopException
import java.nio.file.FileVisitOption
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.NotDirectoryException
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.EnumSet
import kotlin.coroutines.coroutineContext

/** Files on disk. A song's address is its full path. */
class DesktopFiles(data: File) : MusicFiles {
    private val covers = File(data, "covers").apply { mkdirs() }

    override suspend fun list(folder: FolderEntity): List<FoundFile> {
        val context = coroutineContext
        val root = Path.of(folder.uri)
        if (!Files.isDirectory(root)) throw NotDirectoryException(folder.uri)
        val found = ArrayList<FoundFile>()
        Files.walkFileTree(root, EnumSet.of(FileVisitOption.FOLLOW_LINKS), Int.MAX_VALUE, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                context.ensureActive()
                return if (dir != root && isHidden(dir)) FileVisitResult.SKIP_SUBTREE else FileVisitResult.CONTINUE
            }

            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (attrs.isRegularFile && !isHidden(file)) {
                    found += FoundFile(file.toString(), root.relativize(file).joinToString("/"), attrs.size(), attrs.lastModifiedTime().toMillis())
                }
                return FileVisitResult.CONTINUE
            }

            // One closed or vanished folder is no reason to give up, but a drive that has gone is:
            // otherwise everything on it would seem deleted.
            override fun visitFileFailed(file: Path, e: IOException): FileVisitResult =
                if (e is AccessDeniedException || e is NoSuchFileException || e is FileSystemLoopException) FileVisitResult.CONTINUE else throw e
        })
        if (!Files.isDirectory(root)) throw NotDirectoryException(folder.uri)
        return found
    }

    private fun isHidden(p: Path) = p.fileName.toString().let { it.startsWith(".") || it in SYSTEM_FOLDERS }

    override fun probe(uri: String): ProbeResult? = NativeAudio.probe(uri)
    override fun embeddedCover(uri: String): ByteArray? = NativeAudio.cover(uri)

    override fun read(uri: String, limit: Int): ByteArray? = runCatching {
        File(uri).inputStream().use { input -> input.readNBytes(limit + 1).takeIf { it.size <= limit } }
    }.getOrNull()

    override fun saveCover(name: String, picture: ByteArray): Boolean {
        val image = runCatching { Image.makeFromEncoded(picture) }.getOrNull() ?: return false
        val data = image.use { full ->
            val scale = COVER_SIZE.toFloat() / maxOf(full.width, full.height)
            val small = if (scale < 1f) scaled(full, (full.width * scale).toInt().coerceAtLeast(1), (full.height * scale).toInt().coerceAtLeast(1)) else full.toBitmap()
            small.use { b -> Image.makeFromBitmap(b).use { it.encodeToData(EncodedImageFormat.JPEG, 90) } }
        } ?: return false
        // Written aside first, so another thread never sees half a picture.
        val part = File.createTempFile("cover", ".part", covers)
        return try {
            part.writeBytes(data.bytes)
            Files.move(part.toPath(), File(covers, name).toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            true
        } catch (_: IOException) {
            // Someone else just stored the same picture, and it is being shown.
            part.delete()
            hasCover(name)
        }
    }

    override fun hasCover(name: String) = File(covers, name).exists()
    override fun coverPath(name: String): String = File(covers, name).path

    override fun deleteCoversExcept(names: Set<String>) {
        covers.listFiles()?.filter { it.name !in names }?.forEach { it.delete() }
    }

    companion object {
        private const val COVER_SIZE = 1000
        private val SYSTEM_FOLDERS = setOf("\$RECYCLE.BIN", "System Volume Information", "lost+found")

        private fun scaled(image: Image, width: Int, height: Int): Bitmap = Bitmap().also { b ->
            b.allocPixels(ImageInfo.makeN32Premul(width, height))
            image.scalePixels(b.peekPixels()!!, FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR), false)
        }

        private fun Image.toBitmap(): Bitmap = Bitmap.makeFromImage(this)

        /** A picture as 48 × 48 pixels, to pick a colour from. */
        fun pixels(path: String): IntArray? = runCatching {
            Image.makeFromEncoded(File(path).readBytes()).use { image ->
                scaled(image, 48, 48).use { b -> IntArray(48 * 48) { b.getColor(it % 48, it / 48) } }
            }
        }.getOrNull()
    }
}
