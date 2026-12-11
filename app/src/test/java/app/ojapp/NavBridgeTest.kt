package app.ojapp
import app.ojapp.NavBridge.AutoMapAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
class NavBridgeTest {
    @Test fun resendDue_every12() {
        assertTrue(NavBridge.resendDue(12)); assertTrue(NavBridge.resendDue(24))
        listOf(1, 11, 13).forEach { assertFalse(NavBridge.resendDue(it)) }
    }
    @Test fun resendLogged_firstThenMinute() {
        assertTrue(NavBridge.resendLogged(12)); assertTrue(NavBridge.resendLogged(252))
        assertFalse(NavBridge.resendLogged(24)); assertFalse(NavBridge.resendLogged(240))
        assertEquals(20, (1..240).count { NavBridge.resendDue(it) })
        assertEquals(1, (1..240).count { NavBridge.resendDue(it) && NavBridge.resendLogged(it) })
    }
    @Test fun autoMapAction_openAndGuards() {
        // Normal open -> START
        assertEquals(AutoMapAction.START, NavBridge.autoMapAction(sessionOpen = true, prefOn = true, foreign = false, hasLocation = true, autoMap = false, sent207 = false, hasOverlay = true))
        // Pref OFF, foreign active, no location, no overlay, or already auto-started -> NONE
        assertEquals(AutoMapAction.NONE, NavBridge.autoMapAction(sessionOpen = true, prefOn = false, foreign = false, hasLocation = true, autoMap = false, sent207 = false))
        assertEquals(AutoMapAction.NONE, NavBridge.autoMapAction(sessionOpen = true, prefOn = true, foreign = true, hasLocation = true, autoMap = false, sent207 = false))
        assertEquals(AutoMapAction.NONE, NavBridge.autoMapAction(sessionOpen = true, prefOn = true, foreign = false, hasLocation = false, autoMap = false, sent207 = false))
        assertEquals(AutoMapAction.NONE, NavBridge.autoMapAction(sessionOpen = true, prefOn = true, foreign = false, hasLocation = true, autoMap = false, sent207 = false, hasOverlay = false))
        assertEquals(AutoMapAction.NONE, NavBridge.autoMapAction(sessionOpen = true, prefOn = true, foreign = false, hasLocation = true, autoMap = true, sent207 = true))
    }
    @Test fun autoMapAction_closeAndTakeover() {
        // Normal teardown after 207 -> STOP_CLOSE (send 205 + stop service)
        assertEquals(AutoMapAction.STOP_CLOSE, NavBridge.autoMapAction(sessionOpen = false, prefOn = true, foreign = false, hasLocation = true, autoMap = true, sent207 = true))
        // Teardown before 207 fired -> STOP_SILENT (cancel pending, no 205)
        assertEquals(AutoMapAction.STOP_SILENT, NavBridge.autoMapAction(sessionOpen = false, prefOn = true, foreign = false, hasLocation = true, autoMap = true, sent207 = false))
        // Teardown while TurboDog guides -> STOP_SILENT (never send 205 into TurboDog)
        assertEquals(AutoMapAction.STOP_SILENT, NavBridge.autoMapAction(sessionOpen = false, prefOn = true, foreign = true, hasLocation = true, autoMap = true, sent207 = true))
        // TurboDog takes over mid-session -> STOP_SILENT (hide our overlay, never send 205)
        assertEquals(AutoMapAction.STOP_SILENT, NavBridge.autoMapAction(sessionOpen = true, prefOn = true, foreign = true, hasLocation = true, autoMap = true, sent207 = true))
        // Pref toggled OFF mid-session -> STOP_CLOSE if 207 sent, STOP_SILENT if not
        assertEquals(AutoMapAction.STOP_CLOSE, NavBridge.autoMapAction(sessionOpen = true, prefOn = false, foreign = false, hasLocation = true, autoMap = true, sent207 = true))
        assertEquals(AutoMapAction.STOP_SILENT, NavBridge.autoMapAction(sessionOpen = true, prefOn = false, foreign = false, hasLocation = true, autoMap = true, sent207 = false))
        // Teardown when we did NOT auto-start  -> NONE
    }
    @Test fun autoMapAction_alwaysOn() {
        fun a(open: Boolean, always: Boolean, autoMap: Boolean, prefOn: Boolean = true, foreign: Boolean = false, hasLocation: Boolean = true,
              sent207: Boolean = true, overlay: Boolean = true) =
            NavBridge.autoMapAction(open, prefOn, foreign, hasLocation, autoMap, sent207, overlay, always)
        // no nav: starts only with the switch on
        assertEquals(AutoMapAction.START, a(open = false, always = true, autoMap = false, sent207 = false))
        assertEquals(AutoMapAction.NONE, a(open = false, always = false, autoMap = false, sent207 = false))
        // nav starts on the running map: no restart; nav ends with the switch on: map and box stay
        assertEquals(AutoMapAction.NONE, a(open = true, always = true, autoMap = true))
        assertEquals(AutoMapAction.NONE, a(open = false, always = true, autoMap = true))
        // switch off with no nav: stop and close the box; with nav: keep running
        assertEquals(AutoMapAction.STOP_CLOSE, a(open = false, always = false, autoMap = true))
        assertEquals(AutoMapAction.NONE, a(open = true, always = false, autoMap = true))
        // guards still win over the switch
        assertEquals(AutoMapAction.NONE, a(open = false, always = true, autoMap = false, foreign = true))
        assertEquals(AutoMapAction.STOP_SILENT, a(open = false, always = true, autoMap = true, foreign = true))
        assertEquals(AutoMapAction.NONE, a(open = false, always = true, autoMap = false, hasLocation = false))
        assertEquals(AutoMapAction.NONE, a(open = false, always = true, autoMap = false, overlay = false))
        assertEquals(AutoMapAction.STOP_CLOSE, a(open = false, always = true, autoMap = true, prefOn = false)) // main gauge-map switch off wins
    }
    @Test fun isAlwaysOn_combinesGaugeAlwaysAndEvStations() {
        assertFalse(NavBridge.isAlwaysOn(gaugeMapAlways = false, evStations = false))
        assertTrue(NavBridge.isAlwaysOn(gaugeMapAlways = true, evStations = false))
        assertTrue(NavBridge.isAlwaysOn(gaugeMapAlways = false, evStations = true))
        assertTrue(NavBridge.isAlwaysOn(gaugeMapAlways = true, evStations = true))
    }
    @Test fun gaugeBox_openAndCloseGuards() {
        assertTrue(GaugeBox.shouldOpen(sent207 = false, pending = false, foreign = false))
        assertFalse(GaugeBox.shouldOpen(sent207 = true, pending = false, foreign = false))
        assertFalse(GaugeBox.shouldOpen(sent207 = false, pending = true, foreign = false))
        assertFalse(GaugeBox.shouldOpen(sent207 = false, pending = false, foreign = true))
        assertTrue(GaugeBox.shouldClose(sent207 = true, foreign = false))
        assertFalse(GaugeBox.shouldClose(sent207 = false, foreign = false))
        assertFalse(GaugeBox.shouldClose(sent207 = true, foreign = true))
    }
}
