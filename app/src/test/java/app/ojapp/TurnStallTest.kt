package app.ojapp

import org.junit.Assert.*
import org.junit.Test

class TurnStallTest {
    private val watch = TurnStall()
    private val turn = NavState.Snap("0|${BatteryProvider.MAPS_AUTO}|1|null|10060", "190 ม.", "ถ. พิษณุโลก")
    private fun fix(s: Int, m: Int, snap: NavState.Snap? = turn) =
        watch.update(s * 1000L, snap, TurnText.distanceMeters(snap?.title), 13.0 + m / 111000.0, 100.0)

    @Test fun movingPastTheFrozen190mReportsOnceEvenWhenEtaChanges() {
        val events = (0..164).mapNotNull { s -> fix(s, s * 6, turn.copy(sub = "ETA ${s / 60}")) }
        assertEquals(listOf("suspect"), events)
        assertEquals("changed", fix(165, 990, turn.copy(title = "180 ม.")))
        assertNull(fix(166, 996, turn.copy(title = "180 ม.")))
    }

    @Test fun waitingAtLightsAndRoundingOnMotorwayAreNotEvidence() {
        for (s in 0..140) assertNull(fix(s, s % 8))
        for (s in 141..240) assertNull(fix(s, s * 10, turn.copy(title = "2 กม.")))
    }

    @Test fun firstChangeCanBeARerouteOrMissingDistance() {
        for (s in 0..31) fix(s, s * 6)
        assertEquals("changed", fix(32, 192, turn.copy(title = "", text = TurnText.REROUTING)))
        assertNull(fix(33, 198, turn.copy(title = "1.2 กม.")))
    }

    @Test fun noCarryAcrossMissingFixesDifferentTurnsOrOtherApps() {
        for (s in 0..25) assertNull(fix(s, s * 10))
        for (s in 50..70) assertNull(fix(s, s * 10))
        for (s in 71..95) assertNull(fix(s, s * 10, turn.copy(text = "another road")))
        assertNull(fix(96, 960, null))
        for (s in 97..160) assertNull(fix(s, s * 10, turn.copy(key = "0|other|1|null|10061")))
    }

    @Test fun appOpsOnlyKeepsMapsLocationTiming() {
        val dump = """
            Package before:
              Access: [top-s] 2026-12-18 06:49:35.100 (-1ms)
            Package ${BatteryProvider.MAPS_AUTO}:
              FINE_LOCATION (allow / switch COARSE_LOCATION=allow):
                null=[
                  Access: [top-s] 2026-12-18 06:45:21.000 (-4m14s)
                  Access: [fgsvc-s] 2026-12-18 06:49:34.150 (-950ms)
                  Reject: [bg-s]2026-12-18 06:49:35.000 (-100ms)
                ]
            Package other:
              Access: [top-s] 2026-12-18 06:49:35.100 (-1ms)
        """.trimIndent()
        assertEquals(listOf("Access top-s -4m14s", "Access fgsvc-s -950ms", "Reject bg-s -100ms"), TurnStall.locationOps(dump))
        assertNull(TurnStall.locationOps("Security exception: Permission Denial"))
        assertNull(TurnStall.locationOps(""))
    }
}
