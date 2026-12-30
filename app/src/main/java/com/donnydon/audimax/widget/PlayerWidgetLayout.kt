package com.donnydon.audimax.widget

/** How the player widget is laid out at a size in dp. From two cells wide it has all the main buttons. */
internal enum class PlayerWidgetLayout {
    /** The cover with a play button on it. */
    BUTTON,

    /** One cell wide but tall: the cover with the main buttons below each other under it. */
    TOWER,

    /** Text with the buttons next to it: one row high. */
    ROW,

    /** Text with the buttons below it: one row high and too narrow for [ROW]. */
    STACK,

    /** The cover with the text on it, and the buttons and everything else below. */
    CARD;

    companion object {
        fun of(width: Float, height: Float): PlayerWidgetLayout = when {
            width < 132 -> if (height < 170) BUTTON else TOWER
            height >= 130 -> CARD
            width >= 230 -> ROW
            else -> STACK
        }
    }
}

/**
 * What goes where at a size in dp. The cover is only shown behind the text, in the top left corner;
 * the buttons are on a panel in its main colour. Large text in Android's settings takes the place
 * of other things, so the buttons always keep theirs.
 */
internal class PlayerWidgetPlan(
    width: Float,
    height: Float,
    fontScale: Float,
    title: String,
    hasChapters: Boolean,
    hasOthers: Boolean,
) {
    val layout = PlayerWidgetLayout.of(width, height)

    /** The part with the cover. */
    val pictureWidth: Float
    val pictureHeight: Float

    /** Where the text starts on a card's picture. */
    var textTop = 0f
        private set

    /** The previous and next chapter buttons are under the skip buttons, or at the ends of the row. */
    var chaptersBelow = false
        private set
    var chaptersBeside = false
        private set

    /** The skip and chapter buttons, the play button, and the space between them. */
    val button: Float
    val play: Float
    val gap: Float

    /** In sp. */
    var titleSize = 14
        private set
    var titleLines = 1
        private set
    var showDetails = false
        private set
    var showAuthor = false
        private set
    var showTimes = false
        private set
    var showTools = false
        private set
    var showOthers = false
        private set

    init {
        val smallLine = SMALL_LINE * fontScale
        when (layout) {
            PlayerWidgetLayout.BUTTON -> {
                pictureWidth = width
                pictureHeight = height
                button = 0f
                play = 44f
                gap = 0f
            }

            PlayerWidgetLayout.TOWER -> {
                button = ((height - 52) / 3).coerceIn(38f, 48f)
                play = button
                gap = 0f
                pictureWidth = width
                pictureHeight = height - 3 * button - 6
            }

            PlayerWidgetLayout.ROW -> {
                val free = height - LINE - 3
                chaptersBelow = hasChapters && free >= 2 * 32
                chaptersBeside = hasChapters && !chaptersBelow && width >= 400
                val space = if (chaptersBeside) 214f else width * 0.5f
                play = minOf(if (width >= 300) 50f else 46f, free)
                button = minOf(if (chaptersBelow) free / 2 else free, (space - play) / besidePlay, 44f)
                gap = gapIn(space, 5f)
                pictureWidth = width - blockWidth - 2 * PANEL_SIDE
                pictureHeight = height
                val lines = ((height - LINE - 4 - smallLine) / (ROW_TITLE_LINE * fontScale)).toInt()
                titleLines = lines.coerceIn(1, if (width >= 300) 2 else 3)
                if (width < 300) titleSize = 13
                showDetails = lines >= 1
            }

            PlayerWidgetLayout.STACK -> {
                // The buttons get what the text leaves; the second line is only there if they keep a good size.
                val free = height - LINE - 8 - ROW_TITLE_LINE * fontScale
                showDetails = free - smallLine >= 40
                play = (if (showDetails) free - smallLine else free).coerceIn(26f, 46f)
                button = minOf(play, (width - 2 * SIDE - play) / 2)
                gap = gapIn(width - 2 * SIDE, 10f)
                pictureWidth = width
                pictureHeight = height - play - LINE - 2
                // In landscape there may not be a full line left for large text.
                titleSize = minOf(titleSize, ((pictureHeight - 1) / (1.35f * fontScale)).toInt())
            }

            PlayerWidgetLayout.CARD -> {
                titleSize = 16
                val space = width - 2 * SIDE
                var panel = BAR + ONE_LINE + BOTTOM
                var clear = height - panel - TEXT_EDGES - TITLE_LINE * fontScale
                fun fits(needed: Float, spare: Float = 0f): Boolean {
                    if (clear < needed + spare) return false
                    clear -= needed
                    return true
                }
                showDetails = fits(smallLine)
                chaptersBelow = hasChapters && fits(TWO_LINES - ONE_LINE)
                chaptersBeside = hasChapters && !chaptersBelow && width >= 230
                play = if (chaptersBelow) 54f else ONE_LINE
                button = minOf(if (chaptersBelow) TWO_LINES / 2 else ONE_LINE, (space - play) / besidePlay)
                gap = gapIn(space, 10f)
                showTimes = (space - blockWidth) / 2 >= 46 * fontScale
                if (chaptersBelow) panel += TWO_LINES - ONE_LINE
                showTools = height >= 260 && width >= 200 && fits(TOOLS)
                if (showTools) panel += TOOLS
                showOthers = hasOthers && height >= 300 && fits(OTHERS)
                if (showOthers) panel += OTHERS
                // A second line is only asked for when the title needs it, by a careful guess at its width.
                if (title.length * TITLE_CHAR * fontScale > space && fits(TITLE_LINE * fontScale)) titleLines = 2
                showAuthor = fits(smallLine, spare = 40f)
                pictureWidth = width
                pictureHeight = height - panel
                textTop = clear + TEXT_EDGES - TEXT_BOTTOM
            }
        }
    }

    private val besidePlay get() = if (chaptersBeside) 4 else 2

    /** All the buttons together. */
    val blockWidth get() = play + besidePlay * (button + gap)

    private fun gapIn(space: Float, most: Float) = ((space - play - besidePlay * button) / besidePlay).coerceIn(0f, most)

    companion object {
        /** Heights of the parts, with the space between them. */
        const val SIDE = 14f
        const val PANEL_SIDE = 8f
        const val BOTTOM = 8f
        const val BAR = 16f
        private const val ONE_LINE = 46f
        private const val TWO_LINES = 84f
        const val TOOLS = 48f
        const val OTHERS = 68f

        /** For the progress along the bottom edge, in the layouts one row high. */
        const val LINE = 11f
        const val TEXT_BOTTOM = 5f
        private const val TEXT_EDGES = 9f + TEXT_BOTTOM
        private const val TITLE_LINE = 22f
        private const val ROW_TITLE_LINE = 19f
        private const val TITLE_CHAR = 8.5f
        private const val SMALL_LINE = 16.5f
    }
}
