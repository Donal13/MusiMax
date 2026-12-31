package com.donnydon.musimax.widget

import android.content.Context
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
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
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import androidx.media3.common.util.UnstableApi
import com.donnydon.musimax.AppContainer
import com.donnydon.musimax.R
import com.donnydon.musimax.data.settings.AppSettings
import com.donnydon.musimax.playback.PlayerState
import com.donnydon.musimax.playback.QueueEntry
import com.donnydon.musimax.playback.RepeatMode
import com.donnydon.musimax.ui.Format
import com.donnydon.musimax.ui.MainActivity
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull

@UnstableApi
class PlayerWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = PlayerWidget()
}

private class Model(
    val state: PlayerState,
    val art: Art?,
    val tones: WidgetTones,
    val next: List<QueueEntry>,
    val covers: Map<String, Art>,
    val favourite: Boolean,
    val opacity: Int,
) {
    val track = state.track
    val lengthMs = track?.durationMs ?: 0
}

/**
 * The player on the home screen: the text on the cover, the buttons on its main colour. It grows
 * from a cover with a play button to a full player, and at its tallest shows the next songs, each a
 * tap away.
 */
@UnstableApi
class PlayerWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val c = context.container
        val last = c.lastState()
        val settingsNow = c.settings.current()
        val tall = GlanceAppWidgetManager(context).getAppWidgetSizes(id).any { it.height.value >= PlayerWidgetPlan.LIST_FROM }
        // Read before drawing anything, or the widget would flash without its covers at every update.
        // Reading a picture can't be interrupted, so one that takes too long carries on and shows up later.
        val reading = c.scope.async { c.cover(last) to if (tall) c.covers(last.next()) else emptyMap() }
        val (firstArt, firstCovers) = withTimeoutOrNull(COVER_WAIT_MS) { reading.await() } ?: (null to emptyMap())
        provideContent {
            val live by c.playerState.collectAsState()
            val settings by c.settings.state.collectAsState(settingsNow)
            val stats by c.music.stats.collectAsState()
            val systemChanges by c.systemChanges.collectAsState()
            val state = if (live.queue.isNotEmpty()) live else last
            val track = state.track
            val art by produceState(firstArt, track?.cover) { value = c.cover(state) }
            val next = if (LocalSize.current.height.value >= PlayerWidgetPlan.LIST_FROM) state.next() else emptyList()
            val covers by produceState(firstCovers, next.map { it.track.cover }) { value = c.covers(next) }
            val tones = remember(systemChanges, settings, art) { tones(context, settings, art) }
            Content(
                Model(state, art, tones, next, covers, track != null && (stats[track.id]?.favouriteAt ?: 0) > 0, settings.widgetOpacity)
            )
        }
    }

    private fun PlayerState.next() = upNext.take(LIST_LENGTH)
    private suspend fun AppContainer.cover(s: PlayerState) = Art.load(s.track?.cover?.let(files::coverPath), WidgetBackdrop.COVER_PX, round = false)
    private suspend fun AppContainer.covers(songs: List<QueueEntry>): Map<String, Art> =
        songs.mapNotNull { it.track.cover }.distinct().mapNotNull { name -> Art.load(files.coverPath(name), 96)?.let { name to it } }.toMap()

    /** From the cover, the wallpaper or MusiMax itself, as the listener chose. */
    private fun tones(context: Context, s: AppSettings, art: Art?): WidgetTones {
        val seed = art?.seed?.takeIf { s.coverColors }
        return when {
            seed != null -> WidgetTones.of(seed)
            s.wallpaperColors && Build.VERSION.SDK_INT >= 31 -> WidgetTones.of(Color(context.getColor(android.R.color.system_accent1_600)))
            else -> WidgetTones.Own
        }
    }

    private companion object {
        const val LIST_LENGTH = 20
        const val COVER_WAIT_MS = 2_000L
    }
}

