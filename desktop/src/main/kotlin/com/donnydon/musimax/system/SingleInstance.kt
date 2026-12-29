package com.donnydon.musimax.system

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

    /** Where the library, playlists and settings are kept. Not where the program is, which an update replaces. */
    fun dataFolder(): File {
        val home = System.getProperty("user.home")
        val folder = System.getProperty("musimax.data")?.let(::File)
            ?: if (windows) File(System.getenv("APPDATA") ?: "$home/AppData/Roaming", "MusiMax")
            else File(System.getenv("XDG_DATA_HOME")?.takeIf { it.startsWith("/") } ?: "$home/.local/share", "musimax")
        return folder.absoluteFile.apply { mkdirs() }
    }
}
