package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChargeLogTest {
    @Test fun gainBelowTwoIsNoCharge() = assertNull(ChargeLog.entry(1000L to 50.0, 2000L to 51.9))
    @Test fun gainOfTwoIsACharge() = assertNotNull(ChargeLog.entry(1000L to 50.0, 2000L to 52.0))
    @Test fun missingOrBackwardsIsNull() {
        assertNull(ChargeLog.entry(null, 2000L to 80.0))
        assertNull(ChargeLog.entry(1000L to 50.0, null))
        assertNull(ChargeLog.entry(2000L to 50.0, 2000L to 80.0))
    }
    @Test fun kwhFromPackSize() {
        val c = ChargeLog.entry(1000L to 35.2, 2000L to 80.0)!!
        assertEquals((80.0 - 35.2) / 100.0 * 61.05, c.kwh, 1e-9)
    }
    @Test fun jsonRoundTripAndCap() {
        val c = Charge(1, 2, 35.2, 80.0, 27.3)
        assertEquals(listOf(c), ChargeLog.parse(ChargeLog.encode(listOf(c))))
        assertEquals(emptyList<Charge>(), ChargeLog.parse("not json"))
        var l = emptyList<Charge>()
        for (i in 1..105) l = ChargeLog.add(l, Charge(i.toLong(), i + 1L, 10.0, 20.0, 1.0))
        assertEquals(ChargeLog.CAP, l.size)
        assertEquals(105L, l.first().startMs)
    }
}

class TelemetryLowV12Test {
    @Test fun threshold() {
        assertFalse(Telemetry.lowV12(11.8, 2))
        assertTrue(Telemetry.lowV12(11.79, 2))
        assertFalse(Telemetry.lowV12(11.0, 1))
        assertFalse(Telemetry.restLowV12(13.1))
        assertFalse(Telemetry.restLowV12(12.8))
        assertTrue(Telemetry.restLowV12(12.79))
        assertFalse(Telemetry.restLowV12(null))
        assertFalse(Telemetry.lowV12(null, 2))
        assertFalse(Telemetry.lowV12(11.0, null))
    }
}
