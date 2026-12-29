package com.donnydon.musimax.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.donnydon.musimax.data.settings.AppSettings
import com.donnydon.musimax.data.settings.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Builds colour schemes from one colour. Used for the app itself and for each cover. */
object Colors {
    /** MusiMax's own raspberry red. */
    private const val HUE = 343f
    private const val SATURATION = 0.62f
    val Light = scheme(HUE, SATURATION, dark = false)
    val Dark = scheme(HUE, SATURATION, dark = true)

    data class Seed(val hue: Float, val saturation: Float)

    /** The colour a picture is remembered by: vivid ones count for more than common ones. */
    fun seed(pixels: IntArray): Seed? {
        val weight = FloatArray(HUES)
        val hueSum = FloatArray(HUES)
        val satSum = FloatArray(HUES)
        for (p in pixels) {
            val r = (p shr 16 and 0xFF) / 255f
            val g = (p shr 8 and 0xFF) / 255f
            val b = (p and 0xFF) / 255f
            val hi = max(r, max(g, b))
            val lo = min(r, min(g, b))
            val chroma = hi - lo
            if (chroma < 0.08f) continue
            val light = (hi + lo) / 2
            val sat = chroma / (1 - abs(2 * light - 1)).coerceAtLeast(0.01f)
            val hue = 60 * when (hi) {
                r -> ((g - b) / chroma + 6) % 6
                g -> (b - r) / chroma + 2
                else -> (r - g) / chroma + 4
            }
            val i = (hue / 360 * HUES).toInt().coerceIn(0, HUES - 1)
            weight[i] += chroma
            hueSum[i] += hue * chroma
            satSum[i] += sat.coerceAtMost(1f) * chroma
        }
        val best = weight.indices.maxBy { weight[it] }
        // A black-and-white cover, or next to it, stays without colour.
        if (weight[best] < pixels.size * 0.01f) return if (pixels.isEmpty()) null else Seed(HUE, 0.04f)
        return Seed(hueSum[best] / weight[best], satSum[best] / weight[best])
    }

    fun scheme(seed: Seed, dark: Boolean) = scheme(seed.hue, seed.saturation, dark)

    /** A colour of this hue that is exactly this bright, so text on it is readable for any hue. */
    private fun tone(hue: Float, saturation: Float, luminance: Float): Color {
        var lo = 0f
        var hi = 1f
        repeat(14) {
            val mid = (lo + hi) / 2
            if (Color.hsl(hue, saturation, mid).luminance() < luminance) lo = mid else hi = mid
        }
        return Color.hsl(hue, saturation, (lo + hi) / 2)
    }

    private fun scheme(hue: Float, sat: Float, dark: Boolean): ColorScheme {
        val vivid = sat.coerceIn(0.04f, 0.85f)
        val soft = vivid * 0.45f
        val faint = vivid * 0.28f
        val other = (hue + 48) % 360
        fun c(s: Float, l: Float) = tone(hue, s, l)
        return if (dark) darkColorScheme(
            primary = c(vivid, .46f), onPrimary = c(vivid, .015f), primaryContainer = c(vivid * .8f, .065f), onPrimaryContainer = c(vivid, .76f),
            secondary = c(soft, .5f), onSecondary = c(soft, .02f), secondaryContainer = c(soft, .06f), onSecondaryContainer = c(soft, .76f),
            tertiary = tone(other, vivid, .52f), onTertiary = tone(other, vivid, .02f),
            tertiaryContainer = tone(other, vivid * .7f, .07f), onTertiaryContainer = tone(other, vivid, .78f),
            background = c(faint, .007f), onBackground = c(faint, .8f), surface = c(faint, .007f), onSurface = c(faint, .8f),
            surfaceVariant = c(faint, .05f), onSurfaceVariant = c(faint, .5f), surfaceTint = c(vivid, .46f),
            outline = c(faint, .25f), outlineVariant = c(faint, .06f),
            inverseSurface = c(faint, .8f), inverseOnSurface = c(faint, .02f), inversePrimary = c(vivid, .12f),
            surfaceContainerLowest = c(faint, .004f), surfaceContainerLow = c(faint, .011f), surfaceContainer = c(faint, .014f),
            surfaceContainerHigh = c(faint, .022f), surfaceContainerHighest = c(faint, .034f), surfaceDim = c(faint, .007f), surfaceBright = c(faint, .042f),
        ) else lightColorScheme(
            primary = c(vivid, .12f), onPrimary = Color.White, primaryContainer = c(vivid, .74f), onPrimaryContainer = c(vivid, .02f),
            secondary = c(soft, .12f), onSecondary = Color.White, secondaryContainer = c(soft, .76f), onSecondaryContainer = c(soft, .02f),
            tertiary = tone(other, vivid, .12f), onTertiary = Color.White,
            tertiaryContainer = tone(other, vivid, .76f), onTertiaryContainer = tone(other, vivid, .02f),
            background = c(faint, .94f), onBackground = c(faint, .012f), surface = c(faint, .94f), onSurface = c(faint, .012f),
            surfaceVariant = c(faint, .76f), onSurfaceVariant = c(faint, .07f), surfaceTint = c(vivid, .12f),
            outline = c(faint, .18f), outlineVariant = c(faint, .58f),
            inverseSurface = c(faint, .03f), inverseOnSurface = c(faint, .88f), inversePrimary = c(vivid, .5f),
            surfaceContainerLowest = Color.White, surfaceContainerLow = c(faint, .9f), surfaceContainer = c(faint, .86f),
            surfaceContainerHigh = c(faint, .81f), surfaceContainerHighest = c(faint, .77f), surfaceDim = c(faint, .72f), surfaceBright = c(faint, .94f),
        )
    }

    fun black(s: ColorScheme) = s.copy(
        background = Color.Black, surface = Color.Black, surfaceDim = Color.Black, surfaceContainerLowest = Color.Black,
        surfaceContainerLow = s.surfaceContainerLowest, surfaceContainer = s.surfaceContainerLow,
    )

    private const val HUES = 24
}

@Composable
fun isDark(settings: AppSettings): Boolean = when (settings.theme) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

@Composable
fun MusiMaxTheme(settings: AppSettings, platform: Platform, content: @Composable () -> Unit) {
    val dark = isDark(settings)
    val base = (if (settings.wallpaperColors) platform.systemColors(dark) else null) ?: if (dark) Colors.Dark else Colors.Light
    MaterialTheme(colorScheme = if (dark && settings.black) Colors.black(base) else base, content = content)
}

private val seeds = HashMap<String, Colors.Seed?>()

/** Wraps its content in the colours of a cover, if the listener likes that. */
@Composable
fun CoverTheme(cover: String?, settings: AppSettings, content: @Composable () -> Unit) {
    val app = LocalApp.current
    val seed by produceState(cover?.let { seeds[it] }, cover) {
        value = cover?.let { name ->
            seeds[name] ?: withContext(Dispatchers.Default) { app.music.coverPath(name)?.let(app.platform::pixels)?.let(Colors::seed) }
                .also { seeds[name] = it }
        }
    }
    val s = seed
    if (!settings.coverColors || s == null) return content()
    val dark = isDark(settings)
    val scheme = androidx.compose.runtime.remember(s, dark) { Colors.scheme(s, dark) }
    MaterialTheme(colorScheme = if (dark && settings.black) Colors.black(scheme) else scheme, content = content)
}
