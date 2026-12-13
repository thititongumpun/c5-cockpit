package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryProviderTest {
    @Test fun onlyTheAutomotiveMapsMayRead() {
        assertTrue(BatteryProvider.allowed("app.morphe.android.apps.maps.automotive"))
        assertFalse(BatteryProvider.allowed("app.morphe.android.apps.maps"))
        assertFalse(BatteryProvider.allowed(null))
    }

    @Test fun debugValue_onlyAPercent() {
        assertEquals(80.0, BatteryProvider.parseDebug(" 80 ")!!, 1e-9)
        assertEquals(0.0, BatteryProvider.parseDebug("0")!!, 1e-9)
        assertNull(BatteryProvider.parseDebug(""))
        assertNull(BatteryProvider.parseDebug("abc"))
        assertNull(BatteryProvider.parseDebug("101"))
        assertNull(BatteryProvider.parseDebug("NaN"))
    }
}
