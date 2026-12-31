package com.donnydon.musimax.widget

/** How the player widget is laid out at a size in dp. From two cells wide it has previous, play and next. */
internal enum class PlayerWidgetLayout {
    /** The cover with a play button on it. */
    BUTTON,

    /** One cell wide but tall: the cover with the buttons below it. */
    TOWER,

    /** Text with the buttons next to it: one row high. */
    ROW,

    /** Text with the buttons below it: one row high and too narrow for [ROW]. */
    STACK,

    /** The cover with the text on it, and the buttons and everything else below. */
    CARD;

    companion object {
        fun of(width: Float, height: Float): PlayerWidgetLayout = when {
            width < 132 -> if (height < 140) BUTTON else TOWER
            height >= 130 -> CARD
            width >= 230 || height < 88 -> ROW
            else -> STACK
        }
    }
}

/**
 * What goes where at a size in dp. The cover is only shown behind the text, in the top left corner;
 * the buttons are on a panel in its main colour. Large text in Android's settings takes the place
 * of other text, so the buttons always keep theirs. Follows the widgets of AudiMax and PodMax, as
 * the three are used above each other.
 */
internal class PlayerWidgetPlan(
    width: Float,
    height: Float,
    fontScale: Float,
    title: String,
    /** The longest time shown next to the buttons. */
    time: String,
    hasAlbum: Boolean,
    nextSongs: Int,
) {
    val layout = PlayerWidgetLayout.of(width, height)

    /** The part with the cover. */
    val pictureWidth: Float
    val pictureHeight: Float

    /** Where the text starts on a card's picture, and the heart, which is level with the title. */
    var textTop = 0f
        private set
    var heartTop = 0f
        private set

    /** The buttons around the play button, the play button, and the space between them. */
    val button: Float
    val play: Float
    var gap = 0f
        private set

    /** Between the buttons and the edges of their panel, in a [PlayerWidgetLayout.ROW]. */
    val panelSide = if (width >= WIDE_ROW) 8f else 6f

    /** In sp. */
    var titleSize = 14
        private set
    var titleLines = 1
        private set

    /** False if there's only room for the buttons, with a bit of the cover next to them. */
    var showText = true
        private set
    var showArtist = false
        private set
    var showAlbum = false
        private set
    var showHeart = false
        private set
    var showTimes = false
        private set

    /** The next button of a [PlayerWidgetLayout.TOWER]; everything larger has it. */
    var showNext = true
        private set

    /** Shuffle and repeat. */
    var showModes = false
        private set

    /** The next songs with their heading, or 0 without them. */
    var listHeight = 0f
        private set

    private val besidePlay get() = if (showModes) 4 else 2

    /** All the buttons together. */
    val blockWidth get() = play + besidePlay * (button + gap)

    init {
        val smallLine = SMALL_LINE * fontScale
        when (layout) {
            PlayerWidgetLayout.BUTTON -> {
                button = 0f
                play = 44f
                showText = false
                showNext = false
                pictureWidth = width
                pictureHeight = height
            }

            PlayerWidgetLayout.TOWER -> {
                button = 48f
                play = 48f
                showText = false
                val withPlay = height - play - 2 * TOWER_EDGE
                // Only if that leaves a whole square of the cover.
                showNext = withPlay - button >= width
                pictureWidth = width
                pictureHeight = if (showNext) withPlay - button else withPlay
            }

            PlayerWidgetLayout.ROW -> {
                val wide = width >= WIDE_ROW
                val free = height - LINE - 3
                play = minOf(if (wide) 50f else 44f, free)
                // AudiMax has a second row of buttons below these if there's room. With the same
                // size here the panels line up when the widgets are above each other.
                val most = if (!wide) 40f else if (free >= 64) minOf(free / 2, 44f) else 44f
                button = minOf(most, free, (width - 2 * panelSide - play) / 2)
                gap = if (wide) 5f else 0f
                pictureWidth = width - blockWidth - 2 * panelSide
                pictureHeight = height
                showText = pictureWidth >= 90
                if (!wide) titleSize = 13
                val line = (if (wide) ROW_TITLE_LINE else 17.5f) * fontScale
                val room = height - LINE - 4
                val lines = ((room - smallLine) / line).toInt()
                val onOneLine = title.length * TITLE_CHAR * titleSize / 16 * fontScale <= pictureWidth - 18
                // With little room, the whole title is worth more than the artist.
                showArtist = lines >= 2 || lines == 1 && (wide || onOneLine)
                titleLines = (if (showArtist) lines else (room / line).toInt()).coerceIn(1, if (wide) 2 else 3)
            }

            PlayerWidgetLayout.STACK -> {
                // The buttons get what the text leaves; the artist is only there if they keep a good size.
                val free = height - LINE - 8 - ROW_TITLE_LINE * fontScale
                showArtist = free - smallLine >= 40
                play = (if (showArtist) free - smallLine else free).coerceIn(26f, 46f)
                val space = width - 2 * SIDE
                button = minOf(play, 44f, (space - play) / 2)
                gap = ((space - play - 2 * button) / 2).coerceIn(0f, 6f)
                pictureWidth = width
                pictureHeight = height - play - LINE - 2
            }

            PlayerWidgetLayout.CARD -> {
                titleSize = 16
                val space = width - 2 * SIDE
                play = CONTROLS
                showModes = space >= CONTROLS + 4 * 36
                button = minOf(44f, (space - play) / besidePlay)
                val besideButtons = space - play - besidePlay * button
                // Not less than for ten minutes, or the buttons would move from song to song.
                val timeWidth = maxOf(time.length, 6) * TIME_CHAR * fontScale + 4
                showTimes = besideButtons >= 2 * timeWidth
                gap = ((besideButtons - if (showTimes) 2 * timeWidth else 0f) / besidePlay).coerceIn(0f, 10f)
                showHeart = space - HEART >= 100

                var panel = BAR + CONTROLS + BOTTOM
                val titleLine = TITLE_LINE * fontScale
                var clear = height - panel - TEXT_EDGES - titleLine
                fun fits(needed: Float, spare: Float = 0f): Boolean = (clear >= needed + spare).also { if (it) clear -= needed }
                showArtist = fits(smallLine)
                val heading = LIST_TOP + smallLine
                val row = maxOf(SONG_COVER, SONG_TEXT * fontScale) + 2 * SONG_EDGE
                val least = heading + minOf(nextSongs.toFloat(), 1.5f) * row
                if (nextSongs > 0 && height >= LIST_FROM && fits(least, spare = CLEAR_COVER)) listHeight = least
                val spare = if (listHeight > 0) CLEAR_COVER else 0f
                // A second line is only asked for when the title needs it, by a careful guess at its width.
                val titleWidth = space - if (showHeart) HEART else 0f
                if (title.length * TITLE_CHAR * fontScale > titleWidth && fits(titleLine, spare)) titleLines = 2
                showAlbum = hasAlbum && fits(smallLine, spare)
                if (listHeight > 0) {
                    // The cover and the list share what is left, but no more than the songs fill.
                    val more = minOf((clear - spare) * 0.6f, heading + nextSongs * row + BOTTOM - least).coerceAtLeast(0f)
                    listHeight += more
                    clear -= more
                    panel += listHeight
                }
                pictureWidth = width
                pictureHeight = height - panel
                textTop = clear + TEXT_EDGES - TEXT_BOTTOM
                // From the bottom, where the text starts, by its real height; the lines above have some to spare.
                val below = (if (showArtist) 1 else 0) + if (showAlbum) 1 else 0
                fun textHeight(size: Int, lines: Int) = size * fontScale * (lines * LINE_HEIGHT + LINE_PADDING)
                val titleMiddle = pictureHeight - TEXT_BOTTOM - below * textHeight(12, 1) - textHeight(titleSize, titleLines) / 2
                heartTop = (titleMiddle - HEART / 2).coerceIn(0f, pictureHeight - HEART)
            }
        }
    }

    companion object {
        /** From here a [PlayerWidgetLayout.ROW] has room for larger buttons. */
        const val WIDE_ROW = 300f

        /** From this height a card has the next songs. */
        const val LIST_FROM = 260f

        /** Heights of the parts, with the space between them. */
        const val SIDE = 14f
        const val BAR = 16f
        const val CONTROLS = 48f
        const val BOTTOM = 8f
        const val TEXT_BOTTOM = 6f
        const val TOWER_EDGE = 3f
        const val HEART = 40f
        private const val TEXT_EDGES = 9f + TEXT_BOTTOM
        private const val TITLE_LINE = 22f
        private const val ROW_TITLE_LINE = 19f
        private const val SMALL_LINE = 16.5f

        /** Of a line of text, and above and below all of it together, for its size. */
        private const val LINE_HEIGHT = 1.17f
        private const val LINE_PADDING = 0.16f

        /** For the progress along the bottom edge, in the layouts one row high. */
        private const val LINE = 11f

        /** The next songs: the space around their heading, and each with its cover and two lines of text. */
        const val LIST_TOP = 4f
        const val SONG_COVER = 40f
        const val SONG_EDGE = 4f
        private const val SONG_TEXT = 36f

        /** What the list leaves of the cover above the text. */
        private const val CLEAR_COVER = 24f

        /** About the width of a character: of the title at 16sp, and of a time at 12sp. */
        private const val TITLE_CHAR = 8.5f
        private const val TIME_CHAR = 6.5f
    }
}
