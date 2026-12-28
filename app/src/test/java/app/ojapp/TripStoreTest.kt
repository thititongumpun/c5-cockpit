package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class TripStoreTest {
    private fun trip(id: Long, km: Double = 5.0, l: Double? = 0.5, price: Double = 40.0) = Trip(id, id + 600_000, km, l, price, 80, true)

    @Test fun decodesCarValues() {
        assertEquals(123.4, TripStore.tenths(intArrayOf(0, 0, 4, 210))!!, 1e-9) // 1234 x 0.1
        assertEquals(0.0, TripStore.tenths(intArrayOf(0, 0, 0, 0))!!, 1e-9)
        assertNull(TripStore.tenths(intArrayOf(255, 255, 255, 255)))
        assertNull(TripStore.tenths(intArrayOf(0, 1)))
        assertEquals(1L, TripStore.u32(intArrayOf(0, 0, 0, 1)))
        assertEquals(0x80000000L, TripStore.u32(intArrayOf(128, 0, 0, 0))) // no sign extension
        assertEquals(90, TripStore.speed(intArrayOf(0, 90)))
        assertEquals(300, TripStore.speed(intArrayOf(1, 44)))
        assertNull(TripStore.speed(intArrayOf(255, 255)))
        assertNull(TripStore.speed(intArrayOf(1, 200))) // 456 km/h
        assertNull(TripStore.speed(intArrayOf(5)))
        assertEquals(73.25, TripStore.socPct(intArrayOf(28, 157))!!, 1e-9) // car log 2026-11-25
        assertEquals(71.22, TripStore.socPct(intArrayOf(27, 210))!!, 1e-9)
        assertNull(TripStore.socPct(intArrayOf(255, 255))) // 655 %: invalid
        assertNull(TripStore.socPct(intArrayOf(7)))
    }

    @Test fun counterSumsRisesAndSurvivesAReset() {
        val c = Counter()
        c.add(null); assertEquals(0.0, c.total, 0.0)
        c.add(100.0) // first reading only seeds
        assertEquals(0.0, c.total, 0.0)
        c.add(100.5); c.add(103.0)
        assertEquals(3.0, c.total, 1e-9)
        c.add(0.4) // the car restarted its counter: counts as 0.4 new
        assertEquals(3.4, c.total, 1e-9)
        c.add(null); c.add(1.4)
        assertEquals(4.4, c.total, 1e-9)
    }

    @Test fun activeTripTakesTheLargerOfCmd49AndCmd40() {
        val a = ActiveTrip(1_000, true)
        a.km40.add(10.0); a.km40.add(12.0)
        assertEquals(2.0, a.km(), 1e-9) // no 49 yet
        a.km49.add(0.1); a.km49.add(1.5) // 49 seeded late at READY: missed the first 0.1 km that 40 counted
        assertEquals(2.0, a.km(), 1e-9)
        a.km49.add(2.6)
        assertEquals(2.5, a.km(), 1e-9)
        assertNull(a.kwh()) // no consumption value: unknown, not 0
        a.addSoc(73.25); assertEquals(0.0, a.kwh()!!, 0.0) // one reading: first == last, 0 used so far
        a.addSoc(71.22)
        assertEquals(2.03 / 100 * 61.05, a.kwh()!!, 1e-9) // the 11.5 km trip of 2026-11-25: ~1.24 kWh
        val t = a.finish(9_000, 4.0) // THB/kWh
        assertEquals(2.03 / 100 * 61.05 * 4.0, t.cost!!, 1e-9)
        val ch = ActiveTrip(1, true); ch.addSoc(50.0); ch.addSoc(55.0)
        assertEquals(0.0, ch.kwh()!!, 0.0) // charged during the trip: no negative energy
        assertNull(Trip(1, 2, 1.0, 0.3, 0.0, 0, false).cost) // price not set
        assertNull(Trip(1, 2, 1.0, null, 40.0, 0, false).cost)
    }

    @Test fun avgConsumptionDecodesAndDrivesTripEnergy() {
        assertEquals(14.6, TripStore.avg(intArrayOf(0, 146, 0, 0))!!, 1e-9) // car logcat 2026-11-22
        assertEquals(-1.2, TripStore.avg(intArrayOf(0, 12, 0, 1))!!, 1e-9) // regen downhill
        assertNull(TripStore.avg(intArrayOf(255, 255, 0, 0))); assertNull(TripStore.avg(intArrayOf(0, 1)))
        val a = ActiveTrip(1, true); a.km40.add(0.0); a.km40.add(11.5); a.addSoc(73.25); a.addSoc(71.22)
        a.avg82 = 10.8
        assertEquals(11.5 * 10.8 / 100, a.kwh()!!, 1e-9) // JaecooApp's way when cmd 82 answered
        a.avg82 = 0.0
        assertEquals(2.03 / 100 * 61.05, a.kwh()!!, 1e-9) // cmd 82 dead: battery % fallback
        val t = a.also { it.avg82 = 10.8 }.finish(2, 4.0)
        assertEquals(73.25, t.soc0!!, 0.0); assertEquals(71.22, t.soc1!!, 0.0); assertEquals(10.8, t.per100!!, 1e-9)
    }

    @Test fun activeTripRoundTripsThroughJson() {
        val a = ActiveTrip(1_000, false, Counter(5.0, 1.5), Counter(), 73.25, 71.0, 88)
        val b = TripStore.parseActive(TripStore.encodeActive(a))!!
        assertEquals(1_000L, b.startMs); assertEquals(false, b.auto); assertEquals(88, b.maxKmh)
        assertEquals(5.0, b.km49.last!!, 0.0); assertEquals(1.5, b.km49.total, 0.0)
        assertNull(b.km40.last); assertEquals(73.25, b.socFirst!!, 0.0); assertEquals(71.0, b.socLast!!, 0.0)
        assertNull(b.avg82)
        assertEquals(12.3, TripStore.parseActive(TripStore.encodeActive(a.also { it.avg82 = 12.3 }))!!.avg82!!, 0.0)
        assertNull(TripStore.parseActive("""{"start":1,"auto":true,"max":0,"c49":{"last":null,"total":0},"c40":{"last":null,"total":0},"fuel":{"last":null,"total":0}}""")!!.socFirst) // pre-EV active trip
        assertNull(TripStore.parseActive("not json")); assertNull(TripStore.parseActive(null))
    }

    @Test fun historyRoundTripsAndKeepsNullFuel() {
        val list = listOf(trip(2, 3.5, null), trip(1), Trip(3, 4, 5.0, 0.6, 4.0, 50, true, 80.0, 79.0))
        assertEquals(list, TripStore.parse(TripStore.encode(list)))
        assertEquals(emptyList<Trip>(), TripStore.parse("garbage"))
        assertEquals(emptyList<Trip>(), TripStore.parse(null))
        // a trip saved before the EV change ("l" = litres, always 0 here) keeps its km and has no kWh
        assertNull(TripStore.parse("""[{"id":1,"end":2,"km":11.8,"l":0.0,"price":40,"max":63,"auto":true}]""").single().kwh)
    }

    @Test fun capKeepsNewest200() {
        var list = emptyList<Trip>()
        for (i in 1..205L) list = TripStore.add(list, trip(i))
        assertEquals(TripStore.CAP, list.size)
        assertEquals(205L, list.first().id)
        assertEquals(6L, list.last().id) // 1..5 dropped
    }

    @Test fun deleteOneAndClearAll() {
        val list = listOf(trip(3), trip(2), trip(1))
        assertEquals(listOf(3L, 1L), TripStore.remove(list, 2).map { it.id })
        assertEquals(list, TripStore.remove(list, 99))
        // clear all = an empty list survives the JSON round trip
        assertEquals(emptyList<Trip>(), TripStore.parse(TripStore.encode(emptyList())))
    }

    @Test fun totalsSinceStartOfDayAndMonth() {
        val now = Calendar.getInstance().apply { set(2026, Calendar.NOVEMBER, 24, 15, 0, 0) }.timeInMillis
        fun at(m: Int, d: Int, h: Int) = Calendar.getInstance().apply { set(2026, m, d, h, 0, 0) }.timeInMillis
        val trips = listOf(trip(at(Calendar.NOVEMBER, 24, 9), 10.0, 1.0), trip(at(Calendar.NOVEMBER, 23, 20), 4.0, null), trip(at(Calendar.OCTOBER, 31, 12), 100.0, 9.0))
        val day = TripStore.totals(trips, TripStore.startOfDay(now))
        assertEquals(1, day.count); assertEquals(10.0, day.km, 1e-9); assertEquals(40.0, day.cost, 1e-9)
        val month = TripStore.totals(trips, TripStore.startOfMonth(now))
        assertEquals(2, month.count); assertEquals(14.0, month.km, 1e-9); assertEquals(1.0, month.kwh, 1e-9)
        assertTrue(TripStore.startOfMonth(now) <= TripStore.startOfDay(now))
        assertNotNull(TripStore.totals(emptyList(), 0))
    }

    @Test fun arrivalPct() {
        assertEquals(67.71, TripStore.arrivalPct(80.0, 50_000, 15.0)!!, 0.01)
        assertNull(TripStore.arrivalPct(null, 50_000, 15.0)); assertNull(TripStore.arrivalPct(80.0, null, 15.0)); assertNull(TripStore.arrivalPct(80.0, 50_000, null))
        assertNull(TripStore.arrivalPct(80.0, -1, 15.0))
        assertNull(TripStore.arrivalPct(80.0, 50_000, 2.0)); assertNull(TripStore.arrivalPct(80.0, 50_000, 45.0))
        assertTrue(TripStore.arrivalPct(10.0, 500_000, 15.0)!! < 0)
    }

    // trip of [km] at [per100] kWh/100 km, battery 80 % at the start
    private fun lt(id: Long, km: Double, per100: Double) = Trip(id, id, km, null, 0.0, 80, true, 80.0, 80.0 - per100 * km / TripStore.PACK_KWH)

    @Test fun learnedAvg() {
        assertNull(TripStore.learnedAvg(emptyList()))
        val l = TripStore.learnedAvg(listOf(lt(1, 10.0, 15.0), lt(2, 20.0, 15.0), lt(3, 30.0, 15.0)))!!
        assertEquals(15.0, l.first, 0.01); assertEquals(1.0, l.second, 0.0)
        assertEquals(0.125, TripStore.learnedAvg(listOf(lt(1, 5.0, 15.0), lt(2, 20.0, 15.0)))!!.second, 0.001)
        val junk = listOf(lt(1, 20.0, 15.0), Trip(2, 2, 10.0, null, 0.0, 80, true, 70.0, 75.0), lt(3, 10.0, 40.0))
        assertEquals(15.0, TripStore.learnedAvg(junk)!!.first, 0.01)
        val old = TripStore.learnedAvg(listOf(lt(1, 100.0, 20.0), lt(2, 100.0, 15.0), lt(3, 100.0, 15.0)))!! // newest two reach 150 km
        assertEquals(15.0, old.first, 0.01)
    }

    @Test fun kmPerPct_onlyFromEnoughTrips() {
        assertEquals(4.07, TripStore.kmPerPct(TripStore.learnedAvg(listOf(lt(1, 10.0, 15.0), lt(2, 20.0, 15.0))))!!, 1e-9) // 61.05 / 15
        assertNull(TripStore.kmPerPct(TripStore.learnedAvg(listOf(lt(1, 15.0, 15.0))))) // under 20 km
        assertNull(TripStore.kmPerPct(TripStore.learnedAvg(listOf(lt(1, 22.0, 10.0))))) // 3.6 % used
        assertNull(TripStore.kmPerPct(null))
    }

    @Test fun planAvg() {
        assertEquals(15.0, TripStore.planAvg(null, 15.0, 0.0)!!, 0.0)
        assertEquals(12.0, TripStore.planAvg(12.0 to 1.0, 20.0, 0.0)!!, 0.0)
        assertEquals(16.0, TripStore.planAvg(12.0 to 1.0, 20.0, 40.0)!!, 0.0) // halfway
        assertEquals(12.0, TripStore.planAvg(12.0 to 1.0, null, 40.0)!!, 0.0)
        assertEquals(12.0, TripStore.planAvg(12.0 to 1.0, 2.0, 40.0)!!, 0.0)
        assertNull(TripStore.planAvg(null, null, 0.0)); assertNull(TripStore.planAvg(null, 2.0, 0.0))
    }
}
