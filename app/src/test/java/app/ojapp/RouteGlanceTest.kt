package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Route glance: next lower limit, jam countdown, reroute impact. */
class RouteGlanceTest {
    private val dLat = 1 / 110_540.0
    private fun pt(m: Int) = "[${13.8 + m * dLat},100.5]"
    // straight north, vertices every 500 m: 90 then 100 then 60 then 80 km/h; jams 500-1000 (slow) touching 1000-1500 (jam), a closure 1500-2000
    private val r = RouteLine.parse("""{"pts":[${pt(0)},${pt(500)},${pt(1000)},${pt(1500)},${pt(2000)}],
        "limits":[{"s":0,"e":1,"kmh":90},{"s":1,"e":2,"kmh":100},{"s":2,"e":3,"kmh":60},{"s":3,"e":4,"kmh":80}],
        "traffic":[{"s":1,"e":2,"mag":2},{"s":2,"e":3,"mag":3},{"s":3,"e":4,"cat":"ROAD_CLOSURE"}]}""")!!

    @Test fun distText_roundsTo50m() {
        assertEquals("450 ม.", RouteLine.distText(437))
        assertEquals("1.0 กม.", RouteLine.distText(990))
        assertEquals("1.8 กม.", RouteLine.distText(1790))
        assertNull(RouteLine.distText(24)); assertNull(RouteLine.distText(0)) // never "0 ม."
        assertEquals("50 ม.", RouteLine.distText(25))
    }

    @Test fun countDown_onlyGoesDownForTheSameKey() {
        assertEquals(400, RouteLine.countDown("a", 400, "a", 430)) // jitter back: held
        assertEquals(380, RouteLine.countDown("a", 400, "a", 380))
        assertEquals(560, RouteLine.countDown("a", 400, "b", 560)) // another change starts fresh
        assertEquals(560, RouteLine.countDown(null, null, "a", 560))
        assertNull(RouteLine.countDown("a", 400, null, null))
    }

    @Test fun nextLower_onlyALowerLimitWithin600m() {
        assertNull(RouteLine.nextLower(r, 0.0))                       // 100 at 500 m is higher, 60 at 1000 m is too far
        val n = RouteLine.nextLower(r, 450.0)!!                        // 60 is 550 m ahead, behind the higher 100
        assertEquals(2, n.first); assertEquals(60, n.second); assertEquals(550, n.third)
        assertNull(RouteLine.nextLower(r, 1100.0))                     // 80 after 60 is higher
        assertNull(RouteLine.nextLower(r, 2100.0))                     // no current limit: no preview
    }

    @Test fun jamLeft_mergesTouchingSections_skipsClosures() {
        assertNull(RouteLine.jamLeft(r, 400.0))
        assertEquals(1000, RouteLine.jamLeft(r, 500.0))
        assertEquals(300, RouteLine.jamLeft(r, 1200.0))
        assertNull(RouteLine.jamLeft(r, 1600.0))
    }

    @Test fun impactText_signFollowsTheChange() {
        assertEquals("เส้นทางใหม่ +8 นาที · −3% แบต", RouteLine.impactText(8, -3))
        assertEquals("เส้นทางใหม่ −4 นาที · +1% แบต", RouteLine.impactText(-4, 1))
        assertEquals("เส้นทางใหม่ +2 นาที", RouteLine.impactText(2, 0))
        assertEquals("เส้นทางใหม่ +2 นาที", RouteLine.impactText(2, null))
        assertNull(RouteLine.impactText(0, 0)); assertNull(RouteLine.impactText(0, null))
        assertNull(RouteLine.impactText(1, 0)); assertNull(RouteLine.impactText(-1, null)) // Maps' whole minutes: ±1 is noise
        assertEquals("เส้นทางใหม่ −2% แบต", RouteLine.impactText(0, -2)) // never "±0 นาที"
        assertEquals("เส้นทางใหม่ +1 นาที · −1% แบต", RouteLine.impactText(1, -1))
    }

    private fun snap(sub: String, reroutedAt: Long = 0) = NavState.Snap("k", "500 ม.", "ถนน", sub, reroutedAt = reroutedAt)
    private val rerouting = NavState.Snap("k", TurnText.REROUTING, null, null)

