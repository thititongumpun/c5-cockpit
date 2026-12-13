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

    @Test fun badge_knownBrandsUnknownAndBlank() {
        assertEquals("PEA" to 0xff7b2d8e.toInt(), BatteryProvider.badge("PEA Volta"))
        assertEquals("MEA", BatteryProvider.badge("MEA EV").first) // not "EA": the key must start the brand or a word
        assertEquals("EA", BatteryProvider.badge("EA Anywhere").first); assertEquals("EA", BatteryProvider.badge("EA").first)
        assertEquals("PTT", BatteryProvider.badge("EV Station PluZ").first)
        assertEquals("EVolt", BatteryProvider.badge("EVolt").first)
        assertEquals("Somebo" to 0xff455a64.toInt(), BatteryProvider.badge(" Somebody Charging "))
        assertEquals("EV", BatteryProvider.badge("  ").first)
    }

@Test fun evRows_nearestToTheCarFirst_kwWhenKnown() {
        val list = listOf(TripPlan.Dc("a", "EA", 14.0, 100.5, 0), TripPlan.Dc("b", "EleX", 13.76, 100.5, 150), TripPlan.Dc("c", "Sharge", 13.9, 100.5, 60))
        val rows = BatteryProvider.evRows(list, 13.75, 100.5)
        assertEquals(listOf("EleX 150", "Sharge 60", "EA"), rows.map { it[2] })
        assertEquals(listOf(1, 1, 1), rows.map { it[4] })
        assertEquals(13.76, rows[0][0])
        assertEquals(listOf("EA", "EleX 150", "Sharge 60"), BatteryProvider.evRows(list, null, null).map { it[2] }) // no fix: list order
    }
}
