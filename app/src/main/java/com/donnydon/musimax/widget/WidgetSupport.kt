package com.donnydon.musimax.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.util.LruCache
import androidx.core.graphics.scale
import androidx.glance.GlanceId
import androidx.glance.action.Action
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.updateAll
import androidx.media3.common.util.UnstableApi
import com.donnydon.musimax.AppContainer
import com.donnydon.musimax.MusiMaxApp
import com.donnydon.musimax.playback.AndroidMusicPlayer
import com.donnydon.musimax.playback.QueuePlayer
import com.donnydon.musimax.playback.await
import com.donnydon.musimax.ui.Colors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Gathers requests to redraw, so a burst of player events causes one. */
@OptIn(FlowPreview::class)
@UnstableApi
object WidgetUpdater {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val requests = MutableSharedFlow<Context>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    init {
        scope.launch { requests.debounce(150).collect { runCatching { PlayerWidget().updateAll(it) } } }
    }

    fun update(context: Context) {
        requests.tryEmit(context.applicationContext)
    }
}

/** Covers at the size the widget needs, with the colour each stands for and how bright it is, from 0 to 1. */
class Art(val bitmap: Bitmap, val seed: Colors.Seed?, val brightness: Float) {
    companion object {
        private val cache = object : LruCache<String, Art>(CACHE_BYTES) {
            override fun sizeOf(key: String, value: Art) = value.bitmap.allocationByteCount
        }

        suspend fun load(path: String?, size: Int, round: Boolean = true): Art? {
            if (path == null) return null
            val key = "$path@$size$round"
            cache.get(key)?.let { return it }
            return withContext(Dispatchers.IO) {
                if (!File(path).exists()) return@withContext null
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, bounds)
                var sample = 1
                while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= size) sample *= 2
                val full = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return@withContext null
                // Cut to a square with round corners, as widgets can't, or not on every Android.
                val side = minOf(full.width, full.height)
                val square = Bitmap.createBitmap(full, (full.width - side) / 2, (full.height - side) / 2, side, side)
                val small = if (side > size) square.scale(size, size) else square
                val pixels = IntArray(48 * 48).also { full.scale(48, 48).getPixels(it, 0, 48, 0, 0, 48, 48) }
                val brightness = pixels.sumOf { Color.luminance(it).toDouble() } / pixels.size
                Art(if (round) WidgetBackdrop.rounded(small, small.width * CORNER) else small, Colors.seed(pixels), brightness.toFloat())
                    .also { cache.put(key, it) }
            }
        }

        private const val CORNER = 0.17f

        /** Room for a few large ones and all the next songs'. */
        private const val CACHE_BYTES = 8_000_000
    }
}

internal val Context.container: AppContainer @UnstableApi get() = (applicationContext as MusiMaxApp).container

enum class WidgetCommand { PLAY_PAUSE, NEXT, PREVIOUS, SHUFFLE, REPEAT, FAVOURITE, SKIP_TO }

/** A tap on the widget. It may have to start the playback service first. */
@UnstableApi
class CommandAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val command = parameters[COMMAND]?.let(WidgetCommand::valueOf) ?: return
        val c = context.container
        if (command == WidgetCommand.FAVOURITE) {
            c.lastState().track?.let { c.music.toggleFavourite(it.id).join() }
            // Nothing else redraws the widget for this while the player isn't running.
            WidgetUpdater.update(context)
            return
        }
        withContext(Dispatchers.Main) {
            val controller = AndroidMusicPlayer.controller(context.applicationContext).await(context)
            try {
                val p = c.player.live ?: return@withContext
                p.restored.await()
                run(p, c, command, parameters[PLACE] ?: 0)
            } finally {
                // Stay connected until the service has moved itself to the foreground; leaving at
                // once could let Android stop it before that. Not here, as the next tap is only
                // handled once this one returns.
                c.scope.launch(Dispatchers.Main) {
                    delay(HOLD_MS)
                    controller.release()
                }
            }
        }
    }

    private fun run(p: QueuePlayer, c: AppContainer, command: WidgetCommand, place: Int) {
        val s = c.playerState.value
        when (command) {
            WidgetCommand.PLAY_PAUSE -> p.toggle()
            WidgetCommand.NEXT -> p.next()
            WidgetCommand.PREVIOUS -> p.previous()
            WidgetCommand.SHUFFLE -> p.setShuffle(!s.shuffle)
            WidgetCommand.REPEAT -> p.setRepeat(s.repeat.next())
            WidgetCommand.SKIP_TO -> p.skipTo(place)
            WidgetCommand.FAVOURITE -> Unit
        }
    }

    companion object {
        private const val HOLD_MS = 3_000L
        val COMMAND = ActionParameters.Key<String>("command")
        val PLACE = ActionParameters.Key<Int>("place")

        fun of(c: WidgetCommand): Action = actionRunCallback<CommandAction>(actionParametersOf(COMMAND to c.name))
        fun skipTo(place: Int): Action =
            actionRunCallback<CommandAction>(actionParametersOf(COMMAND to WidgetCommand.SKIP_TO.name, PLACE to place))
    }
}
