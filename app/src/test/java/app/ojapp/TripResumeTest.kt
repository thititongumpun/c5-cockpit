package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TripResumeTest {
    private val h = 3_600_000L
    private val plan = TripResume.Pending("เชียงใหม่", 18.79, 98.98, false, false, "pid", "ถนน", 15.70, 100.13, 150_000.0, 16.0, 10 * h)
    private val charge = Charge(11 * h, 12 * h, 24.0, 71.0, 28.7)
    private val atStop = doubleArrayOf(15.701, 100.131)

    @Test fun roundTrip() {
        assertEquals(plan, TripResume.parse(TripResume.encode(plan)))
        assertNull(TripResume.parse(TripResume.encode(plan.copy(placeId = null)))!!.placeId)
        assertNull(TripResume.parse(null))
        assertNull(TripResume.parse("{\"name\":\"x\"}"))
    }

    @Test fun chargeAtTheStopWithinThreeHours_resumes() = assertNull(TripResume.skipReason(plan, charge, atStop, 12 * h))

    @Test fun unrelatedOrExpired_neverResumes_andSaysWhy() {
        assertEquals("no_plan", TripResume.skipReason(null, charge, atStop, 12 * h))
        assertEquals("expired", TripResume.skipReason(plan, charge, atStop, 10 * h + TripResume.KEEP_MS + 1))
        assertEquals("charge_before_plan", TripResume.skipReason(plan, charge.copy(startMs = 9 * h), atStop, 12 * h))
        assertEquals("car_off_too_long", TripResume.skipReason(plan, charge.copy(endMs = 14 * h + 1), atStop, 15 * h))
        assertEquals("no_fix", TripResume.skipReason(plan, charge, null, 12 * h))
        assertEquals("far", TripResume.skipReason(plan, charge, doubleArrayOf(13.75, 100.5), 12 * h)) // charged at home, not at the stop
    }

    @Test fun onlyAFailedSessionRetries_once() {
        assertTrue(TripResume.retry("error", 0))
        assertTrue(TripResume.retry("handshake_timeout", 0))
        assertFalse(TripResume.retry("error", 1)) // second failure: dismissed
        assertFalse(TripResume.retry("user", 0))
        assertFalse(TripResume.retry("idle", 0))
    }

    @Test fun line() {
        // 150 km at 16 kWh/100 km = 39.3 % of 61.05 kWh: 71 - 39.3 = 31.7
        assertEquals("ชาร์จ 24 → 71% ไปเชียงใหม่ต่อไหม ถึงแล้วเหลือประมาณ 32%", TripResume.line(plan, charge))
        assertEquals("ชาร์จ 24 → 30% ไปเชียงใหม่ต่อไหม แบตอาจไม่พอถึง", TripResume.line(plan, charge.copy(toPct = 30.0)))
    }

    @Test fun ordinaryChargeWithNoPlan_logsNothing() {
        assertFalse(TripResume.skipLogged("no_plan"))
        assertTrue(TripResume.skipLogged("far"))
        assertTrue(TripResume.skipLogged("expired"))
    }

    @Test fun tripGoToThePendingDestination_duringTheRetry_isTheResume() {
        assertEquals("resume_accepted", TripResume.onGoAction(plan, 18.791, 98.981, retryWaiting = true))
        assertNull(TripResume.onGoAction(plan, 18.791, 98.981, retryWaiting = false)) // before any charge: the plan stays
        assertEquals("other_dest", TripResume.onGoAction(plan, 13.75, 100.5, retryWaiting = true))
        assertEquals("other_dest", TripResume.onGoAction(plan, 13.75, 100.5, retryWaiting = false))
    }
}
