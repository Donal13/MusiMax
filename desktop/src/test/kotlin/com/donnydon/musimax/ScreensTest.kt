package com.donnydon.musimax

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.donnydon.musimax.TestPlayer.Companion.wav
import com.donnydon.musimax.data.library.SmartList
import com.donnydon.musimax.data.settings.ThemeMode
import com.donnydon.musimax.ui.App
import com.donnydon.musimax.ui.AppModel
import com.donnydon.musimax.ui.DesktopPlatform
import com.donnydon.musimax.ui.MiniContent
import com.donnydon.musimax.ui.LocalApp
import com.donnydon.musimax.ui.MusiMaxTheme
import com.donnydon.musimax.ui.Screen
import com.donnydon.musimax.ui.Sheet
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Draws every screen without a window, to build/screens. Uses the music in MUSIMAX_TEST_MUSIC if there is any. */
@OptIn(ExperimentalComposeUiApi::class)
class ScreensTest {
    private val t = TestPlayer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Swing)
    private val platform = DesktopPlatform(t.c, scope)
    private val model = AppModel(t.c.music, t.player, t.c.settings, platform, scope).also { platform.model = it }
    private val out = File("build/screens").apply { mkdirs() }

    @AfterTest
    fun close() = t.close()

    private fun library() {
        val real = System.getenv("MUSIMAX_TEST_MUSIC")?.let(::File)
        if (real != null) real.copyRecursively(t.music) else repeat(30) { wav(File(t.music, "Artist ${it / 6}/Album/0${it % 6 + 1} Song $it.wav"), ShortArray(44100 * 5)) }
        t.scan()
    }

    /** The scene as a listener would see it once everything has settled. */
    private inner class Stage(private val scene: ImageComposeScene) {
        private var time = 0L

        fun settle(ms: Int = 700) = runBlocking {
            repeat(ms / 25) {
                time += 25_000_000
                withContext(Dispatchers.Swing) { scene.render(time) }
                kotlinx.coroutines.delay(12)
            }
        }

        fun shot(name: String) = runBlocking {
            settle()
            withContext(Dispatchers.Swing) { File(out, "$name.png").writeBytes(scene.render(time).encodeToData()!!.bytes) }
        }

        fun ui(block: suspend () -> Unit) = runBlocking { withContext(Dispatchers.Swing) { block() } }

        fun click(x: Float, y: Float, button: PointerButton = PointerButton.Primary) {
            ui {
                scene.sendPointerEvent(PointerEventType.Move, Offset(x, y))
                scene.sendPointerEvent(PointerEventType.Press, Offset(x, y), button = button)
                scene.sendPointerEvent(PointerEventType.Release, Offset(x, y), button = button)
            }
            settle(300)
        }

        fun move(x: Float, y: Float) = ui { scene.sendPointerEvent(PointerEventType.Move, Offset(x, y)) }
    }

    private fun stage(width: Int, height: Int, content: @androidx.compose.runtime.Composable () -> Unit = { App(model) }, block: Stage.() -> Unit) {
        val scene = runBlocking(Dispatchers.Swing) { ImageComposeScene(width, height, Density(1f), Dispatchers.Swing, content) }
        try {
            Stage(scene).block()
        } finally {
            runBlocking(Dispatchers.Swing) { scene.close() }
        }
    }

    @Test
    fun aWideWindow() {
        stage(1180, 780) {
            shot("00 welcome")
            library()
            shot("01 home")
            t.player.play(t.c.music.library.value!!.tracks, 3)
            t.await("playing") { it.isPlaying }
            shot("02 home playing")
            move(700f, 250f)
            shot("03 home hover")
            for (s in listOf(Screen.Library, Screen.Playlists, Screen.Search, Screen.Settings, Screen.Equalizer)) {
                ui { model.openMain(s) }
                shot("04 " + s.toString().lowercase())
            }
            val lib = t.c.music.library.value!!
            ui { model.openMain(Screen.Library); model.open(Screen.Album(lib.albumByKey.keys.first())) }
            shot("05 album")
            ui { model.open(Screen.Artist(lib.tracks[3].artist)) }
            shot("06 artist")
            ui { model.sheet = Sheet.Queue }
            shot("07 queue")
            ui { model.sheet = null; model.playerOpen = true }
            shot("08 player")
            ui { model.playerOpen = false; model.change { it.copy(theme = ThemeMode.LIGHT) }; model.openMain(Screen.Home) }
            shot("09 light")
        }
    }

    @Test
    fun aNarrowWindow() {
        library()
        t.player.play(t.c.music.library.value!!.tracks, 5)
        t.await("playing") { it.isPlaying }
        stage(440, 760) {
            shot("20 narrow home")
            ui { model.playerOpen = true }
            shot("21 narrow player")
        }
        stage(720, 560) { ui { model.playerOpen = false }; shot("22 middle") }
        stage(380, 92, {
            val settings by model.settings.state.collectAsState()
            CompositionLocalProvider(LocalApp provides model) { MusiMaxTheme(settings, platform) { MiniContent(model) {} } }
        }) { shot("23 mini") }
    }

    @Test
    fun thePlayerBar() {
        library()
        t.player.play(t.c.music.library.value!!.tracks, 2)
        t.await("playing") { it.isPlaying }
        var small = 0
        platform.onMini = { small++ }
        stage(1180, 780) {
            settle()
            click(630f, 720f)
            t.await("the pause") { !it.isPlaying }
            click(630f, 720f)
            t.await("going on") { it.isPlaying }
            click(680f, 720f)
            t.await("the next song") { it.index == 3 }
            click(528f, 720f)
            t.await("shuffle") { it.shuffle }
            click(632f, 754f)
            t.await("the middle of the song") { t.player.positionMs * 2 in it.track!!.durationMs - 3_000..it.track!!.durationMs + 5_000 }
            // There is one button more where there are visuals.
            click(if (platform.visuals != null) 930f else 978f, 730f)
            t.await("silence") { model.settings.state.value.volume == 0f }
            click(1136f, 730f)
            assertEquals(1, small)
            click(1088f, 730f)
            assertEquals(platform.visuals != null, platform.visualsOpen)
            platform.visualsOpen = false
            click(200f, 730f)
            assertTrue(model.playerOpen)
        }
    }

    @Test
    fun theMouse() {
        library()
        val lib = t.c.music.library.value!!
        stage(1000, 700) {
            ui { model.openMain(Screen.Library); model.open(Screen.Album(lib.albums.first { it.tracks.size > 2 }.key)) }
            settle()
            // The right button opens the menu of the song under it, and doesn't play it.
            click(700f, 300f, PointerButton.Secondary)
            assertTrue(model.sheet is Sheet.Song, "No menu")
            shot("30 menu")
            assertEquals(false, t.state.isPlaying)
            ui { model.sheet = null }
            settle()
            click(700f, 300f)
            t.await("the clicked song") { it.isPlaying }
        }
    }

    @Test
    fun goingBackClosesWhatIsOnTopFirst() {
        library()
        stage(1000, 700) {
            ui { model.open(Screen.Album(t.c.music.library.value!!.albums.first().key)) }
            settle()
            val here = model.stack.size
            click(972f, 32f)
            ui { platform.back() }
            settle(200)
            assertEquals(here, model.stack.size, "The menu wasn't what closed")
            ui { model.sheet = Sheet.Queue }
            settle()
            ui { platform.back() }
            settle(200)
            assertTrue(model.sheet == null && model.stack.size == here)
            ui { platform.back() }
            assertEquals(here - 1, model.stack.size)
        }
    }

    @Test
    fun anAlbumLeavesRecentlyAdded() {
        library()
        val lib = t.c.music.library.value!!
        fun shelf() = lib.newAlbums(t.c.music.stats.value)
        val first = shelf().first()
        stage(1000, 900) {
            settle()
            click(180f, 420f, PointerButton.Secondary)
            assertEquals(Sheet.OfAlbum(first), model.sheet)
            shot("31 album menu")
            click(300f, 804f)
            settle(300)
            shot("32 album removed")
            assertTrue(first !in shelf() && shelf().size == lib.albums.size - 1, "Still there")
            click(813f, 865f)
            settle(300)
            assertEquals(first, shelf().first(), "Not undone")
            ui { model.removeFromNew(first.title, first.tracks); model.open(Screen.Smart(SmartList.RECENTLY_ADDED)) }
            settle()
            click(972f, 32f)
            shot("33 bring back")
            click(40f, 700f)
            settle(300)
            click(300f, 180f, PointerButton.Secondary)
            shot("34 song menu in recently added")
        }
    }

    @Test
    fun theVisuals() {
        val open = platform.visuals ?: return
        library()
        t.player.play(t.c.music.library.value!!.tracks, 3)
        t.await("playing") { it.isPlaying }
        fun key(k: Key) = platform.visualKey(k)!!.invoke()
        stage(1180, 780, { WindowContent(model, platform) }) {
            shot("51 the way to the visuals")
            ui { model.change { it.copy(visualClassics = true, visual = "Winamp/martin - disco mix 1.milk") } }
            t.await("the setting") { model.settings.state.value.visualClassics }
            ui { open() }
            // Real time has to pass for them to unfold.
            settle(8000)
            // They stay while the mouse is on them.
            fun toControls() { move(600f, 300f); settle(100); move(600f, 742f) }
            toControls()
            shot("52 visuals")
            assertEquals("Winamp/martin - disco mix 1.milk", model.settings.state.value.visual)
            click(1056f, 742f)
            settle(500)
            val second = model.settings.state.value.visual
            assertTrue(second != "Winamp/martin - disco mix 1.milk")
            ui { key(Key.DirectionLeft) }
            settle(500)
            t.await("the first again") { model.settings.state.value.visual == "Winamp/martin - disco mix 1.milk" }
            ui { key(Key.L) }
            t.await("the lock") { model.settings.state.value.visualLocked }
            settle(200)
            click(1152f, 742f)
            shot("53 visuals menu")
            ui { platform.back() }
            move(600f, 300f)
            settle(4000)
            shot("54 visuals alone")
            assertTrue(platform.visualsOpen)
            ui { platform.back() }
            settle(300)
            assertTrue(!platform.visualsOpen && platform.visualKey(Key.L) == null)
        }
        stage(560, 700, { WindowContent(model, platform) }) {
            ui { open() }
            settle(4000)
            move(200f, 300f)
            settle(100)
            move(200f, 660f)
            shot("55 visuals narrow")
            ui { platform.visualsOpen = false }
            settle(100)
        }
    }
}
