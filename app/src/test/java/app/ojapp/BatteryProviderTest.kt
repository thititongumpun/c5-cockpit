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

    @Test fun socRow_unknownExtrasAreEmptyAndNeverDropTheSoc() {
        assertEquals(listOf("soc", "elapsed", "outside_c", "km_per_pct"), BatteryProvider.SOC_COLUMNS.toList())
        val now = 100_000L
        assertEquals(listOf<Any?>(80.0, 99_000L, 31.5, TripStore.PACK_KWH / 15.0), BatteryProvider.socRow(80.0 to 99_000L, 31.5 to 98_000L, 15.0 to 1.0, now).toList())
        assertEquals(listOf<Any?>(80.0, 99_000L, null, null), BatteryProvider.socRow(80.0 to 99_000L, null, null, now).toList())
        assertEquals(31.5, BatteryProvider.socRow(80.0 to 99_000L, 31.5 to 70_000L, null, now)[2]) // 30 s old
        assertNull(BatteryProvider.socRow(80.0 to 99_000L, 31.5 to 69_999L, null, now)[2]) // older: the car stopped answering
    }

    @Test fun speedRow_emptyWithoutATripReading() {
        assertEquals(listOf<Any?>(87.0), BatteryProvider.speedRow(87.0).toList())
        assertEquals(listOf<Any?>(null), BatteryProvider.speedRow(null).toList())
    }

    @Test fun evRows_freeChargersOnTheLabel() {
        fun st(id: String, brand: String, kw: Double, avail: String?) = EvStation(id, id, brand, "", 13.76, 100.5, 0.0, kw, true, emptyList(), avail)
        val list = listOf(st("a", "PTT", 120.0, "x"), st("b", "EA", 0.0, "y"), st("c", "EleX", 150.0, null), st("d", "OneCharge", 1000.0, "z"))
        val free = mapOf("x" to EvStations.MapFree(2, 4, 1_000L), "y" to EvStations.MapFree(0, 0, 1_000L), "z" to EvStations.MapFree(10, 12, 1_000L))
        // "y" gave no figure; "z" would pass the 16 letters Maps draws, so its badge stays as it was
        assertEquals(listOf("PTT 120 2/4", "EA", "EleX 150", "One 1000 10/12"), BatteryProvider.evRows(list, null, null, free, 1_000L).map { it[2] })
        assertEquals("PTT 120", BatteryProvider.evRows(list, null, null, free, 1_000L + EvStations.MAP_FREE_KEEP_MS + 1)[0][2]) // too old to show
        val long = listOf(st("e", "Somebody", 1000.0, "z"))
        assertEquals("Somebo 1000", BatteryProvider.evRows(long, null, null, free, 1_000L)[0][2])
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
        fun st(name: String, brand: String, lat: Double, kw: Double, dc: Boolean = true) =
            EvStation(name, name, brand, "", lat, 100.5, 0.0, kw, dc, emptyList())
        val list = listOf(st("a", "EA", 14.0, 0.0), st("b", "EleX", 13.76, 150.0), st("c", "Sharge", 13.9, 60.4, dc = false), st("PTT Lotus", "", 13.95, 120.0))
        val rows = BatteryProvider.evRows(list, 13.75, 100.5)
        assertEquals(listOf("EleX 150", "Sharge 60", "PTT 120", "EA"), rows.map { it[2] })
        assertEquals(listOf(1, 0, 1, 1), rows.map { it[4] })
        assertEquals(13.76, rows[0][0])
        assertEquals(listOf("EA", "EleX 150", "Sharge 60", "PTT 120"), BatteryProvider.evRows(list, null, null).map { it[2] }) // no fix: list order
    }
}
