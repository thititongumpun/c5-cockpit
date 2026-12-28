package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StatusPillsArrivalTest {
    private val s = NavState.Snap("auto", "200 ม.", sub = "36 นาที · 14 กม. · จะมาถึง 17:01 น.")

    @Test fun distanceOnly() {
        assertEquals("14 กม.", StatusPills.distanceText(s))
        assertEquals("950 ม.", StatusPills.distanceText(s.copy(sub = "5 นาที · 950 ม.")))
    }

    @Test fun noKey() = assertNull(StatusPills.distanceText(s.copy(key = null)))
    @Test fun invalidSub() {
        assertNull(StatusPills.distanceText(s.copy(sub = "36 นาที")))
        assertNull(StatusPills.distanceText(s.copy(sub = "abc · xyz")))
    }
    @Test fun reroute() = assertNull(StatusPills.distanceText(s.copy(title = TurnText.REROUTING)))
    @Test fun idle() = assertNull(StatusPills.distanceText(NavState.Snap("auto", "อยู่ในโหมดขับรถของ Google Maps")))
}
