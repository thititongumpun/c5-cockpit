package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TelemetryTest {
    @Test fun addsWhenEmpty() {
        assertEquals(Telemetry.A11Y, Telemetry.withService(null))
        assertEquals(Telemetry.A11Y, Telemetry.withService(""))
        assertEquals(Telemetry.A11Y, Telemetry.withService("null"))
    }
    @Test fun appends() = assertEquals("com.x/.S:app.ojapp/app.ojapp.LauncherTapService", Telemetry.withService("com.x/.S"))
    @Test fun noopWhenPresent() {
        assertNull(Telemetry.withService("com.x/.S:app.ojapp/app.ojapp.LauncherTapService"))
        assertNull(Telemetry.withService("app.ojapp/.LauncherTapService"))
    }
    @Test fun decodesIbsVolts() {
        assertEquals(14.21, Telemetry.ibsVolts(intArrayOf(44, 211))!!, 0.001) // car log 2026-11-24 00:05
        assertEquals(3.0, Telemetry.ibsVolts(intArrayOf(0, 0))!!, 0.001)
        assertNull(Telemetry.ibsVolts(intArrayOf(5)))
    }
}
