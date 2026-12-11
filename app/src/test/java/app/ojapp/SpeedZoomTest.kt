package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpeedZoomTest {
    @Test fun decodesBigEndianCanSpeed() {
        assertEquals(0, MapSpikeService.decodeCanSpeedKmh(intArrayOf(0, 0)))
        assertEquals(55, MapSpikeService.decodeCanSpeedKmh(intArrayOf(0, 55)))
        assertEquals(300, MapSpikeService.decodeCanSpeedKmh(intArrayOf(1, 44)))
        assertEquals(400, MapSpikeService.decodeCanSpeedKmh(intArrayOf(1, 144)))
    }

    @Test fun rejectsInvalidCanSpeed() {
        assertNull(MapSpikeService.decodeCanSpeedKmh(intArrayOf()))
        assertNull(MapSpikeService.decodeCanSpeedKmh(intArrayOf(50)))
        assertNull(MapSpikeService.decodeCanSpeedKmh(intArrayOf(0xFF, 0xFF)))
        assertNull(MapSpikeService.decodeCanSpeedKmh(intArrayOf(1, 145))) // 401 > 400
    }

    @Test fun canHysteresisWhenFresh() {
        val now = 10_000L
        assertEquals(MapSpikeService.SpeedZoom(18.0, "can"), MapSpikeService.chooseZoom(19.0, 51, 9_500L, now, 0f))
        assertEquals(MapSpikeService.SpeedZoom(19.0, "can"), MapSpikeService.chooseZoom(18.0, 29, 9_500L, now, 25f))
        // Deadband 30..50 km/h keeps current zoom
        assertEquals(MapSpikeService.SpeedZoom(19.0, "can"), MapSpikeService.chooseZoom(19.0, 30, 9_500L, now, 0f))
        assertEquals(MapSpikeService.SpeedZoom(19.0, "can"), MapSpikeService.chooseZoom(19.0, 50, 9_500L, now, 0f))
        assertEquals(MapSpikeService.SpeedZoom(18.0, "can"), MapSpikeService.chooseZoom(18.0, 40, 9_500L, now, 0f))
    }

    @Test fun fallsBackToGpsWhenStaleOrMissing() {
        // Stale (>= 3000 ms old) -> GPS
        assertEquals(MapSpikeService.SpeedZoom(18.0, "gps"), MapSpikeService.chooseZoom(19.0, 10, 7_000L, 10_000L, 15f)) // 54 km/h
        assertEquals(MapSpikeService.SpeedZoom(19.0, "gps"), MapSpikeService.chooseZoom(18.0, 80, 5_000L, 10_000L, 5f))  // 18 km/h
        // Missing CAN -> GPS hysteresis
        assertEquals(MapSpikeService.SpeedZoom(18.0, "gps"), MapSpikeService.chooseZoom(18.0, null, 0L, 10_000L, 11f)) // 39.6 km/h
        assertEquals(MapSpikeService.SpeedZoom(19.0, "gps"), MapSpikeService.chooseZoom(19.0, null, 0L, 10_000L, 11f))
    }

    @Test fun smoothSpeedUsesFreshCanElseGpsOrNaN() {
        val now = 10_000L
        assertEquals(36f / 3.6f, MapSpikeService.smoothSpeedMs(36, 9_500L, now, true, 2f), 1e-4f)
        assertEquals(0f, MapSpikeService.smoothSpeedMs(0, 9_500L, now, true, 5f), 1e-4f)
        assertEquals(2.5f, MapSpikeService.smoothSpeedMs(36, 7_000L, now, true, 2.5f), 1e-4f)
        assertEquals(2.5f, MapSpikeService.smoothSpeedMs(null, 0L, now, true, 2.5f), 1e-4f)
        assertEquals(true, MapSpikeService.smoothSpeedMs(null, 0L, now, false, 2.5f).isNaN())
    }

    @Test fun gpsCourse_onlyWhileReallyMoving() {
        assertNull(MapSpikeService.gpsCourse(1.5f, null, 90f, 10f, 80f))            // nearly stopped
        assertNull(MapSpikeService.gpsCourse(3f, 0, 90f, 10f, 80f))                 // GPS speed spike, CAN says standing
        assertEquals(90f, MapSpikeService.gpsCourse(3f, 12, 90f, 10f, 80f))
        assertEquals(90f, MapSpikeService.gpsCourse(3f, null, 90f, null, null))
        assertEquals(80f, MapSpikeService.gpsCourse(3f, null, null, 3.1f, 80f))     // no heading: from the last kept fix
        assertEquals(80f, MapSpikeService.gpsCourse(3f, null, 0f, 3.1f, 80f))       // exactly 0 = not reported
        assertNull(MapSpikeService.gpsCourse(3f, null, null, 3f, 80f))              // not moved far enough
    }

    @Test fun approachZoomShowsTheJunction() { // plan 062
        assertEquals(18.0 to true, MapSpikeService.approachZoom(19.0, 250f, false))
        assertEquals(19.0 to false, MapSpikeService.approachZoom(19.0, 320f, false))
        assertEquals(18.0 to true, MapSpikeService.approachZoom(19.0, 320f, true))
        assertEquals(19.0 to false, MapSpikeService.approachZoom(19.0, 400f, true))
        assertEquals(19.0 to false, MapSpikeService.approachZoom(19.0, -1f, true))
        assertEquals(18.0 to true, MapSpikeService.approachZoom(18.0, 100f, false))
        assertEquals(18.0 to true, MapSpikeService.approachZoom(19.0, 10f, true))
    }
    @Test fun rangeWidensTheSpeedZoom() {
        assertEquals(19.0 to false, MapSpikeService.shownZoom(19.0, 0, -1f, false))
        assertEquals(18.0 to false, MapSpikeService.shownZoom(19.0, 1, -1f, false))
        assertEquals(16.0 to false, MapSpikeService.shownZoom(18.0, 2, -1f, false))
        assertEquals(18.0 to true, MapSpikeService.shownZoom(19.0, 0, 250f, false))
        assertEquals(18.0 to true, MapSpikeService.shownZoom(19.0, 1, 250f, false))
        assertEquals(17.0 to true, MapSpikeService.shownZoom(19.0, 2, 250f, false))
        assertEquals(17.0 to false, MapSpikeService.shownZoom(19.0, 7, -1f, false))
    }
}
