package com.donnydon.audimax.widget

/** How the player widget is laid out at a size in dp. From two cells wide it has all the main buttons. */
internal enum class PlayerWidgetLayout {
    /** The cover with a play button on it. */
    BUTTON,

    /** One cell wide but tall: the main buttons below each other. */
    TOWER,

    /** Text with the buttons next to it, for low rows. */
    ROW,

    /** Text with the buttons below it: one row high. */
    STACK,

    /** The cover in full view, with the text and buttons at the bottom. */
    CARD;

    companion object {
        fun of(width: Float, height: Float): PlayerWidgetLayout = when {
            width < 132 -> if (height < 170) BUTTON else TOWER
            height >= 130 -> CARD
            height < 88 && width >= 270 -> ROW
            else -> STACK
        }
    }
}

/**
 * What fits on a card of this size, in dp. Large text in Android's settings takes the place of
 * other things, so the buttons always keep theirs.
 */
internal class CardPlan(width: Float, height: Float, fontScale: Float, title: String, hasOthers: Boolean) {
    /** What is left at the top, where only the cover shows. */
    var clear = height - EDGES - BUTTONS - BAR - TITLE_LINE * fontScale
        private set

    val showTimes = fits(SMALL_LINE * fontScale + 2)
    val showDetails = fits(SMALL_LINE * fontScale)
    val showTools = height >= 260 && width >= 200 && fits(TOOLS)
    val showOthers = hasOthers && height >= 300 && fits(OTHERS)

    /** A second line is only asked for when the title needs it, by a careful guess at its width. */
    val titleLines = if (title.length * TITLE_CHAR * fontScale > width - 2 * SIDE && fits(TITLE_LINE * fontScale)) 2 else 1

    private fun fits(needed: Float): Boolean {
        if (clear < needed) return false
        clear -= needed
        return true
    }

    companion object {
        /** Heights of the parts, with the space between them. */
        const val SIDE = 14f
        const val TOP = 8f
        const val BOTTOM = 8f
        const val BUTTONS = 54f
        const val TOOLS = 48f
        const val OTHERS = 68f
        private const val EDGES = TOP + BOTTOM
        private const val BAR = 12f
        private const val TITLE_LINE = 22f
        private const val TITLE_CHAR = 8.5f
        private const val SMALL_LINE = 16.5f
    }
}
