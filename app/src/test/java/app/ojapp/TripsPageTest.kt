package app.ojapp

import org.junit.Assert.*
import org.junit.Test

/** The ทริป tab shows trips and charges as two separate lists; each clears only its own store. */
class TripsPageTest {
    @Test fun clearOnlyTouchesItsOwnList() {
        assertNull("no trips: nothing to clear, charges are not offered", tripsClearAsk(TripsPage.TRIPS, trips = 0, charges = 5))
        assertNull("no charges: nothing to clear, trips are not offered", tripsClearAsk(TripsPage.CHARGES, trips = 4, charges = 0))
        val t = tripsClearAsk(TripsPage.TRIPS, trips = 3, charges = 5)!!
        assertTrue(t.body, "3 ทริป" in t.body && "ชาร์จยังอยู่" in t.body)
        assertFalse(t.body, "5" in t.body)
        val c = tripsClearAsk(TripsPage.CHARGES, trips = 3, charges = 2)!!
        assertTrue(c.body, "2 ครั้ง" in c.body && "ทริปยังอยู่" in c.body)
        assertNotEquals(t.ok, c.ok)
    }

    @Test fun chargeTotalsCountFromTheirStart() {
        val list = listOf(Charge(1_000, 2_000, 20.0, 80.0, 36.5), Charge(500, 900, 50.0, 60.0, 6.1), Charge(3_000, 4_000, 70.0, 75.0, 3.0))
        assertEquals("เดือนนี้  2 ครั้ง  ~39.5 kWh", chargeTotalText("เดือนนี้", list, sinceMs = 1_000))
        assertEquals("วันนี้  0 ครั้ง  ~0.0 kWh", chargeTotalText("วันนี้", list, sinceMs = 5_000))
    }

    @Test fun pageLabelsCarryTheirCount() {
        assertEquals("ทริป  12", TripsPage.TRIPS.tabText(12))
        assertEquals("ชาร์จ  0", TripsPage.CHARGES.tabText(0))
    }
}
