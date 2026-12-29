package com.donnydon.musimax.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.donnydon.musimax.audio.GainMode
import com.donnydon.musimax.audio.SoundProcessor
import com.donnydon.musimax.audio.SoundSettings
import com.donnydon.musimax.data.db.FolderEntity
import com.donnydon.musimax.data.settings.ThemeMode
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@Composable
private fun Section(text: String) = Text(text, Modifier.padding(start = 16.dp, top = 24.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)

@Composable
private fun SettingRow(title: String, text: String? = null, onClick: (() -> Unit)? = null, trailing: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (text != null) Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        trailing()
    }
}

@Composable
private fun SwitchRow(title: String, text: String?, on: Boolean, onChange: (Boolean) -> Unit) =
    SettingRow(title, text, { onChange(!on) }) { Switch(on, onChange, Modifier.padding(start = 12.dp)) }

@Composable
private fun <T> ChoiceRow(title: String, text: String?, all: List<Pair<T, String>>, now: T, onChange: (T) -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        if (text != null) Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            all.forEachIndexed { i, (v, name) -> SegmentedButton(v == now, { onChange(v) }, SegmentedButtonDefaults.itemShape(i, all.size)) { Text(name, maxLines = 1) } }
        }
    }
}

/** A slider that shows its value at once, and saves it when it comes to rest. */
@Composable
private fun SliderRow(title: String, value: Float, range: ClosedFloatingPointRange<Float>, step: Float, label: (Float) -> String, onChange: (Float) -> Unit) {
    var now by remember(value) { mutableFloatStateOf(value) }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Text(label(now), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        }
        Slider(now, { now = (it / step).roundToInt() * step }, Modifier.semantics { contentDescription = title }, valueRange = range, onValueChangeFinished = { onChange(now) })
    }
}

/** Which device the sound goes to. */
@Composable
private fun OutputRow(desktop: Desktop, now: String) {
    val app = LocalApp.current
    var open by remember { mutableStateOf(false) }
    val all by produceState(emptyList<String>(), open) { value = desktop.outputs() }
    val default = "Your computer's default"
    Box {
        SettingRow("Play through", if (now.isEmpty()) default else if (now in all || all.isEmpty()) now else "$now (not connected)", { open = true }) { Icon(Icons.Rounded.Speaker, null) }
        Menu(open, { open = false }) {
            (listOf("") + all).forEach { name ->
                DropdownMenuItem({ Text(name.ifEmpty { default }) }, { app.change { it.copy(output = name) }; open = false }, leadingIcon = { if (name == now) Icon(Icons.Rounded.Check, null) })
            }
        }
    }
}

private val SHORTCUTS = listOf(
    "Space" to "Play or pause", "Ctrl + → / ←" to "Next or previous song", "Shift + → / ←" to "10 seconds on or back", "Ctrl + ↑ / ↓" to "Louder or softer",
    "Ctrl + F" to "Search", "Ctrl + M" to "Mini player", "Esc" to "Back", "Ctrl + click" to "Select several songs", "Right click" to "What you can do with a song",
)
private val VISUAL_SHORTCUTS = listOf("V" to "Visuals", "→ / ←" to "Next or previous visual", "L" to "Stay on a visual, or go on", "F" to "Visuals in full screen")

