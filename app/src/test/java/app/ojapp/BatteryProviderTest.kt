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

    private fun st(brand: String, km: Double, kw: Double, dc: Boolean) =
        EvStation("id$km", brand, brand, "", 13.75, 100.5, km, kw, dc, emptyList())

    @Test fun badge_knownBrandsUnknownAndBlank() {
        assertEquals("PEA" to 0xff7b2d8e.toInt(), BatteryProvider.badge("PEA Volta"))
        assertEquals("MEA", BatteryProvider.badge("MEA EV").first) // not "EA": the key must start the brand or a word
        assertEquals("EA", BatteryProvider.badge("EA Anywhere").first)
        assertEquals("PTT", BatteryProvider.badge("EV Station PluZ").first)
        assertEquals("EVolt", BatteryProvider.badge("EVolt").first)
        assertEquals("Somebo" to 0xff455a64.toInt(), BatteryProvider.badge(" Somebody Charging "))
        assertEquals("EV", BatteryProvider.badge("  ").first)
    }

    @Test fun evRows_nearestFirst_kwOnlyOnDc() {
        val rows = BatteryProvider.evRows(listOf(st("EA Anywhere", 2.0, 22.0, false), st("EleXA", 0.5, 149.6, true), st("MEA EV", 1.0, 0.0, true)))
        assertEquals(listOf("EleX 150", "MEA", "EA"), rows.map { it[2] })
        assertEquals(listOf(1, 1, 0), rows.map { it[4] })
        assertEquals(13.75, rows[0][0])
    }
}
