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

    @Test fun guide_keepsItsStep_whileMapsRoundedDistanceWanders() { // car 2026-12-13: two steps 23 m apart, the chip flipped every 2 s for 3 min
        val rt = RouteLine.Route(r.lat, r.lon, emptyList(),
            listOf(RouteLine.Step("BEAR_LEFT", 1000.0), RouteLine.Step("MERGE", 1023.0), RouteLine.Step("KEEP_RIGHT", 1400.0)), emptyList())
        val a = RouteLine.guide(rt, 240.0, 750)!!            // target 990: the first step
        assertEquals("BEAR_LEFT", a.cur)
        assertEquals("BEAR_LEFT", RouteLine.guide(rt, 270.0, 750, a.at)!!.cur) // target 1020 is nearer the second; Maps still shows "750"
        assertEquals("MERGE", RouteLine.guide(rt, 270.0, 750)!!.cur)           // with nothing kept: the nearest
        assertEquals("MERGE", RouteLine.guide(rt, 1035.0, 5, a.at)!!.cur)      // the kept step is passed: the next one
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


    // ---- plan 116: the destination is a pin checked against Maps, never a text matched by containment ----

    private val geos = ArrayList<RouteLine.GeoReq>()
    private val saved = ArrayList<RouteLine.Pin>()
    private var book = listOf<RouteLine.Pin>()
    private val mc = RouteLine.Core({ reqs += it }, { net }, { rows += it }, { book }, { saved += it }, { geos += it })
    private fun pin(vararg names: String, m: Double = 1500.0, id: String? = null, src: String = "book", east: Double = 0.0) =
        RouteLine.Pin(names.map(RouteLine::norm).toCollection(LinkedHashSet()), 13.8 + m * dLat, 100.5 + east / 108_100.0, id, src)
    private fun hit(m: Double, id: String = "ChIJexample0123456", east: Double = 0.0, kind: String = "google") =
        RouteLine.GeoHit("ร้านตัวอย่าง", 13.8 + m * dLat, 100.5 + east / 108_100.0, kind, 3, id, "12 ถนนตัวอย่าง")
    /** Route [m] metres long (straight north from the car) with Google's text / step lengths / minutes. */
    private fun rt(m: Double, desc: String = "", gsteps: List<Int> = emptyList(), sec: Int = 0, src: String = "google") =
        RouteLine.parse("""{"pts":[[13.8,100.5],[${13.8 + m * dLat},100.5]],"src":"$src","desc":${org.json.JSONObject.quote(desc)},"gsteps":$gsteps,"sec":$sec}""")!!
    private fun dirs(dest: String, via: List<String> = emptyList(), loaded: Boolean = true, origin: String = "ตำแหน่งของคุณ", tolls: Boolean? = null) =
        LauncherTap.Directions(origin, dest, loaded, 1700, 6, 15, via, null, tolls)
    private fun sub(km: String, min: Int = 5) = "$min นาที · $km · จะมาถึง 17:01 น."
    private fun first(key: String? = null, km: String = "1.7 กม.", t: Long = 1000, nav: RouteLine.NavInfo? = null, min: Int = 5) {
        key?.let { mc.onDirections(dirs(it), 0) }
        mc.onFix(13.8, 100.5, 0.0, 0.0, nav(sub = sub(km, min)), t, null, nav)
    }
    private fun geoAnswer(vararg hits: RouteLine.GeoHit, gerr: String? = null, gused: Int = 0, t: Long = 1500) = mc.onGeocode(geos.last(), hits.toList(), null, 100, t, gerr, gused)
    private fun answer(i: Int, route: RouteLine.Route) = mc.onResult(reqs[i], route, null, 50)
    private fun end(): String? = rows.lastOrNull { it["what"] == "end" }?.get("why") as String?
    private fun pinRows() = rows.filter { it["what"] == "pin" }

    @Test fun reading_aloneMakesNoRequest_andNothingIsSpentBeforeGuidance() {
        mc.onDirections(dirs("ร้านตัวอย่าง"), 0)
        assertTrue(reqs.isEmpty() && geos.isEmpty())
        mc.onFix(13.8, 100.5, 0.0, 0.0, idle, 500) // Maps open, not guiding
        assertTrue(reqs.isEmpty() && geos.isEmpty())
    }

    @Test fun key_labelWithAddress_isSplitByStructure() {
        assertEquals(listOf("ป้ายตัวอย่าง (12 ถนนตัวอย่าง)", "ป้ายตัวอย่าง", "12 ถนนตัวอย่าง"), RouteLine.parts("ป้ายตัวอย่าง (12 ถนนตัวอย่าง)"))
        assertEquals(listOf("ร้านตัวอย่าง (สาขา 2)", "ร้านตัวอย่าง", "สาขา 2"), RouteLine.parts("ร้านตัวอย่าง (สาขา 2)"))
        assertEquals(listOf("ตลาดตัวอย่าง"), RouteLine.parts("ตลาดตัวอย่าง"))
        assertEquals(listOf("()"), RouteLine.parts("()"))
    }

    @Test fun mapsTrip_shortLabel_neverMatchesByContainment() { // car log 2026-12-12 case 1
        book = listOf(pin("ร้านบ้านตัวอย่าง สาขา 2", m = 9500.0))
        first("บ้าน")
        assertTrue(reqs.isEmpty())              // no route request to that pin
        assertEquals(1, geos.size); assertEquals("บ้าน", geos[0].q)
    }

    @Test fun mapsTrip_unverifiedPinUnderTheCar_isNotArrival() { // car log 2026-12-12 case 2
        book = listOf(pin("ตลาดตัวอย่าง", "ซอย หมู่บ้านตัวอย่าง", m = 0.0))
        first("บ้าน")
        assertTrue(rows.none { it["why"] == "arrived" }); assertFalse(mc.hasDest); assertTrue(reqs.isEmpty())
        assertEquals(1, geos.size)
    }

    @Test fun mapsTrip_bookHitThatFails_fallsThroughToGoogle() {
        book = listOf(pin("ร้านตัวอย่าง"))
        first("ร้านตัวอย่าง")
        assertEquals(1, reqs.size); assertEquals(0, reqs[0].cand); assertTrue(geos.isEmpty()) // the book pin is checked first
        answer(0, rt(9000.0))
        assertEquals(1, geos.size)             // not name_not_found: Google is asked
        assertNull(end())
    }

    @Test fun bookPin_isOnlyASpeedUp() {
        book = listOf(pin("ร้านตัวอย่าง", m = 900.0))
        first("ร้านตัวอย่าง")
        answer(0, rt(9000.0)); geoAnswer(hit(1500.0, id = "ChIJgoogle01234567"))
        answer(1, rt(1700.0))
        assertTrue(mc.hasDest)
        assertEquals("google", rows.last { it["what"] == "dest" }["why"])
    }

    @Test fun bookHit_whenItAgrees_isUsedWithNoGoogleCall() {
        book = listOf(pin("ร้านตัวอย่าง", id = "ChIJbook0123456789"))
        first("ร้านตัวอย่าง")
        assertEquals("ChIJbook0123456789", reqs[0].toId)
        answer(0, rt(1700.0))
        assertTrue(mc.hasDest); assertTrue(geos.isEmpty())
    }

    @Test fun noName_noGuess() {
        book = listOf(pin("ร้านตัวอย่าง"))
        first(null)
        assertTrue(reqs.isEmpty() && geos.isEmpty()); assertEquals("no_name", end())
        first(null, t = 2000) // asked again on the next fix: still nothing, the row is logged once
        assertEquals(1, rows.count { it["what"] == "end" })
    }

    @Test fun reading_notATrip_doesNotReplaceTheKey() {
        mc.onDirections(dirs("ร้านตัวอย่าง"), 0)
        mc.onDirections(dirs("บ้าน", loaded = false), 100)                  // loading state
        mc.onDirections(dirs("ตำแหน่งของคุณ"), 200)                          // Maps' own text
        mc.onDirections(dirs("ตลาดตัวอย่าง", origin = "บ้าน (12 ซอยตัวอย่าง 3)"), 300) // a route between two other places
        first()
        assertEquals("ร้านตัวอย่าง", geos[0].q)
    }

    @Test fun navinfoText_beatsAStaleScreenName_andAChangeIsANewDestination() {
        mc.onDirections(dirs("ที่อื่นตัวอย่าง"), 0)
        first(nav = RouteLine.NavInfo("ร้านตัวอย่าง", null), t = 300_000)
        assertEquals("ร้านตัวอย่าง", geos[0].q); assertEquals("navinfo", rows.last { it["what"] == "key" }["from"])
        geoAnswer(hit(1500.0), t = 300_500); answer(0, rt(1700.0))
        mc.onFix(13.8, 100.5, 0.0, 0.0, nav(sub = sub("1.7 กม.")), 301_000, null, RouteLine.NavInfo("ร้านตัวอย่าง", null))
        assertTrue(mc.hasDest)
        mc.onFix(13.8, 100.5, 0.0, 0.0, nav(sub = sub("1.7 กม.")), 302_000, null, RouteLine.NavInfo("โลตัสตัวอย่าง", null))
        assertEquals("navinfo", rows.last { it["what"] == "dest_changed" }["why"]); assertFalse(mc.hasDest)
    }

    @Test fun screenReadingThatDisagreesWithTheResolvedKey_isANewDestination() {
        first("ที่ทำงาน (ร้านกาแฟ)")
        geoAnswer(hit(1500.0)); answer(0, rt(1700.0))
        mc.onFix(13.8, 100.5, 20.0, 0.0, nav(sub = sub("1.7 กม.")), 2000)
        assertTrue(mc.hasDest)
        mc.onDirections(dirs("โลตัสตัวอย่าง"), 62_500)
        mc.onFix(13.8 + 20 * dLat, 100.5, 20.0, 0.0, nav(sub = sub("1.7 กม.")), 63_000)
        assertEquals("screen", rows.last { it["what"] == "dest_changed" }["why"]); assertFalse(mc.hasDest)
        mc.onFix(13.8 + 30 * dLat, 100.5, 20.0, 0.0, nav(sub = sub("1.7 กม.")), 64_000)
        assertEquals(2, geos.size); assertEquals("โลตัสตัวอย่าง", geos[1].q)
    }

    @Test fun coordsInText_areThePin() {
        first("13.80900, 100.50000")
        assertTrue(geos.isEmpty())
        assertEquals(1, reqs.size); assertEquals(13.809, reqs[0].toLat, 1e-9)
        answer(0, rt(1700.0, src = "tomtom")) // a coordinate pin may use a TomTom line
        assertTrue(mc.hasDest)
        assertTrue(rows.none { it.values.any { v -> v is String && v.contains("13.809") } }) // no raw coordinates in the log
    }

    @Test fun plusCodeAndCoord_parsing() {
        val (la, lo) = RouteLine.coordIn("7P52RG22+22")!!
        assertEquals(13.8, la, 1e-3); assertEquals(100.5, lo, 1e-3)
        assertEquals(13.8 to 100.5, RouteLine.coordIn("13.8000, 100.5000"))
        assertNull(RouteLine.coordIn("48.85660, 2.35220"))           // not Thailand
        assertNull(RouteLine.coordIn("ซอย 12 ถนนตัวอย่าง 3.5"))
        assertNull(RouteLine.coordIn("ร้านตัวอย่าง"))
    }

    @Test fun googleId_goesToTheRoute() {
        first("ร้านตัวอย่าง"); geoAnswer(hit(1500.0, id = "ChIJexample0123456"))
        assertEquals("ChIJexample0123456", reqs[0].toId); assertEquals(5, reqs[0].min)
        answer(0, rt(1700.0))
        mc.onFix(13.8, 100.5, 0.0, 0.0, nav(sub = sub("1.7 กม.")), 3000)
        mc.onFix(13.8, 100.5, 40.0, 0.0, nav(sub = sub("1.7 กม.")), 40_000, null, null) // a later refetch keeps the place id
        mc.onFix(13.8 + 600 * dLat, 100.5 + 300 / 108_100.0, 40.0, 0.0, nav(sub = sub("1.7 กม.")), 41_000)
        assertTrue(reqs.drop(1).all { it.toId == "ChIJexample0123456" })
    }

    @Test fun log_hasNoPlaceIdAndNoCoordinates() {
        first("ร้านตัวอย่าง"); geoAnswer(hit(1500.0, id = "ChIJsecret012345678"))
        answer(0, rt(1700.0))
        val all = rows.joinToString { it.toString() }
        assertFalse(all.contains("ChIJsecret")); assertFalse(all.contains("13.8")); assertFalse(all.contains("100.5"))
        assertTrue(pinRows().isNotEmpty() && pinRows().all { it["hasId"] != null || it["why"] == "far" })
    }

    // ---- first trip: no pin learned, the line must still be right ----

    @Test fun firstTrip_nameWithBracket_innerPartIsNotAsked() {
        first("ตลาดตัวอย่าง (ตลาดกลางคืน)", km = "3.4 กม.")
        assertEquals(1, geos.size); assertEquals("ตลาดตัวอย่าง (ตลาดกลางคืน)", geos[0].q)
        geoAnswer(hit(743.0)); answer(0, rt(3380.0))
        assertTrue(mc.hasDest); assertEquals(1, geos.size); assertNull(end())
    }

    @Test fun firstTrip_homeLabelWithAddress_getsTheLine() {
        first("บ้าน (12 ซอยตัวอย่าง 3)")
        assertEquals("บ้าน (12 ซอยตัวอย่าง 3)", geos[0].q)
        geoAnswer()                                  // the whole text finds nothing
        assertEquals(2, geos.size); assertEquals("12 ซอยตัวอย่าง 3", geos[1].q)
        geoAnswer(hit(1500.0)); answer(0, rt(1680.0))
        assertTrue(mc.hasDest)
        assertTrue(geos.none { it.q == "บ้าน" })    // the short label is never sent to Places
    }

    @Test fun firstTrip_searchedPlace_getsTheLine_withSourceInTheLog() {
        first("ตลาดตัวอย่าง", km = "3.4 กม.")
        geoAnswer(hit(743.0)); answer(0, rt(3380.0))
        assertTrue(mc.hasDest)
        val p = pinRows().single { it["ok"] == true }
        assertEquals("google", p["src"]); assertEquals(3380, p["route"]); assertEquals(3400, p["maps"])
        mc.onFix(13.8, 100.5, 20.0, 0.0, nav(sub = sub("3.4 กม.")), 3000)
        mc.onFix(13.8 + 30 * dLat, 100.5, 20.0, 0.0, nav(sub = sub("3.4 กม.")), 4000)
        assertEquals(1, reqs.size)          // the winning answer IS the line: no second /route call
        assertTrue(mc.js != "[]")
    }

    @Test fun firstTrip_twoBranchesSameKm_roadsDecide() {
        mc.onDirections(dirs("ร้านตัวอย่าง", via = listOf("ถนนสอง")), 0)
        first(km = "3.4 กม.")
        geoAnswer(hit(1000.0, id = "ChIJbranchOne000001"), hit(1000.0, id = "ChIJbranchTwo000002", east = 900.0))
        answer(0, rt(3400.0, desc = "via ถนนหนึ่ง")); answer(1, rt(3400.0, desc = "via ถนนสอง"))
        assertTrue(mc.hasDest)
        val ok = pinRows().single { it["ok"] == true }
        assertEquals(3400, ok["route"]); assertTrue(ok["sig"].toString().contains("roads"))
        assertEquals(listOf(false, true), pinRows().map { it["ok"] }) // the second branch (the one whose roads match) won
        mc.onFix(13.8, 100.5, 20.0, 0.0, nav(sub = sub("3.4 กม.")), 40_000)
        mc.onFix(13.8, 100.5, 20.0, 0.0, NavState.Snap("k", TurnText.REROUTING, null, sub("3.4 กม.")), 41_000)
        mc.onFix(13.8, 100.5, 20.0, 0.0, nav(sub = sub("3.4 กม.")), 42_000)
        assertEquals("ChIJbranchTwo000002", reqs.last().toId) // a refetch goes to the winner's place id
    }

    @Test fun firstTrip_twoBranchesSameEverything_drawNothing() {
        first("ร้านตัวอย่าง", km = "3.4 กม.")
        geoAnswer(hit(1000.0, id = "ChIJbranchOne000001"), hit(1000.0, id = "ChIJbranchTwo000002", east = 900.0))
        answer(0, rt(3400.0)); answer(1, rt(3400.0))
        assertFalse(mc.hasDest); assertEquals("ambiguous", end()); assertEquals("[]", mc.js)
        assertEquals(1, geos.size) // a tie is not retried with another query
    }

    @Test fun firstTrip_kmOffBy300_isNotAcceptedAmongOthers() {
        first("ร้านตัวอย่าง")
        geoAnswer(hit(1500.0, id = "ChIJbranchOne000001"), hit(1500.0, id = "ChIJbranchTwo000002", east = 900.0))
        answer(0, rt(2000.0)); answer(1, rt(1700.0))
        assertTrue(mc.hasDest)
        assertEquals(2, rows.count { it["what"] == "pin" }); assertEquals(1700, pinRows().single { it["ok"] == true }["route"])
    }

    @Test fun firstTrip_addressPointAlongTheRoad_isCut() {
        mc.onDirections(dirs("บ้าน (12 ซอยตัวอย่าง 3)", via = listOf("ถนนตัวอย่าง")), 0)
        first(); geoAnswer(); geoAnswer(hit(1500.0))
        answer(0, rt(1950.0, desc = "via ถนนตัวอย่าง"))
        assertTrue(mc.hasDest)
        assertEquals(250, pinRows().single { it["ok"] == true }["cut"])
        mc.onFix(13.8, 100.5, 20.0, 0.0, nav(sub = sub("1.7 กม.")), 3000)
        assertTrue(mc.js != "[]")
        assertTrue(mc.js.contains(String.format(java.util.Locale.US, "%.5f", 13.8 + 1700 * dLat))) // the line ends at Maps' 1.7 km
        assertFalse(mc.js.contains(String.format(java.util.Locale.US, "%.5f", 13.8 + 1950 * dLat)))
    }

    @Test fun firstTrip_nearMissWithoutAgreeingRoads_isNotAccepted() {
        first("ร้านตัวอย่าง"); geoAnswer(hit(1500.0))
        answer(0, rt(1950.0, desc = "via ถนนอื่น"))
        assertFalse(mc.hasDest); assertEquals("no_fit", end())
    }

    @Test fun quota_noPinFromTomTomLength() {
        first("ร้านตัวอย่าง"); geoAnswer(hit(1500.0))
        answer(0, rt(1700.0, src = "tomtom"))
        assertFalse(mc.hasDest)
        // …but a pin the app already trusts still gets the TomTom line
        val c = RouteLine.Core({ reqs += it }, { true }, { rows += it }, { listOf(pin("ร้านตัวอย่าง")) }, {}, {})
        reqs.clear()
        c.onDirections(dirs("ร้านตัวอย่าง"), 0); c.onFix(13.8, 100.5, 0.0, 0.0, nav(sub = sub("1.7 กม.")), 1000)
        c.onResult(reqs[0], rt(1700.0, src = "tomtom"), null, 10)
        assertTrue(c.hasDest)
    }

    @Test fun busyDay_twoCandidatesInsteadOfThree() {
        first("ร้านตัวอย่าง")
        geoAnswer(hit(1500.0, "ChIJone00000000001"), hit(1500.0, "ChIJtwo00000000002", east = 500.0), hit(1500.0, "ChIJthree000000003", east = -500.0), gused = 101)
        answer(0, rt(9000.0)); answer(1, rt(9000.0))
        assertEquals(2, reqs.size)
    }

    @Test fun hitsWithin150m_areOneCandidate_andFarHitsAreNotChecked() {
        first("ร้านตัวอย่าง")
        geoAnswer(hit(1500.0, "ChIJone00000000001"), hit(1500.0, "ChIJtwo00000000002", east = 100.0), hit(9000.0, "ChIJfar00000000003"))
        assertEquals(1, reqs.size) // the second is the same place, the third is farther than Maps' road
    }

    @Test fun zeroHits_endsNameNotFound_andShowsTheCard() {
        first("ร้านตัวอย่าง"); geoAnswer()
        assertEquals("name_not_found", end()); assertEquals(RouteLine.Status.NotFound("name_not_found"), mc.status)
    }

    @Test fun noNet_noLookup() {
        net = false
        first("ร้านตัวอย่าง")
        assertTrue(geos.isEmpty()); assertEquals("no_net", end())
    }

    @Test fun lateGeocodeAnswerForAnEndedNavigation_isIgnored() {
        first("ร้านตัวอย่าง")
        mc.onFix(13.8, 100.5, 0.0, 0.0, idle, 2000)   // Maps stopped guiding
        geoAnswer(hit(1500.0), t = 2500)
        assertTrue(reqs.isEmpty()); assertFalse(mc.hasDest)
    }


    // ---- review fixes: fail closed, one call at a time, re-check every line, what an arrival saves ----

    private fun fail(i: Int) = mc.onResult(reqs[i], null, "http 500", 50)

    @Test fun candidates_areFetchedOneAtATime() { // the Worker's daily counter is read-modify-write: parallel calls undercount
        first("ร้านตัวอย่าง")
        geoAnswer(hit(1500.0, "ChIJone00000000001"), hit(1500.0, "ChIJtwo00000000002", east = 500.0), hit(1500.0, "ChIJthree000000003", east = -500.0))
        assertEquals(1, reqs.size)
        answer(0, rt(9000.0)); assertEquals(2, reqs.size)
        answer(1, rt(9000.0)); assertEquals(3, reqs.size)
        answer(2, rt(1700.0))
        assertTrue(mc.hasDest); assertEquals(listOf(0, 1, 2), reqs.map { it.cand })
    }

    @Test fun siblingWhoseRouteFailed_blocksAcceptance() {
        first("ร้านตัวอย่าง")
        geoAnswer(hit(1500.0, "ChIJone00000000001"), hit(1500.0, "ChIJtwo00000000002", east = 900.0))
        answer(0, rt(1700.0)); fail(1) // the second could be the place Maps goes to: unknown = no pick
        assertFalse(mc.hasDest); assertEquals("incomplete", end()); assertEquals("[]", mc.js)
        assertEquals(1, geos.size) // and no other query is tried after it
    }

    @Test fun siblingWithOnlyATomTomLength_blocksAcceptance() {
        first("ร้านตัวอย่าง")
        geoAnswer(hit(1500.0, "ChIJone00000000001"), hit(1500.0, "ChIJtwo00000000002", east = 900.0))
        answer(0, rt(1700.0)); answer(1, rt(1700.0, src = "tomtom"))
        assertFalse(mc.hasDest); assertEquals("incomplete", end())
    }

    @Test fun decide_unknownSibling_isIncomplete() {
        val m = RouteLine.Maps(1700)
        assertEquals("incomplete", RouteLine.decide(listOf(ev(rt(1700.0)), ev(null, east = 900.0)), m).why)
        assertNull(RouteLine.decide(listOf(ev(null), ev(rt(1700.0), east = 900.0)), m).pick)
    }

    private fun rerouteAt(t: Long, km: String = "1.7 กม.") {
        mc.onFix(13.8, 100.5, 20.0, 0.0, NavState.Snap("k", TurnText.REROUTING, null, sub(km)), t)
        mc.onFix(13.8, 100.5, 20.0, 0.0, nav(sub = sub(km)), t + 1000)
    }

    @Test fun acceptedPin_isRecheckedOnEveryNewLine() {
        first("ร้านตัวอย่าง"); geoAnswer(hit(1500.0)); answer(0, rt(1700.0))
        mc.onFix(13.8, 100.5, 20.0, 0.0, nav(sub = sub("1.7 กม.")), 2000)
        rerouteAt(40_000)
        assertEquals(2, reqs.size); assertEquals("reroute", reqs[1].why)
        answer(1, rt(1750.0))                        // agrees: kept
        assertTrue(mc.hasDest)
        rerouteAt(80_000)
        answer(2, rt(4200.0))                        // Google now says 4.2 km to that pin while Maps says 1.7: it was the wrong place
        assertFalse(mc.hasDest); assertEquals("recheck", end()); assertEquals("[]", mc.js)
        assertEquals(false, pinRows().last()["ok"]); assertEquals("recheck", pinRows().last()["why"])
        mc.onFix(13.8, 100.5, 20.0, 0.0, nav(sub = sub("1.7 กม.")), 90_000)
        assertEquals(3, reqs.size); assertEquals(1, geos.size) // no new guess on the same trip
    }

    @Test fun appDestination_isNotRechecked() { // ⌂ home / voice / phone: the point is known, only the drawing is gated
        mc.setDest(13.8 + 1500 * dLat, 100.5, "home", 0)
        mc.onFix(13.8, 100.5, 20.0, 0.0, nav(sub = sub("1.7 กม.")), 1000)
        mc.onResult(reqs[0], rt(4200.0), null, 50)
        assertTrue(mc.hasDest)
    }

    @Test fun arrival_unresolvedTrip_savesTheNavinfoKeyOnly() {
        val ni = RouteLine.NavInfo("ร้านตัวอย่าง (สาขา 2)", null)
        first(nav = ni); geoAnswer()                 // nothing found: no line, but Maps still guides there
        val at = 13.8 + 1480 * dLat
        mc.onFix(at, 100.5, 5.0, 0.0, arr("ศาลาตัวอย่าง"), 600_000, null, ni)
        mc.onFix(at, 100.5, 0.0, 0.0, idle, 601_000)
        assertEquals(setOf("ศาลาตัวอย่าง", "ร้านตัวอย่าง (สาขา 2)", "ร้านตัวอย่าง"), saved.single().names)
        assertNull(saved.single().id)
    }

    @Test fun arrival_unresolvedScreenKey_isNotSaved() { // a screen / voice text of a trip that was never verified is not an alias
        first("ร้านตัวอย่าง"); geoAnswer()
        val at = 13.8 + 1480 * dLat
        mc.onFix(at, 100.5, 5.0, 0.0, arr("ศาลาตัวอย่าง"), 600_000)
        mc.onFix(at, 100.5, 0.0, 0.0, idle, 601_000)
        assertEquals(setOf("ศาลาตัวอย่าง"), saved.single().names)
    }


    // ---- plan 116 C3: the pin from our Maps build (GuideDest) is source 1 ----

    private fun mapsLine(m: Double) = RouteLine.Route(doubleArrayOf(13.8, 13.8 + m * dLat), doubleArrayOf(100.5, 100.5), src = "maps")
    private fun hk(m: Double = 1740.0, line: Double? = 1680.0, east: Double = 0.0) = RouteLine.Hook(13.8 + m * dLat, 100.5 + east / 108_100.0, line?.let(::mapsLine), 12, 300)
    private fun hookFix(t: Long, h: RouteLine.Hook?, nav: RouteLine.NavInfo? = null, km: String = "1.7 กม.", m: Double = 0.0) =
        mc.onFix(13.8 + m * dLat, 100.5, 0.0, 0.0, nav(sub = sub(km)), t, null, nav, h)

    @Test fun hook_isSourceOne_googleLineToThatPoint_noBookNoPlaces() {
        book = listOf(pin("ร้านตัวอย่าง", m = 900.0))
        mc.onDirections(dirs("ร้านตัวอย่าง"), 0)
        val h = hk()
        hookFix(1000, h)
        assertEquals(1, reqs.size); assertEquals(13.8 + 1740 * dLat, reqs[0].toLat, 1e-9); assertNull(reqs[0].toId)
        answer(0, rt(1700.0))
        assertTrue(mc.hasDest); assertTrue(geos.isEmpty()); assertEquals(1, reqs.size)
        val p = pinRows().single()
        assertEquals("hook", p["src"]); assertEquals(true, p["ok"]); assertEquals("google", p["line"])
        hookFix(2000, h, m = 30.0)
        assertEquals("google", mc.src); assertEquals(1, reqs.size) // first trip: the line is up at the next fix, no second call
    }

    @Test fun hook_routeFails_drawsMapsOwnLine() {
        val h = hk()
        hookFix(1000, h, RouteLine.NavInfo("ร้านตัวอย่าง", null))
        fail(0)
        assertTrue(mc.hasDest); assertTrue(geos.isEmpty())
        assertEquals("maps", pinRows().single()["line"])
        hookFix(2000, h, RouteLine.NavInfo("ร้านตัวอย่าง", null), m = 30.0)
        assertEquals("maps", mc.src); assertTrue(mc.js != "[]")
    }

    @Test fun hook_googleWrongWay_mapsLineAgrees_usesMapsLine() {
        hookFix(1000, hk())
        answer(0, rt(4000.0))      // Google took another road to the same pin
        assertTrue(mc.hasDest); assertEquals("maps", pinRows().single()["line"])
    }

    @Test fun hook_thatDisagreesEverywhere_letsTheApiMatchingTakeOver() {
        mc.onDirections(dirs("ร้านตัวอย่าง"), 0)
        hookFix(1000, hk(line = 4000.0))
        answer(0, rt(4000.0))
        assertFalse(mc.hasDest)
        assertEquals(false, pinRows().single()["ok"]); assertEquals(1, geos.size); assertEquals("ร้านตัวอย่าง", geos[0].q)
    }

    @Test fun hook_farther_thanMapsRoad_isNotChecked() {
        mc.onDirections(dirs("ร้านตัวอย่าง"), 0)
        hookFix(1000, hk(m = 9000.0))
        assertTrue(reqs.isEmpty()); assertEquals(1, geos.size)
    }

    @Test fun hook_withNoTextAtAll_stillGivesTheLine() {
        hookFix(1000, hk())
        assertNull(end()); assertEquals(1, reqs.size)
        answer(0, rt(1700.0))
        assertTrue(mc.hasDest)
        hookFix(2000, hk(), RouteLine.NavInfo("ร้านตัวอย่าง", null)) // navinfo's text arrives later: not a new destination
        assertTrue(mc.hasDest); assertTrue(rows.none { it["what"] == "dest_changed" })
        assertTrue(rows.none { it.values.any { v -> v is String && (v.contains("13.81") || v.contains("100.5")) } }) // no raw coordinates in the log
    }

    @Test fun newHookMidTrip_movesAHookPin() { // the destination changed inside Maps
        hookFix(1000, hk()); answer(0, rt(1700.0))
        hookFix(2000, hk(m = 1500.0, east = 900.0))
        assertEquals("hook", rows.last { it["what"] == "dest_changed" }["why"])
        assertEquals(2, reqs.size); assertEquals(100.5 + 900 / 108_100.0, reqs[1].toLon, 1e-9)
        hookFix(3000, hk(m = 1505.0, east = 900.0))           // a new line to the same place: nothing changes
        assertEquals(1, rows.count { it["what"] == "dest_changed" })
    }

    // ---- advisor plan 002: a Maps reroute to the same place keeps the destination ----

    /** A hook trip 20 km out with Google's line drawn and Maps' 20 km seen once (so a later 31 km is a jump). */
    private fun hookTrip20(): RouteLine.Hook {
        val h1 = hk(m = 20000.0, line = 19600.0)
        hookFix(1000, h1, km = "20 กม."); answer(0, rt(19700.0)); hookFix(2000, h1, km = "20 กม.")
        assertEquals("google", mc.src)
        return h1
    }

    @Test fun hookReroute_samePlaceNewLine_keepsTheDestination_andDrawsMapsLine() { // car log 2026-12-15 18:21: 20 -> 31 km onto the expressway
        hookTrip20()
        val h2 = hk(m = 20000.0, line = 32832.0) // the same place, Maps' new line
        hookFix(40_000, h2, km = "31 กม.")
        assertTrue(mc.hasDest)
        assertTrue(rows.none { it["what"] == "dest_changed" })
        val row = rows.last { it["what"] == "reroute" }
        assertEquals("hook", row["why"]); assertEquals(31000, row["maps"]); assertEquals(20000, row["prev"]); assertEquals(32832, row["mapsLine"])
        assertEquals(1, reqs.size) // no new request
        hookFix(41_000, h2, km = "31 กม.")
        assertTrue(mc.js != "[]"); assertEquals("maps", mc.src)
        assertTrue(rows.none { it["what"] == "dest_changed" })
    }

    @Test fun hookReroute_lineThatDoesNotFit_fallsBackToTheOldRule_andResolvesAgain() {
        hookTrip20()
        val h2 = hk(m = 20000.0, line = null) // no usable line
        hookFix(40_000, h2, km = "31 กม.")
        assertEquals("jump", rows.last { it["what"] == "dest_changed" }["why"]); assertFalse(mc.hasDest)
        assertTrue(rows.none { it["what"] == "reroute" })
        hookFix(41_000, h2, km = "31 กม.") // the same hook object: it is looked at again
        assertEquals(2, reqs.size)
        answer(1, rt(31000.0))
        assertTrue(mc.hasDest)
    }

    @Test fun hookReroute_oldLineThatDoesNotFitMapsNewDistance_isNotAdopted() { // the new hook has not arrived yet: the old line is 19.6 km, Maps says 31
        val h1 = hookTrip20()
        hookFix(40_000, h1, km = "31 กม.")
        assertEquals("jump", rows.last { it["what"] == "dest_changed" }["why"]); assertFalse(mc.hasDest)
    }

    @Test fun hookReroute_shorterWay_drawsMapsLineAtOnce_thenGoogles() { // car log 2026-12-22 18:44:35: 18 -> 15 km, line gone for 32 s
        hookTrip20()
        val h2 = hk(m = 14000.0, line = 15016.0).let { RouteLine.Hook(13.8 + 20000.0 * dLat, 100.5, it.line, 2, 479) } // the same place, a shorter line
        hookFix(40_000, h2, km = "15 กม.")
        hookFix(41_000, h2, km = "15 กม.")
        assertTrue(rows.none { it["what"] == "hide" || it["what"] == "dest_changed" })
        assertEquals("maps", mc.src); assertTrue(mc.js != "[]")
        assertEquals(2, reqs.size); assertEquals("len", reqs[1].why); assertTrue(reqs[1].noTolls)
        answer(1, rt(15408.0)); hookFix(42_000, h2, km = "15 กม.")
        assertEquals("google", mc.src); assertTrue(mc.js != "[]")
        hookFix(80_000, h2, km = "15 กม."); assertEquals(2, reqs.size)
    }

    @Test fun hookReroute_shorterWay_googleDisagrees_keepsMapsLine_andTriesTheOtherTollWay() {
        hookTrip20()
        val h2 = RouteLine.Hook(13.8 + 20000.0 * dLat, 100.5, hk(line = 15016.0).line, 2, 479)
        hookFix(40_000, h2, km = "15 กม."); hookFix(41_000, h2, km = "15 กม.")
        answer(1, rt(19700.0)); hookFix(42_000, h2, km = "15 กม.")
        assertEquals("maps", mc.src); assertTrue(rows.none { it["what"] == "hide" })
        hookFix(72_000, h2, km = "15 กม.")
        assertEquals(3, reqs.size); assertFalse(reqs[2].noTolls)
    }

    // ---- the line must be on Maps' roads, not only as long (owner photo 2026-12-22 18:55: Maps turned right at Tao Pun, our line went straight on) ----

    /** [north] m north, then east, then north again up to the 15 km destination: the same length whatever [north] is. */
    private fun bend(north: Double, src: String, east: Double = 1500.0) = RouteLine.Route(
        doubleArrayOf(13.8, 13.8 + north * dLat, 13.8 + north * dLat, 13.8 + 14000 * dLat, 13.8 + 14000 * dLat),
        doubleArrayOf(100.5, 100.5, 100.5 + east / 108_100.0, 100.5 + east / 108_100.0, 100.5), src = src)
    private fun bendHook(north: Double) = RouteLine.Hook(13.8 + 14000 * dLat, 100.5, bend(north, "maps"), 2, 479)

    @Test fun googleLineOnOtherRoads_sameLength_drawsMapsLine() {
        val h = bendHook(1000.0)
        hookFix(1000, h, km = "17 กม."); answer(0, bend(3000.0, "google"))
        hookFix(2000, h, km = "17 กม."); hookFix(3000, h, km = "17 กม.")
        assertEquals("maps", mc.src); assertTrue(mc.js != "[]")
        hookFix(32_000, h, km = "17 กม.")                       // asks again, the other toll way
        assertEquals(2, reqs.size); assertTrue(reqs[1].noTolls)
        answer(1, bend(3000.0, "google")); hookFix(33_000, h, km = "17 กม.")
        assertEquals("maps", mc.src); assertEquals(true, rows.last { it["what"] == "fetch" }["kept"])
        for (t in 34_000L..400_000L step 10_000) { hookFix(t, h, km = "17 กม."); if (reqs.size > 2) answer(reqs.size - 1, bend(3000.0, "google")) }
        assertEquals("maps", mc.src); assertTrue("bounded: ${reqs.size}", reqs.size <= 5)
    }

    @Test fun googleLineOnMapsRoads_isUsed() {
        val h = bendHook(1000.0)
        hookFix(1000, h, km = "17 กม."); answer(0, bend(1030.0, "google")) // the other carriageway, 30 m away
        hookFix(2000, h, km = "17 กม."); hookFix(40_000, h, km = "17 กม.")
        assertEquals("google", mc.src); assertEquals(1, reqs.size)
    }

    @Test fun newMapsLineOnOtherRoads_sameLength_replacesTheDrawnLine() {
        hookFix(1000, bendHook(1000.0), km = "17 กม."); answer(0, bend(1000.0, "google")); hookFix(2000, bendHook(1000.0), km = "17 กม.")
        assertEquals("google", mc.src)
        val h2 = bendHook(3000.0)
        hookFix(40_000, h2, km = "17 กม."); hookFix(41_000, h2, km = "17 กม.")
        assertEquals("maps", mc.src); assertEquals(2, reqs.size)
        answer(1, bend(3000.0, "google")); hookFix(42_000, h2, km = "17 กม.")
        assertEquals("google", mc.src)
    }

    @Test fun carOffMapsLine_anOldMapsLineIsNotUsed() { // Maps has rerouted, its new line is not here yet
        val h = bendHook(1000.0)
        hookFix(1000, h, km = "17 กม."); answer(0, bend(1000.0, "google"))
        hookFix(2000, h, km = "17 กม.")
        mc.onFix(13.8 + 2000 * dLat, 100.5, 0.0, 0.0, nav(sub = sub("15 กม.")).copy(reroutedAt = 40_500), 41_000, null, null, h)
        answer(1, bend(3000.0, "google"))
        mc.onFix(13.8 + 2000 * dLat, 100.5, 0.0, 0.0, nav(sub = sub("15 กม.")), 42_000, null, null, h)
        assertEquals("google", mc.src)
    }

    @Test fun homeButtonTrip_googleLineOnOtherRoads_drawsMapsLine() {
        val h = bendHook(1000.0)
        mc.setDest(h.lat, h.lon, "home", 0)
        hookFix(1000, h, km = "17 กม."); answer(0, bend(3000.0, "google"))
        hookFix(2000, h, km = "17 กม."); hookFix(3000, h, km = "17 กม.")
        assertEquals("maps", mc.src)
    }

    /** A hook trip whose first Google answer disagreed, so Maps' own 31.5 km line is drawn; then a reroute refetch is asked for. */
    private fun mapsLineTrip_thenRerouteRequest(): RouteLine.Hook {
        val h = hk(m = 20000.0, line = 31500.0)
        hookFix(1000, h, km = "32 กม."); answer(0, rt(21000.0)); hookFix(2000, h, km = "32 กม.")
        assertEquals("maps", mc.src)
        mc.onFix(13.8, 100.5, 0.0, 0.0, nav(sub = sub("32 กม.")).copy(reroutedAt = 40_500), 41_000, null, null, h)
        assertEquals(2, reqs.size); assertEquals("reroute", reqs[1].why)
        return h
    }

    @Test fun hookPin_refetchThatDisagreesWithMaps_keepsTheMapsLine() { // car log 2026-12-15 18:18:09: Google 21.3 km replaced Maps' agreeing line
        val h = mapsLineTrip_thenRerouteRequest()
        answer(1, rt(21000.0))
        hookFix(42_000, h, km = "32 กม.")
        assertEquals("maps", mc.src); assertTrue(mc.js != "[]")
        assertEquals(true, rows.last { it["what"] == "fetch" }["kept"])
        assertTrue(rows.none { it["what"] == "hide" })
    }

    @Test fun hookPin_refetchThatAgreesWithMaps_isUsed() {
        val h = mapsLineTrip_thenRerouteRequest()
        answer(1, rt(31800.0))
        hookFix(42_000, h, km = "32 กม.")
        assertEquals("google", mc.src)
        assertEquals(false, rows.last { it["what"] == "fetch" }["kept"])
    }

    @Test fun recheck_ignoresATomTomAnswer() {
        first("ร้านตัวอย่าง"); geoAnswer(hit(1500.0)); answer(0, rt(1700.0))
        mc.onFix(13.8, 100.5, 20.0, 0.0, nav(sub = sub("1.7 กม.")), 2000)
        rerouteAt(40_000)
        answer(1, rt(4200.0, src = "tomtom"))   // Google timed out once: TomTom's length says nothing about the pin
        assertTrue(mc.hasDest)
    }

    @Test fun lateHook_nearASavedPin_stillTakesMapsOwnPoint() { // car 2026-12-13: a saved arrival spot 150 m from Maps' pin drew another last road
        book = listOf(pin("ร้านตัวอย่าง"))
        first("ร้านตัวอย่าง"); answer(0, rt(1700.0))
        assertTrue(mc.hasDest)
        hookFix(3000, hk(m = 1500.0, east = 100.0))
        assertEquals("hook", rows.lastOrNull { it["what"] == "dest_changed" }?.get("why"))
        assertEquals(100.5 + 100 / 108_100.0, reqs.last().toLon, 1e-9)
    }

    @Test fun lateHook_replacesAMatchedPinThatIsElsewhere() {
        first("ร้านตัวอย่าง"); geoAnswer(hit(1500.0)); answer(0, rt(1700.0))
        assertTrue(mc.hasDest)
        hookFix(3000, hk(m = 1500.0, east = 900.0))
        assertEquals("hook", rows.last { it["what"] == "dest_changed" }["why"])
        assertEquals(2, reqs.size); assertEquals(100.5 + 900 / 108_100.0, reqs[1].toLon, 1e-9)
    }

    @Test fun lateHook_atTheSamePlace_changesNothing() {
        first("ร้านตัวอย่าง"); geoAnswer(hit(1500.0)); answer(0, rt(1700.0))
        hookFix(3000, hk(m = 1560.0))
        assertTrue(mc.hasDest); assertEquals(1, reqs.size); assertTrue(rows.none { it["what"] == "dest_changed" })
    }

    @Test fun matchedPin_atMapsOwnPlace_isNotDroppedByARecheck() { // car log 2026-12-25 11:05: Google 166 km, Maps 140 km, line gone for the whole trip
        first("ร้านตัวอย่าง"); geoAnswer(hit(1500.0)); answer(0, rt(1700.0))
        val h = hk(m = 1560.0)
        hookFix(3000, h)
        mc.onFix(13.8, 100.5, 20.0, 0.0, NavState.Snap("k", TurnText.REROUTING, null, sub("1.7 กม.")), 40_000, null, null, h)
        mc.onFix(13.8, 100.5, 20.0, 0.0, nav(sub = sub("1.7 กม.")), 41_000, null, null, h)
        assertEquals(2, reqs.size)
        answer(1, rt(4200.0))
        assertTrue(mc.hasDest); assertTrue(rows.none { it["why"] == "recheck" })
        assertEquals(true, rows.last { it["what"] == "fetch" }["kept"])
        hookFix(42_000, h)
        assertEquals("maps", mc.src); assertTrue(mc.js != "[]")
    }

    @Test fun lateHook_neverMovesAnAppDestination() { // ⌂ home: Maps goes to the point the app gave it; a stale hook must not win
        mc.setDest(13.8 + 1500 * dLat, 100.5, "home", 0)
        hookFix(1000, hk(m = 1500.0, east = 900.0))
        assertTrue(mc.hasDest); assertEquals(1, reqs.size); assertEquals(100.5, reqs[0].toLon, 1e-9)
    }

    @Test fun hookPin_isNotDroppedByARecheck() { // it is Maps' own point; only the drawing is gated by the length
        val h = hk()
        hookFix(1000, h); answer(0, rt(1700.0))
        hookFix(2000, h)
        mc.onFix(13.8, 100.5, 20.0, 0.0, NavState.Snap("k", TurnText.REROUTING, null, sub("1.7 กม.")), 40_000, null, null, h)
        mc.onFix(13.8, 100.5, 20.0, 0.0, nav(sub = sub("1.7 กม.")), 41_000, null, null, h)
        answer(1, rt(4200.0))
        assertTrue(mc.hasDest)
    }

    // ---- what is learned ----

    @Test fun arrival_savesNamesAndId_noDistanceMerge() {
        first("ร้านตัวอย่าง (สาขา 2)"); geoAnswer(hit(1500.0, id = "ChIJexample0123456")); answer(0, rt(1700.0))
        mc.onFix(13.8, 100.5, 20.0, 0.0, nav(sub = sub("1.7 กม.")), 2000)
        // arrival frame inside 150 m of Google's pin, then Maps ends
        val at = 13.8 + 1480 * dLat
        mc.onFix(at, 100.5, 5.0, 0.0, arr("ศาลาตัวอย่าง"), 600_000)
        mc.onFix(at, 100.5, 0.0, 0.0, idle, 601_000)
        val p = saved.single()
        assertEquals(setOf("ศาลาตัวอย่าง", "ร้านตัวอย่าง (สาขา 2)", "ร้านตัวอย่าง"), p.names) // the inner part (an address, a branch) is never a name
        assertEquals("ChIJexample0123456", p.id)
        // two arrivals 100 m apart with different names stay two pins
        val b = RouteLine.mergePin(listOf(p), pin("ที่อื่นตัวอย่าง", m = 1580.0))
        assertEquals(2, b.size)
        // the same name or the same id replaces
        assertEquals(1, RouteLine.mergePin(b, pin("ศาลาตัวอย่าง", m = 5000.0)).count { "ศาลาตัวอย่าง" in it.names })
        assertEquals(2, RouteLine.mergePin(b, pin("ใหม่ตัวอย่าง", m = 1480.0, id = "ChIJexample0123456")).size)
    }

    @Test fun arrival_idOnlyWhenTheCarArrivedAtGooglesPin() {
        first("ร้านตัวอย่าง"); geoAnswer(hit(1500.0, id = "ChIJexample0123456")); answer(0, rt(1700.0))
        mc.onFix(13.8, 100.5, 20.0, 0.0, nav(sub = sub("1.7 กม.")), 2000)
        val at = 13.8 + 1100 * dLat // 400 m short of the pin
        mc.onFix(at, 100.5, 5.0, 0.0, arr("ศาลาตัวอย่าง"), 600_000)
        mc.onFix(at, 100.5, 0.0, 0.0, idle, 601_000)
        assertNull(saved.single().id)
    }

    @Test fun mapStop_savesThePendingArrival_andDropsTheDestination() {
        val c = RouteLine.Core({ reqs += it }, { true }, { rows += it }, { saved }, { saved += it })
        c.onFix(13.80904, 100.50925, 5.0, 90.0, arr("ร้านกาแฟ"), 600_000)
        c.onMapStop(601_000) // Maps' notification went and the gauge map stopped before any idle fix
        assertEquals(setOf("ร้านกาแฟ"), saved.single().names)
        c.setDest(13.9, 100.6, "home", 700_000)
        c.onFix(13.8, 100.5, 40.0, 0.0, nav(), 701_000)
        c.onMapStop(702_000)
        assertFalse(c.hasDest)
        assertEquals("map_stop", rows.last()["why"])
    }

    @Test fun book_oldLabels_areRead_andRoundTrip() {
        val old = """[{"label":"ตลาดตัวอย่าง / ซอย หมู่บ้านตัวอย่าง","lat":13.8,"lon":100.5},{"label":"บ้าน","lat":13.9,"lon":100.6}]"""
        val b = RouteLine.parsePlaces(old)
        assertEquals(setOf("ตลาดตัวอย่าง", "ซอย หมู่บ้านตัวอย่าง"), b[0].names); assertEquals(setOf("บ้าน"), b[1].names)
        assertEquals(b, RouteLine.parsePlaces(RouteLine.encodePlaces(b)))
        assertEquals(listOf(pin("a", m = 1.0, id = "ChIJabcdefghij")), RouteLine.parsePlaces(RouteLine.encodePlaces(listOf(pin("a", m = 1.0, id = "ChIJabcdefghij")))))
        assertEquals(emptyList<RouteLine.Pin>(), RouteLine.parsePlaces("not json"))
        // old entries are kept but never matched by containment
        assertNull(RouteLine.pinFor(b, "บ้าน ")?.takeIf { false })
        assertEquals(b[1], RouteLine.pinFor(b, " บ้าน "))
        assertNull(RouteLine.pinFor(b, "หมู่บ้าน"))
    }

    // ---- the validator ----

    private fun ev(route: RouteLine.Route?, m: Double = 1500.0, src: String = "google", id: String? = null, east: Double = 0.0) = RouteLine.Eval(pin("x", m = m, src = src, id = id, east = east), route)

    @Test fun lenAgrees_halfDisplayStepPlusMax100mOr2pct() {
        assertTrue(RouteLine.lenAgrees(1850.0, 1700)); assertFalse(RouteLine.lenAgrees(1851.0, 1700))
        assertTrue(RouteLine.lenAgrees(10_000 + 500.0 + 200.0, 10_000)); assertFalse(RouteLine.lenAgrees(10_701.0, 10_000))
    }

    @Test fun fits_straightLineNeverLongerThanTheRoad() {
        assertTrue(RouteLine.fits(13.8, 100.5, pin("x", m = 1700.0), 1700)); assertFalse(RouteLine.fits(13.8, 100.5, pin("x", m = 1900.0), 1700))
        assertTrue(RouteLine.fits(13.8, 100.5, pin("x", m = 743.0), 3400))   // the U-turn trip: no upper ratio
    }

    @Test fun decide_oneAgrees_tieNeedsStrictlyMoreSignals_nearMissNeedsRoads() {
        val m = RouteLine.Maps(1700, 300, listOf("ถนนสอง"), 3, listOf(300L, 400L))
        assertEquals(1, RouteLine.decide(listOf(ev(rt(2000.0)), ev(rt(1700.0))), m).pick)
        val far = ev(rt(1700.0, desc = "ถนนหนึ่ง", sec = 600))
        val good = ev(rt(1700.0, desc = "ถนนสอง", sec = 300, gsteps = listOf(1000, 300, 400)), east = 900.0)
        assertEquals(1, RouteLine.decide(listOf(far, good), m).pick)
        assertTrue("fp" in RouteLine.decide(listOf(far, good), m).sig)
        assertEquals("ambiguous", RouteLine.decide(listOf(ev(rt(1700.0)), ev(rt(1700.0), east = 900.0)), RouteLine.Maps(1700)).why)
        assertEquals(0, RouteLine.decide(listOf(ev(rt(1700.0)), ev(rt(1700.0), east = 50.0)), RouteLine.Maps(1700)).pick) // the same place twice
        assertEquals("no_fit", RouteLine.decide(listOf(ev(rt(1950.0))), RouteLine.Maps(1700)).why)                           // no roads on screen
        assertEquals(250, RouteLine.decide(listOf(ev(rt(1950.0, desc = "x ถนนสอง"))), m).cut)
        assertEquals("no_fit", RouteLine.decide(listOf(ev(rt(1950.0, desc = "x ถนนสอง")), ev(rt(2500.0))), m).why)          // near miss only when alone
        assertEquals("no_fit", RouteLine.decide(listOf(ev(null)), m).why)
    }

    @Test fun roadsAgree_normalisesAbbreviationsSpacesAndKeepsDigits() {
        val r = rt(1700.0, desc = "via ซอยตัวอย่าง 3 และ ถนนตัวอย่าง")
        assertTrue(RouteLine.roadsAgree(r, RouteLine.Maps(1700, via = listOf("ซ.ตัวอย่าง 3", "ถ. ตัวอย่าง"))))
        assertFalse(RouteLine.roadsAgree(r, RouteLine.Maps(1700, via = listOf("ซอยตัวอย่าง 4"))))
        assertFalse(RouteLine.roadsAgree(r, RouteLine.Maps(1700)))
    }

    @Test fun stepsMatch_lastTwoWithinTolerance() {
        assertTrue(RouteLine.stepsMatch(listOf(9, 300, 400), listOf(310L, 380L)))
        assertFalse(RouteLine.stepsMatch(listOf(9, 300, 700), listOf(310L, 380L)))
        assertFalse(RouteLine.stepsMatch(listOf(400), listOf(310L, 380L))); assertFalse(RouteLine.stepsMatch(listOf(1, 2), null))
    }

    @Test fun parse_readsSrcGerrDescAndSteps() {
        val x = RouteLine.parse("""{"pts":[[13.8,100.5],[13.81,100.5]],"src":"tomtom","gerr":403,"rerr":"cap","desc":"via ถนน","gsteps":[5,6],"sec":90}""")!!
        assertEquals("tomtom", x.src); assertEquals("403", x.gerr); assertEquals("cap", x.rerr); assertEquals(listOf(5, 6), x.gsteps); assertEquals(90, x.secs)
        assertNull(RouteLine.parse("""{"pts":[[13.8,100.5],[13.81,100.5]]}""")!!.src)
    }

    // ---- the search card ----

    @Test fun status_searchingCheckingFound_clearsAfter4s() {
        first("ร้านตัวอย่าง")
        assertTrue(mc.status is RouteLine.Status.Searching)
        geoAnswer(hit(1500.0))
        assertEquals(RouteLine.Status.Checking(1), mc.status)
        answer(0, rt(1700.0))
        assertEquals(RouteLine.Status.Found("ร้านตัวอย่าง", "google"), mc.status)
        mc.onFix(13.8, 100.5, 0.0, 0.0, nav(sub = sub("1.7 กม.")), 6000)
        assertNull(mc.status)
    }

    @Test fun status_bookHitSaysSaved_notFoundClearsAfter6s() {
        book = listOf(pin("ร้านตัวอย่าง"))
        first("ร้านตัวอย่าง"); answer(0, rt(1700.0))
        assertEquals(RouteLine.Status.Found("ร้านตัวอย่าง", "saved"), mc.status)
        val c = RouteLine.Core({ reqs += it }, { true }, { rows += it }, { emptyList() }, {}, { geos += it })
        c.onFix(13.8, 100.5, 0.0, 0.0, nav(), 1000)
        assertEquals(RouteLine.Status.NotFound("no_name"), c.status)
        c.onFix(13.8, 100.5, 0.0, 0.0, nav(), 7500)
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
        assertEquals("'fail',\"ไม่พบหมุดที่ตรงกับ Maps\",\"ใช้ Maps นำทางต่อ\",0", RouteLine.searchArgs(RouteLine.Status.NotFound("ambiguous")))
        assertTrue(RouteLine.searchArgs(RouteLine.Status.NotFound("no_name")).contains("ไม่พบหมุดที่ตรงกับ Maps"))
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
        RouteLine.Google(kind, stepM, road, then, thenM, lanes, "$kind:$road")
    private fun route(vararg st: RouteLine.Step, lanes: List<RouteLine.Lanes> = emptyList()) = RouteLine.Route(r.lat, r.lon, emptyList(), st.toList(), lanes)
    private fun jv(rt: RouteLine.Route, along: Double, maps: Int?, g: RouteLine.Google?, hd: Double? = 5.0, road: String? = "ถนน", id: Int = 1) =
        RouteLine.junction(rt, id, "trip", along, maps, g, hd, road)

    // car log 2026-12-12 16:06 (photo IMG_1639): Google's step metres are along its full line, ours is simplified and shorter, so 4.4 km in the
    // step sat ~10 m past the corner and the picture was turned ~30°. The junction is the line's own corner next to the step.
    @Test fun junction_stepPastTheCorner_usesTheLinesCorner() {
        val o = org.json.JSONObject(jv(route(RouteLine.Step("TURN_RIGHT", 1010.0)), 700.0, 310, g("right", lanes3))!!.js)
        assertEquals(0.0, o.getDouble("b"), 1.0)                                  // travel up = the approach (north), not half way into the turn
        assertEquals(13.8 + 999 * dLat, o.getJSONArray("c").getDouble(0), 2e-5)   // the corner itself
        val a = o.getJSONArray("a"); assertEquals(100.5, a.getJSONArray(a.length() - 1).getDouble(1), 1e-6) // the approach has no piece of the way out
        // no corner near the step (bear / straight on): the step's own place, as before
        val s = org.json.JSONObject(jv(route(RouteLine.Step("STRAIGHT", 700.0)), 400.0, 300, g("straight", lanes3))!!.js)
        assertEquals(13.8 + 700 * dLat, s.getJSONArray("c").getDouble(0), 2e-5)
        // two corners 20 m apart (right, then left), both steps 10 m late: each takes its own corner, by the side it turns to
        val z = RouteLine.parse("""{"pts":[[13.8,100.5],[13.809,100.5],[13.809,100.500185],[13.818,100.500185]],"len":2010,"sec":300}""")!!
        val zr = RouteLine.Route(z.lat, z.lon, emptyList(), listOf(RouteLine.Step("TURN_RIGHT", z.cum[1] + 10), RouteLine.Step("TURN_LEFT", z.cum[2] + 10)))
        val p = org.json.JSONObject(jv(zr, z.cum[1] - 300, 310, g("right", lanes3, then = "left", thenM = 20))!!.js)
        assertEquals(100.5, p.getJSONArray("c").getDouble(1), 1e-6); assertEquals(0.0, p.getDouble("b"), 1.0)
        assertEquals(100.500185, p.getJSONObject("n").getJSONArray("c").getDouble(1), 1e-6)
    }

    // car log 2026-12-12: Maps' metres for the current step count down every second; the junction (key and payload) must stay the same one,
    // or the page rebuilds the picture each second (496 `jv on` rows for 12 junctions)
    @Test fun junction_sameWhileTheStepCountsDown() {
        val rt = route(RouteLine.Step("TURN_RIGHT", 999.0), lanes = listOf(RouteLine.Lanes(990.0, listOf("STRAIGHT", "RIGHT"), setOf(1))))
        fun at(m: Int) = jv(rt, 999.0 - m, m, MapsGuide.google(listOf(MapsGuide.Companion.Step(m.toLong(), null, man = 8, road = "ถนน")))!!)!!
        assertEquals(at(300).key, at(250).key); assertEquals(at(300).js, at(250).js)
    }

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
        // a step with no lanes anywhere is a plain turn: no picture (owner 2026-12-12)
        assertNull(jv(rt, 200.0, 500, g("straight", null, 900)))
    }

    // owner 2026-12-13: a fork or exit shows the picture even with no lane data
    @Test fun junction_forkWithoutLanes_stillDrawn() {
        val rt = route(RouteLine.Step("KEEP_RIGHT", 700.0))
        val o = org.json.JSONObject(jv(rt, 400.0, 300, g("sright", null, 900))!!.js)
        assertEquals("sright", o.getString("m")); assertTrue(o.isNull("l"))
        assertNull(jv(route(RouteLine.Step("TURN_RIGHT", 700.0)), 400.0, 300, g("right", null, 900))) // a plain turn still has none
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

    /** North 600 m, a LEFT arc of [deg] at a 45 m radius (a vertex every 15 deg), then 400 m straight on; a fork step 40 m after the arc. */
    private fun bendRoute(deg: Int): RouteLine.Route {
        val la = ArrayList<Double>(); val lo = ArrayList<Double>()
        var y = 0.0; var x = 0.0; var h = 0.0 // metres north / east of the start, heading in degrees
        fun add() { la += 13.8 + y * dLat; lo += 100.5 + x / 108_100.0 }
        fun go(m: Double) { y += m * Math.cos(Math.toRadians(h)); x += m * Math.sin(Math.toRadians(h)); add() }
        add(); go(600.0)
        val chord = 2 * 45.0 * Math.sin(Math.toRadians(7.5))
        repeat(deg / 15) { h -= 7.5; go(chord); h -= 7.5 }
        val arc = RouteLine.Route(la.toDoubleArray(), lo.toDoubleArray()).len
        go(400.0)
        return RouteLine.Route(la.toDoubleArray(), lo.toDoubleArray(), emptyList(), listOf(RouteLine.Step("KEEP_LEFT", arc + 40.0)))
    }

    // owner sketch + car log 2026-12-15 19:03:14-19:03:51: northbound (GPS 355), a 270 deg left loop ramp, then a fork heading east (94). The
    // picture's "up" is the last 30 m before the fork, so 500 m out it was turned away from the car and the route came in from the side and curled.
    @Test fun junction_loopRampBeforeTheFork_hasNoPicture() {
        val loop = bendRoute(270); val at = loop.steps[0].at; val gl = g("sleft", null, 900)
        assertNull(jv(loop, at - 500, 500, gl))            // 500 m out, still northbound
        assertNull(jv(loop, at - 150, 150, gl))            // in the loop
        assertNull(jv(loop, at - 30, 30, gl))              // one rule for the whole junction: it does not pop up for the last metres
        // an approach that only bends is drawn as before, "up" = the road at the fork
        for (deg in listOf(0, 60, 90)) {
            val rt = bendRoute(deg); val o = org.json.JSONObject(jv(rt, rt.steps[0].at - 500, 500, gl)!!.js)
            assertEquals(deg.toString(), (360.0 - deg) % 360, o.getDouble("b"), 1.0)
        }
    }

    // car log 2026-12-15 19:05:49-19:06:52 (two forks, 10 km into the line): the picture closed and reopened every 1-2 s from 210 m down,
    // where the tolerance is 40 m and the step sat about 45 m off Maps' rounded distance. The junction already shown stays within twice that.
    @Test fun junction_shownOneStays_whileMapsDistanceWanders() {
        val rt = route(RouteLine.Step("KEEP_RIGHT", 700.0)); val gr = g("sright", null, 900)
        fun at(along: Double, maps: Int, keep: String?, r: RouteLine.Route = rt) = RouteLine.junction(r, 1, "trip", along, maps, gr, 5.0, "ถนน", keep)
        val shown = at(255.0, 400, null)!!                  // target 655 vs 700: inside max(40 m, 20 %) = 80 m
        assertNull(at(455.0, 200, null))                    // target 655, tolerance now 40 m: a junction not shown does not open
        assertEquals(shown.js, at(455.0, 200, shown.key)!!.js) // the one shown stays, same picture
        assertNull(at(405.0, 200, shown.key))               // 95 m off: past twice the tolerance
        assertNull(at(455.0, 200, "trip|2|0|${gr.id}"))     // another route generation's key keeps nothing
        // two candidates inside the wider window: still no guess
        assertNull(at(455.0, 200, shown.key, route(RouteLine.Step("KEEP_RIGHT", 700.0), RouteLine.Step("KEEP_RIGHT", 730.0))))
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
        assertTrue(org.json.JSONObject(jv(route(RouteLine.Step("TURN_RIGHT", 999.0), RouteLine.Step("TURN_LEFT", 1200.0)), 499.0, 500, g("right", lanes3, then = "left", thenM = 200))!!.js).isNull("n"))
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

    @Test fun core_junctionDoesNotFlapNearTheToleranceEdge() {
        startWith(route(RouteLine.Step("KEEP_RIGHT", 700.0)))
        val st = g("sright", null, 900)
        jfix(255.0, 2000, "400 ม.", st)
        val first = core.junctionKey!!
        jfix(455.0, 3000, "200 ม.", st); jfix(469.0, 4000, "190 ม.", st); jfix(483.0, 5000, "170 ม.", st) // 45, 41, 47 m off with a 40 m tolerance
        assertEquals(first, core.junctionKey); assertEquals(1, whats().count { it == "junction" })
        jfix(497.0, 6000, "100 ม.", st); assertNull(core.junctionJs) // 103 m off: not this junction any more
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

    // ---- parking: only a confirmed, guided destination is a target; a place id needs a name AND a place to agree ----

    private val placeId = "place-example-1"
    private fun hookTrip(key: String) {
        val h = hk()
        mc.onDirections(dirs(key), 0); hookFix(1000, h)
        assertNull(mc.target)                                            // still being checked against Maps
        answer(0, rt(1700.0)); hookFix(2000, h, m = 30.0)
    }

    @Test fun parkingTarget_confirmedAndGuidedOnly() {
        hookTrip("ร้านตัวอย่าง")
        val t = mc.target!!
        assertEquals(13.8 + 1740 * dLat, t.lat, 1e-9); assertEquals("ร้านตัวอย่าง", t.label); assertNull(t.id)
        mc.onMapStop(3000); assertNull(mc.target)
    }

    @Test fun parkingSurvivesRouteArrivalOnlyDuringTheSameTrip() {
        hookTrip("ตลาดนัดจตุจักร")
        val t = mc.target!!
        val approaching = nav(sub = sub("50 ม."))
        mc.onFix(t.lat - 50 * dLat, t.lon, 5.0, 0.0, approaching, 3000)
        assertFalse(mc.hasDest)
        assertEquals(t, mc.target)
        mc.onFix(t.lat, t.lon, 0.0, 0.0, approaching, 4000)
        assertEquals(t, mc.target)
        mc.onFix(t.lat, t.lon, 0.0, 0.0, approaching.copy(key = "other"), 5000)
        assertNull(mc.target)
    }

    @Test fun parkingOffline_mapsOwnPointIsATarget_andTheReviewedBadgeNeedsNoNetwork() {
        net = false
        Parking.reviewed = mapOf("venue-example-1" to Parking.Reviewed(13.74, 100.56, setOf("ตลาดตัวอย่าง")))   // synthetic reviewed venue
        val maps = RouteLine.Route(doubleArrayOf(13.8, 13.74), doubleArrayOf(100.5, 100.56), src = "maps")
        val h = RouteLine.Hook(13.74, 100.56, maps, 12, 300)                // Maps' own point and line at the reviewed venue
        val km = "%.1f กม.".format(java.util.Locale.US, maps.len / 1000)
        mc.onDirections(dirs("ตลาดตัวอย่าง"), 0); hookFix(1000, h, km = km)
        mc.onResult(reqs[0], null, "IOException", 50)                       // no Google route offline: Maps' own line is used
        hookFix(2000, h, km = km, m = 30.0)
        val t = mc.target!!
        try { assertNull(t.id); assertEquals("มีที่จอด", Parking.badge(t)) } finally { Parking.reviewed = ParkingReviewed.VENUES }
    }

    @Test fun parkingAfterArrival_aNewTripOnTheSameNotificationGetsItsOwnTarget() {
        hookTrip("ตลาดนัดจตุจักร")
        val t = mc.target!!
        mc.onFix(t.lat, t.lon, 0.0, 0.0, nav(sub = sub("10 ม.")), 3000)      // arrived: the old target stays for parking
        assertEquals(t, mc.target)
        mc.setDest(13.9, 100.5, "voice", 4000)                               // next trip, same Maps notification key
        assertNull(mc.target)
        mc.onFix(t.lat, t.lon, 0.0, 0.0, nav(sub = sub("11 กม.")), 5000)
        assertEquals(13.9, mc.target!!.lat, 1e-9)
    }

    @Test fun parkingEndsAfterArrivalOnMapStopOrNotificationEnd() {
        for (stop in listOf(false, true)) {
            mc.setDest(13.81, 100.5, "voice", 0)
            mc.onFix(13.81, 100.5, 0.0, 0.0, nav(sub = sub("10 ม.")), 1000)
            assertNotNull(mc.target)
            if (stop) mc.onMapStop(2000) else mc.onFix(13.81, 100.5, 0.0, 0.0, NavState.Snap(), 2000)
            assertNull(mc.target)
        }
    }

    @Test fun parkingTarget_appDestination_hasNoNameOrId() {
        mc.setDest(13.81, 100.5, "voice", 0); assertNull(mc.target)    // not guided yet
        mc.onFix(13.8, 100.5, 0.0, 0.0, nav(sub = sub("1.1 กม.")), 1000)
        val t = mc.target!!
        assertEquals(13.81, t.lat, 1e-9); assertNull(t.label); assertNull(t.id)
    }

    @Test fun parkingTarget_googlePinCarriesItsId() {
        first("ตลาดตัวอย่าง"); geoAnswer(hit(1500.0, id = placeId)); answer(0, rt(1700.0))
        mc.onFix(13.8, 100.5, 20.0, 0.0, nav(sub = sub("1.7 กม.")), 2000)
        assertEquals(placeId, mc.target?.id)
    }

    @Test fun parkingTarget_hookTakesTheBookId_whenNameAndPlaceAgree() {
        book = listOf(pin("ตลาดตัวอย่าง", m = 1700.0, id = placeId))     // 40 m from Maps' point, same name
        hookTrip("ตลาดตัวอย่าง")
        assertEquals(placeId, mc.target?.id)
    }

    @Test fun parkingTarget_sameNameElsewhere_noId() {
        book = listOf(pin("ตลาดตัวอย่าง", m = 1200.0, id = placeId))     // another branch 540 m away
        hookTrip("ตลาดตัวอย่าง")
        assertNull(mc.target?.id)
    }

    @Test fun parkingTarget_samePlaceOtherName_noId() {
        book = listOf(pin("ร้านข้างตลาด", m = 1730.0, id = placeId))
        hookTrip("ตลาดตัวอย่าง")
        assertNull(mc.target?.id)
    }

    // ---- parking-select Task 2: a chosen lot is guided to and never searched around ----

    private fun lotLat(m: Double) = 13.8 + m * dLat
    private fun chosenLot(m: Double = 1000.0) = mc.setDest(lotLat(m), 100.5, "parking", 3000) // what a confirmed P button does after Maps started

    @Test fun parkingLeg_missingMaps_leavesTheCurrentRouteIntact() {
        hookTrip("ตลาดนัดจตุจักร")
        val before = mc.target!!
        val lot = Parking.Lot(lotLat(1000.0), 100.5, "ลานจอดรถ ตัวอย่าง")
        assertFalse(Parking.handOff(lot, { false }) { mc.setDest(it.lat, it.lon, "parking", 3000) })
        assertFalse(Parking.handOff(lot, { throw SecurityException("forbidden") }) { mc.setDest(it.lat, it.lon, "parking", 3000) })
        assertTrue(mc.hasDest); assertEquals(before, mc.target)
        assertTrue(rows.none { it["what"] == "dest" && it["why"] == "parking" })
    }

    @Test fun parkingLeg_hasNoParkingTarget_andAsksNothing() {
        hookTrip("ตลาดนัดจตุจักร")
        assertNotNull(mc.target)
        chosenLot()
        assertNull(mc.target)
        var asks = 0
        val session = Parking.Session({ _, _ -> asks++ }, { _, _ -> })
        val snap = nav(sub = sub("1.0 กม."))
        mc.onFix(13.8, 100.5, 10.0, 0.0, snap, 4000)
        mc.updateParking(session, snap)
        assertNull(mc.target); assertEquals(0, asks)
        mc.onFix(lotLat(980.0), 100.5, 10.0, 0.0, nav(sub = sub("20 ม.")), 5000)
        assertNull(mc.target)
    }

    @Test fun parkingLeg_hookResendAndATextChange_neverStartASearch() {
        hookTrip("ร้านตัวอย่าง")
        chosenLot()
        val h = hk(1000.0, line = 960.0)                                         // Maps' own point for the chosen lot, resent with every frame
        var t = 4000L
        fun fixAt() = mc.onFix(13.8, 100.5, 0.0, 0.0, nav(sub = sub("1.0 กม.")), t.also { t += 1000 }, null, RouteLine.NavInfo("ลานจอดรถ ตัวอย่าง", null), h)
        fixAt()
        mc.onFix(13.8, 100.5, 0.0, 0.0, nav(sub = sub("1.0 กม.")), t.also { t += 1000 }, null, RouteLine.NavInfo("ลานจอดรถ ตัวอย่าง (ซอย 2)", null), h) // Maps renames it: dest_changed
        var answered = reqs.size
        repeat(4) { fixAt(); while (answered < reqs.size) mc.onResult(reqs[answered++], rt(1000.0), null, 50) }
        assertTrue(mc.hasDest)                                                   // the trip was re-resolved from Maps' own point ...
        assertNull(mc.target)                                                    // ... and still no parking search around the lot
    }

    @Test fun parkingLeg_afterArrivalIdleFixAllowsANearbyTrip() = restartNearLot(false)

    @Test fun parkingLeg_afterArrivalIdleNotificationAloneAllowsANearbyTrip() = restartNearLot(true)

    private fun restartNearLot(notificationOnly: Boolean) {
        chosenLot()
        mc.onFix(lotLat(980.0), 100.5, 0.0, 0.0, nav(sub = sub("20 ม.")), 4000)
        assertNull(mc.target)
        if (notificationOnly) mc.updateParking(Parking.Session({ _, _ -> error("idle lookup") }, { _, _ -> }), NavState.Snap())
        else mc.onFix(lotLat(980.0), 100.5, 0.0, 0.0, NavState.Snap(), 5000)
        mc.setDest(lotLat(1120.0), 100.5, "voice", 6000)
        mc.onFix(13.8, 100.5, 10.0, 0.0, nav(sub = sub("1.1 กม.")), 7000)
        assertNotNull(mc.target)
    }

    @Test fun parkingLeg_mapRestartsDuringHandoff() {
        restartMapWithHook(9000)
        assertNull(mc.target)
    }

    @Test fun parkingLeg_mapRestartsAfterHandoffExpired() {
        restartMapWithHook(3000 + RouteLine.PENDING_MS + 1)
        assertNotNull(mc.target)
    }

    private fun restartMapWithHook(now: Long) {
        chosenLot()
        mc.onFix(13.8, 100.5, 0.0, 0.0, nav(sub = sub("1.0 กม.")), 4000)
        mc.onFix(13.8, 100.5, 0.0, 0.0, NavState.Snap(), 5000)
        mc.onMapStop(7100)
        mc.onFix(13.8, 100.5, 0.0, 0.0, NavState.Snap(), 8000)
        val h = hk(1000.0, line = 960.0)
        hookFix(now, h, km = "1.0 กม.")
        answer(reqs.lastIndex, rt(1000.0))
        hookFix(now + 1000, h, km = "1.0 กม.")
        assertTrue(mc.hasDest)
    }

    @Test fun parkingLeg_aDistinctDestinationEndsTheSuppression() {
        hookTrip("ตลาดนัดจตุจักร")
        chosenLot()
        mc.onFix(13.8, 100.5, 10.0, 0.0, nav(sub = sub("1.0 กม.")), 4000)
        assertNull(mc.target)
        mc.setDest(13.9, 100.5, "voice", 5000)                                   // somewhere else
        mc.onFix(13.8, 100.5, 10.0, 0.0, nav(sub = sub("11 กม.")), 6000)
        assertEquals(13.9, mc.target!!.lat, 1e-9)
        chosenLot(); mc.onMapStop(7000)                                          // the trip ended
        mc.setDest(lotLat(1000.0), 100.5, "voice", 8000)                         // the same spot again, as a real destination
        mc.onFix(13.8, 100.5, 10.0, 0.0, nav(sub = sub("1.0 กม.")), 9000)
        assertNotNull(mc.target)
    }

    @Test fun hookArrival_keepsTheBookIdOfTheSamePlace() { // else the arrival save (same name) replaces the pin and drops the id
        book = listOf(pin("ตลาดตัวอย่าง", m = 1700.0, id = placeId))
        hookTrip("ตลาดตัวอย่าง")
        val at = 13.8 + 1720 * dLat
        mc.onFix(at, 100.5, 5.0, 0.0, arr("ตลาดตัวอย่าง"), 600_000)
        mc.onFix(at, 100.5, 0.0, 0.0, idle, 601_000)
        assertEquals(placeId, saved.single().id)
    }
}
