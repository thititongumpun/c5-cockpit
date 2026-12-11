package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class IncidentsTest {
    private val sample = """[{"eid":"995812","title":"อุบัติเหตุ โคกโคเฒ่า","latitude":"14.461572526795","longitude":"100.19357308745","type":"3","start":"2026-12-04 15:42:00","stop":"2026-12-04 16:42:00","icon":"accident","severity":1},{"eid":"x","latitude":"bad"}]"""
    // straight line north from 13.8, 100.5, about 11 km; the car is at its start
    private val route = RouteLine.Route(doubleArrayOf(13.8, 13.9), doubleArrayOf(100.5, 100.5))
    private val start = Incidents.parse(sample)[0].startMs
    private fun ev(northM: Double, eastM: Double = 0.0, startMs: Long = start, stopMs: Long = start + 3_600_000L) =
        Incidents.Incident("1", "t", "accident", 13.8 + northM / 110_540.0, 100.5 + eastM / 108_000.0, startMs, stopMs)

    @Test fun parse() {
        val l = Incidents.parse(sample)
        assertEquals(1, l.size); assertEquals("995812", l[0].id); assertEquals("accident", l[0].kind)
        assertEquals(start + 3_600_000L, l[0].stopMs)
        assertEquals(1796373720000L, l[0].startMs) // 2026-12-04 15:42 +07:00
    }
    @Test fun ahead() {
        val now = start + 20 * 60_000L
        val hit = Incidents.ahead(listOf(ev(1200.0)), route, 0.0, now)
        assertNotNull(hit); assertEquals(1200.0, hit!!.second.toDouble(), 50.0)
        assertNull(Incidents.ahead(listOf(ev(-300.0)), route, 0.0, now)) // behind
        assertNull(Incidents.ahead(listOf(ev(1200.0)), route, 3000.0, now)) // passed
        assertNull(Incidents.ahead(listOf(ev(3000.0)), route, 0.0, now)) // too far
        assertNull(Incidents.ahead(listOf(ev(1200.0, 200.0)), route, 0.0, now)) // beside the line
        assertNull(Incidents.ahead(listOf(ev(1200.0)), route, 0.0, start + 3 * 3_600_000L)) // stopped 2 h ago
        assertNull(Incidents.ahead(listOf(ev(1200.0, startMs = now - 3 * 86_400_000L, stopMs = 0)), route, 0.0, now)) // 3 days old
    }
}
