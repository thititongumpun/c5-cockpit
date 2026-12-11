package app.ojapp

import app.ojapp.Dock.Act
import app.ojapp.Dock.Event
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DockTest {
    @Test fun refusalShowsAsError() { // car 2026-11-26: the refusal got a green ✓ in the status bar
        assertEquals(Ui.Result.ERROR, Ui.result("ซ่อนแถบล่างไม่ได้: เปิด วงทางลัด ก่อน (ใช้เรียกแถบกลับ)"))
    }
    @Test fun hideNeedsTheBubble() {
        assertEquals(Act.HIDE, Dock.decide(Event.USER_ON, hidden = false, bubbleUp = true))
        assertEquals(Act.REFUSE, Dock.decide(Event.USER_ON, hidden = false, bubbleUp = false))
    }

    @Test fun showIsAlwaysAllowed() {
        assertEquals(Act.SHOW, Dock.decide(Event.USER_OFF, hidden = true, bubbleUp = false))
        assertEquals(Act.SHOW, Dock.decide(Event.USER_OFF, hidden = false, bubbleUp = true))
    }

    @Test fun carOffAndBubbleGoneBringItBack() {
        for (e in listOf(Event.CAR_OFF, Event.BUBBLE_GONE)) {
            assertEquals(Act.SHOW, Dock.decide(e, hidden = true, bubbleUp = true))
            assertEquals(Act.NOTHING, Dock.decide(e, hidden = false, bubbleUp = false))
        }
    }

    @Test fun startKeepsItHiddenOnlyWithTheBubble() {
        assertEquals(Act.HIDE, Dock.decide(Event.START, hidden = true, bubbleUp = true))
        assertEquals(Act.SHOW, Dock.decide(Event.START, hidden = true, bubbleUp = false))
        assertEquals(Act.NOTHING, Dock.decide(Event.START, hidden = false, bubbleUp = true))
    }

    @Test fun neverHiddenWithoutAWayBack() {
        for (e in Event.values()) for (h in listOf(true, false)) assertTrue(Dock.decide(e, h, bubbleUp = false) != Act.HIDE)
    }

    @Test fun hideAllowedWithOwnDock() {
        assertEquals(Act.HIDE, Dock.decide(Event.USER_ON, hidden = false, bubbleUp = false, ownDockUp = true))
        assertEquals(Act.HIDE, Dock.decide(Event.START, hidden = true, bubbleUp = false, ownDockUp = true))
    }

    @Test fun ownDockGoneShows() {
        assertEquals(Act.SHOW, Dock.decide(Event.OWN_DOCK_GONE, hidden = true, bubbleUp = false, ownDockUp = false))
        assertEquals(Act.NOTHING, Dock.decide(Event.OWN_DOCK_GONE, hidden = false, bubbleUp = false, ownDockUp = false))
    }

    @Test fun carOffKeepsHiddenWithOwnDock() {
        assertEquals(Act.NOTHING, Dock.decide(Event.CAR_OFF, hidden = true, bubbleUp = true, ownDockUp = true))
    }

    @Test fun carOffShowsWithoutOwnDock() {
        assertEquals(Act.SHOW, Dock.decide(Event.CAR_OFF, hidden = true, bubbleUp = true, ownDockUp = false))
    }

    @Test fun switcherDropsPlaceholderIcons() {
        assertTrue(Bubble.keepSwitcherIcon(hasLaunchIntent = true, isDefaultIcon = false))
        assertFalse(Bubble.keepSwitcherIcon(hasLaunchIntent = true, isDefaultIcon = true))
        assertFalse(Bubble.keepSwitcherIcon(hasLaunchIntent = false, isDefaultIcon = false))
    }
}
