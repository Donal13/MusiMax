@file:Suppress("FunctionName") // They are called what they are called on the bus.

package com.donnydon.musimax.system

import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.Struct
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.annotations.Position
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant

/** The message bus of the desktop session, a socket that is a file. Media keys, dialogs and the theme are all there. */
object LinuxBus {
    /** Null if there is none, as on a bare window manager. */
    val connection: DBusConnection? by lazy {
        // Without a logger the library would complain about that and nothing else.
        System.setProperty("slf4j.internal.verbosity", "ERROR")
        runCatching { DBusConnectionBuilder.forSessionBus().withShared(false).build() }
            .onFailure { System.err.println("No message bus: $it") }.getOrNull()
    }
}

typealias Options = MutableMap<String, Variant<*>>

// ---- A media player, https://specifications.freedesktop.org/mpris-spec ---------------------------

@DBusInterfaceName("org.mpris.MediaPlayer2")
interface MprisApp : DBusInterface {
    fun Raise()
    fun Quit()
}

@DBusInterfaceName("org.mpris.MediaPlayer2.Player")
interface MprisPlayer : DBusInterface {
    fun Next()
    fun Previous()
    fun Pause()
    fun PlayPause()
    fun Stop()
    fun Play()
    fun Seek(offset: Long)
    fun SetPosition(track: DBusPath, position: Long)
    fun OpenUri(uri: String)

    class Seeked(path: String, val position: Long) : DBusSignal(path, position)
}

// ---- What desktops offer to every program, https://flatpak.github.io/xdg-desktop-portal ----------

@DBusInterfaceName("org.freedesktop.portal.FileChooser")
interface FileChooser : DBusInterface {
    fun OpenFile(parent: String, title: String, options: Options): DBusPath
    fun SaveFile(parent: String, title: String, options: Options): DBusPath
}

/** An answer that comes when the user has made up their mind. */
@DBusInterfaceName("org.freedesktop.portal.Request")
interface PortalRequest : DBusInterface {
    class Response(path: String, val response: UInt32, val results: Options) : DBusSignal(path, response, results)
}

@DBusInterfaceName("org.freedesktop.portal.Settings")
interface PortalSettings : DBusInterface {
    fun Read(namespace: String, key: String): Variant<*>

    class SettingChanged(path: String, val namespace: String, val key: String, val value: Variant<*>) : DBusSignal(path, namespace, key, value)
}

class FileFilter(@field:Position(0) val name: String, @field:Position(1) val rules: MutableList<FileRule>) : Struct()
class FileRule(@field:Position(0) val kind: UInt32, @field:Position(1) val pattern: String) : Struct()
