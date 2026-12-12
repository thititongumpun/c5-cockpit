package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteLineTest {
    // L shape near Bangkok: ~1 km north, then ~1 km east
    private val json = """{"pts":[[13.8,100.5],[13.80904,100.5],[13.80904,100.50925]],"len":2000,"sec":300}"""
    private val r = RouteLine.parse(json)!!
    private val dLat = 1 / 110_540.0 // one metre north in degrees

    @Test fun parse_buildsCumulativeLength() {
        assertEquals(3, r.size)
        assertEquals(999.0, r.cum[1], 2.0)
        assertEquals(2000.0, r.len, 5.0)
        assertNull(RouteLine.parse("""{"pts":[[13.8,100.5]]}"""))
        assertNull(RouteLine.parse("""{"error":"no route"}"""))
    }

    @Test fun parseStepsAndLanes() {
        val g = RouteLine.parse("""{"pts":[[13.8,100.5],[13.81,100.5]],"steps":[{"m":"TURN_LEFT","at":300},{"m":"","at":5},{"m":"X"},{"m":"KEEP_RIGHT","at":600.4}],
            "lanes":[{"at":520,"d":["STRAIGHT","STRAIGHT","SLIGHT_RIGHT"],"f":[2,9]},{"at":1,"d":[],"f":[0]},{"at":2,"d":["LEFT"]}]}""")!!
        assertEquals(listOf("TURN_LEFT", "KEEP_RIGHT"), g.steps.map { it.m })
        assertEquals(600.4, g.steps[1].at, 1e-9)
        assertEquals(1, g.lanes.size)
        assertEquals(listOf("STRAIGHT", "STRAIGHT", "SLIGHT_RIGHT"), g.lanes[0].dirs)
        assertEquals(setOf(2), g.lanes[0].follow) // index 9 is out of range
        // an old Worker body (no steps / lanes) still parses
        assertTrue(r.steps.isEmpty() && r.lanes.isEmpty())
    }

    @Test fun parseLimits_skipsBadEntries_limitAtFindsTheStretch() { // plan 078
        val g = RouteLine.parse("""{"pts":[[13.8,100.5],[13.80904,100.5],[13.80904,100.50925]],
            "limits":[{"s":0,"e":1,"kmh":80},{"s":1,"e":1,"kmh":60},{"s":1,"e":9,"kmh":60},{"s":1,"e":2,"kmh":3},{"s":-1,"e":2,"kmh":60},{"s":2,"e":2},{"s":1,"e":2,"kmh":200}]}""")!!
        assertEquals(listOf(80, 200), g.limits.map { it.kmh })
        assertEquals(80, RouteLine.limitAt(g, 0.0))
        assertEquals(80, RouteLine.limitAt(g, 500.0))
        assertEquals(200, RouteLine.limitAt(g, g.cum[1])) // the end of one section is the start of the next
        assertNull(RouteLine.limitAt(g, g.len + 1)) // past the end
        val gap = RouteLine.parse("""{"pts":[[13.8,100.5],[13.80904,100.5],[13.80904,100.50925]],"limits":[{"s":0,"e":1,"kmh":80}]}""")!!
        assertNull(RouteLine.limitAt(gap, 1500.0)) // no section there: no sign
        assertTrue(r.limits.isEmpty() && RouteLine.limitAt(r, 100.0) == null) // an old Worker body
    }

    @Test fun stepKind_everyBranch() {
        assertEquals("left", RouteLine.stepKind("TURN_LEFT")); assertEquals("left", RouteLine.stepKind("SHARP_LEFT"))
        assertEquals("right", RouteLine.stepKind("TURN_RIGHT")); assertEquals("right", RouteLine.stepKind("SHARP_RIGHT"))
        for (m in listOf("BEAR_LEFT", "KEEP_LEFT", "EXIT_LEFT", "MOTORWAY_EXIT_LEFT")) assertEquals(m, "sleft", RouteLine.stepKind(m))
        for (m in listOf("BEAR_RIGHT", "KEEP_RIGHT", "EXIT_RIGHT", "MOTORWAY_EXIT_RIGHT")) assertEquals(m, "sright", RouteLine.stepKind(m))
        assertEquals("uturn", RouteLine.stepKind("MAKE_UTURN")); assertEquals("uturn", RouteLine.stepKind("TRY_MAKE_UTURN"))
        assertEquals("round", RouteLine.stepKind("ROUNDABOUT_LEFT")); assertEquals("straight", RouteLine.stepKind("STRAIGHT"))
        for (m in listOf("DEPART", "ARRIVE", "ARRIVE_LEFT", "WAYPOINT_REACHED", "NOPE")) assertNull(m, RouteLine.stepKind(m))
    }

    @Test fun guide_matchesMapsTurnToTheTomTomStep() {
        val rt = RouteLine.Route(r.lat, r.lon, emptyList(),
            listOf(RouteLine.Step("TURN_LEFT", 300.0), RouteLine.Step("KEEP_RIGHT", 600.0), RouteLine.Step("TURN_RIGHT", 1600.0)),
            listOf(RouteLine.Lanes(520.0, listOf("STRAIGHT", "SLIGHT_RIGHT"), setOf(1))))
        val a = RouteLine.guide(rt, 0.0, 300)!!
        assertEquals("TURN_LEFT", a.cur); assertEquals("sright", a.then); assertNull(a.lanes) // lanes start 220 m after it
        val b = RouteLine.guide(rt, 0.0, 600)!!
        assertEquals("KEEP_RIGHT", b.cur); assertNull(b.then) // next step is 1000 m later
        assertEquals(520.0, b.lanes!!.at, 0.0)
        assertEquals("TURN_LEFT", RouteLine.guide(rt, 0.0, 330)!!.cur) // within max(40 m, 20 %)
        assertNull(RouteLine.guide(rt, 0.0, 450))
        assertNull(RouteLine.guide(rt, 0.0, null))
        assertEquals("KEEP_RIGHT", RouteLine.guide(rt, 320.0, 280)!!.cur) // the passed TURN_LEFT (20 m behind) is not a candidate
    }

    @Test fun progress_projectsOnTheNearestSegment() {
        val p = RouteLine.progress(r, 13.8 + 500 * dLat, 100.5003) // 500 m up the first leg, ~32 m east of it
        assertEquals(0, p.seg)
        assertEquals(500.0, p.alongM, 1.0)
        assertEquals(32.4, p.offM, 1.0)
        assertEquals(0.0, p.bearing, 0.1)
        assertEquals(100.5, p.lon, 1e-9)
        val q = RouteLine.progress(r, 13.80904, 100.505) // on the second leg
        assertEquals(1, q.seg)
        assertEquals(90.0, q.bearing, 0.1)
        assertEquals(0.0, q.offM, 0.5)
        // forward search from segment 1 never goes back to segment 0
        assertEquals(1, RouteLine.progress(r, 13.8, 100.5, fromSeg = 1, span = 50).seg)
    }

    @Test fun progress_headingKeepsTheCarOffTheReturnLeg() {
        // out north, U-turn, back south 20 m to the east: the car drives north 12 m from the return leg, 8 m from the outbound one... and the reverse
        val u = RouteLine.Route(doubleArrayOf(13.8, 13.809, 13.809, 13.8), doubleArrayOf(100.5, 100.5, 100.50018, 100.50018))
        val lon = 100.50012 // nearer the return leg
        assertEquals(2, RouteLine.progress(u, 13.804, lon).seg)
        assertEquals(0, RouteLine.progress(u, 13.804, lon, carBearing = 2.0).seg)
        assertEquals(2, RouteLine.progress(u, 13.804, lon, carBearing = 181.0).seg)
    }

    @Test fun lengthOk_toleranceEdges() {
        assertTrue(RouteLine.lengthOk(5000.0, null))
        assertTrue(RouteLine.lengthOk(2700.0, 2000))   // 700 m floor
        assertFalse(RouteLine.lengthOk(2701.0, 2000))
        assertTrue(RouteLine.lengthOk(23_000.0, 20_000)) // 15 %
        assertFalse(RouteLine.lengthOk(23_100.0, 20_000))
        assertFalse(RouteLine.lengthOk(16_900.0, 20_000))
    }

    @Test fun window_startsAtTheCarAndEndsAtTheLimit() {
        val p = RouteLine.progress(r, 13.8 + 500 * dLat, 100.5)
        val w = RouteLine.window(r, p, 800.0) // 500 m left on leg 1, then 300 m of leg 2
        assertEquals(3, w.size)
        assertEquals(13.8 + 500 * dLat, w[0][0], 1e-6)
        assertEquals(13.80904, w[1][0], 1e-9)
        assertEquals(300.0, RouteLine.dist(w[1][0], w[1][1], w[2][0], w[2][1]), 2.0)
        // the passed part is gone; a window longer than the route ends at its last point
        val all = RouteLine.window(r, p)
        assertEquals(100.50925, all.last()[1], 1e-9)
        assertEquals("[[13.80000,100.50000],[13.80904,100.50000]]", RouteLine.toJs(listOf(doubleArrayOf(13.8, 100.5), doubleArrayOf(13.80904, 100.5))))
    }

    @Test fun offSince_rules() {
        assertEquals(1000L, RouteLine.offSince(0, 90.0, 0.0, 40.0, 1000))    // > 80 m starts the timer
        assertEquals(1000L, RouteLine.offSince(1000, 90.0, 0.0, 40.0, 9000)) // and keeps its start
        assertEquals(0L, RouteLine.offSince(0, 90.0, 0.0, 5.0, 1000))        // parked drift
        assertEquals(0L, RouteLine.offSince(1000, 500.0, 0.0, 9.0, 5000))    // slow resets
        assertEquals(1000L, RouteLine.offSince(0, 10.0, 150.0, 40.0, 1000))  // on the line, wrong way
        assertEquals(0L, RouteLine.offSince(0, 60.0, 30.0, 40.0, 1000))      // 40..80 m band: not off yet
        assertEquals(1000L, RouteLine.offSince(1000, 60.0, 30.0, 40.0, 5000)) // …and not back on either
        assertEquals(0L, RouteLine.offSince(1000, 39.0, 30.0, 40.0, 5000))   // back on
        assertEquals(170.0, RouteLine.headingDiff(355.0, 185.0), 1e-9)
        assertEquals(10.0, RouteLine.headingDiff(5.0, 355.0), 1e-9)
    }

    @Test fun fetchDue_gapBackoffAndCaps() {
        assertTrue(RouteLine.fetchDue(1000, 0, 0, 0, false))
        assertFalse(RouteLine.fetchDue(1000, 0, 0, 0, true))
        assertFalse(RouteLine.fetchDue(29_999, 1, 0, 1, false))
        assertTrue(RouteLine.fetchDue(30_001, 1, 0, 1, false))
        assertFalse(RouteLine.fetchDue(59_000, 1, 2, 2, false))
        assertTrue(RouteLine.fetchDue(60_001, 1, 2, 2, false))
        assertFalse(RouteLine.fetchDue(200_000, 1, 4, 4, false))
        assertTrue(RouteLine.fetchDue(300_001, 1, 4, 4, false))
        assertFalse(RouteLine.fetchDue(9_999_999, 1, 0, RouteLine.MAX_FETCHES, false))
    }

    // ---- state, with a fake clock and fetcher ----

    private val reqs = ArrayList<RouteLine.Req>()
    private val rows = ArrayList<Map<String, Any?>>()
    private var net = true
    private val core = RouteLine.Core({ reqs += it }, { net }, { rows += it })
    private fun nav(sub: String? = "5 นาที · 2.0 กม. · จะมาถึง 17:01 น.", title: String? = "500 ม.") = NavState.Snap("k", title, "ถนน", sub)
    private val idle = NavState.Snap()
    private fun whats() = rows.map { it["what"] }
    /** A fix [m] metres up the first leg, [east] metres beside it, driving north at 40 km/h. */
    private fun fix(m: Double, t: Long, snap: NavState.Snap = nav(), east: Double = 0.0, kmh: Double = 40.0, brg: Double = 0.0) =
        core.onFix(13.8 + m * dLat, 100.5 + east / 108_100.0, kmh, brg, snap, t)

    @Test fun fetch_sendsTheCourseOnlyWhileMoving() { // plan 060
        core.setDest(13.80904, 100.50925, "home", 0)
        fix(0.0, 1000, kmh = 30.0, brg = 271.4)
        assertEquals(271, reqs.last().hdg)
        val parked = RouteLine.Core({ reqs += it }, { true }, {})
        parked.setDest(13.80904, 100.50925, "home", 0)
        parked.onFix(13.8, 100.5, 0.0, 271.4, nav(), 1000)
        assertNull(reqs.last().hdg)
    }

    @Test fun pending_fetchesWhenMapsStartsGuiding_andDrawsTheTrimmedLine() {
        core.setDest(13.80904, 100.50925, "home", 0)
        fix(0.0, 1000, idle)
        assertTrue(reqs.isEmpty())
        fix(0.0, 2000)
        assertEquals(1, reqs.size)
        assertEquals("start", reqs[0].why); assertEquals(2000, reqs[0].len)
        assertEquals("[]", core.js)
        fix(0.0, 2300) // still in flight: no second fetch
        assertEquals(1, reqs.size)
        core.onResult(reqs[0], r, null, 400)
        fix(10.0, 2600)
        val v = core.version
        assertTrue(core.js.startsWith("[[13.80009,100.50000],[13.80904,100.50000]"))
        fix(20.0, 2900) // < 30 m further: not re-sent
        assertEquals(v, core.version)
        fix(45.0, 3200)
        assertEquals(v + 1, core.version)
        assertTrue(core.js.startsWith("[[13.80041,"))
        assertEquals(listOf<Any?>("dest", "fetch"), whats())
    }

    @Test fun neverStarted_dropsTheDestinationAfter3Min() {
        core.setDest(13.9, 100.6, "ev", 0)
        fix(0.0, 179_000, idle)
        assertTrue(core.hasDest)
        fix(0.0, 181_000) // Maps guiding now, but not from that tap
        assertFalse(core.hasDest)
        assertTrue(reqs.isEmpty())
        assertEquals("never_started", rows.last()["why"])
    }

    @Test fun navEnd_hidesAtOnce_reusesInside60s_forgetsAfter() {
        core.setDest(13.80904, 100.50925, "home", 0)
        fix(0.0, 1000); core.onResult(reqs[0], r, null, 300); fix(10.0, 1300)
        assertTrue(core.js != "[]")
        fix(10.0, 2000, idle)
        assertEquals("[]", core.js)
        fix(10.0, 50_000) // flap: same route, no refetch
        assertTrue(core.js != "[]"); assertEquals(1, reqs.size)
        fix(10.0, 60_000, idle); fix(10.0, 121_000, idle)
        assertFalse(core.hasDest)
        assertEquals("nav_end", rows.last()["why"])
    }

    @Test fun lengthMismatch_hides_thenRefetchesAfter30s() {
        core.setDest(13.80904, 100.50925, "home", 0)
        fix(0.0, 1000); core.onResult(reqs[0], r, null, 300); fix(10.0, 1300)
        val far = nav(sub = "20 นาที · 3.2 กม. · จะมาถึง 17:20 น.") // Maps now goes somewhere else
        fix(20.0, 2000, far)
        assertEquals("[]", core.js); assertEquals("hide", rows.last()["what"])
        fix(30.0, 31_000, far); assertEquals(1, reqs.size)
        fix(40.0, 32_100, far)
        assertEquals(2, reqs.size); assertEquals("len", reqs[1].why); assertEquals(3200, reqs[1].len)
    }

    @Test fun offRoute_after10s_refetchesOnce_keepsTheOldLine() {
        core.setDest(13.80904, 100.50925, "home", 0)
        fix(0.0, 1000); core.onResult(reqs[0], r, null, 300); fix(10.0, 1300)
        fix(100.0, 40_000, east = 90.0); fix(120.0, 49_000, east = 90.0)
        assertEquals(1, reqs.size)
        fix(140.0, 50_100, east = 90.0)
        assertEquals(2, reqs.size); assertEquals("off", reqs[1].why)
        assertTrue(core.js != "[]")
        assertEquals(1, whats().count { it == "off" })
        // 5 km/h in a car park 90 m off: never
        val c2 = RouteLine.Core({ reqs += it }, { true }, {})
        c2.setDest(13.80904, 100.50925, "home", 0)
        c2.onFix(13.8, 100.5, 5.0, 0.0, nav(), 1000); c2.onResult(reqs.last(), r, null, 1)
        for (t in 40_000L..80_000L step 5000) c2.onFix(13.801, 100.5008, 5.0, 0.0, nav(), t)
        assertEquals(3, reqs.size)
    }

    @Test fun rerouting_refetchesOnTheNextFrameWithADistance() {
        core.setDest(13.80904, 100.50925, "home", 0)
        fix(0.0, 1000); core.onResult(reqs[0], r, null, 300); fix(10.0, 1300)
        fix(20.0, 40_000, NavState.Snap("k", TurnText.REROUTING, null, null))
        assertEquals(1, reqs.size)
        fix(30.0, 41_000)
        assertEquals(2, reqs.size); assertEquals("reroute", reqs[1].why)
    }

    @Test fun noNetwork_noLine_backsOff_andALateResultForAnOldDestIsDropped() {
        net = false
        core.setDest(13.80904, 100.50925, "home", 0)
        fix(0.0, 1000); fix(0.0, 20_000)
        assertTrue(reqs.isEmpty()); assertEquals("[]", core.js)
        assertEquals(1, rows.count { it["err"] == "no_net" })
        net = true
        fix(0.0, 31_500)
        assertEquals(1, reqs.size)
        core.setDest(13.9, 100.6, "ev", 32_000)
        core.onResult(reqs[0], r, null, 900) // the old destination's route
        fix(0.0, 33_000)
        assertEquals("[]", core.js); assertEquals(2, reqs.size)
    }

    @Test fun arrival_clears() {
        core.setDest(13.8003, 100.5, "home", 0) // ~33 m ahead
        fix(0.0, 1000)
        assertFalse(core.hasDest); assertEquals("arrived", rows.last()["why"])
    }

    // ---- Maps switches destination mid-trip (plan 026) ----

    @Test fun destJumped_rule() {
        assertTrue(RouteLine.destJumped(1100, 4600))
        assertFalse(RouteLine.destJumped(2000, 3000))  // +1000 < 1500
        assertFalse(RouteLine.destJumped(4000, 5600))  // +1600 < 50 % = 2000
        assertFalse(RouteLine.destJumped(null, 4000)); assertFalse(RouteLine.destJumped(4000, null))
    }

    @Test fun mapsSwitchesDestination_jump_dropsHome_andGuessesAgain() {
        core.setDest(13.80904, 100.50925, "home", 0)
        fix(0.0, 1000); core.onResult(reqs[0], r, null, 300); fix(10.0, 1300)
        assertTrue(core.js != "[]")
        val n = reqs.size
        fix(20.0, 40_000, nav(sub = "15 นาที · 6.0 กม. · จะมาถึง 17:20 น."))
        assertFalse(core.hasDest); assertEquals("[]", core.js)
        assertEquals("jump", rows.last { it["what"] == "dest_changed" }["why"])
        assertEquals(n, reqs.size)
    }

    @Test fun rerouteJump_isNotADestinationChange() {
        core.setDest(13.80904, 100.50925, "home", 0)
        fix(0.0, 1000); core.onResult(reqs[0], r, null, 300); fix(10.0, 1300)
        fix(20.0, 40_000, NavState.Snap("k", TurnText.REROUTING, null, null))
        fix(30.0, 45_000, nav(sub = "15 นาที · 6.0 กม. · จะมาถึง 17:20 น."))
        assertTrue(core.hasDest)
        assertTrue(rows.none { it["what"] == "dest_changed" })
    }

    @Test fun rerouteFrameBetweenFixes_isNotADestinationChange() { // car log 2026-11-28 08:51:48: 550 m -> 3.2 km
        core.setDest(13.80904, 100.50925, "home", 0)
        fix(0.0, 1000); core.onResult(reqs[0], r, null, 300); fix(10.0, 1300)
        fix(20.0, 40_000, nav(sub = "2 นาที · 550 ม. · จะมาถึง 17:20 น."))
        fix(30.0, 41_000, nav(sub = "9 นาที · 3.2 กม. · จะมาถึง 17:27 น.").copy(reroutedAt = 40_500))
        assertTrue(core.hasDest)
        assertTrue(rows.none { it["what"] == "dest_changed" })
        assertEquals(2, reqs.size); assertEquals("reroute", reqs[1].why)
        // a new destination started after that reroute does not inherit its 20 s quiet window
        core.setDest(13.80904, 100.50925, "home", 50_000)
        fix(20.0, 51_000, nav(sub = "2 นาที · 550 ม. · จะมาถึง 17:20 น.").copy(reroutedAt = 40_500))
        fix(30.0, 52_000, nav(sub = "9 นาที · 3.2 กม. · จะมาถึง 17:27 น.").copy(reroutedAt = 40_500))
        assertFalse(core.hasDest)
    }

    @Test fun screenNameChange_dropsAGeocodedGuess() {
        val geos = ArrayList<RouteLine.GeoReq>()
        val c = RouteLine.Core({ reqs += it }, { true }, { rows += it }, { emptyList() }, {}, { geos += it })
        c.onScreenName("ที่ทำงาน (ร้านกาแฟ)", 0)
        c.onFix(13.8, 100.5, 0.0, 0.0, nav(), 60_000)
        c.onGeocode(geos[0], listOf(RouteLine.Place("ศาลากลางจังหวัดตัวอย่าง", 13.80904, 100.50925)), null, 200, 60_500)
        c.onFix(13.8, 100.5, 0.0, 0.0, nav(), 61_000)
        c.onResult(reqs[0], r, null, 300)
        c.onFix(13.8 + 10 * dLat, 100.5, 20.0, 0.0, nav(), 62_000)
        assertTrue(c.js != "[]")
        c.onScreenName("โลตัส ตัวอย่าง", 62_500)
        c.onFix(13.8 + 20 * dLat, 100.5, 20.0, 0.0, nav(), 63_000)
        assertEquals("screen", rows.last { it["what"] == "dest_changed" }["why"])
        assertFalse(c.hasDest)
        c.onFix(13.8 + 30 * dLat, 100.5, 20.0, 0.0, nav(), 64_000)
        assertEquals(2, geos.size); assertEquals("โลตัส ตัวอย่าง", geos[1].name)
    }

    @Test fun drawPos_snapsWithin25m_onlyWhileTheLineIsShown() {
        val lat = 13.8 + 50 * dLat
        assertEquals(100.5001, core.drawPos(13.8, 100.5001)[1], 0.0)
        core.setDest(13.80904, 100.50925, "home", 0)
        fix(0.0, 1000); core.onResult(reqs[0], r, null, 300); fix(10.0, 1300)
        val snapped = core.drawPos(lat, 100.5 + 10 / 108_100.0)
        assertEquals(100.5, snapped[1], 1e-6); assertEquals(lat, snapped[0], 1e-6)
        assertEquals(3, snapped.size); assertEquals(0.0, snapped[2], 1e-6) // first leg runs north
        val far = core.drawPos(lat, 100.5 + 40 / 108_100.0)
        assertEquals(100.5 + 40 / 108_100.0, far[1], 1e-9)
        assertEquals(2, far.size)
        fix(10.0, 2000, idle)
        assertEquals("[]", core.js)
        assertEquals(100.5 + 10 / 108_100.0, core.drawPos(lat, 100.5 + 10 / 108_100.0)[1], 1e-9)
    }

    // ---- learned destinations ----

    private fun arr(text: String?, sub: String? = "1 นาที · 120 ม. · จะมาถึง 09:19 น.", title: String? = "") = NavState.Snap("k", title, text, sub)

    @Test fun arrivalLabel_onlyTheNamedLastStep() {
        assertEquals("โรงพยาบาลวิภาวดี  / 51/3 ถนน ตัวอย่างสอง", RouteLine.arrivalLabel(arr("โรงพยาบาลวิภาวดี  / 51/3 ถนน ตัวอย่างสอง")))
        assertEquals("ที่ทำงาน", RouteLine.arrivalLabel(arr("ที่ทำงาน", title = null)))
        assertNull(RouteLine.arrivalLabel(arr("ที่ทำงาน", sub = "3 นาที · 1.2 กม. · จะมาถึง 09:19 น.")))
        assertNull(RouteLine.arrivalLabel(arr("ที่ทำงาน", title = "100 ม.")))           // a turn step
        assertNull(RouteLine.arrivalLabel(arr("มุ่งสู่ ซอย ตัวอย่างสอง 42")))             // the first step of a short trip
        assertNull(RouteLine.arrivalLabel(arr(TurnText.REROUTING)))
        assertNull(RouteLine.arrivalLabel(arr("ที่ทำงาน", sub = null)))
        assertNull(RouteLine.arrivalLabel(NavState.Snap()))
    }

    @Test fun mergePlace_replacesSameLabelOrSameSpot_andRoundTrips() {
        val home = RouteLine.Place("บ้าน (123 ซอย)", 13.75, 100.50)
        val work = RouteLine.Place("ที่ทำงาน", 13.70, 100.60)
        var l = RouteLine.mergePlace(listOf(home), work)
        assertEquals(listOf(work, home), l)
        l = RouteLine.mergePlace(l, RouteLine.Place("123 ซอย", 13.7501, 100.5001)) // ~15 m away: same place, new name
        assertEquals(listOf("123 ซอย", "ที่ทำงาน"), l.map { it.label })
        l = RouteLine.mergePlace(l, RouteLine.Place("ที่ทำงาน", 13.71, 100.61))    // same label, new point
        assertEquals(2, l.size); assertEquals(13.71, l[0].lat, 0.0)
        assertEquals(1, RouteLine.mergePlace(l, home, max = 1).size)
        assertEquals(l, RouteLine.parsePlaces(RouteLine.encodePlaces(l)))
        assertTrue(RouteLine.parsePlaces("not json").isEmpty()); assertTrue(RouteLine.parsePlaces(null).isEmpty())
    }

    @Test fun candidates_fitTheRemainingKm_bestFirst() {
        val near = RouteLine.Place("near", 13.8 + 1500 * dLat, 100.5)   // 1.5 km
        val mid = RouteLine.Place("mid", 13.8 + 7000 * dLat, 100.5)     // 7 km
        val far = RouteLine.Place("far", 13.8 + 30000 * dLat, 100.5)    // 30 km
        val here = RouteLine.Place("here", 13.8 + 100 * dLat, 100.5)    // 100 m: where the car is
        val all = listOf(far, here, near, mid)
        assertEquals(listOf(mid), RouteLine.candidates(all, 13.8, 100.5, 9000))          // near: 9 km of road for 1.5 km is no fit; far: too far
        assertEquals(listOf(near), RouteLine.candidates(all, 13.8, 100.5, 2000))
        val mid2 = RouteLine.Place("mid2", 13.8 + 5000 * dLat, 100.5)   // 5 km: fits 9 km too, but 7 km x 1.3 is closer
        assertEquals(listOf(mid, mid2), RouteLine.candidates(all + mid2, 13.8, 100.5, 9000))
        assertEquals(1, RouteLine.candidates(all + mid2, 13.8, 100.5, 9000, max = 1).size)
        assertTrue(RouteLine.candidates(all, 13.8, 100.5, 200).isEmpty())
        // ตลาดตัวอย่าง 2026-12-12: 743 m straight, Maps 3400 m by road: no km-only fit, but a named hit stays; farther than the road never
        val market = RouteLine.Place("ตลาดตัวอย่าง", 13.8000000, 100.5000000)
        assertTrue(RouteLine.candidates(listOf(market), 13.8011220, 100.5067830, 3400).isEmpty())
        assertEquals(listOf(market), RouteLine.namedFits(listOf(market), 13.8011220, 100.5067830, 3400))
        assertTrue(RouteLine.namedFits(listOf(market), 13.8011220, 100.5067830, 500).isEmpty())
        assertTrue(RouteLine.learnedOk(2300.0, 2000)); assertFalse(RouteLine.learnedOk(2450.0, 2000))
        assertTrue(RouteLine.learnedOk(20_900.0, 20_000)); assertFalse(RouteLine.learnedOk(21_100.0, 20_000))
        assertFalse(RouteLine.learnedOk(2000.0, null))
    }

    @Test fun mapsTrip_learnsAtArrival_thenDrawsTheVerifiedGuessNextTime() {
        val saved = ArrayList<RouteLine.Place>()
        val c = RouteLine.Core({ reqs += it }, { true }, { rows += it }, { saved }, { saved += it })
        // trip 1, started inside Maps: nothing known, no fetch; the arrival frame names the place
        c.onFix(13.8, 100.5, 40.0, 0.0, nav(), 1000)
        assertTrue(reqs.isEmpty())
        c.onFix(13.80904, 100.5092, 20.0, 90.0, arr("ร้านกาแฟ  / 12 ถนน"), 600_000)
        c.onFix(13.80904, 100.50925, 5.0, 90.0, arr("ร้านกาแฟ  / 12 ถนน", sub = "1 นาที · 20 ม. · จะมาถึง 09:19 น."), 610_000)
        c.onFix(13.80904, 100.50925, 0.0, 90.0, idle, 615_000)
        assertEquals(listOf(RouteLine.Place("ร้านกาแฟ  / 12 ถนน", 13.80904, 100.50925)), saved)
        c.onFix(13.80904, 100.50925, 0.0, 90.0, idle, 616_000)
        assertEquals(1, saved.size)

        // trip 2 from the old start: 2.0 km in Maps fits the saved place 1.4 km away; the TomTom line is 2.0 km -> shown
        c.onFix(13.8, 100.5, 0.0, 0.0, nav(), 3_600_000)
        assertEquals(1, reqs.size); assertEquals("start", reqs[0].why); assertEquals(13.80904, reqs[0].toLat, 0.0)
        c.onResult(reqs[0], r, null, 300)
        c.onFix(13.8 + 10 * dLat, 100.5, 20.0, 0.0, nav(), 3_601_000)
        assertTrue(c.js != "[]")
        assertEquals(true, rows.last { it["what"] == "learned" }["ok"])
    }

    @Test fun mapStop_savesThePendingArrival_andDropsTheDestination() {
        val saved = ArrayList<RouteLine.Place>()
        val c = RouteLine.Core({ reqs += it }, { true }, { rows += it }, { saved }, { saved += it })
        c.onFix(13.80904, 100.50925, 5.0, 90.0, arr("ร้านกาแฟ"), 600_000)
        c.onMapStop(601_000) // Maps' notification went and the gauge map stopped before any idle fix
        assertEquals(listOf(RouteLine.Place("ร้านกาแฟ", 13.80904, 100.50925)), saved)
        c.setDest(13.9, 100.6, "home", 700_000)
        c.onFix(13.8, 100.5, 40.0, 0.0, nav(), 701_000)
        c.onMapStop(702_000)
        assertFalse(c.hasDest)
        assertEquals("map_stop", rows.last()["why"])
    }

    /** A failed guess first gets one fetch the other toll way (Maps may avoid tolls); the same line again = dropped. */
    private fun RouteLine.Core.tollRetry(t: Long, s: NavState.Snap) {
        assertEquals("toll_retry", rows.last()["what"])
        onFix(13.8, 100.5, 0.0, 0.0, s, t)
        assertEquals(true, reqs.last().noTolls)
        onResult(reqs.last(), r, null, 300)
        onFix(13.8, 100.5, 0.0, 0.0, s, t + 500)
    }

    @Test fun mapsTrip_wrongGuessIsDropped_noLine() {
        val saved = listOf(RouteLine.Place("ร้านกาแฟ", 13.80904, 100.50925))
        val c = RouteLine.Core({ reqs += it }, { true }, { rows += it }, { saved }, {})
        val other = nav(sub = "9 นาที · 2.9 กม. · จะมาถึง 17:01 น.") // 2.9 km in Maps, the saved place's route is 2.0 km
        c.onFix(13.8, 100.5, 0.0, 0.0, other, 1000)
        assertEquals(1, reqs.size)
        c.onResult(reqs[0], r, null, 300)
        c.onFix(13.8, 100.5, 0.0, 0.0, other, 2000)
        assertEquals("[]", c.js)
        c.tollRetry(3000, other)
        assertEquals("[]", c.js); assertFalse(c.hasDest)
        assertEquals("learned_none", rows.last()["why"])
        c.onFix(13.8, 100.5, 0.0, 0.0, other, 60_000) // not tried again in this navigation
        assertEquals(2, reqs.size)
        // ⌂ during a guess replaces it
        c.setDest(13.9, 100.6, "home", 61_000); assertTrue(c.hasDest)
    }

    @Test fun mapsTrip_guessThatStopsFittingAfterARefetch_isDropped() {
        val saved = listOf(RouteLine.Place("ร้านกาแฟ", 13.80904, 100.50925))
        val c = RouteLine.Core({ reqs += it }, { true }, { rows += it }, { saved }, {})
        c.onFix(13.8, 100.5, 0.0, 0.0, nav(), 1000)
        c.onResult(reqs[0], r, null, 300)
        c.onFix(13.8, 100.5, 0.0, 0.0, nav(), 2000)
        assertTrue(c.js != "[]")
        assertEquals(true, rows.last { it["what"] == "learned" }["ok"])
        c.onResult(reqs[0], r, null, 300) // a refetch brings a new line for the same guess
        val short = nav(sub = "9 นาที · 1.0 กม. · จะมาถึง 17:01 น.")
        c.onFix(13.8, 100.5, 0.0, 0.0, short, 3000)
        c.tollRetry(4000, short)
        assertEquals("[]", c.js); assertFalse(c.hasDest)
        assertEquals("learned_none", rows.last()["why"])
    }

    @Test fun mapsTrip_namedPlace_usesNormalTolerance() {
        val saved = listOf(RouteLine.Place("ร้านอาหารตัวอย่าง", 13.80904, 100.50925))
        val far = nav(sub = "9 นาที · 2.5 กม. · จะมาถึง 17:01 น.") // route 2.0 km: 500 m off
        val c = RouteLine.Core({ reqs += it }, { true }, { rows += it }, { saved }, {})
        c.onScreenName("ร้านอาหารตัวอย่าง", 500)
        c.onFix(13.8, 100.5, 0.0, 0.0, far, 1000)
        c.onResult(reqs[0], r, null, 300)
        c.onFix(13.8, 100.5, 0.0, 0.0, far, 2000)
        assertTrue(c.js != "[]")
        val row = rows.last { it["what"] == "learned" }
        assertEquals(true, row["named"]); assertEquals(true, row["ok"])

        val n = RouteLine.Core({ reqs += it }, { true }, { rows += it }, { saved }, {})
        n.onFix(13.8, 100.5, 0.0, 0.0, far, 1000)
        n.onResult(reqs.last(), r, null, 300)
        n.onFix(13.8, 100.5, 0.0, 0.0, far, 2000)
        n.tollRetry(2500, far)
        assertEquals("[]", n.js)
        assertEquals("learned_none", rows.last()["why"])
    }

    @Test fun mapsTrip_homeLabel_goesToTheHomeButtonPoint() {
        // car 2026-12-12 11:02: "บ้าน" matched saved "ร้านบ้านตัวอย่าง …" / "… หมู่บ้าน…" by substring
        val saved = listOf(RouteLine.Place("บ้านสวนตัวอย่าง สาขา 2", 13.9, 100.4), RouteLine.Place("ตลาดตัวอย่าง / ซอย หมู่บ้านตัวอย่าง", 13.801, 100.501))
        val home = RouteLine.Place("บ้าน", 13.81, 100.51)
        val trip = nav(sub = "9 นาที · 1.7 กม. · จะมาถึง 17:01 น.")
        for (label in listOf("บ้าน", "บ้าน (12 ถนนตัวอย่าง)")) {
            reqs.clear()
            val c = RouteLine.Core({ reqs += it }, { true }, { rows += it }, { saved }, {}, home = { home })
            c.onScreenName(label, 500)
            c.onFix(13.8, 100.5, 0.0, 0.0, trip, 1000)
            assertEquals(1, reqs.size); assertEquals(home.lat, reqs[0].toLat, 1e-9); assertEquals(home.lon, reqs[0].toLon, 1e-9)
            assertEquals("บ้าน", rows.last { it["what"] == "cands" }["byName"])
        }
        assertTrue(RouteLine.isHomeLabel("Home")); assertFalse(RouteLine.isHomeLabel("บ้านสวนตัวอย่าง"))
        assertEquals(null, RouteLine.homePlace(null)); assertEquals(home, RouteLine.homePlace("13.81, 100.51"))
    }

    @Test fun mapsTrip_guessFitsTheOtherTollWay_isShown() {
        val saved = listOf(RouteLine.Place("ร้านกาแฟ", 13.80904, 100.50925))
        val c = RouteLine.Core({ reqs += it }, { true }, { rows += it }, { saved }, {})
        val other = nav(sub = "9 นาที · 2.9 กม. · จะมาถึง 17:01 น.")
        c.onFix(13.8, 100.5, 0.0, 0.0, other, 1000)
        assertEquals(false, reqs[0].noTolls)
        c.onResult(reqs[0], r, null, 300)
        c.onFix(13.8, 100.5, 0.0, 0.0, nav(), 2000) // Maps 2.0 km now (tolls avoided in Maps): the 2.0 km line fits
        assertTrue(c.js != "[]")
        val c2 = RouteLine.Core({ reqs += it }, { true }, { rows += it }, { saved }, {})
        reqs.clear()
        c2.onFix(13.8, 100.5, 0.0, 0.0, other, 1000)
        c2.onResult(reqs[0], r, null, 300)
        c2.onFix(13.8, 100.5, 0.0, 0.0, other, 2000)
        assertEquals("toll_retry", rows.last()["what"])
        c2.onFix(13.8, 100.5, 0.0, 0.0, nav(), 3000)
        assertEquals(true, reqs.last().noTolls)
        c2.onResult(reqs.last(), r, null, 300)
        c2.onFix(13.8, 100.5, 0.0, 0.0, nav(), 3500)
        assertTrue(c2.js != "[]"); assertEquals(true, rows.last { it["what"] == "learned" }["ok"])
    }

    @Test fun screenName_bareLabelKeepsTheRealName() {
        val geos = ArrayList<RouteLine.GeoReq>()
        val c = RouteLine.Core({ reqs += it }, { true }, { rows += it }, { emptyList() }, {}, { geos += it })
        c.onScreenName("อาคารตัวอย่าง", 0)
        c.onScreenName("ที่ทำงาน", 2000) // car 2026-12-01: Maps showed the bare label 2 s later
        c.onFix(13.8, 100.5, 0.0, 0.0, nav(), 3000)
        assertEquals("อาคารตัวอย่าง", geos[0].q)
        assertTrue(RouteLine.isBareLabel(" บ้าน ")); assertFalse(RouteLine.isBareLabel("บ้านสวน"))
    }

    @Test fun screenName_parsing() {
        assertEquals("ที่ทำงาน (อาคารตัวอย่าง โดย กลุ่มตัวอย่าง)", RouteLine.screenDest("จุดหมาย, ที่ทำงาน (อาคารตัวอย่าง โดย กลุ่มตัวอย่าง)"))
        assertNull(RouteLine.screenDest("ตำแหน่งเริ่มต้น, ตำแหน่งของคุณ")); assertNull(RouteLine.screenDest("จุดหมาย, ")); assertNull(RouteLine.screenDest(null))
        assertEquals("อาคารตัวอย่าง โดย กลุ่มตัวอย่าง", RouteLine.geoQuery("ที่ทำงาน (อาคารตัวอย่าง โดย กลุ่มตัวอย่าง)"))
        assertEquals("บ้านสวน คาเฟ่ (สาขา 2)", RouteLine.geoQuery("บ้านสวน คาเฟ่ (สาขา 2)"))
        assertTrue(RouteLine.sameName("ร้านกาแฟ  / 12 ถนน", "ร้านกาแฟ")); assertFalse(RouteLine.sameName("ร้านกาแฟ", "ปั๊ม ปตท."))
        assertFalse(RouteLine.sameName("บ้านสวน", "บ้")) // too short to mean anything
        assertEquals(listOf(RouteLine.Place("x", 13.8, 100.5)), RouteLine.parseGeocodeScored("""{"results":[{"name":"n","lat":13.8,"lon":100.5}]}""", "x").map { it.first })
        assertTrue(RouteLine.parseGeocodeScored("""{"error":"daily cap reached"}""", "x").isEmpty()); assertTrue(RouteLine.parseGeocodeScored("oops", "x").isEmpty())
    }

    @Test fun mapsTrip_screenNameIsGeocoded_thenVerifiedLikeAGuess() {
        val geos = ArrayList<RouteLine.GeoReq>()
        val c = RouteLine.Core({ reqs += it }, { true }, { rows += it }, { emptyList() }, {}, { geos += it })
        c.onScreenName("ที่ทำงาน (ร้านกาแฟ)", 0)
        c.onFix(13.8, 100.5, 0.0, 0.0, nav(), 60_000) // 2.0 km in Maps
        assertEquals(1, geos.size); assertEquals("ร้านกาแฟ", geos[0].q); assertTrue(reqs.isEmpty())
        // two answers: one 30 km away (cannot be 2.0 km of road), one 1.4 km away
        c.onGeocode(geos[0], listOf(RouteLine.Place("far", 13.8 + 30000 * dLat, 100.5), RouteLine.Place("ที่ทำงาน (ร้านกาแฟ)", 13.80904, 100.50925)), null, 200, 60_500)
        assertEquals(1, rows.last { it["what"] == "geocode" }["fit"])
        assertEquals("screen", rows.last { it["what"] == "dest" }["why"])
        c.onFix(13.8, 100.5, 0.0, 0.0, nav(), 61_000)
        assertEquals(1, reqs.size); assertEquals(13.80904, reqs[0].toLat, 0.0)
        c.onResult(reqs[0], r, null, 300)
        c.onFix(13.8 + 10 * dLat, 100.5, 20.0, 0.0, nav(), 62_000)
        assertTrue(c.js != "[]")
        // the next trip does not reuse the old reading
        c.onFix(13.8, 100.5, 0.0, 0.0, idle, 200_000); c.onFix(13.8, 100.5, 0.0, 0.0, idle, 300_000)
        c.onFix(13.8, 100.5, 0.0, 0.0, nav(), 301_000)
        assertEquals(1, geos.size)
    }

    @Test fun mapsTrip_screenName_savedPlaceWins_staleOrLateAnswersAreIgnored() {
        val geos = ArrayList<RouteLine.GeoReq>()
        val saved = listOf(RouteLine.Place("ร้านกาแฟ  / 12 ถนน", 13.80904, 100.50925))
        val c = RouteLine.Core({ reqs += it }, { true }, { rows += it }, { saved }, {}, { geos += it })
        c.onScreenName("ร้านกาแฟ", 0)
        c.onFix(13.8, 100.5, 0.0, 0.0, nav(), 1000)
        assertTrue(geos.isEmpty()); assertEquals(1, reqs.size) // the saved place with that name: no geocode call
        assertEquals("ร้านกาแฟ  / 12 ถนน", rows.last { it["what"] == "cands" }["byName"])

        val c2 = RouteLine.Core({ reqs += it }, { true }, { rows += it }, { emptyList() }, {}, { geos += it })
        c2.onScreenName("ที่อื่น", 0)
        c2.onFix(13.8, 100.5, 0.0, 0.0, nav(), RouteLine.SCREEN_MS + 1000) // read too long ago
        assertTrue(geos.isEmpty())
        c2.onFix(13.8, 100.5, 0.0, 0.0, idle, 2_000_000)
        c2.onScreenName("ร้านกาแฟ", 2_000_000)
        c2.onFix(13.8, 100.5, 0.0, 0.0, nav(), 2_001_000)
        assertEquals(1, geos.size)
        c2.onFix(13.8, 100.5, 0.0, 0.0, idle, 2_002_000) // navigation ended before the answer came
        c2.onGeocode(geos[0], listOf(RouteLine.Place("ร้านกาแฟ", 13.80904, 100.50925)), null, 900, 2_003_000)
        assertFalse(c2.hasDest)
    }

    // ---- plan 039: name-scored geocode, no km-only fallback for a named trip, alias at arrival, cluster status ----

    @Test fun mapsTrip_namedGeocodeResult_acceptedAt500mOff_unnamedIsNot() {
        val far = nav(sub = "9 นาที · 2.5 กม. · จะมาถึง 17:01 น.") // route 2.0 km: 500 m off
        val p = RouteLine.Place("ตลาดตัวอย่าง", 13.80904, 100.50925)
        for (strong in listOf(setOf(p), emptySet())) {
            reqs.clear()
            val geos = ArrayList<RouteLine.GeoReq>()
            val c = RouteLine.Core({ reqs += it }, { true }, { rows += it }, { emptyList() }, {}, { geos += it })
            c.onScreenName("ตลาดตัวอย่าง", 0)
            c.onFix(13.8, 100.5, 0.0, 0.0, far, 1000)
            assertEquals(2500, geos[0].remain) // sent to the Worker as km
            c.onGeocode(geos[0], listOf(p), null, 200, 1500, strong)
            c.onFix(13.8, 100.5, 0.0, 0.0, far, 2000)
            c.onResult(reqs[0], r, null, 300)
            c.onFix(13.8, 100.5, 0.0, 0.0, far, 3000)
            if (strong.isEmpty()) c.tollRetry(4000, far)
            val row = rows.last { it["what"] == "learned" }
            if (strong.isEmpty()) {
                assertEquals(false, row["ok"]); assertEquals("[]", c.js)
                assertEquals("name_not_found", rows.last()["why"])
            } else {
                assertEquals(true, row["named"]); assertEquals(true, row["ok"]); assertTrue(c.js != "[]")
            }
        }
        assertEquals(listOf(p to 3, RouteLine.Place("ตลาดตัวอย่าง", 13.9, 100.6) to 0),
            RouteLine.parseGeocodeScored("""{"results":[{"name":"n","lat":13.80904,"lon":100.50925,"score":3},{"lat":13.9,"lon":100.6}]}""", "ตลาดตัวอย่าง"))
    }

    @Test fun mapsTrip_nameKnown_nothingFits_noKmOnlyGuess() {
        val saved = listOf(RouteLine.Place("ร้านอาหารตัวอย่าง", 13.80904, 100.50925)) // fits Maps' 2.0 km, but it is not the named place
        val geos = ArrayList<RouteLine.GeoReq>()
        val c = RouteLine.Core({ reqs += it }, { true }, { rows += it }, { saved }, {}, { geos += it })
        c.onScreenName("ตลาดตัวอย่าง", 0)
        c.onFix(13.8, 100.5, 0.0, 0.0, nav(), 1000)
        assertEquals(0, rows.last { it["what"] == "cands" }["n"])
        c.onGeocode(geos[0], listOf(RouteLine.Place("ตลาดตัวอย่าง", 13.8 + 30000 * dLat, 100.5)), null, 200, 1500) // 30 km: no fit
        assertEquals("name_not_found", rows.last()["why"])
        assertFalse(c.hasDest); assertTrue(reqs.isEmpty())
        assertEquals(RouteLine.Status.NotFound("name_not_found"), c.status)
        c.onFix(13.8, 100.5, 0.0, 0.0, nav(), 60_000) // not tried again in this navigation
        assertTrue(reqs.isEmpty()); assertEquals(1, geos.size)

        // no network: no geocode, still no km-only guess
        val n = RouteLine.Core({ reqs += it }, { false }, { rows += it }, { saved }, {}, { geos += it })
        n.onScreenName("ตลาดตัวอย่าง", 0)
        n.onFix(13.8, 100.5, 0.0, 0.0, nav(), 1000)
        assertEquals(1, geos.size); assertTrue(reqs.isEmpty()); assertFalse(n.hasDest)
        assertEquals("name_not_found", rows.last()["why"])

        // no name at all: the km-only guess still runs
        val k = RouteLine.Core({ reqs += it }, { true }, { rows += it }, { saved }, {}, { geos += it })
        k.onFix(13.8, 100.5, 0.0, 0.0, nav(), 1000)
        assertEquals(1, reqs.size); assertEquals("learned", rows.last { it["what"] == "dest" }["why"])
    }

    @Test fun mapsTrip_arrivalSavesTheTripName_nextTripHitsByName() {
        val saved = ArrayList<RouteLine.Place>()
        val geos = ArrayList<RouteLine.GeoReq>()
        val c = RouteLine.Core({ reqs += it }, { true }, { rows += it }, { saved }, { saved += it }, { geos += it })
        c.onScreenName("ตลาดตัวอย่าง", 0)
        c.onFix(13.8, 100.5, 40.0, 0.0, nav(), 1000)
        c.onGeocode(geos[0], emptyList(), null, 200, 1500) // TomTom lacks it: no line
        c.onFix(13.80904, 100.50925, 5.0, 90.0, arr("ตลาดนัด ตัวอย่างหนึ่ง  / 12 ถนน"), 600_000)
        c.onFix(13.80904, 100.50925, 0.0, 90.0, idle, 605_000)
        assertEquals(listOf(RouteLine.Place("ตลาดตัวอย่าง / ตลาดนัด ตัวอย่างหนึ่ง  / 12 ถนน", 13.80904, 100.50925)), saved)

        c.onScreenName("ตลาดตัวอย่าง", 3_600_000)
        c.onFix(13.8, 100.5, 0.0, 0.0, nav(), 3_601_000)
        assertEquals(1, geos.size); assertEquals(1, reqs.size) // by name, no network call
        assertEquals(saved[0].label, rows.last { it["what"] == "cands" }["byName"])
        c.onResult(reqs[0], r, null, 300)
        c.onFix(13.8 + 10 * dLat, 100.5, 20.0, 0.0, nav(), 3_602_000)
        assertEquals(RouteLine.Status.Found(saved[0].label, "saved"), c.status)

        // an arrival label that already holds the name is saved as it is
        val s2 = ArrayList<RouteLine.Place>()
        val c2 = RouteLine.Core({ reqs += it }, { true }, { rows += it }, { s2 }, { s2 += it }, { geos += it })
        c2.onScreenName("ร้านกาแฟ", 0)
        c2.onFix(13.8, 100.5, 40.0, 0.0, nav(), 1000)
        c2.onFix(13.80904, 100.50925, 5.0, 90.0, arr("ร้านกาแฟ  / 12 ถนน"), 600_000)
        c2.onFix(13.80904, 100.50925, 0.0, 90.0, idle, 605_000)
        assertEquals("ร้านกาแฟ  / 12 ถนน", s2.single().label)
    }

    @Test fun status_searchingCheckingFound_clearsAfter4s_onceperGuess() {
        val geos = ArrayList<RouteLine.GeoReq>()
        val c = RouteLine.Core({ reqs += it }, { true }, { rows += it }, { emptyList() }, {}, { geos += it })
        c.onScreenName("ร้านกาแฟ", 0)
        c.onFix(13.8, 100.5, 0.0, 0.0, nav(), 1000)
        assertEquals(RouteLine.Status.Searching(1, 3, "ร้านกาแฟ"), c.status)
        val p = RouteLine.Place("ร้านกาแฟ", 13.80904, 100.50925)
        c.onGeocode(geos[0], listOf(p), null, 200, 1500, setOf(p))
        assertEquals(RouteLine.Status.Checking(1), c.status)
        c.onFix(13.8, 100.5, 0.0, 0.0, nav(), 2000)
        c.onResult(reqs[0], r, null, 300)
        c.onFix(13.8, 100.5, 0.0, 0.0, nav(), 3000)
        assertEquals(RouteLine.Status.Found("ร้านกาแฟ", "tomtom"), c.status)
        val v = c.statusVersion
        c.onResult(reqs[0], r, null, 300) // a refetch: the guess is checked again, the card is not shown again
        c.onFix(13.8, 100.5, 0.0, 0.0, nav(), 4000)
        assertEquals(v, c.statusVersion)
        c.onFix(13.8, 100.5, 0.0, 0.0, nav(), 6900)
        assertTrue(c.status is RouteLine.Status.Found)
        c.onFix(13.8, 100.5, 0.0, 0.0, nav(), 7000)
        assertNull(c.status)
        assertEquals(listOf("Searching(step=1, of=3, name=ร้านกาแฟ)", "Checking(n=1)", "Found(name=ร้านกาแฟ, src=tomtom)", null),
            rows.filter { it["what"] == "status" }.map { it["status"] })
    }

    @Test fun status_googleHit_foundSaysGoogle() {
        val geos = ArrayList<RouteLine.GeoReq>()
        val c = RouteLine.Core({ reqs += it }, { true }, { rows += it }, { emptyList() }, {}, { geos += it })
        c.onScreenName("ตลาดตัวอย่าง", 0)
        c.onFix(13.8, 100.5, 0.0, 0.0, nav(), 1000)
        val hits = RouteLine.parseGeoHits("""{"results":[{"name":"ตลาดตัวอย่าง ตัวอย่างหนึ่ง","lat":13.80904,"lon":100.50925,"kind":"google","score":3,"id":"ChIJ_x","addr":"ตัวอย่าง"}],"src":"google"}""")
        assertEquals(listOf(RouteLine.GeoHit("ตลาดตัวอย่าง ตัวอย่างหนึ่ง", 13.80904, 100.50925, "google", 3, "ChIJ_x", "ตัวอย่าง")), hits)
        val p = RouteLine.Place("ตลาดตัวอย่าง", hits[0].lat, hits[0].lon)
        c.onGeocode(geos[0], listOf(p), null, 200, 1500, setOf(p), setOf(p))
        c.onFix(13.8, 100.5, 0.0, 0.0, nav(), 2000)
        c.onResult(reqs[0], r, null, 300)
        c.onFix(13.8, 100.5, 0.0, 0.0, nav(), 3000)
        assertEquals(RouteLine.Status.Found("ตลาดตัวอย่าง", "google"), c.status)
    }

    @Test fun status_notFound_clearsAfter6s_orAtNavEnd() {
        val geos = ArrayList<RouteLine.GeoReq>()
        val c = RouteLine.Core({ reqs += it }, { true }, { rows += it }, { emptyList() }, {}, { geos += it })
        c.onScreenName("ที่ไม่มี", 0)
        c.onFix(13.8, 100.5, 0.0, 0.0, nav(), 1000)
        c.onGeocode(geos[0], emptyList(), "http 429", 200, 1500)
        assertEquals(RouteLine.Status.NotFound("name_not_found"), c.status)
        c.onFix(13.8, 100.5, 0.0, 0.0, nav(), 7400)
        assertTrue(c.status is RouteLine.Status.NotFound)
        c.onFix(13.8, 100.5, 0.0, 0.0, nav(), 7500)
        assertNull(c.status)

        c.onFix(13.8, 100.5, 0.0, 0.0, idle, 8000)
        c.onScreenName("ที่ไม่มี", 9000)
        c.onFix(13.8, 100.5, 0.0, 0.0, nav(), 10_000)
        c.onGeocode(geos[1], emptyList(), null, 200, 10_500)
        assertTrue(c.status is RouteLine.Status.NotFound)
        c.onFix(13.8, 100.5, 0.0, 0.0, idle, 11_000) // navigation ended
        assertNull(c.status)
    }

    @Test fun searchArgs_jsForTheCard() {
        // the JVM's org.json writes … as … (Android's does not); both are the same JS string
        fun args(s: RouteLine.Status?) = RouteLine.searchArgs(s).replace("\\u2026", "…")
        assertEquals("null,'','',0", args(null))
        assertEquals("'search',\"กำลังค้นหาปลายทาง…\",\"ตลาดตัวอย่าง · 1/3\",1", args(RouteLine.Status.Searching(1, 3, "ตลาดตัวอย่าง")))
        assertEquals("'check',\"ตรวจเส้นทาง…\",\"พบ 2 แห่ง\",2", args(RouteLine.Status.Checking(2)))
        assertEquals("'found',\"พบ: a\\\"b\",\"ที่บันทึกไว้\",3", RouteLine.searchArgs(RouteLine.Status.Found("a\"b", "saved")))
        assertTrue(RouteLine.searchArgs(RouteLine.Status.Found("x", "tomtom")).contains("TomTom · ตรงกับ Maps"))
        assertEquals("'found',\"พบ: x\",\"Google · ตรงกับ Maps\",3", RouteLine.searchArgs(RouteLine.Status.Found("x", "google")))
        assertEquals("'fail',\"ไม่พบเส้นทางที่ตรงกับ Maps\",\"ใช้ Maps นำทางต่อ\",0", RouteLine.searchArgs(RouteLine.Status.NotFound("name_not_found")))
    }

    // ---- traffic jams (#25): TomTom sectionType=traffic, indices into the Worker's simplified pts ----

    // straight north, vertices every 500 m: 0, 500, 1000, 1500 m
    private fun pt(m: Int) = "[${13.8 + m * dLat},100.5]"
    private val jamJson = """{"pts":[${pt(0)},${pt(500)},${pt(1000)},${pt(1500)}],"traffic":[
        {"s":1,"e":2,"mag":2,"cat":"JAM","delay":90},{"s":2,"e":3,"mag":0,"cat":"ROAD_CLOSURE","delay":0},
        {"s":2,"e":2,"mag":3,"cat":"JAM"},{"s":1,"e":9,"mag":3,"cat":"JAM"},{"s":0,"e":1,"mag":0,"cat":"JAM"},{"s":0,"e":1,"mag":4,"cat":"JAM"}]}"""
    private val jr = RouteLine.parse(jamJson)!!
    private fun at(m: Double) = RouteLine.progress(jr, 13.8 + m * dLat, 100.5)
    private fun lat(m: Double) = 13.8 + m * dLat

    @Test fun parse_keepsDrawableJamsOnly() {
        assertEquals(listOf(2, RouteLine.CLOSED), jr.jams.map { it.level })
        assertEquals(listOf(1 to 2, 2 to 3), jr.jams.map { it.s to it.e })
        assertEquals(90, jr.jams.sumOf { it.delayS })
        assertTrue(r.jams.isEmpty()) // no "traffic" key: unchanged behaviour
        assertTrue(RouteLine.parse("""{"pts":[[13.8,100.5],[13.9,100.5]],"traffic":"x"}""")!!.jams.isEmpty())
    }

    @Test fun jamWindow_isClippedToTheDrawnWindowAndFollowsTheCar() {
        val w = RouteLine.jamWindow(jr, at(700.0))
        assertEquals(listOf(2, RouteLine.CLOSED), w.map { it.first })
        assertEquals(2, w[0].second.size)
        assertEquals(lat(700.0), w[0].second[0][0], 1e-6); assertEquals(lat(1000.0), w[0].second[1][0], 1e-6)
        assertEquals(lat(1000.0), w[1].second[0][0], 1e-6); assertEquals(lat(1500.0), w[1].second[1][0], 1e-6)
        // the window ends 400 m ahead: the closure is cut there
        val cut = RouteLine.jamWindow(jr, at(700.0), 400.0)
        assertEquals(lat(1100.0), cut[1].second.last()[0], 1e-6)
        // a jam the car already passed is gone, one it is inside starts at the car
        val later = RouteLine.jamWindow(jr, at(1200.0))
        assertEquals(listOf(RouteLine.CLOSED), later.map { it.first })
        assertEquals(lat(1200.0), later[0].second[0][0], 1e-6)
        assertTrue(RouteLine.jamWindow(jr, at(1499.0), 3000.0).let { it.size == 1 && it[0].second.size == 2 })
        // nothing ahead beyond the window: no jam
        assertTrue(RouteLine.jamWindow(jr, at(0.0), 400.0).isEmpty())
        assertTrue(RouteLine.jamWindow(r, RouteLine.progress(r, 13.8, 100.5)).isEmpty())
    }

    @Test fun jamWindow_keepsTheVerticesInsideAJam() {
        val j = RouteLine.parse("""{"pts":[${pt(0)},${pt(500)},${pt(1000)},${pt(1500)}],"traffic":[{"s":0,"e":3,"mag":1,"cat":"JAM","delay":30}]}""")!!
        val w = RouteLine.jamWindow(j, RouteLine.progress(j, lat(200.0), 100.5), 1000.0)[0].second
        listOf(200.0, 500.0, 1000.0, 1200.0).forEachIndexed { i, m -> assertEquals(lat(m), w[i][0], 1e-6) }
        assertEquals(4, w.size)
    }

    @Test fun jamsToJs_format() {
        assertEquals("[]", RouteLine.jamsToJs(emptyList()))
        assertEquals("[[2,[[13.80000,100.50000],[13.80100,100.50000]]]]", RouteLine.jamsToJs(listOf(2 to listOf(doubleArrayOf(13.8, 100.5), doubleArrayOf(13.801, 100.5)))))
    }

    @Test fun core_sendsJamsWithTheLine_logsCountAndDelay_noJamsNoChange() {
        core.setDest(lat(1500.0), 100.5, "home", 0)
        fun fixJ(m: Double, t: Long) = core.onFix(lat(m), 100.5, 40.0, 0.0, nav("5 นาที · 1.5 กม. · จะมาถึง 17:01 น."), t)
        fixJ(0.0, 2000)
        core.onResult(reqs[0], jr, null, 300)
        assertEquals(2, rows.last()["traffic"]); assertEquals(90, rows.last()["delay"])
        fixJ(100.0, 2300)
        assertTrue(core.jamsJs.startsWith("[[2,[[13.80452,100.50000],"))
        val v = core.version
        fixJ(110.0, 2600) // < 30 m further: nothing re-sent
        assertEquals(v, core.version)
        fixJ(150.0, 2900) // trimmed again, the jam start is still ahead
        assertEquals(v + 1, core.version)
        // a route with no jams: row says 0, jams stay empty
        val c2 = RouteLine.Core({ reqs += it }, { true }, { rows += it })
        c2.setDest(13.80904, 100.50925, "home", 0)
        c2.onFix(13.8, 100.5, 40.0, 0.0, nav(), 2000)
        c2.onResult(reqs.last(), r, null, 10)
        assertEquals(0, rows.last()["traffic"]); assertEquals(0, rows.last()["delay"])
        c2.onFix(13.8001, 100.5, 40.0, 0.0, nav(), 2300)
        assertEquals("[]", c2.jamsJs)
    }

    // ---- plan 107: junction picture. Synthetic fixtures (availability / ordering, not road coordinates): the line goes north 999 m, then east ~1 km ----

    private val lanes4 = """{"d":["STRAIGHT","STRAIGHT","STRAIGHT","U_TURN_RIGHT"],"f":[0,1,2]}""" // fixture 1: first three continue, the last one U-turns
    private val lanes3 = """{"d":["STRAIGHT","STRAIGHT","RIGHT"],"f":[2]}""" // fixture 2: only the right lane takes the exit
    private fun g(kind: String, lanes: String? = null, stepM: Long? = 1000, road: String? = "ถนน", then: String? = null, thenM: Long? = null) =
        RouteLine.Google(kind, stepM, road, then, thenM, lanes, "$kind:$stepM:$road")
    private fun route(vararg st: RouteLine.Step, lanes: List<RouteLine.Lanes> = emptyList()) = RouteLine.Route(r.lat, r.lon, emptyList(), st.toList(), lanes)
    private fun jv(rt: RouteLine.Route, along: Double, maps: Int?, g: RouteLine.Google?, hd: Double? = 5.0, road: String? = "ถนน", id: Int = 1) =
        RouteLine.junction(rt, id, "trip", along, maps, g, hd, road)

    @Test fun junction_fixture1_throughWithARestrictedLane() {
        val rt = route(RouteLine.Step("STRAIGHT", 700.0))
        val j = jv(rt, 200.0, 500, g("straight", lanes4, 900))!!
        val o = org.json.JSONObject(j.js)
        assertEquals("straight", o.getString("m")); assertEquals(0.0, o.getDouble("b"), 1.0) // travelling north, picture frame: up
        assertEquals(700.0, j.at, 0.0)
        val l = o.getJSONObject("l"); assertEquals(4, l.getJSONArray("d").length()); assertEquals("[0,1,2]", l.getJSONArray("f").toString())
        assertEquals("ถนน", o.getString("r"))
        val a = o.getJSONArray("a"); val c = o.getJSONArray("c")
        assertEquals(c.getDouble(0), a.getJSONArray(a.length() - 1).getDouble(0), 1e-9) // the approach ends at the junction point
        assertEquals(13.8 + 480 * dLat, a.getJSONArray(0).getDouble(0), 2e-5)              // 220 m before it
        assertEquals(c.getDouble(0), o.getJSONArray("o").getJSONArray(0).getDouble(0), 1e-9)
        assertTrue(o.isNull("n"))
        // 501 m and 500 m: the page gate, not the matching (matching works up to 520)
        assertFalse(RouteLine.junctionVisible(501f, false)); assertTrue(RouteLine.junctionVisible(500f, false)); assertTrue(RouteLine.junctionVisible(1f, false))
        assertFalse(RouteLine.junctionVisible(0f, false)); assertFalse(RouteLine.junctionVisible(-1f, false)); assertFalse(RouteLine.junctionVisible(0f, true))
        assertTrue(RouteLine.junctionVisible(515f, true)); assertFalse(RouteLine.junctionVisible(521f, true)) // one jump in Maps' text does not flap it
        // lanes alone are not a junction: no TomTom step at that place = no picture (and the existing lane row is untouched)
        assertNull(jv(route(), 200.0, 500, g("straight", lanes4, 900)))
        assertNull(jv(route(RouteLine.Step("TURN_LEFT", 700.0)), 200.0, 500, g("straight", lanes4, 900)))
        // a step with no lanes anywhere still draws the exit, without bands
        assertTrue(org.json.JSONObject(jv(rt, 200.0, 500, g("straight", null, 900))!!.js).isNull("l"))
    }

    @Test fun junction_fixture2_rightExitWithOnlyTheRightLane() {
        val rt = route(RouteLine.Step("TURN_RIGHT", 999.0))
        assertNull(jv(rt, 399.0, 600, g("right", lanes3))) // 600 m: still the ordinary map
        val j = jv(rt, 499.0, 500, g("right", lanes3))!!
        val o = org.json.JSONObject(j.js)
        assertEquals("right", o.getString("m")); assertEquals(0.0, o.getDouble("b"), 1.0)
        assertEquals("[2]", o.getJSONObject("l").getJSONArray("f").toString())
        val c = o.getJSONArray("c"); val dep = o.getJSONArray("o")
        assertTrue(dep.getJSONArray(dep.length() - 1).getDouble(1) > c.getDouble(1)) // the departure goes east of the corner
        // the notification's next road must equal Maps' road, else no name
        assertTrue(org.json.JSONObject(jv(rt, 499.0, 500, g("right", lanes3), road = "ซอย")!!.js).isNull("r"))
        assertTrue(org.json.JSONObject(jv(rt, 499.0, 500, g("right", lanes3), road = null)!!.js).isNull("r"))
    }

    @Test fun junction_rejectsWhenInputsDisagree() {
        val rt = route(RouteLine.Step("TURN_RIGHT", 999.0))
        val gr = g("right", lanes3)
        for (m in listOf(0, -1, 521, 700)) assertNull(m.toString(), jv(rt, 499.0, m, gr))
        assertNull(jv(rt, 499.0, null, gr)); assertNull(jv(rt, 499.0, 500, null))
        assertNull(jv(rt, 499.0, 500, g("left", lanes3)))                // Maps says left, TomTom says right
        assertNull(jv(rt, 499.0, 500, g("sright", lanes3)))              // slight vs full turn is not the same exit
        assertNull(jv(rt, 499.0, 500, gr, hd = 90.0))                    // not driving along the line
        assertNotNull(jv(rt, 499.0, 500, gr, hd = null))                 // parked: no heading to judge
        assertNull(jv(rt, 499.0, 500, g("right", lanes3, stepM = 300)))  // Maps' step is shorter than the distance: data of another step
        assertNull(jv(rt, 499.0, 400, gr))                               // target 899 vs 999: outside max(40 m, 20 %) = 80 m
        assertNotNull(jv(rt, 499.0, 440, gr))                            // 939 vs 999: inside
        assertNull(jv(rt, 1010.0, 400, gr))                              // already passed
        assertNull(jv(route(RouteLine.Step("TURN_RIGHT", 4.0)), 0.0, 4, gr)) // at the very start of the line
        assertNull(jv(route(RouteLine.Step("TURN_RIGHT", 1995.0)), 1500.0, 495, gr)) // at its very end
        // parallel roads: two steps of the same kind inside the window = no guess which one Maps means
        assertNull(jv(route(RouteLine.Step("TURN_RIGHT", 960.0), RouteLine.Step("KEEP_RIGHT", 1030.0), RouteLine.Step("TURN_RIGHT", 1040.0)), 499.0, 500, gr))
        assertNull(jv(route(RouteLine.Step("TURN_RIGHT", 960.0), RouteLine.Step("TURN_RIGHT", 1030.0)), 499.0, 500, gr))
        // …but a different kind next door does not hide the right one
        assertNotNull(jv(route(RouteLine.Step("TURN_LEFT", 1030.0), RouteLine.Step("TURN_RIGHT", 999.0)), 499.0, 500, gr))
        assertNull(jv(route(RouteLine.Step("ROUNDABOUT_LEFT", 999.0)), 499.0, 500, g("right")))
    }

    @Test fun junction_pairOnlyWhenBothMapsAndTomTomAgree() {
        val rt = route(RouteLine.Step("TURN_RIGHT", 999.0), RouteLine.Step("TURN_LEFT", 1089.0))
        val both = org.json.JSONObject(jv(rt, 499.0, 500, g("right", lanes3, then = "left", thenM = 90))!!.js)
        val n = both.getJSONObject("n"); assertEquals("left", n.getString("m")); assertEquals(90, n.getInt("s"))
        val dep = both.getJSONArray("o"); assertEquals(r.lon[2] > 0, true)
        assertTrue(dep.getJSONArray(dep.length() - 1).getDouble(1) > n.getJSONArray("c").getDouble(1)) // the line continues 80 m past the second turn
        // Maps' own gap disagrees / names another direction / has no then: the first junction stays, alone and cut short of the next turn
        for (gg in listOf(g("right", lanes3, then = "left", thenM = 300), g("right", lanes3, then = "right", thenM = 90), g("right", lanes3))) {
            val o = org.json.JSONObject(jv(rt, 499.0, 500, gg)!!.js)
            assertTrue(o.isNull("n"))
            val d = o.getJSONArray("o"); assertTrue(d.getJSONArray(d.length() - 1).getDouble(1) < n.getJSONArray("c").getDouble(1) + 1e-9)
        }
        // a second turn 200 m later is not a pair
        assertTrue(org.json.JSONObject(jv(route(RouteLine.Step("TURN_RIGHT", 999.0), RouteLine.Step("TURN_LEFT", 1200.0)), 499.0, 500, g("right", then = "left", thenM = 200))!!.js).isNull("n"))
    }

    @Test fun clip_keepsEveryVertexAndStaysInsideTheLine() {
        val c = RouteLine.clip(r, 900.0, 1100.0)
        assertEquals(3, c.size); assertEquals(r.lat[1], c[1][0], 1e-12); assertEquals(r.lon[1], c[1][1], 1e-12) // the corner is kept
        assertEquals(13.8 + 900 * dLat, c[0][0], 2e-5)
        assertEquals(r.lat[0], RouteLine.clip(r, -50.0, 20.0)[0][0], 1e-12)                                   // clamped to the start
        assertEquals(r.lat[2], RouteLine.clip(r, 1900.0, 9999.0).last()[0], 1e-12)                            // …and the end
        assertTrue(RouteLine.clip(r, 100.0, 100.5).isEmpty()); assertTrue(RouteLine.clip(r, 3000.0, 4000.0).isEmpty())
    }

    /** A fix [m] metres up the line; Maps' remaining km follows the car, so the line keeps agreeing with Maps. */
    private fun jfix(m: Double, t: Long, title: String?, google: RouteLine.Google?, snap: NavState.Snap = NavState.Snap("k", title, "ถนน", "5 นาที · ${"%.1f".format(java.util.Locale.US, (2000 - m) / 1000)} กม. · จะมาถึง 17:01 น.")) =
        core.onFix(13.8 + m * dLat, 100.5, 40.0, 0.0, snap, t, google)
    private fun startWith(rt: RouteLine.Route) { core.setDest(13.80904, 100.50925, "home", 0); fix(0.0, 1000); core.onResult(reqs[0], rt, null, 1) }

    @Test fun core_junctionFollowsTheStateAndClearsAtOnce() {
        val rt = route(RouteLine.Step("STRAIGHT", 700.0), RouteLine.Step("STRAIGHT", 1300.0))
        startWith(rt)
        val st = g("straight", lanes4, 900)
        jfix(200.0, 2000, "500 ม.", st)
        val first = core.junctionKey!!; val js = core.junctionJs!!
        jfix(205.0, 2300, "495 ม.", st) // the next GPS fix: the same picture, no new row
        assertEquals(js, core.junctionJs); assertEquals(1, whats().count { it == "junction" })
        // Google's data went (stale / unproven maneuver): gone at once, and back when it returns (data arriving late inside the window)
        jfix(210.0, 2600, "490 ม.", null); assertNull(core.junctionJs)
        jfix(215.0, 2900, "485 ม.", st); assertEquals(first, core.junctionKey)
        // Maps' rerouting frame: gone before any new route exists
        jfix(220.0, 3200, TurnText.REROUTING, st, NavState.Snap("k", TurnText.REROUTING, null, null)); assertNull(core.junctionJs)
        // a new line of the same trip is a new generation: nothing until the next fix, then another key
        core.onResult(reqs.last(), rt, null, 1)
        assertNull(core.junctionJs)
        jfix(225.0, 40_000, "475 ม.", st)
        val regen = core.junctionKey!!; assertTrue(regen != first)
        // passed: Maps' next distance belongs to the 1300 m step, a step of the same kind and the same repeated notification text
        jfix(720.0, 41_000, "580 ม.", st); assertNull(core.junctionJs) // 20 m past the first: the next one is 580 m away, out of reach
        jfix(800.0, 41_500, "500 ม.", st)
        val third = core.junctionKey
        assertNotNull(third); assertTrue(third != first && third != regen)
        // navigation ending: no further GPS fix is needed by the page, but Core clears on its own next fix too
        jfix(730.0, 42_000, null, st, idle); assertNull(core.junctionJs)
    }

    @Test fun core_noPictureWhileARefetchIsPending() {
        startWith(route(RouteLine.Step("STRAIGHT", 700.0)))
        val st = g("straight", lanes4, 900)
        jfix(200.0, 2000, "500 ม.", st); assertTrue(core.junctionJs != null)
        // car 90 m off the line for > 10 s: off-route refetch pending, the old line is suspect
        for (t in listOf(3000L, 14_000L, 25_000L)) core.onFix(13.8 + 210 * dLat, 100.5 + 90.0 / 108_100.0, 40.0, 0.0, nav("5 นาที · 2.0 กม. · จะมาถึง 17:01 น.", "490 ม."), t, st)
        assertNull(core.junctionJs)
    }

    @Test fun junctionSender_confirmsRetriesAndResendsAfterAWebViewRestart() {
        val s = RouteLine.JunctionSender()
        assertTrue(s.due(null)); assertFalse(s.shown)         // a fresh page is told "none" once
        s.sent(null); assertFalse(s.due(null))
        assertTrue(s.due("{p}")); s.sent("{p}"); assertTrue(s.shown); assertFalse(s.due("{p}"))
        s.reset()                                              // page lost / reloaded mid-approach (renderer gone, JS not ready)
        assertTrue(s.due("{p}")); assertFalse(s.shown)
        s.sent("{p}"); assertTrue(s.due(null)); s.sent(null); assertFalse(s.shown) // nav end clears it
    }

    @Test fun junctionSender_stayLimitBelongsToTheJunctionShown() {
        val s = RouteLine.JunctionSender()
        s.sent("{a}", "A")
        assertTrue(s.shows("A")); assertFalse(s.shows("B")); assertFalse(s.shows(null))
        assertTrue(RouteLine.junctionVisible(515f, s.shows("A")))   // the shown junction keeps its 520 m stay
        assertFalse(RouteLine.junctionVisible(515f, s.shows("B")))  // a replacing junction enters at 500 m
        s.sent(null, "A"); assertFalse(s.shows("A"))                 // cleared: no stay for anyone
        s.sent("{a}", "A"); s.reset(); assertFalse(s.shows("A"))
    }

    @Test fun navState_googleIsBoundToTheNotificationAndFresh() {
        val snap = NavState.Snap("k", "500 ม.", "ถนน", "x", null, "abc")
        NavState.set(snap)
        try {
            val gg = g("right")
            NavState.setGoogle(gg, 1000)
            assertEquals(gg, NavState.google(snap, 1000)); assertEquals(gg, NavState.google(snap, 9000))
            assertNull(NavState.google(snap, 9001))                                   // navinfo stopped: 8 s
            assertNull(NavState.google(snap.copy(iconHash = "other"), 1000))          // another maneuver
            assertNull(NavState.google(snap.copy(text = "ซอย"), 1000))
            assertNull(NavState.google(NavState.Snap(), 1000))                        // nothing guiding
            NavState.setGoogle(null, 1000); assertNull(NavState.google(snap, 1000))
        } finally { NavState.clear("k") }
    }
}
