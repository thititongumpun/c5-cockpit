package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class TripPlanTest {
    // straight 100 km north from (14.0, 100.0), a point every 1 km
    private val north = RouteLine.Route(DoubleArray(101) { 14.0 + it * 1000 / 110_540.0 }, DoubleArray(101) { 100.0 })
    private fun dc(name: String, kmNorth: Double, kmEast: Double, kw: Int = 0) =
        TripPlan.Dc(name, "PTT", 14.0 + kmNorth * 1000 / 110_540.0, 100.0 + kmEast * 1000 / (111_320.0 * Math.cos(Math.toRadians(14.0))), kw)
    private fun stop(km: Double, kw: Int = 0) = TripPlan.Along(TripPlan.Dc("S$km", "EA", 0.0, 0.0, kw), km * 1000, 100.0)

    @Test fun parsesStationJson() {
        val s = TripPlan.parseStations("""{"n":2,"s":[["A","PTT",14.5,100.9,120],["B","",13.7,100.5,0],["bad"]]}""")
        assertEquals(listOf(TripPlan.Dc("A", "PTT", 14.5, 100.9, 120), TripPlan.Dc("B", "", 13.7, 100.5, 0)), s)
        assertEquals(emptyList<TripPlan.Dc>(), TripPlan.parseStations("not json"))
    }

    @Test fun stationsAlongTheRoute() {
        val a = TripPlan.along(north, listOf(dc("east1km", 40.0, 1.0), dc("far", 50.0, 3.0), dc("slow", 70.0, 0.2, 50), dc("fast", 70.1, 0.2, 150)))
        assertEquals(listOf("east1km", "fast"), a.map { it.dc.name })
        assertEquals(40_000.0, a[0].atM, 200.0)
        assertEquals(1000.0, a[0].offM, 50.0)
    }

    @Test fun planNoStopNeeded() {
        val p = TripPlan.plan(80.0, 15.0, 150_000.0, listOf(stop(60.0)))
        assertEquals(43.1, p.arrivePct, 0.1)
        assertNull(p.stop); assertFalse(p.moreStops)
    }

    @Test fun planPicksTheFarthestStopAboveReserve() {
        val p = TripPlan.plan(40.0, 15.0, 172_000.0, listOf(stop(60.0), stop(120.0), stop(150.0)))
        assertEquals(60_000.0, p.stop!!.atM, 0.1)
        assertEquals(25.3, p.pctAtStop!!, 0.1)
        assertEquals(50, p.chargeTo)
        assertFalse(p.moreStops)
    }

    @Test fun planNoReachableStop() {
        val p = TripPlan.plan(22.0, 15.0, 172_000.0, listOf(stop(60.0)))
        assertNull(p.stop); assertTrue(p.moreStops)
        assertEquals(0.0, p.arrivePct, 0.0)
    }

    @Test fun avgFallback() {
        assertEquals(16.0, TripPlan.avgFor(null), 0.0)
        assertEquals(16.0, TripPlan.avgFor(3.0), 0.0)
        assertEquals(18.0, TripPlan.avgFor(18.0), 0.0)
    }

    @Test fun speakLines() {
        val z = TimeZone.getTimeZone("Asia/Bangkok")
        val now = 1_796_000_000_000L
        val noStop = TripPlan.speak("เขาใหญ่", 172_000.0, 7800, now, 81.0, TripPlan.planStops(81.0, 15.0, 172_000.0, emptyList()), 14, z)
        assertTrue(noStop, "ถึงแล้วเหลือราว" in noStop && "ไม่ต้องแวะ" in noStop && "trip_go" !in noStop && "2 ชม. 10 นาที" in noStop)
        val p = TripPlan.planStops(40.0, 15.0, 172_000.0, listOf(stop(60.0, 120)))
        val withStop = TripPlan.speak("เขาใหญ่", 172_000.0, 7800, now, 40.0, p, 3, z)
        assertTrue(withStop, "จุดที่ 1: S60.0 (EA, 120 kW)" in withStop && "trip_go" in withStop)
        val noKw = TripPlan.speak("เขาใหญ่", 172_000.0, 7800, now, 40.0, TripPlan.planStops(40.0, 15.0, 172_000.0, listOf(stop(60.0))), 3, z)
        assertFalse(noKw, "kW" in noKw)
        val noSoc = TripPlan.speak("บ้าน", 8_000.0, 900, now, null, null, 0, z)
        assertTrue(noSoc, "อ่านแบตไม่ได้" in noSoc && "ถึงแล้วเหลือราว" !in noSoc)
        val liveStop = TripPlan.Along(TripPlan.Dc("EleX บางปะอิน", "Google", 14.2, 100.6, 125, 1, 2), 60_000.0, 0.0)
        val withLive = TripPlan.speak("เขาใหญ่", 172_000.0, 7800, now, 40.0, TripPlan.planStops(40.0, 15.0, 172_000.0, listOf(liveStop)), 5, z)
        assertTrue(withLive, "หัวว่าง 1/2" in withLive)
    }

    @Test fun parseGoogleAndMergeWithKml() {
        val g = TripPlan.parseGoogle("""{"src":"google","s":[{"id":"1","name":"EleX A","lat":14.0,"lon":100.0,"kw":125,"total":2,"avail":1,"at":40000,"addr":"1 ถ.ก","prov":"อยุธยา"},{"id":"2","name":"NoAt","lat":14.1,"lon":100.0,"kw":120,"total":2,"avail":null,"at":null}]}""")
        assertEquals(1, g.size)
        assertEquals(TripPlan.Dc("EleX A", "Google", 14.0, 100.0, 125, 1, 2, "1 ถ.ก", "อยุธยา"), g[0].dc)
        assertEquals(40_000.0, g[0].atM, 0.1)

        // KML within 200 m of EleX A is dropped; KML at 40.1 km (> 200 m away, < 300 m along) loses to EleX A (has avail); KML at 70 km stays
        val kNear = TripPlan.Along(TripPlan.Dc("PTT A", "PTT", 14.0005, 100.0, 150), 40_050.0, 50.0)
        val kAlong = TripPlan.Along(TripPlan.Dc("EA A", "EA", 14.005, 100.0, 150), 40_150.0, 100.0)
        val kFar = TripPlan.Along(TripPlan.Dc("PEA B", "PEA", 14.5, 100.0, 120), 70_000.0, 80.0)
        val merged = TripPlan.merge(g, listOf(kNear, kAlong, kFar))
        assertEquals(listOf("EleX A", "PEA B"), merged.map { it.dc.name })
    }

    @Test fun pickStopsAndFormatLine() {
        val stops = (1..7).map { i ->
            TripPlan.Along(TripPlan.Dc("S$i", "Google", 14.0, 100.0, 120, if (i == 3) 1 else null, if (i == 3) 2 else null), i * 20_000.0, 0.0)
        }
        val p = TripPlan.plan(40.0, 15.0, 172_000.0, stops)
        val choices = TripPlan.pickStops(stops, 40.0, 15.0, p.stop)
        assertEquals(listOf("S1", "S2", "S3", "S4"), choices.map { it.dc.name }) // S5 (100 km) is below 20% reserve
        val line = TripPlan.stopsLine(choices)
        assertTrue(line, "1) S1 120 kW · อีก 20 กม." in line && "3) S3 120 kW · อีก 60 กม. · หัวว่าง 1/2" in line)
        assertTrue(line, line.endsWith("แล้วเรียก trip_go พร้อม number"))
    }

    private fun st(km: Double, kw: Int = 150, addr: String = "", prov: String = "") = TripPlan.Along(TripPlan.Dc("S${km.toInt()}", "EleX", 0.0, 0.0, kw, addr = addr, prov = prov), km * 1000, 0.0)

    @Test fun chiangMaiNeedsSeveralStopsEachInTheWindow() {
        val stops = (1..22).map { st(it * 30.0) }
        val m = TripPlan.planStops(63.3, 14.3, 678_000.0, stops)
        assertTrue(m.reachable)
        assertTrue(m.legs.size.toString(), m.legs.size in 2..3)
        m.legs.forEach { assertTrue("${it.pctAtStop}", it.pctAtStop in 20.0..30.0); assertTrue(it.chargeTo <= 80) }
        assertTrue("${m.arrivePct}", m.arrivePct >= 20.0)
    }

    @Test fun shortTripNeedsNoLeg() {
        val m = TripPlan.planStops(80.0, 15.0, 100_000.0, listOf(st(50.0)))
        assertTrue(m.reachable && m.legs.isEmpty())
    }

    @Test fun gapWithoutStationsIsUnreachable() {
        val m = TripPlan.planStops(60.0, 15.0, 700_000.0, listOf(st(100.0)))
        assertFalse(m.reachable)
    }

    @Test fun windowBeatsFarthestAndNeverBelowReserve() {
        // k = 0.2457 %/km at 15: 35 % at ~101.7 km, 18 % at ~170.9 km
        val m = TripPlan.planStops(60.0, 15.0, 400_000.0, listOf(st(101.7), st(170.9)), maxStops = 1)
        assertEquals(listOf("S101"), m.legs.map { it.stop.dc.name })
    }

    @Test fun speakTwoLegsEndsWithArrival() {
        val z = TimeZone.getTimeZone("Asia/Bangkok")
        val stops = listOf(st(150.0, addr = "อ.เมือง", prov = "นครสวรรค์"), st(380.0, addr = "ถ. X กำแพงเพชร", prov = "กำแพงเพชร"))
        val m = TripPlan.planStops(63.3, 14.3, 500_000.0, stops)
        assertEquals(2, m.legs.size)
        val line = TripPlan.speak("เชียงใหม่", 500_000.0, 21600, 1_796_000_000_000L, 63.3, m, 2, z)
        assertTrue(line, "จุดที่ 1" in line && "จุดที่ 2" in line && "จังหวัด นครสวรรค์" in line && "จังหวัด กำแพงเพชร" !in line)
        assertTrue(line, "ถึง เชียงใหม่ เหลือราว ${Math.round(m.arrivePct)}%" in line)
        assertTrue(line.length.toString(), line.length < 600)
    }
}
