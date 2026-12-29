package com.donnydon.musimax.widget

import android.content.Context
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.itemsIndexed
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.material3.ColorProviders
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import androidx.media3.common.util.UnstableApi
import com.donnydon.musimax.R
import com.donnydon.musimax.data.settings.AppSettings
import com.donnydon.musimax.data.settings.ThemeMode
import com.donnydon.musimax.playback.PlayerState
import com.donnydon.musimax.playback.QueueEntry
import com.donnydon.musimax.playback.RepeatMode
import com.donnydon.musimax.ui.Colors
import com.donnydon.musimax.ui.Format
import com.donnydon.musimax.ui.MainActivity

@UnstableApi
class PlayerWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = PlayerWidget()
}

private class Model(
    val state: PlayerState,
    val art: Art?,
    val upNext: List<Pair<QueueEntry, Art?>>,
    val favourite: Boolean,
    val opacity: Int,
) {
    val track = state.track
}

/**
 * The player on the home screen. It grows from a cover with a play button to a full player, and
 * at its tallest shows the next songs, each a tap away. It takes its colours from the cover.
 */
@UnstableApi
class PlayerWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val c = context.container
        val last = c.lastState()
        val settingsNow = c.settings.current()
        provideContent {
            val live by c.playerState.collectAsState()
            val settings by c.settings.state.collectAsState(settingsNow)
            val stats by c.music.stats.collectAsState()
            val state = if (live.queue.isNotEmpty()) live else last
            val track = state.track
            val whole = LocalSize.current.isTiny && Build.VERSION.SDK_INT >= 31
            val art by produceState<Art?>(null, track?.cover, whole) { value = Art.load(c.files.coverPathOf(track?.cover), 360, round = !whole) }
            val next = if (LocalSize.current.height >= LIST_FROM) state.upNext.take(LIST_LENGTH) else emptyList()
            val upNext by produceState(next.map { it to null as Art? }, next) {
                value = next.map { it to Art.load(c.files.coverPathOf(it.track.cover), 96) }
            }
            WidgetTheme(settings, art) {
                Content(Model(state, art, upNext, track != null && (stats[track.id]?.favouriteAt ?: 0) > 0, settings.widgetOpacity))
            }
        }
    }

    companion object {
        val LIST_FROM = 260.dp
        const val LIST_LENGTH = 20
    }
}

private fun com.donnydon.musimax.files.AndroidFiles.coverPathOf(name: String?) = name?.let(::coverPath)

@Composable
private fun WidgetTheme(s: AppSettings, art: Art?, content: @Composable () -> Unit) {
    val seed = art?.seed?.takeIf { s.coverColors }
    if (seed == null && s.wallpaperColors && Build.VERSION.SDK_INT >= 31) return GlanceTheme(content = content)
    val light = if (seed != null) Colors.scheme(seed, dark = false) else Colors.Light
    val dark = if (seed != null) Colors.scheme(seed, dark = true) else Colors.Dark
    GlanceTheme(
        ColorProviders(light = if (s.theme == ThemeMode.DARK) dark else light, dark = if (s.theme == ThemeMode.LIGHT) light else dark), content,
    )
}

@UnstableApi
@Composable
private fun Content(m: Model) {
    val size = LocalSize.current
    val open = actionStartActivity(MainActivity.playerIntentFor(LocalContext.current))
    val solid = GlanceTheme.colors.secondaryContainer
    val background = if (m.opacity >= 100) solid else faint(solid, m.opacity / 100f)
    Box(GlanceModifier.fillMaxSize().appWidgetBackground().rounded(background, R.drawable.widget_panel, 24.dp), Alignment.Center) {
        when {
            size.isTiny -> Tiny(m, open)
            size.width < 140.dp -> Narrow(m, open)
            size.height >= 140.dp -> Full(m, open)
            size.width < 200.dp && size.height >= 90.dp -> Small(m, open)
            else -> OneRow(m, open)
        }
    }
}

private val DpSize.isTiny get() = width < 140.dp && height < 140.dp

/** One cell: the cover with a play button on it. */
@UnstableApi
@Composable
private fun Tiny(m: Model, open: Action) = Box(GlanceModifier.fillMaxSize().clickable(open), Alignment.Center) {
    if (m.art != null) Picture(m.art, GlanceModifier.fillMaxSize(), scale = if (Build.VERSION.SDK_INT >= 31) ContentScale.Crop else ContentScale.Fit)
    PlayButton(m, 44)
}

/** One cell wide, but tall. */
@UnstableApi
@Composable
private fun Narrow(m: Model, open: Action) {
    val size = LocalSize.current
    Column(GlanceModifier.fillMaxSize().padding(8.dp), Alignment.CenterVertically, Alignment.CenterHorizontally) {
        Picture(m.art, GlanceModifier.size((size.width - 16.dp).coerceAtLeast(36.dp)).clickable(open))
        Spacer(GlanceModifier.height(8.dp))
        PlayButton(m, 48)
        if (size.height > size.width + 120.dp) Command(R.drawable.ic_widget_next, R.string.next, WidgetCommand.NEXT)
    }
}