@UnstableApi
@Composable
private fun Content(m: Model) {
    val context = LocalContext.current
    val size = LocalSize.current
    val width = size.width.value
    val height = size.height.value
    val plan = PlayerWidgetPlan(
        width, height, context.resources.configuration.fontScale, m.track?.title ?: context.getString(R.string.widget_empty),
        time = timeLeft(m, 0), hasAlbum = !m.track?.album.isNullOrEmpty(), nextSongs = m.next.size,
    )
    Box(
        GlanceModifier.fillMaxSize().appWidgetBackground().cornerRadius(WidgetBackdrop.CORNER_DP.dp)
            .clickable(actionStartActivity(MainActivity.playerIntentFor(context))),
        Alignment.Center,
    ) {
        if (m.opacity > 0) {
            val picture = remember(m.art, m.tones, size, plan.pictureWidth, plan.pictureHeight, plan.textTop) {
                WidgetBackdrop.draw(context, m.art, m.tones, plan, width, height)
            }
            Image(ImageProvider(picture), null, m.opacity / 100f, GlanceModifier.fillMaxSize(), ContentScale.FillBounds)
        }
        when (plan.layout) {
            PlayerWidgetLayout.BUTTON -> PlayButton(m, plan.play.dp)
            PlayerWidgetLayout.TOWER -> Tower(m, plan)
            PlayerWidgetLayout.ROW -> OneRow(m, plan)
            PlayerWidgetLayout.STACK -> Stack(m, plan)
            PlayerWidgetLayout.CARD -> Card(m, plan)
        }
    }
}

@UnstableApi
@Composable
private fun Tower(m: Model, plan: PlayerWidgetPlan) =
    Column(GlanceModifier.fillMaxSize().padding(bottom = PlayerWidgetPlan.TOWER_EDGE.dp), Alignment.Bottom, Alignment.CenterHorizontally) {
        PlayButton(m, plan.play.dp)
        if (plan.showNext) Command(R.drawable.ic_widget_next, R.string.next, WidgetCommand.NEXT, plan.button.dp)
    }

/** The text with the buttons next to it. */
@UnstableApi
@Composable
private fun OneRow(m: Model, plan: PlayerWidgetPlan) {
    Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        Column(GlanceModifier.width(plan.pictureWidth.dp).padding(start = PlayerWidgetPlan.SIDE.dp, end = 4.dp)) {
            if (plan.showText) Titles(m, plan)
        }
        Spacer(GlanceModifier.width(plan.panelSide.dp))
        Controls(m, plan)
    }
    ProgressLine(m)
}

/** The text with the buttons below it. */
@UnstableApi
@Composable
private fun Stack(m: Model, plan: PlayerWidgetPlan) {
    Column(GlanceModifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(
            GlanceModifier.fillMaxWidth().height(plan.pictureHeight.dp).padding(horizontal = PlayerWidgetPlan.SIDE.dp),
            Alignment.CenterVertically, Alignment.CenterHorizontally,
        ) { Titles(m, plan, TextAlign.Center) }
        Spacer(GlanceModifier.height(2.dp))
        Controls(m, plan)
    }
    ProgressLine(m)
}

/** The text at the bottom of the cover, with everything else below it. */
@UnstableApi
@Composable
private fun Card(m: Model, plan: PlayerWidgetPlan) = Column(GlanceModifier.fillMaxSize()) {
    Row(GlanceModifier.fillMaxWidth().height(plan.pictureHeight.dp).padding(horizontal = PlayerWidgetPlan.SIDE.dp)) {
        Column(GlanceModifier.defaultWeight().height(plan.pictureHeight.dp).padding(bottom = PlayerWidgetPlan.TEXT_BOTTOM.dp), Alignment.Bottom) {
            Titles(m, plan)
        }
        if (plan.showHeart && m.track != null) Box(GlanceModifier.padding(top = plan.heartTop.dp)) {
            Command(
                if (m.favourite) R.drawable.ic_widget_heart_on else R.drawable.ic_widget_heart,
                if (m.favourite) R.string.remove_favourite else R.string.add_favourite, WidgetCommand.FAVOURITE, PlayerWidgetPlan.HEART.dp, 26.dp,
            )
        }
    }
    Column(GlanceModifier.fillMaxWidth().defaultWeight().padding(horizontal = PlayerWidgetPlan.SIDE.dp)) {
        Box(GlanceModifier.fillMaxWidth().height(PlayerWidgetPlan.BAR.dp).padding(top = 6.dp)) { Progress(m, 4.dp) }
        Row(GlanceModifier.fillMaxWidth().height(PlayerWidgetPlan.CONTROLS.dp), Alignment.CenterHorizontally, Alignment.CenterVertically) {
            val times = plan.showTimes && m.track != null
            if (times) Label(Format.clock(m.state.positionMs), modifier = GlanceModifier.defaultWeight())
            Controls(m, plan)
            if (times) Label(timeLeft(m, m.state.positionMs), modifier = GlanceModifier.defaultWeight(), align = TextAlign.End)
        }
        if (plan.listHeight > 0) NextSongs(m, times = LocalSize.current.width >= 230.dp)
    }
}

