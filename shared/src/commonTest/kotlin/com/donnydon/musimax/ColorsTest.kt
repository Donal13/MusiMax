package com.donnydon.musimax

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.donnydon.musimax.ui.Colors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ColorsTest {
    private fun contrast(a: Color, b: Color): Float {
        val (hi, lo) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (hi + 0.05f) / (lo + 0.05f)
    }

    @Test
    fun textIsReadableInEveryHue() {
        for (hue in 0 until 360 step 15) for (sat in listOf(0.02f, 0.5f, 1f)) for (dark in listOf(true, false)) {
            val s = Colors.scheme(Colors.Seed(hue.toFloat(), sat), dark)
            val pairs = listOf(
                s.onBackground to s.background, s.onSurfaceVariant to s.background, s.onSurfaceVariant to s.surfaceContainerHigh, s.primary to s.background,
                s.onPrimary to s.primary, s.onPrimaryContainer to s.primaryContainer, s.onSecondaryContainer to s.secondaryContainer,
                s.primary to s.secondaryContainer, s.inverseOnSurface to s.inverseSurface,
            )
            pairs.forEachIndexed { i, (a, b) ->
                val least = if (i == 7) 3f else 4.5f
                assertTrue(contrast(a, b) >= least, "hue $hue, saturation $sat, dark $dark, pair $i: ${contrast(a, b)}")
            }
        }
    }

    @Test
    fun aCoverIsKnownByItsVividColour() {
        // Mostly grey, with some blue.
        val seed = Colors.seed(IntArray(1000) { if (it < 800) 0xFF808080.toInt() else 0xFF2040E0.toInt() })!!
        assertEquals(230f, seed.hue, 5f)
        assertTrue(Colors.seed(IntArray(100) { 0xFF333333.toInt() })!!.saturation < 0.1f)
    }
}
