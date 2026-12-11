package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TelemetryTempTest {
    @Test fun scale() {
        assertEquals(30.5, Telemetry.tempC(intArrayOf(173))!!, 0.001)
        assertEquals(-55.5, Telemetry.tempC(intArrayOf(1))!!, 0.001)
    }
    @Test fun noValue() {
        assertNull(Telemetry.tempC(intArrayOf(0)))
        assertNull(Telemetry.tempC(intArrayOf(255)))
        assertNull(Telemetry.tempC(intArrayOf()))
        assertNull(Telemetry.tempC(null))
    }
}