/** Two cells wide and one high: no room for a cover next to the title. */
@UnstableApi
@Composable
private fun Small(m: Model, open: Action) = Column(GlanceModifier.fillMaxSize().padding(8.dp), Alignment.CenterVertically, Alignment.CenterHorizontally) {
    Titles(m, GlanceModifier.fillMaxWidth().padding(horizontal = 6.dp).clickable(open), big = false)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Command(R.drawable.ic_widget_previous, R.string.previous, WidgetCommand.PREVIOUS)
        PlayButton(m, 44)
        Command(R.drawable.ic_widget_next, R.string.next, WidgetCommand.NEXT)
    }
}

@UnstableApi
@Composable
private fun OneRow(m: Model, open: Action) {
    val size = LocalSize.current
    val progress = size.height >= 96.dp
    val cover = (size.height - if (progress) 34.dp else 16.dp).coerceAtMost(maxOf(size.width * 0.24f, 34.dp))
    Column(GlanceModifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 8.dp), Alignment.CenterVertically) {
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Picture(m.art, GlanceModifier.size(cover).clickable(open))
            Titles(m, GlanceModifier.defaultWeight().padding(horizontal = 10.dp).clickable(open), big = false)
            if (size.width >= 290.dp) Command(R.drawable.ic_widget_previous, R.string.previous, WidgetCommand.PREVIOUS, 40.dp)
            PlayButton(m, 46)
            if (size.width >= 190.dp) Command(R.drawable.ic_widget_next, R.string.next, WidgetCommand.NEXT, 40.dp)
        }
        if (progress) {
            Spacer(GlanceModifier.height(10.dp))
            Progress(m)
        }
    }
}

@UnstableApi
@Composable
private fun Full(m: Model, open: Action) {
    val size = LocalSize.current
    // The title goes under the cover where it would get too little room beside it.
    val stacked = size.width < 230.dp && size.height >= 190.dp
    val list = size.height >= (if (stacked) 340.dp else PlayerWidget.LIST_FROM) && m.upNext.isNotEmpty()
    // What is left for the cover once everything below it has its place.
    val room = size.height - 24.dp - 74.dp
    val cover = when {
        list -> 72.dp
        stacked -> (room - 48.dp).coerceIn(36.dp, size.width - 24.dp)
        else -> room.coerceIn(36.dp, minOf(170.dp, size.width * 0.45f))
    }
    Column(GlanceModifier.fillMaxSize().padding(12.dp)) {
        val top = GlanceModifier.fillMaxWidth().let { if (list) it else it.defaultWeight() }
        if (stacked) Column(top, Alignment.CenterVertically) {
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Picture(m.art, GlanceModifier.size(cover).clickable(open))
                Spacer(GlanceModifier.defaultWeight())
                if (cover + 70.dp < size.width) Favourite(m)
            }
            Titles(m, GlanceModifier.fillMaxWidth().padding(top = 6.dp).clickable(open), big = false)
        } else Row(top, verticalAlignment = Alignment.CenterVertically) {
            Picture(m.art, GlanceModifier.size(cover).clickable(open))
            Titles(m, GlanceModifier.defaultWeight().padding(horizontal = 12.dp).clickable(open), big = cover >= 64.dp)
            if (size.width >= 220.dp) Favourite(m)
        }
        Spacer(GlanceModifier.height(10.dp))
        Progress(m)
        Row(GlanceModifier.fillMaxWidth().padding(top = 6.dp), Alignment.CenterHorizontally, Alignment.CenterVertically) {
            val all = size.width >= 240.dp
            val gap = if (size.width >= 330.dp) 14.dp else 4.dp
            if (all) {
                Command(R.drawable.ic_widget_shuffle, if (m.state.shuffle) R.string.shuffle_off else R.string.shuffle_on, WidgetCommand.SHUFFLE, 44.dp, 22.dp, m.state.shuffle)
                Spacer(GlanceModifier.width(gap))
            }
            Command(R.drawable.ic_widget_previous, R.string.previous, WidgetCommand.PREVIOUS)
            Spacer(GlanceModifier.width(gap))
            PlayButton(m, 50)
            Spacer(GlanceModifier.width(gap))
            Command(R.drawable.ic_widget_next, R.string.next, WidgetCommand.NEXT)
            if (all) {
                Spacer(GlanceModifier.width(gap))
                Command(
                    if (m.state.repeat == RepeatMode.ONE) R.drawable.ic_widget_repeat_one else R.drawable.ic_widget_repeat,
                    R.string.repeat, WidgetCommand.REPEAT, 44.dp, 22.dp, m.state.repeat != RepeatMode.OFF,
                )
            }
        }
        if (list) {
            Label(LocalContext.current.getString(R.string.up_next), 12, true, GlanceTheme.colors.primary, GlanceModifier.padding(top = 6.dp, bottom = 2.dp))
            LazyColumn(GlanceModifier.defaultWeight()) {
                itemsIndexed(m.upNext) { i, (entry, art) ->
                    Row(
                        GlanceModifier.fillMaxWidth().padding(vertical = 4.dp).clickable(CommandAction.skipTo(m.state.index + 1 + i)),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Picture(art, GlanceModifier.size(40.dp), 18.dp)
                        Column(GlanceModifier.defaultWeight().padding(start = 12.dp)) {
                            Label(entry.track.title, 14, color = GlanceTheme.colors.onSecondaryContainer)
                            Label(Format.artist(entry.track), 12)
                        }
                        if (!stacked) Label(Format.clock(entry.track.durationMs), 12, modifier = GlanceModifier.padding(horizontal = 4.dp))
                    }
                }
            }
        }
    }
}