@Composable
fun SettingsScreen(padding: PaddingValues) {
    val app = LocalApp.current
    val s by app.settings.state.collectAsState()
    val folders by app.music.folders.collectAsState()
    val scan by app.music.scanner.state.collectAsState()
    var removing by remember { mutableStateOf<FolderEntity?>(null) }
    DetailBar("Settings", padding) { inner ->
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = inner.calculateBottomPadding() + 24.dp)) {
            Section("Music folders")
            folders.orEmpty().forEach { f ->
                SettingRow(f.name, if (f.name in scan.unreachable) "Can't be read at the moment" else f.uri.takeIf { app.platform.desktop != null }) {
                    IconButton({ removing = f }) { Icon(Icons.Rounded.Close, "Remove ${f.name}") }
                }
            }
            SettingRow("Add a folder", "Everything in it and below is found", { app.platform.addFolder() }) { Icon(Icons.Rounded.Add, null) }
            SettingRow("Look for new music", if (scan.running) (if (scan.total > 0) "Reading ${scan.done} of ${scan.total}" else "Looking…") else "Also happens each time the app opens", { app.music.rescan() }) {
                if (scan.running) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp) else Icon(Icons.Rounded.Refresh, null)
            }
            SettingRow("Read all files again", "After changing tags or covers with an app that keeps the file's date", { app.music.rescan(everything = true) })
            ChoiceRow("Leave out short files", "Such as ringtones and jingles", listOf(0 to "None", 15 to "15 s", 30 to "30 s", 60 to "1 min"), s.minSeconds) { v -> app.change { it.copy(minSeconds = v) } }

            Section("Sound")
            SettingRow("Equalizer", if (s.sound.equalizer) "On" else "Off", { app.open(Screen.Equalizer) }) { Icon(Icons.Rounded.Equalizer, null) }
            ChoiceRow("Even out the volume", "Uses the ReplayGain tags in your files", listOf(GainMode.OFF to "Off", GainMode.TRACK to "By song", GainMode.ALBUM to "By album"), s.gainMode) { v -> app.change { it.copy(gainMode = v) } }
            if (s.gainMode != GainMode.OFF) {
                SliderRow("Louder or softer", s.gainPreampDb, -12f..12f, 0.5f, Format::db) { v -> app.change { it.copy(gainPreampDb = v) } }
                SliderRow("Songs without these tags", s.gainUntaggedDb, -12f..0f, 0.5f, Format::db) { v -> app.change { it.copy(gainUntaggedDb = v) } }
            }

            app.platform.desktop?.let { OutputRow(it, s.output) }

            Section("Look")
            ChoiceRow("Theme", null, listOf(ThemeMode.SYSTEM to "System", ThemeMode.LIGHT to "Light", ThemeMode.DARK to "Dark"), s.theme) { v -> app.change { it.copy(theme = v) } }
            SwitchRow("Pure black", "In the dark theme, for OLED screens", s.black) { v -> app.change { it.copy(black = v) } }
            SwitchRow("Colours from covers", if (app.platform.addWidget != null) "In the player, albums and widget" else "In the player and albums", s.coverColors) { v -> app.change { it.copy(coverColors = v) } }
            if (app.platform.systemColors(isDark(s)) != null) SwitchRow("Colours from the wallpaper", null, s.wallpaperColors) { v -> app.change { it.copy(wallpaperColors = v) } }

            app.platform.addWidget?.let { add ->
                Section("Widget")
                SettingRow("Add the widget to your home screen", "Resize it there: the taller it is, the more it shows", add) { Icon(Icons.Rounded.Add, null) }
                SliderRow("Widget background", s.widgetOpacity.toFloat(), 0f..100f, 5f, { "${it.toInt()} %" }) { v -> app.change { it.copy(widgetOpacity = v.toInt()) } }
            }

            Section("Backup")
            SettingRow("Save a backup", "Playlists, favourites, play counts and settings", { app.platform.saveBackup() }) { Icon(Icons.Rounded.SaveAlt, null) }
            SettingRow("Restore a backup", "Add your music folders first", { app.platform.openBackup() }) { Icon(Icons.Rounded.FileOpen, null) }

            if (app.platform.desktop != null) {
                Section("Keyboard")
                (if (app.platform.desktop?.visuals != null) SHORTCUTS + VISUAL_SHORTCUTS else SHORTCUTS).forEach { (keys, what) ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp)) {
                        Text(what, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Text(keys, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            Section("About")
            SettingRow("MusiMax ${app.platform.version}", "No accounts, ads or tracking, and no internet access. Your music files are never changed. Includes FFmpeg${if (app.platform.desktop?.visuals != null) " and projectM" else ""}, under the LGPL 2.1.")
        }
    }
    removing?.let { f ->
        ConfirmDialog("Remove “${f.name}”?", "Its songs leave your library and playlists. The files themselves are not touched.", "Remove", { app.music.removeFolder(f) }, { removing = null })
    }
}

