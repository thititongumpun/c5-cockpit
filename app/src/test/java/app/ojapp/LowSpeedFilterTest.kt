package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LowSpeedFilterTest {
    private val mDeg = 1.0 / 111_320.0

    @Test fun sidewaysJitterAtCrawlSpeedMovesLessThanHalfMetre() {
        val prev = 13.8 to 100.5
        val out = LowSpeedFilter.smooth(prev, 13.8, 100.5 + 2.0 * mDeg / Math.cos(Math.toRadians(13.8)), 0.5f)
        assertTrue((out.second - prev.second) * 111_320.0 * Math.cos(Math.toRadians(13.8)) < 0.5)
    }

    @Test fun fastDrivingIsUnfiltered() {
        assertEquals(13.8001 to 100.5, LowSpeedFilter.smooth(13.8 to 100.5, 13.8001, 100.5, 14f))
    }

    @Test fun firstFixAndBigJumpsSnap() {
        assertEquals(13.8 to 100.5, LowSpeedFilter.smooth(null, 13.8, 100.5, 0.5f))
        assertEquals(13.9 to 100.5, LowSpeedFilter.smooth(13.8 to 100.5, 13.9, 100.5, 0.5f))
    }

    @Test fun steadyWalkingConvergesToTheTrack() {
        var p: Pair<Double, Double>? = null
        var lat = 13.8
        repeat(60) { lat += 1.4 * mDeg; p = LowSpeedFilter.smooth(p, lat, 100.5, 1.4f) } // 1.4 m/s north
        assertTrue((lat - p!!.first) * 111_320.0 < 6.0) // lag stays a few metres, no drift
    }
    @Test fun alphaRampReachesOneAt2_5MetresPerSecond() {
        assertEquals(1.0, LowSpeedFilter.alpha(2.5f), 1e-9)
        assertEquals(0.5, LowSpeedFilter.alpha(1.25f), 1e-9)
        assertEquals(1.0, LowSpeedFilter.alpha(Float.NaN), 1e-9)
    }
    @Test fun unknownSpeedIsNotTreatedAsStopped() {
        assertEquals(1.0, LowSpeedFilter.alpha(Float.NaN), 1e-9)
        val out = LowSpeedFilter.smooth(13.0 to 100.0, 13.0 + 5 * mDeg, 100.0, Float.NaN)
        assertEquals(13.0 + 5 * mDeg, out.first, 1e-12)
    }
}
