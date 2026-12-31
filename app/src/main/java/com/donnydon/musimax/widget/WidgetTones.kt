package com.donnydon.musimax.widget

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import com.donnydon.musimax.ui.Colors

/** The colours of a widget. Text and icons on them are white, in light and dark theme. */
internal data class WidgetTones(
    /** Behind the buttons. */
    val panel: Color,
    /** Very dark, to darken the cover behind the text with and for the icon on the white play button. */
    val shade: Color,
) {
    companion object {
        /** Of white on the panel. The small text is slightly see-through and needs some to spare. */
        const val CONTRAST = 6f

        /** MusiMax's own. The widget picker's preview has the same in widget_no_cover.xml. */
        val Own = of(Colors.Light.primary)

        fun of(color: Color) = of(Colors.seed(intArrayOf(color.toArgb()))!!)

        fun of(seed: Colors.Seed): WidgetTones {
            // What Colors.seed answers for black-and-white covers. They get a plain dark grey.
            val grey = seed.saturation < 0.05f
            fun tone(most: Float, light: Float) = Color.hsl(seed.hue, if (grey) 0f else seed.saturation.coerceAtMost(most), light)
            var light = if (grey) 0.27f else 0.5f
            while (1.05f / (tone(0.65f, light).luminance() + 0.05f) < CONTRAST) light -= 0.01f
            return WidgetTones(tone(0.65f, light), tone(0.6f, 0.1f))
        }
    }
}
