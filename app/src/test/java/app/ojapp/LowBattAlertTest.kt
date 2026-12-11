package app.ojapp

import org.junit.Assert.*
import org.junit.Test

class LowBattAlertTest {
    private fun fire(pct: Int? = 14, remain: Int? = 20_001, fired: Boolean = false, voice: Boolean = false) =
        LowBattAlert.shouldFire(pct, remain, fired, voice)

    @Test fun firesBelowFifteenPercentOnALongLeg() = assertTrue(fire())
    @Test fun fifteenPercentIsNotLow() = assertFalse(fire(pct = 15))
    @Test fun shortLegDoesNotFire() = assertFalse(fire(remain = 20_000))
    @Test fun firesOnlyOncePerDestination() = assertFalse(fire(fired = true))
    @Test fun neverInterruptsARunningSession() = assertFalse(fire(voice = true))
    @Test fun unknownPercentOrDistanceDoesNotFire() {
        assertFalse(fire(pct = null))
        assertFalse(fire(remain = null))
    }
}
