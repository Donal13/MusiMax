package com.donnydon.musimax.system

import com.donnydon.musimax.audio.NativeOutput
import java.io.File
import java.io.RandomAccessFile
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.channels.FileLock
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import kotlin.concurrent.thread

/**
 * Keeps MusiMax to one copy at a time, as two would write to the same library. Starting it again
 * brings the running one to the front, through a socket that is a file in the data folder.
 */
object SingleInstance {
    private var lock: FileLock? = null

    /** False if MusiMax is running already. [onAgain] is called whenever someone starts it once more. */
    fun claim(data: File, onAgain: () -> Unit): Boolean {
        val address = UnixDomainSocketAddress.of(File(data, "running").path)
        lock = runCatching { RandomAccessFile(File(data, "lock"), "rw").channel.tryLock() }.getOrNull()
        if (lock == null) {
            if (NativeSystem.windows) runCatching { WindowsNative.nativeLetOthersToFront() }
            runCatching { SocketChannel.open(address).close() }
            return false
        }
        runCatching {
            // Left behind if the computer was switched off.
            address.path.toFile().delete()
            val server = ServerSocketChannel.open(StandardProtocolFamily.UNIX).bind(address)
            address.path.toFile().deleteOnExit()
            thread(isDaemon = true, name = "Started again") {
                while (true) {
                    server.accept().close()
                    onAgain()
                }
            }
        }
        return true
    }
}

object NativeSystem {
    val windows = System.getProperty("os.name").startsWith("Windows")

    /**
     * Ends the program at once; everything has to be saved by now. On Linux an ordinary exit can wait
     * for ever: the graphics library cleans up and wants a lock from a thread Java has stopped.
     */
    fun leave() {
        if (!windows) NativeOutput.nativeLeave()
    }

    /** Where the library, playlists and settings are kept. Not where the program is, which an update replaces. */
    fun dataFolder(): File {
        val home = System.getProperty("user.home")
        val folder = System.getProperty("musimax.data")?.let(::File)
            ?: if (windows) File(System.getenv("APPDATA") ?: "$home/AppData/Roaming", "MusiMax")
            else File(System.getenv("XDG_DATA_HOME")?.takeIf { it.startsWith("/") } ?: "$home/.local/share", "musimax")
        return folder.absoluteFile.apply { mkdirs() }
    }

    /** Where dialogs begin. Linux names this folder in the user's language, and writes down which it is. */
    fun musicFolder(): File {
        val home = System.getProperty("user.home")
        val named = if (windows) null else runCatching {
            File(System.getenv("XDG_CONFIG_HOME") ?: "$home/.config", "user-dirs.dirs").readLines()
                .firstNotNullOfOrNull { Regex("^XDG_MUSIC_DIR=\"(.+)\"$").find(it.trim())?.groupValues?.get(1)?.replace("\$HOME", home) }
        }.getOrNull()
        return named?.let(::File)?.takeIf { it.isDirectory } ?: File(home, "Music")
    }
}
