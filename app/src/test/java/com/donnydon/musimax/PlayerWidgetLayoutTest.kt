package com.donnydon.musimax

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.donnydon.musimax.ui.Colors
import com.donnydon.musimax.widget.PlayerWidgetLayout
import com.donnydon.musimax.widget.PlayerWidgetLayout.BUTTON
import com.donnydon.musimax.widget.PlayerWidgetLayout.CARD
import com.donnydon.musimax.widget.PlayerWidgetLayout.ROW
import com.donnydon.musimax.widget.PlayerWidgetLayout.STACK
import com.donnydon.musimax.widget.PlayerWidgetLayout.TOWER
import com.donnydon.musimax.widget.PlayerWidgetPlan
import com.donnydon.musimax.widget.WidgetTones
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerWidgetLayoutTest {
    @Test
    fun oneCellWideHasNoRoomForText() {
        assertEquals(BUTTON, PlayerWidgetLayout.of(57f, 50f))
        assertEquals(BUTTON, PlayerWidgetLayout.of(80f, 109f))
        val tower = plan(80f, 234f)
        assertEquals(TOWER, tower.layout)
        assertTrue(tower.showNext && !tower.showText)
        assertTrue("the cover keeps a good part", tower.pictureHeight > 80)
        assertTrue("a whole square of it", plan(84f, 202f).let { it.showNext && it.pictureHeight >= 84 })
        assertFalse("no height for a second button", plan(80f, 160f).showNext)
    }

    @Test
    fun oneRowPutsTheButtonsNextToTheText() {
        // The last is one row on a Pixel 9a.
        for ((w, h) in listOf(267f to 109f, 277f to 96f, 360f to 100f, 374f to 96f)) {
            val plan = plan(w, h)
            assertEquals(ROW, plan.layout)
            assertTrue(plan.showText && plan.showArtist && plan.showNext)
            assertTrue("the text has about half", plan.pictureWidth > w * 0.45)
        }
        assertEquals(3, plan(277f, 96f).titleLines)
        assertEquals(2, plan(374f, 96f).titleLines)
    }

    @Test
    fun theButtonsLineUpWithAudiMaxAndPodMax() {
        // Measured on a Pixel 9a, with the widgets four cells wide and one row high.
        val plan = plan(373.7f, 95.6f)
        assertEquals(157.7f, 373.7f - plan.pictureWidth, 0.3f)
        assertEquals(50f, plan.play, 0f)
        assertEquals(40.8f, plan.button, 0.1f)
        assertEquals(5f, plan.gap, 0f)
    }

    @Test
    fun lowRowsPreferTheTitle() {
        val long = plan(277f, 60f)
        assertTrue(long.showText && !long.showArtist)
        assertEquals(2, long.titleLines)
        assertTrue(plan(277f, 60f, title = SHORT).showArtist)
    }

    @Test
    fun twoCellsPutTheTextOnTop() {
        val plan = plan(180f, 96f)
        assertEquals(STACK, plan.layout)
        assertTrue(plan.showArtist && plan.play >= 40)
        // Too low for that: only the buttons, next to a bit of the cover.
        val low = plan(180f, 60f)
        assertEquals(ROW, low.layout)
        assertFalse(low.showText)
    }

    @Test
    fun twoRowsShowTheCover() {
        val plan = plan(374f, 202f)
        assertEquals(CARD, plan.layout)
        assertTrue(plan.showArtist && plan.showAlbum && plan.showHeart && plan.showTimes && plan.showModes)
        assertEquals(0f, plan.listHeight, 0f)
        assertEquals(2, plan.titleLines)
        assertEquals(1, plan(374f, 202f, title = SHORT).titleLines)
        assertTrue("most of it is cover", plan.pictureHeight > 202 * 0.6)
        assertFalse(plan(374f, 202f, hasAlbum = false).showAlbum)

        val narrow = plan(180f, 202f)
        assertTrue(narrow.showHeart)
        assertFalse("no width for five buttons", narrow.showModes || narrow.showTimes)
    }

    @Test
    fun theHeartIsLevelWithTheTitle() {
        // Below the title are the artist and album, each 16 dp high.
        for ((title, height) in listOf(SHORT to 21, LONG to 40)) {
            val plan = plan(374f, 202f, title = title)
            val titleBottom = plan.pictureHeight - PlayerWidgetPlan.TEXT_BOTTOM - 32
            assertEquals(titleBottom - height / 2, plan.heartTop + PlayerWidgetPlan.HEART / 2, 1f)
        }
    }

    @Test
    fun theButtonsStayWhereTheyAreFromSongToSong() {
        assertEquals(plan(374f, 202f, time = "-0:58").gap, plan(374f, 202f, time = "-12:07").gap, 0f)
        assertTrue(plan(374f, 202f, time = "-1:12:07").showTimes)
    }

    @Test
    fun tallOnesListTheNextSongs() {
        assertEquals(0f, plan(374f, 250f).listHeight, 0f)
        assertEquals(0f, plan(374f, 309f, nextSongs = 0).listHeight, 0f)
        for (h in listOf(262f, 309f, 415f, 522f)) for (w in listOf(180f, 277f, 374f)) {
            val plan = plan(w, h)
            assertTrue("$w x $h: more than one song", plan.listHeight > 90)
            assertTrue("$w x $h: some of the cover is clear", plan.textTop > 24)
        }
        // A short list leaves its room to the cover.
        assertTrue(plan(374f, 415f, nextSongs = 1).pictureHeight > plan(374f, 415f).pictureHeight + 60)
    }

    @Test
    fun everythingFitsAtAnySizeAndTextSize() {
        for (w in (130..140) + (57..700 step 9)) for (h in 50..700 step 7) for (scale in listOf(0.85f, 1f, 1.3f, 2f)) {
            val at = "${w}x$h at $scale"
            val plan = plan(w.toFloat(), h.toFloat(), scale)
            assertTrue("$at: picture ${plan.pictureWidth}x${plan.pictureHeight}", plan.pictureWidth >= 0 && plan.pictureHeight > 0)
            if (plan.layout == BUTTON) continue
            assertTrue("$at: buttons ${plan.button}, ${plan.play}", plan.button >= 26 && plan.play >= 26)
            if (plan.layout != TOWER) assertTrue("$at: too wide", plan.blockWidth <= w - 12)
            if (plan.layout != CARD) continue
            assertTrue("$at: text", plan.textTop >= 0)
            assertTrue("$at: heart", plan.heartTop >= 0 && plan.heartTop + PlayerWidgetPlan.HEART <= plan.pictureHeight + 0.1f)
            val below = PlayerWidgetPlan.BAR + PlayerWidgetPlan.CONTROLS + PlayerWidgetPlan.BOTTOM + plan.listHeight
            assertEquals("$at: height", h.toFloat(), plan.pictureHeight + below, 0.1f)
        }
    }

    @Test
    fun whiteIsReadableOnEveryPanel() {
        val seeds = (0..360 step 15).flatMap { hue -> listOf(0.04f, 0.1f, 0.5f, 1f).map { WidgetTones.of(Colors.Seed(hue.toFloat(), it)) } }
        for (tones in seeds + WidgetTones.Own) {
            assertTrue("$tones", contrastWithWhite(tones.panel) >= 6)
            assertTrue("$tones", contrastWithWhite(tones.shade) >= 12)
        }
    }

    @Test
    fun coversWithoutColourGetAGreyPanel() {
        for (grey in listOf(0xFFFFFFFF, 0xFF333333, 0xFF000000)) {
            val panel = WidgetTones.of(Colors.seed(IntArray(100) { grey.toInt() })!!).panel
            assertEquals(panel.red, panel.green, 0f)
            assertEquals(panel.red, panel.blue, 0f)
            assertTrue("dark", panel.red < 0.3f)
        }
    }

    private fun contrastWithWhite(color: Color) = 1.05f / (color.luminance() + 0.05f)

    private fun plan(
        width: Float, height: Float, fontScale: Float = 1f, title: String = LONG, time: String = "-4:05", hasAlbum: Boolean = true, nextSongs: Int = 20,
    ) = PlayerWidgetPlan(width, height, fontScale, title, time, hasAlbum, nextSongs)

    private companion object {
        const val SHORT = "Low Tide"
        const val LONG = "The Lighthouse Keeper's Daughter and the Long Way Home (Live)"
    }
}
