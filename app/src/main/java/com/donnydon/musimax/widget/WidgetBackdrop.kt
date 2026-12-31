package com.donnydon.musimax.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.os.Build
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.createBitmap
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Draws the whole background of a widget: the cover behind the text, darkened enough to read it, and
 * a panel in its main colour behind the buttons. It is one picture so that the listener's opacity
 * applies to it evenly and to nothing else, and so that it can have round corners before Android 12.
 */
internal object WidgetBackdrop {
    const val CORNER_DP = 24

    /** Shortest side of the cover. */
    const val COVER_PX = 720

    /**
     * How much of a screen the picture may take. Android allows a widget's pictures one and a half
     * screens together: this one, for upright and for sideways, and the covers of the next songs.
     */
    private const val MAX_SCREENS = 0.33f

    /** For a widget of this size in dp. Without [art] there is a gradient behind the text. */
    fun draw(context: Context, art: Art?, tones: WidgetTones, plan: PlayerWidgetPlan, width: Float, height: Float): Bitmap {
        val screen = context.resources.displayMetrics
        val most = sqrt(MAX_SCREENS * screen.widthPixels * screen.heightPixels / (width * height))
        val scale = minOf(screen.density, most)
        val bitmap = createBitmap((width * scale).roundToInt().coerceAtLeast(1), (height * scale).roundToInt().coerceAtLeast(1))
        val canvas = Canvas(bitmap)
        canvas.drawColor(tones.panel.toArgb())
        val picture = Rect(0, 0, (plan.pictureWidth * scale).roundToInt(), (plan.pictureHeight * scale).roundToInt())
        when {
            // The buttons need all the room.
            picture.isEmpty -> Unit
            art != null -> canvas.drawCover(art, tones, plan, picture)
            else -> {
                val own = LinearGradient(
                    0f, 0f, picture.right.toFloat(), picture.bottom.toFloat(), tones.panel.toArgb(), tones.shade.toArgb(), Shader.TileMode.CLAMP,
                )
                canvas.drawRect(picture, Paint().apply { shader = own })
            }
        }
        return if (Build.VERSION.SDK_INT < 31) rounded(bitmap, CORNER_DP * scale) else bitmap
    }

    private fun Canvas.drawCover(art: Art, tones: WidgetTones, plan: PlayerWidgetPlan, picture: Rect) {
        fun shade(alpha: Float) = tones.shade.copy(alpha = alpha).toArgb()
        drawBitmap(art.bitmap, middleOf(art.bitmap, picture), picture, Paint(Paint.FILTER_BITMAP_FLAG))
        val dim = when {
            plan.layout == PlayerWidgetLayout.BUTTON -> 0.3f * art.brightness
            plan.layout == PlayerWidgetLayout.CARD -> 0.15f * art.brightness
            // The text covers all of it.
            plan.showText -> 0.55f + 0.25f * art.brightness
            else -> 0f
        }
        drawRect(picture, Paint().apply { color = shade(dim) })
        if (plan.layout != PlayerWidgetLayout.CARD) return
        // Clear at the top and dark behind the text.
        val text = (plan.textTop / plan.pictureHeight).coerceIn(0.02f, 0.95f)
        val fade = LinearGradient(
            0f, 0f, 0f, picture.bottom.toFloat(),
            intArrayOf(shade(0f), shade(0.1f), shade(0.62f), shade(0.82f)), floatArrayOf(0f, text * 0.45f, text, 1f), Shader.TileMode.CLAMP,
        )
        drawRect(picture, Paint().apply { shader = fade })
    }

    /** The largest part from the middle of [art] with the proportions of [picture]. */
    private fun middleOf(art: Bitmap, picture: Rect): Rect {
        val fit = minOf(art.width.toFloat() / picture.width(), art.height.toFloat() / picture.height())
        val x = ((art.width - picture.width() * fit) / 2).roundToInt()
        val y = ((art.height - picture.height() * fit) / 2).roundToInt()
        return Rect(x, y, art.width - x, art.height - y)
    }

    fun rounded(bitmap: Bitmap, radius: Float): Bitmap {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
        return createBitmap(bitmap.width, bitmap.height).also {
            Canvas(it).drawRoundRect(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat(), radius, radius, paint)
        }
    }
}
