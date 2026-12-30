package com.donnydon.audimax

import com.donnydon.audimax.widget.CardPlan
import com.donnydon.audimax.widget.PlayerWidgetLayout
import com.donnydon.audimax.widget.PlayerWidgetLayout.BUTTON
import com.donnydon.audimax.widget.PlayerWidgetLayout.CARD
import com.donnydon.audimax.widget.PlayerWidgetLayout.ROW
import com.donnydon.audimax.widget.PlayerWidgetLayout.STACK
import com.donnydon.audimax.widget.PlayerWidgetLayout.TOWER
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerWidgetLayoutTest {
    @Test fun oneCellWideHasNoRoomForText() {
        assertEquals(BUTTON, PlayerWidgetLayout.of(57f, 50f))
        assertEquals(BUTTON, PlayerWidgetLayout.of(80f, 109f))
        assertEquals(TOWER, PlayerWidgetLayout.of(80f, 234f))
    }

    @Test fun oneRowPutsTheButtonsWhereThereIsRoom() {
        for (width in listOf(173f, 267f, 360f)) assertEquals(STACK, PlayerWidgetLayout.of(width, 109f))
        // Low rows, on small phones and in landscape.
        assertEquals(STACK, PlayerWidgetLayout.of(173f, 60f))
        assertEquals(ROW, PlayerWidgetLayout.of(360f, 60f))
    }

    @Test fun twoRowsShowTheCover() {
        assertEquals(CARD, PlayerWidgetLayout.of(173f, 234f))
        assertEquals(CARD, PlayerWidgetLayout.of(360f, 234f))
        val plan = CardPlan(360f, 234f, 1f, "Emma", hasOthers = true)
        assertTrue(plan.showTimes && plan.showDetails)
        assertFalse(plan.showTools || plan.showOthers)
        assertTrue("a good part of the cover is clear", plan.clear > 80)
        assertEquals(1, plan.titleLines)
        assertEquals(2, CardPlan(360f, 234f, 1f, LONG, hasOthers = true).titleLines)
    }

    @Test fun threeRowsAddTheExtras() {
        val plan = CardPlan(360f, 359f, 1f, "Emma", hasOthers = true)
        assertTrue(plan.showTools && plan.showOthers)
        assertTrue(plan.clear > 80)
        assertFalse(CardPlan(360f, 359f, 1f, "Emma", hasOthers = false).showOthers)
    }

    @Test fun largeTextNeverPushesOutTheButtons() {
        for (height in 130..500 step 10) for (scale in listOf(0.85f, 1f, 1.3f, 2f)) {
            assertTrue("$height at $scale", CardPlan(360f, height.toFloat(), scale, LONG, hasOthers = true).clear >= 0)
        }
    }

    private companion object {
        const val LONG = "The Strange Case of Dr Jekyll and Mr Hyde, and Other Stories"
    }
}