    @Test fun reroute_needsTwoAgreeingReadings_andTheSameDestination() {
        val t = RouteLine.Reroute()
        assertNull(t.onFix(snap("30 นาที · 20 กม."), "A", 0.0, 0))
        assertNull(t.onFix(rerouting, "A", 0.0, 1000))
        val one = snap("38 นาที · 24 กม.")
        assertNull(t.onFix(one, "A", 0.0, 2000))
        assertNull(t.onFix(snap("38 นาที · 24 กม."), "A", 0.0, 3000))   // too soon after the first reading
        assertNull(t.onFix(one, "A", 0.0, 6000))                         // the same notification sampled again is not a second update
        val i = t.onFix(snap("38 นาที · 24 กม."), "A", 0.0, 6000)!!
        assertNull(i.drop)
        assertEquals(1800, i.beforeS); assertEquals(24000, i.afterM); assertEquals(486, i.dSecs); assertEquals(4000, i.dM)
        assertNull(t.onFix(snap("38 นาที · 24 กม."), "A", 0.0, 9000))   // reported once

        val c = RouteLine.Reroute() // a transient recalculation: the first reading is not repeated, so it never counts
        c.onFix(snap("30 นาที · 20 กม."), "A", 0.0, 0); c.onFix(rerouting, "A", 0.0, 1000)
        assertNull(c.onFix(snap("50 นาที · 35 กม."), "A", 0.0, 2000))
        assertNull(c.onFix(snap("31 นาที · 20 กม."), "A", 0.0, 4000))
        assertEquals(60, c.onFix(snap("31 นาที · 20 กม."), "A", 0.0, 8000)!!.afterS - 1800)

        val d = RouteLine.Reroute() // the destination changed: no impact
        d.onFix(snap("30 นาที · 20 กม."), "A", 0.0, 0); d.onFix(rerouting, "A", 0.0, 1000)
        assertEquals("dest", d.onFix(snap("10 นาที · 5 กม."), "B", 0.0, 2000)!!.drop) // logged, never shown
        assertNull(d.onFix(snap("10 นาที · 5 กม."), "B", 0.0, 7000))

        val m = RouteLine.Reroute() // the rerouting frame fell between two fixes: reroutedAt still shows it; driven metres count
        m.onFix(snap("30 นาที · 20 กม."), "A", 36.0, 0)
        assertNull(m.onFix(snap("32 นาที · 21 กม.", reroutedAt = 500), "A", 36.0, 1000))
        val j = m.onFix(snap("32 นาที · 21 กม.", reroutedAt = 500), "A", 36.0, 5000)!!
        assertEquals(20, j.drivenM) // 10 m/s, one fix gap counts at most 2 s
    }

    // ---- through Core: logs and what the page gets ----

    private val rows = ArrayList<Map<String, Any?>>()
    private val reqs = ArrayList<RouteLine.Req>()
    private val core = RouteLine.Core({ reqs += it }, { true }, { rows += it })
    /** A fix [m] metres up the line; Maps' remaining distance agrees with the line unless [s] is given. */
    private fun fix(m: Double, t: Long, s: NavState.Snap = snap("5 นาที · ${"%.1f".format(java.util.Locale.US, (2000 - m) / 1000)} กม.")) =
        core.onFix(13.8 + m * dLat, 100.5, 40.0, 0.0, s, t)
    private fun rows(what: String) = rows.filter { it["what"] == what }

    @Test fun core_previewAndJamCountdown_logOncePerChangeAndEvery500m() {
        core.setDest(13.8 + 2000 * dLat, 100.5, "home", 0)
        fix(0.0, 1000); core.onResult(reqs[0], r, null, 300)
        fix(100.0, 2000)
        assertNull(core.limitNext); assertNull(core.glance)
        fix(450.0, 3000)
        assertEquals("ลดเหลือ 60 ใน 550 ม.", core.limitNext)
        fix(520.0, 4000)
        assertEquals("ลดเหลือ 60 ใน 500 ม.", core.limitNext); assertEquals("รถติดอีก 1.0 กม.", core.glance)
        fix(700.0, 5000); fix(1100.0, 6000)
        assertNull(core.limitNext) // the change is passed
        assertEquals("รถติดอีก 400 ม.", core.glance)
        assertEquals(1, rows("limit_preview").size); assertEquals(60, rows("limit_preview")[0]["kmh"])
        assertEquals(listOf(980, 400), (rows("jam_enter") + rows("jam_progress")).map { it["m"] })
        fix(1200.0, 1000 + RouteLine.JAM_MAX_AGE_MS + 1) // the traffic is 15+ min old: no countdown
        assertNull(core.glance); assertEquals("stale", rows("jam_exit").single()["why"])
    }