@UnstableApi
@Composable
private fun NextSongs(m: Model, times: Boolean) {
    Column(GlanceModifier.fillMaxSize().padding(top = (PlayerWidgetPlan.BOTTOM + PlayerWidgetPlan.LIST_TOP / 2).dp)) {
        Label(LocalContext.current.getString(R.string.up_next), bold = true, modifier = GlanceModifier.padding(bottom = (PlayerWidgetPlan.LIST_TOP / 2).dp))
        LazyColumn(GlanceModifier.fillMaxWidth().defaultWeight()) {
            itemsIndexed(m.next) { i, entry ->
                Row(
                    GlanceModifier.fillMaxWidth().padding(vertical = PlayerWidgetPlan.SONG_EDGE.dp).clickable(CommandAction.skipTo(m.state.index + 1 + i)),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SongCover(m.covers[entry.track.cover])
                    Column(GlanceModifier.defaultWeight().padding(start = 12.dp)) {
                        Label(entry.track.title, 14, color = WHITE)
                        Label(Format.artist(entry.track))
                    }
                    if (times) Label(Format.clock(entry.track.durationMs), modifier = GlanceModifier.padding(start = 8.dp))
                }
            }
        }
    }
}

// ---- Pieces ----------------------------------------------------------------------------------

private val WHITE = ColorProvider(Color.White)
private val SOFT_WHITE = ColorProvider(Color.White.copy(alpha = 0.85f))
private val TRACK = ColorProvider(Color.White.copy(alpha = 0.3f))

private fun timeLeft(m: Model, positionMs: Long) = "-" + Format.clock((m.lengthMs - positionMs).coerceAtLeast(0))

@Composable
private fun Titles(m: Model, plan: PlayerWidgetPlan, align: TextAlign = TextAlign.Start) {
    val context = LocalContext.current
    Label(m.track?.title ?: context.getString(R.string.widget_empty), plan.titleSize, true, WHITE, lines = plan.titleLines, align = align)
    if (plan.showArtist) {
        // With nothing playing the title is short, so what to do about it can have its other lines.
        val lines = if (m.track == null) plan.titleLines else 1
        Label(m.track?.let(Format::artist) ?: context.getString(R.string.widget_empty_hint), lines = lines, align = align)
    }
    if (plan.showAlbum && m.track != null) Label(m.track.album, align = align)
}

@Composable
private fun Label(
    text: String, size: Int = 12, bold: Boolean = false, color: ColorProvider = SOFT_WHITE,
    modifier: GlanceModifier = GlanceModifier, lines: Int = 1, align: TextAlign = TextAlign.Start,
) = Text(text, modifier, TextStyle(color, size.sp, if (bold) FontWeight.Bold else FontWeight.Normal, textAlign = align), lines)

@Composable
private fun Progress(m: Model, height: Dp) = LinearProgressIndicator(
    (m.state.positionMs.toFloat() / m.lengthMs.coerceAtLeast(1)).coerceIn(0f, 1f), GlanceModifier.fillMaxWidth().height(height), WHITE, TRACK,
)

