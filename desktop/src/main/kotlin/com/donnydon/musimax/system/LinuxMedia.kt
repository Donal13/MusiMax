package com.donnydon.musimax.system

import com.donnydon.musimax.data.MusicRepository
import com.donnydon.musimax.data.settings.Settings
import com.donnydon.musimax.playback.DesktopPlayer
import com.donnydon.musimax.playback.PlayerState
import com.donnydon.musimax.playback.RepeatMode
import com.donnydon.musimax.ui.Format
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.types.Variant
import java.io.File
import kotlin.math.abs

/** Media keys, headset buttons and the desktop's panel with the current song. On Linux players offer themselves over the message bus. */
class LinuxMedia(
    private val player: DesktopPlayer, private val music: MusicRepository, private val settings: Settings, private val scope: CoroutineScope,
    private val onRaise: () -> Unit, private val onQuit: () -> Unit,
) : MprisApp, MprisPlayer, Properties {
    override fun getObjectPath() = PATH
    override fun isRemote() = false

    @Volatile private var shown: Map<String, Variant<*>> = emptyMap()

    fun connect() {
        scope.launch(Dispatchers.IO) {
            val bus = LinuxBus.connection ?: return@launch
            try {
                shown = describe(player.state.value, settings.state.value.volume)
                bus.exportObject(PATH, this@LinuxMedia)
                bus.requestBusName("org.mpris.MediaPlayer2.musimax")
            } catch (e: Exception) {
                return@launch System.err.println("No media keys: $e")
            }
            var last = player.state.value
            var lastAt = System.nanoTime()
            combine(player.state, settings.state.map { it.volume }.distinctUntilChanged()) { s, volume -> s to volume }.collect { (s, volume) ->
                val now = describe(s, volume)
                val changed = now.filter { (k, v) -> shown[k] != v }
                shown = now
                if (changed.isNotEmpty()) bus.sendMessage(Properties.PropertiesChanged(PATH, PLAYER, HashMap(changed), ArrayList()))
                // Panels move their slider by themselves, and want to be told only when it jumps.
                val at = System.nanoTime()
                val expected = last.positionMs + if (last.isPlaying) (at - lastAt) / 1_000_000 else 0
                if (s.index == last.index && abs(s.positionMs - expected) > 800) bus.sendMessage(MprisPlayer.Seeked(PATH, s.positionMs * 1000))
                last = s
                lastAt = at
            }
        }
    }

    private fun describe(s: PlayerState, volume: Float): Map<String, Variant<*>> {
        val track = s.track
        val about = HashMap<String, Variant<*>>()
        about["mpris:trackid"] = Variant(songPath(s))
        if (track != null) {
            about["mpris:length"] = Variant(track.durationMs * 1000)
            about["xesam:title"] = Variant(track.title)
            about["xesam:artist"] = Variant(listOf(Format.artist(track)), "as")
            if (track.album.isNotEmpty()) about["xesam:album"] = Variant(track.album)
            track.cover?.let { about["mpris:artUrl"] = Variant(File(music.coverPath(it)).toURI().toString().replace("file:/", "file:///")) }
        }
        return mapOf(
            "PlaybackStatus" to Variant(if (track == null) "Stopped" else if (s.isPlaying) "Playing" else "Paused"),
            "LoopStatus" to Variant(when (s.repeat) { RepeatMode.OFF -> "None"; RepeatMode.ONE -> "Track"; RepeatMode.ALL -> "Playlist" }),
            "Shuffle" to Variant(s.shuffle),
            "Metadata" to Variant(about, "a{sv}"),
            "Volume" to Variant(volume.toDouble()),
            "Rate" to Variant(1.0), "MinimumRate" to Variant(1.0), "MaximumRate" to Variant(1.0),
            "CanGoNext" to Variant(s.upNext.isNotEmpty() || (track != null && s.repeat == RepeatMode.ALL)),
            "CanGoPrevious" to Variant(track != null),
            "CanPlay" to Variant(track != null), "CanPause" to Variant(track != null), "CanSeek" to Variant(track != null),
            "CanControl" to Variant(true),
        )
    }

    private fun songPath(s: PlayerState) =
        DBusPath(s.queue.getOrNull(s.index)?.let { "/com/donnydon/musimax/song/${it.uid.toULong()}" } ?: "/org/mpris/MediaPlayer2/TrackList/NoTrack")

    // ---- What the desktop asks ---------------------------------------------------------------

    override fun Raise() = onRaise()
    override fun Quit() = onQuit()
    override fun Next() = player.next()
    override fun Previous() = player.previous()
    override fun Pause() = player.pause()
    override fun Stop() = player.pause()
    override fun Play() = player.resume()
    override fun PlayPause() = player.toggle()
    override fun OpenUri(uri: String) = Unit

    override fun Seek(offset: Long) {
        val length = player.state.value.track?.durationMs ?: return
        val to = player.positionMs + offset / 1000
        if (to >= length) player.next() else player.seekTo(to.coerceAtLeast(0))
    }

    override fun SetPosition(track: DBusPath, position: Long) {
        // Meant for another song if that has just ended.
        val s = player.state.value
        if (track.path == songPath(s).path && position / 1000 in 0..(s.track?.durationMs ?: 0)) player.seekTo(position / 1000)
    }

    private fun all(interfaceName: String): Map<String, Variant<*>> =
        if (interfaceName == PLAYER) shown + ("Position" to Variant(player.positionMs * 1000)) else if (interfaceName == APP) ABOUT else emptyMap()

    override fun GetAll(interfaceName: String): MutableMap<String, Variant<*>> = HashMap(all(interfaceName))

    @Suppress("UNCHECKED_CAST")
    override fun <A : Any?> Get(interfaceName: String, property: String): A = all(interfaceName)[property] as A

    override fun <A : Any?> Set(interfaceName: String, property: String, value: A) {
        val v = if (value is Variant<*>) value.value else value
        when (property) {
            "Shuffle" -> player.setShuffle(v as Boolean)
            "LoopStatus" -> player.setRepeat(when (v) { "Track" -> RepeatMode.ONE; "Playlist" -> RepeatMode.ALL; else -> RepeatMode.OFF })
            "Volume" -> scope.launch { settings.update { it.copy(volume = (v as Double).toFloat().coerceIn(0f, 1f)) } }
        }
    }

    private companion object {
        const val PATH = "/org/mpris/MediaPlayer2"
        const val APP = "org.mpris.MediaPlayer2"
        const val PLAYER = "org.mpris.MediaPlayer2.Player"
        val ABOUT = mapOf<String, Variant<*>>(
            "Identity" to Variant("MusiMax"), "DesktopEntry" to Variant("musimax"),
            "CanRaise" to Variant(true), "CanQuit" to Variant(true), "HasTrackList" to Variant(false),
            "SupportedUriSchemes" to Variant(emptyList<String>(), "as"), "SupportedMimeTypes" to Variant(emptyList<String>(), "as"),
        )
    }
}
