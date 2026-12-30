package com.donnydon.audimax

import com.donnydon.audimax.widget.PlayerWidgetLayout
import com.donnydon.audimax.widget.PlayerWidgetLayout.BUTTON
import com.donnydon.audimax.widget.PlayerWidgetLayout.CARD
import com.donnydon.audimax.widget.PlayerWidgetLayout.ROW
import com.donnydon.audimax.widget.PlayerWidgetLayout.STACK
import com.donnydon.audimax.widget.PlayerWidgetLayout.TOWER
import com.donnydon.audimax.widget.PlayerWidgetPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerWidgetLayoutTest {
    @Test fun oneCellWideHasNoRoomForText() {
        assertEquals(BUTTON, PlayerWidgetLayout.of(57f, 50f))
        assertEquals(BUTTON, PlayerWidgetLayout.of(80f, 109f))
        assertEquals(TOWER, PlayerWidgetLayout.of(80f, 234f))
        assertTrue("the cover keeps a good part", plan(80f, 234f).pictureHeight > 80)
    }

    @Test fun oneRowPutsTheButtonsNextToTheText() {
        assertEquals(STACK, PlayerWidgetLayout.of(173f, 109f))
        assertEquals(STACK, PlayerWidgetLayout.of(173f, 60f))
        // The last is one row on a Pixel 9a.
        for ((w, h) in listOf(267f to 109f, 360f to 109f, 374f to 96f)) {
            val plan = plan(w, h)
            assertEquals(ROW, plan.layout)
            assertTrue(plan.chaptersBelow && plan.showDetails)
            assertTrue("the text has about half", plan.pictureWidth > w * 0.42)
        }
        // Too low for two rows of buttons: small phones and landscape.
        val low = plan(360f, 60f)
        assertTrue(low.layout == ROW && !low.chaptersBelow && !low.chaptersBeside)
        assertTrue(plan(640f, 60f).chaptersBeside)
    }

    @Test fun twoRowsShowTheCover() {
        val plan = plan(360f, 234f)
        assertEquals(CARD, plan.layout)
        assertTrue(plan.chaptersBelow && plan.showTimes && plan.showDetails)
        assertFalse(plan.showTools || plan.showOthers)
        assertTrue("half of it is cover", plan.pictureHeight > 115)
        assertEquals(1, plan.titleLines)
        assertEquals(2, plan(360f, 234f, title = LONG).titleLines)
        assertTrue(plan(173f, 234f).chaptersBelow)
        assertTrue("no height for a second row of buttons", plan(360f, 135f).chaptersBeside)
    }

    @Test fun threeRowsAddTheExtras() {
        val plan = plan(360f, 359f)
        assertTrue(plan.showTools && plan.showOthers && plan.chaptersBelow)
        assertTrue(plan.textTop > 60)
        assertFalse(plan(360f, 359f, hasOthers = false).showOthers)
    }

    @Test fun booksWithoutChaptersHaveNoChapterButtons() {
        for (h in listOf(96f, 135f, 234f, 359f)) {
            val plan = plan(374f, h, hasChapters = false)
            assertFalse(plan.chaptersBelow || plan.chaptersBeside)
        }
    }

    @Test fun everythingFitsAtAnySizeAndTextSize() {
        for (w in 57..700 step 9) for (h in 50..700 step 7) for (scale in listOf(0.85f, 1f, 1.3f, 2f)) {
            val at = "${w}x$h at $scale"
            val plan = plan(w.toFloat(), h.toFloat(), scale, LONG)
            if (plan.layout == BUTTON) continue
            assertTrue("$at: buttons ${plan.button}", plan.button >= 24)
            assertTrue("$at: too wide", if (plan.layout == TOWER) plan.button <= w else plan.blockWidth <= w - 16)
            assertTrue("$at: picture", plan.pictureWidth > 0 && plan.pictureHeight > 0)
            if (plan.layout == CARD) assertTrue("$at: text", plan.textTop >= 0)
        }
    }

    private fun plan(
        width: Float, height: Float, fontScale: Float = 1f, title: String = "Emma", hasChapters: Boolean = true, hasOthers: Boolean = true,
    ) = PlayerWidgetPlan(width, height, fontScale, title, hasChapters, hasOthers)

    private companion object {
        const val LONG = "The Strange Case of Dr Jekyll and Mr Hyde, and Other Stories"
    }
}