/** Progress along the bottom edge, for layouts without room for more. */
@Composable
private fun ProgressLine(m: Model) {
    if (m.track == null) return
    val low = LocalSize.current.height < 88.dp
    Box(GlanceModifier.fillMaxSize().padding(horizontal = 22.dp).padding(bottom = if (low) 3.dp else 6.dp), Alignment.BottomCenter) { Progress(m, 3.dp) }
}

@Composable
private fun SongCover(art: Art?) {
    val size = GlanceModifier.size(PlayerWidgetPlan.SONG_COVER.dp)
    if (art != null) return Image(ImageProvider(art.bitmap), null, size)
    Box(size.background(ImageProvider(R.drawable.widget_square), alpha = 0.2f), Alignment.Center) {
        Image(ImageProvider(R.drawable.ic_stat_musimax), null, GlanceModifier.size(18.dp), colorFilter = ColorFilter.tint(WHITE))
    }
}

/** Previous, play and next, with shuffle and repeat around them if there's room. */
@UnstableApi
@Composable
private fun Controls(m: Model, plan: PlayerWidgetPlan) = Row(verticalAlignment = Alignment.CenterVertically) {
    val button = plan.button.dp
    val gap = GlanceModifier.width(plan.gap.dp)
    if (plan.showModes) {
        Mode(R.drawable.ic_widget_shuffle, if (m.state.shuffle) R.string.shuffle_off else R.string.shuffle_on, WidgetCommand.SHUFFLE, button, m.state.shuffle)
        Spacer(gap)
    }
    Command(R.drawable.ic_widget_previous, R.string.previous, WidgetCommand.PREVIOUS, button)
    Spacer(gap)
    PlayButton(m, plan.play.dp)
    Spacer(gap)
    Command(R.drawable.ic_widget_next, R.string.next, WidgetCommand.NEXT, button)
    if (plan.showModes) {
        Spacer(gap)
        val icon = if (m.state.repeat == RepeatMode.ONE) R.drawable.ic_widget_repeat_one else R.drawable.ic_widget_repeat
        Mode(icon, R.string.repeat, WidgetCommand.REPEAT, button, m.state.repeat != RepeatMode.OFF)
    }
}

@UnstableApi
@Composable
private fun PlayButton(m: Model, size: Dp) {
    val label = LocalContext.current.getString(if (m.state.isPlaying) R.string.pause else R.string.play)
    Box(
        GlanceModifier.size(size).cornerRadius(size / 2).background(ImageProvider(R.drawable.widget_round))
            .clickable(CommandAction.of(WidgetCommand.PLAY_PAUSE)).semantics { contentDescription = label },
        Alignment.Center,
    ) {
        Image(
            ImageProvider(if (m.state.isPlaying) R.drawable.ic_widget_pause else R.drawable.ic_widget_play), null,
            GlanceModifier.size(size * 0.58f), colorFilter = ColorFilter.tint(ColorProvider(m.tones.shade)),
        )
    }
}

@UnstableApi
@Composable
private fun Command(icon: Int, label: Int, command: WidgetCommand, size: Dp, iconSize: Dp = 28.dp) {
    val text = LocalContext.current.getString(label)
    Box(GlanceModifier.size(size).cornerRadius(size / 2).clickable(CommandAction.of(command)).semantics { contentDescription = text }, Alignment.Center) {
        Image(ImageProvider(icon), null, GlanceModifier.size(minOf(size, iconSize)), colorFilter = ColorFilter.tint(WHITE))
    }
}

/** A button for something that is on or off: on a light disc when on, and faint when off. */
@UnstableApi
@Composable
private fun Mode(icon: Int, label: Int, command: WidgetCommand, size: Dp, on: Boolean) {
    val text = LocalContext.current.getString(label)
    Box(GlanceModifier.size(size).cornerRadius(size / 2).clickable(CommandAction.of(command)).semantics { contentDescription = text }, Alignment.Center) {
        if (on) Image(ImageProvider(R.drawable.widget_round), null, 0.25f, GlanceModifier.size(34.dp))
        Image(ImageProvider(icon), null, if (on) 1f else 0.6f, GlanceModifier.size(22.dp), colorFilter = ColorFilter.tint(WHITE))
    }
}