@Composable
fun EqualizerScreen(padding: PaddingValues) {
    val app = LocalApp.current
    val s by app.settings.state.collectAsState()
    if (!s.loaded) return
    var sound by remember { mutableStateOf(s.sound) }
    LaunchedEffect(sound) {
        // Often enough to hear while dragging, without a write for every pixel.
        delay(60)
        if (sound != s.sound) app.change { it.copy(sound = sound) }
    }
    fun edit(block: SoundSettings.() -> SoundSettings) { sound = sound.block() }
    DetailBar("Equalizer", padding, { Switch(sound.equalizer, { edit { copy(equalizer = it) } }, Modifier.padding(end = 16.dp).semantics { contentDescription = "Equalizer" }) }) { inner ->
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = inner.calculateBottomPadding() + 24.dp)) {
            @Composable
            fun presets() = SoundProcessor.PRESETS.forEach { (name, bands) ->
                    FilterChip(sound.bands == bands, { edit { copy(equalizer = true, bands = bands) } }, { Text(name) })
            }
            if (app.platform.desktop != null) FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { presets() }
            else Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { presets() }
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 16.dp), Arrangement.SpaceEvenly) {
                SoundProcessor.BANDS.forEachIndexed { i, hz ->
                    val name = if (hz >= 1000) "${(hz / 1000).toInt()}k" else "${hz.toInt()}"
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("${sound.bands[i].roundToInt()}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        VerticalSlider(sound.bands[i], "$name hertz", sound.equalizer) { v -> edit { copy(bands = bands.toMutableList().also { it[i] = v }) } }
                        Text(name, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Clip)
                    }
                }
            }
            @Composable
            fun live(title: String, value: Float, range: ClosedFloatingPointRange<Float>, label: String, enabled: Boolean, onChange: (Float) -> Unit) =
                Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                    Row {
                        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    Slider(value, onChange, Modifier.semantics { contentDescription = title }, enabled, range)
                }
            live("Preamp", sound.preampDb, -12f..12f, Format.db(sound.preampDb), sound.equalizer) { v -> edit { copy(preampDb = (v * 2).roundToInt() / 2f) } }
            live("Extra bass", sound.bassDb, 0f..12f, Format.db(sound.bassDb), sound.equalizer) { v -> edit { copy(bassDb = (v * 2).roundToInt() / 2f) } }
            val b = (sound.balance * 100).roundToInt()
            live("Balance", sound.balance, -1f..1f, if (b == 0) "Middle" else if (b < 0) "${-b} % left" else "$b % right", true) { v -> edit { copy(balance = if (v in -0.06f..0.06f) 0f else v) } }
            SwitchRow("Mono", "The same sound in both ears", sound.mono) { v -> edit { copy(mono = v) } }
            TextButton({ sound = SoundSettings(equalizer = sound.equalizer) }, Modifier.padding(horizontal = 8.dp)) { Text("Reset") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VerticalSlider(value: Float, label: String, enabled: Boolean, onChange: (Float) -> Unit) {
    val rail = MaterialTheme.colorScheme.surfaceVariant
    val fill = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
    // A normal slider, turned a quarter and measured the other way round.
    Slider(
        value, { onChange((it * 2).roundToInt() / 2f) }, enabled = enabled, valueRange = -SoundProcessor.MAX_DB..SoundProcessor.MAX_DB,
        thumb = { Box(Modifier.size(20.dp).background(fill, CircleShape)) },
        track = {
            // Filled from the middle, where nothing is changed.
            Canvas(Modifier.fillMaxWidth().height(6.dp)) {
                val middle = Offset(size.width / 2, size.height / 2)
                drawLine(rail, Offset(0f, middle.y), Offset(size.width, middle.y), size.height, StrokeCap.Round)
                drawLine(fill, middle, middle.copy(x = middle.x * (1 + value / SoundProcessor.MAX_DB)), size.height)
                drawCircle(fill, size.height / 2, middle)
            }
        },
        modifier = Modifier.semantics { contentDescription = label }
            .graphicsLayer { rotationZ = -90f; transformOrigin = TransformOrigin(0f, 0f) }
            .layout { m, c ->
                val p = m.measure(Constraints.fixed(200.dp.roundToPx(), minOf(c.maxWidth, 48.dp.roundToPx())))
                layout(p.height, p.width) { p.place(-p.width, 0) }
            },
    )
}
