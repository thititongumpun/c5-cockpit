package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DmsAutoTest {
    private fun l(s: String) = "I/VehiclePlatform|RemoteHAL|Spi2Ethenet(  499): 0044224305 | $s "
    @Test fun parsesDmsFrames() {
        assertEquals("Read" to "on", DmsAuto.frame(l("Read: 03 73 53 05 00 0A C3 01 01")))
        assertEquals("Read" to "off", DmsAuto.frame(l("Read: 03 73 53 05 00 0A C3 01 02")))
        assertEquals("Read" to "car off", DmsAuto.frame(l("Read: 03 73 53 05 00 0A C3 01 00")))
        assertEquals("Write" to "off", DmsAuto.frame(l("Write: 05 75 23 05 00 0A C3 01 02")))
    }
    @Test fun namesCarInfoValues() {
        assertEquals("on", DmsAuto.stateName(1))
        assertEquals("off", DmsAuto.stateName(2))
        assertEquals("car off", DmsAuto.stateName(0))
        assertEquals("unknown 7", DmsAuto.stateName(7))
    }
    @Test fun badgeColours() {
        assertEquals(0xFFFFC400.toInt(), StatusPills.colorFor("on"))
        assertEquals(0xFF3DDC84.toInt(), StatusPills.colorFor("off"))
        assertEquals(StatusPills.colorFor("?"), StatusPills.colorFor("car"))
    }
    @Test fun ignoresOtherSignals() {
        assertNull(DmsAuto.frame(l("Read: 03 73 53 05 00 0A C4 01 01")))
        assertNull(DmsAuto.frame(l("Read: 03 73 53 05 00 0A C3 01 05")))
        assertNull(DmsAuto.frame("I/SceneEngineManager(1): power mode change :2"))
    }
    @Test fun sendsOffOnlyWhenStillOnAndAllowed() {
        assertEquals(true, DmsAuto.shouldSend(dms = 1, power = 2, auto = true, driverOn = false, sends = 0))
        assertEquals(false, DmsAuto.shouldSend(2, 2, true, false, 0)) // already off
        assertEquals(false, DmsAuto.shouldSend(0, 2, true, false, 0)) // car off reported
        assertEquals(false, DmsAuto.shouldSend(1, 0, true, false, 0)) // not READY (2026-11-28 14:16 on while off)
        assertEquals(false, DmsAuto.shouldSend(1, null, true, false, 0)) // power unknown
        assertEquals(false, DmsAuto.shouldSend(1, 2, false, false, 0)) // auto-off switch off
        assertEquals(false, DmsAuto.shouldSend(1, 2, true, true, 0)) // driver switched it on
        assertEquals(true, DmsAuto.shouldSend(1, 2, true, false, 3))
        assertEquals(false, DmsAuto.shouldSend(1, 2, true, false, 4)) // cap
    }

    @Test fun onlyOnOrOffProvesDms() {
        assertEquals(true, DmsAuto.provesDms(1))
        assertEquals(true, DmsAuto.provesDms(2))
        for (v in listOf(0, 7, null)) assertEquals(false, DmsAuto.provesDms(v)) // car off / unknown / error
    }

    @Test fun pickerHidesDmsOffUntilSeen() {
        val all = GestureActions.Action.entries.toList()
        assertEquals(all - GestureActions.Action.DMS_OFF, GestureActions.pickable(all, dmsSeen = false))
        assertEquals(all, GestureActions.pickable(all, dmsSeen = true))
    }
}
