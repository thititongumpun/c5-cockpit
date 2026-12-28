package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FlowTimelineTest {
    @Test fun classifiesSpeedFirstThenFlow() {
        assertEquals(FlowTimeline.STOP, FlowTimeline.state(0.0, 1)) // A/C draws power at a standstill
        assertEquals(FlowTimeline.STOP, FlowTimeline.state(0.4, 4))
        assertEquals(FlowTimeline.DRIVE, FlowTimeline.state(50.0, 1))
        assertEquals(FlowTimeline.REGEN, FlowTimeline.state(50.0, 4))
        assertEquals(FlowTimeline.COAST, FlowTimeline.state(50.0, 0))
        assertEquals(FlowTimeline.COAST, FlowTimeline.state(50.0, 3))
        assertEquals(FlowTimeline.UNKNOWN, FlowTimeline.state(50.0, 2))
        assertEquals(FlowTimeline.UNKNOWN, FlowTimeline.state(50.0, null))
        assertEquals(FlowTimeline.UNKNOWN, FlowTimeline.state(null, 1))
    }

    @Test fun bucketsDoubleInWidthAndStayAtMostSixty() {
        val f = FlowTimeline()
        repeat(60) { f.add(50.0, 1) }
        assertEquals(1, f.width); assertEquals(60, f.buckets.size)
        repeat(60) { f.add(0.0, 1) }
        assertEquals(2, f.width); assertEquals(60, f.buckets.size)
        assertEquals("D".repeat(30) + "S".repeat(30), f.line())
        repeat(1000) { f.add(50.0, 4) }
        assertEquals(60, f.secs[FlowTimeline.DRIVE]); assertEquals(60, f.secs[FlowTimeline.STOP]); assertEquals(1000, f.secs[FlowTimeline.REGEN])
        assertEquals(1120, f.buckets.sumOf { it.sum() })
        assertEquals(true, f.buckets.size <= FlowTimeline.MAX)
        assertEquals('R', f.line().last())
    }

    @Test fun summaryMatchesTheOwnersWording() {
        assertEquals("regen 6 นาที 42 วิ · ปล่อยไหล 3 นาที · จอด 5 นาที", FlowTimeline.summary(listOf(900, 180, 402, 300, 7)))
        assertEquals("regen 0 วิ · ปล่อยไหล 59 วิ · จอด 0 วิ", FlowTimeline.summary(listOf(0, 59, 0, 0, 0)))
    }

    @Test fun survivesTheActiveTripJsonAndUnknownTakesTheGaps() {
        val a = ActiveTrip(1_000_000, true)
        repeat(10) { a.flow.add(40.0, 1) }
        repeat(5) { a.flow.add(40.0, 4) }
        val b = TripStore.parseActive(TripStore.encodeActive(a))!!
        assertEquals(a.flow.secs.toList(), b.flow.secs.toList())
        assertEquals(a.flow.line(), b.flow.line())
        // 60 s trip, 15 s sampled: the 45 s no tick covered count as unknown
        assertEquals(listOf(10, 0, 5, 0, 45), b.flowSecs(1_060_000))
        val t = b.finish(1_060_000, 4.0)
        assertEquals(listOf(10, 0, 5, 0, 45), t.flowSecs)
        assertEquals(t, TripStore.parse(TripStore.encode(listOf(t))).single())
    }

    @Test fun oldAndDamagedTripsStillLoad() {
        val old = """[{"id":1,"end":2,"km":3.0,"kwh":null,"price":0,"max":80,"auto":true}]"""
        assertNull(TripStore.parse(old).single().flowLine)
        val bad = """[{"id":1,"end":2,"km":3.0,"kwh":null,"price":0,"max":80,"auto":true,"flow":{"secs":[1],"line":"D"}}]"""
        assertNull(TripStore.parse(bad).single().flowSecs)
        assertNull(ActiveTrip(0, false).finish(1000, 0.0).flowLine) // no sample: no timeline
        // an active trip saved before this feature resumes with an empty timeline
        val oldActive = """{"start":5,"auto":true,"max":0,"c49":{"last":null,"total":0},"c40":{"last":null,"total":0},"soc0":null,"soc1":null,"avg82":null,"avg81":null}"""
        assertEquals(0, TripStore.parseActive(oldActive)!!.flow.buckets.size)
    }

    @Test fun shortRegenBurstsStillShowInWideBuckets() {
        assertEquals(FlowTimeline.REGEN, FlowTimeline.letter(intArrayOf(48, 0, 16, 0, 0))) // 16 of 64 s
        assertEquals(FlowTimeline.DRIVE, FlowTimeline.letter(intArrayOf(54, 0, 10, 0, 0)))
        assertEquals(FlowTimeline.STOP, FlowTimeline.letter(intArrayOf(0, 0, 0, 5, 0)))
        assertEquals(1, FlowTimeline.parse(org.json.JSONObject("""{"secs":[0,0,0,0,0],"w":0,"b":[]}"""))!!.width)
    }
}