// ---- Pieces ----------------------------------------------------------------------------------

@Composable
private fun faint(color: ColorProvider, alpha: Float) = ColorProvider(color.getColor(LocalContext.current).copy(alpha = alpha))

/** A background with round corners. Before Android 12 that takes a [shape], as a widget can't round anything itself. */
private fun GlanceModifier.rounded(color: ColorProvider, shape: Int, radius: Dp): GlanceModifier =
    if (Build.VERSION.SDK_INT >= 31) cornerRadius(radius).background(color)
    else background(ImageProvider(shape), colorFilter = ColorFilter.tint(color))

@Composable
private fun Titles(m: Model, modifier: GlanceModifier, big: Boolean) {
    val context = LocalContext.current
    Column(modifier) {
        val strong = GlanceTheme.colors.onSecondaryContainer
        Label(m.track?.title ?: context.getString(R.string.widget_empty), if (big) 17 else 14, true, strong, lines = if (big) 2 else 1)
        Label(m.track?.let(Format::artist) ?: context.getString(R.string.widget_empty_hint), if (big) 14 else 12, lines = if (big && m.track == null) 2 else 1)
        if (big && m.track != null && m.track.album.isNotEmpty() && LocalSize.current.height >= 170.dp) Label(m.track.album, 12)
    }
}

@Composable
private fun Label(
    text: String, size: Int, bold: Boolean = false, color: ColorProvider = GlanceTheme.colors.onSurfaceVariant,
    modifier: GlanceModifier = GlanceModifier, lines: Int = 1,
) = Text(text, modifier, TextStyle(color, size.sp, if (bold) FontWeight.Bold else FontWeight.Normal), lines)

@Composable
private fun Progress(m: Model) = LinearProgressIndicator(
    (m.state.positionMs.toFloat() / (m.track?.durationMs ?: 1).coerceAtLeast(1)).coerceIn(0f, 1f),
    GlanceModifier.fillMaxWidth().height(4.dp), GlanceTheme.colors.primary, faint(GlanceTheme.colors.onSecondaryContainer, 0.18f),
)

@UnstableApi
@Composable
private fun Favourite(m: Model) {
    if (m.track != null) Command(
        if (m.favourite) R.drawable.ic_widget_heart_on else R.drawable.ic_widget_heart,
        if (m.favourite) R.string.remove_favourite else R.string.add_favourite, WidgetCommand.FAVOURITE, 40.dp, on = m.favourite,
    )
}

@Composable
private fun Picture(art: Art?, modifier: GlanceModifier, icon: Dp = 28.dp, scale: ContentScale = ContentScale.Fit) {
    if (art != null) return Image(ImageProvider(art.bitmap), null, modifier, scale)
    Box(modifier.rounded(GlanceTheme.colors.primaryContainer, R.drawable.widget_square, 10.dp), Alignment.Center) {
        Image(ImageProvider(R.drawable.ic_stat_musimax), null, GlanceModifier.size(icon), colorFilter = ColorFilter.tint(GlanceTheme.colors.onPrimaryContainer))
    }
}

@UnstableApi
@Composable
private fun PlayButton(m: Model, size: Int) {
    val label = LocalContext.current.getString(if (m.state.isPlaying) R.string.pause else R.string.play)
    Box(
        GlanceModifier.size(size.dp).rounded(GlanceTheme.colors.primary, R.drawable.widget_round, (size / 2).dp)
            .clickable(CommandAction.of(WidgetCommand.PLAY_PAUSE)).semantics { contentDescription = label },
        Alignment.Center,
    ) {
        Image(
            ImageProvider(if (m.state.isPlaying) R.drawable.ic_widget_pause else R.drawable.ic_widget_play), null,
            GlanceModifier.size((size * 0.56f).dp), colorFilter = ColorFilter.tint(GlanceTheme.colors.onPrimary),
        )
    }
}

@UnstableApi
@Composable
private fun Command(icon: Int, label: Int, command: WidgetCommand, size: Dp = 44.dp, iconSize: Dp = 28.dp, on: Boolean? = null) {
    val text = LocalContext.current.getString(label)
    val tint = when (on) {
        true -> GlanceTheme.colors.primary
        false -> GlanceTheme.colors.onSurfaceVariant
        null -> GlanceTheme.colors.onSecondaryContainer
    }
    Box(GlanceModifier.size(size).cornerRadius(size / 2).clickable(CommandAction.of(command)).semantics { contentDescription = text }, Alignment.Center) {
        Image(ImageProvider(icon), null, GlanceModifier.size(iconSize), colorFilter = ColorFilter.tint(tint))
    }
}