    @Test fun core_countdownsOnlyGoDown_noReentryJustPastTheEnd_previewLoggedOncePerChange() {
        core.setDest(13.8 + 2000 * dLat, 100.5, "home", 0)
        fix(0.0, 1000); core.onResult(reqs[0], r, null, 300)
        fix(450.0, 2000)
        assertEquals("ลดเหลือ 60 ใน 550 ม.", core.limitNext)
        fix(420.0, 3000) // GPS jitter back: 580 m would read "600 ม."
        assertEquals("ลดเหลือ 60 ใน 550 ม.", core.limitNext)
        core.onFix(13.8 + 430 * dLat, 100.5 + 100 / 108_100.0, 40.0, 0.0, snap("5 นาที · 1.6 กม."), 3300) // 100 m beside the line: hidden
        assertNull(core.limitNext)
        fix(440.0, 3600) // back on the line: shown again, not logged again
        assertEquals("ลดเหลือ 60 ใน 550 ม.", core.limitNext)
        assertEquals(1, rows("limit_preview").size)
        fix(440.0, 3900, rerouting)
        core.onResult(reqs.last(), r, null, 300) // a new line: the same change is logged once for it
        fix(450.0, 4200)
        assertEquals(2, rows("limit_preview").size)
        fix(600.0, 6000)
        assertEquals("รถติดอีก 900 ม.", core.glance)
        fix(570.0, 7000) // jitter back: held at 900
        assertEquals("รถติดอีก 900 ม.", core.glance)
        fix(1510.0, 8000)
        assertNull(core.glance); assertEquals("end", rows("jam_exit").last()["why"])
    }

    @Test fun jamBlocked_justPastTheEnd() {
        assertTrue(RouteLine.jamBlocked(1500.0, 1480.0)) // GPS puts the car back into the jam's last metres
        assertTrue(RouteLine.jamBlocked(1500.0, 1549.0))
        assertFalse(RouteLine.jamBlocked(1500.0, 1550.0))
        assertFalse(RouteLine.jamBlocked(Double.NaN, 0.0)) // no jam left yet
    }

    @Test fun core_jamExitAtTheEnd_hiddenWhileRerouting() {
        core.setDest(13.8 + 2000 * dLat, 100.5, "home", 0)
        fix(0.0, 1000); core.onResult(reqs[0], r, null, 300)
        fix(600.0, 2000)
        fix(600.0, 2300, rerouting)
        assertNull(core.glance); assertEquals("reroute", rows("jam_exit").single()["why"])
        core.onResult(reqs.last(), r, null, 300) // the line again: the reroute refetch is answered
        fix(700.0, 3000); fix(1600.0, 4000)
        assertNull(core.glance); assertEquals("end", rows("jam_exit").last()["why"])
    }

    @Test fun core_rerouteImpact_showsFor5s_withBattery() {
        TripRecorder.socNow = 80.0; TripRecorder.avgNow = 15.0
        try {
            core.setDest(13.8 + 2000 * dLat, 100.5, "home", 0)
            fix(0.0, 1000, snap("10 นาที · 10 กม."))
            fix(0.0, 2000, rerouting)
            fix(0.0, 3000, snap("18 นาที · 14 กม."))
            fix(0.0, 7000, snap("18 นาที · 14 กม."))
            assertEquals("เส้นทางใหม่ +8 นาที · −1% แบต", core.glance)
            val row = rows("impact").single()
            assertEquals(10, row["beforeMin"]); assertEquals(18, row["afterMin"]); assertEquals(14.0, row["afterKm"]); assertEquals(true, row["shown"])
            fix(0.0, 11_999, snap("18 นาที · 14 กม."))
            assertEquals("เส้นทางใหม่ +8 นาที · −1% แบต", core.glance)
            fix(0.0, 12_000, snap("18 นาที · 14 กม."))
            assertNull(core.glance)
        } finally { TripRecorder.socNow = null; TripRecorder.avgNow = null }
    }
}
