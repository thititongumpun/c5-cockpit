package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Test

class StatusPillsArrivalTest {
    @Test fun both() = assertEquals("14 กม. · 17:01 · ~62%", StatusPills.arrivalText("14 กม. · 17:01", 62))
    @Test fun tripOnly() = assertEquals("14 กม. · 17:01", StatusPills.arrivalText("14 กม. · 17:01", null))
    @Test fun pctOnly() = assertEquals("ถึง ~62%", StatusPills.arrivalText(null, 62))
    @Test fun none() = assertEquals(null, StatusPills.arrivalText(null, null))
    @Test fun cannotReach() = assertEquals("14 กม. · 17:01 · ไปไม่ถึง", StatusPills.arrivalText("14 กม. · 17:01", -1))
    @Test fun colours() {
        val red = StatusPills.arrivalColor(-1)
        assertEquals(red, StatusPills.arrivalColor(0)); assertEquals(red, StatusPills.arrivalColor(14))
        val amber = StatusPills.arrivalColor(15)
        assertEquals(amber, StatusPills.arrivalColor(29)); assertEquals(false, red == amber)
        val green = StatusPills.arrivalColor(30)
        assertEquals(false, green == amber); assertEquals(false, green == red)
    }
}
