package app.ojapp

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.roundToInt

class TripEnergyTest {
    private fun trip(id: Long, km: Double, drop: Double, modelWh: Double?) =
        Trip(id, id + 1, km, null, 0.0, 100, true, 80.0, 80.0 - drop, modelWh = modelWh)
    /** 10 km, 2.5 % = 1526.25 Wh used, the model said [modelWh]. */
    private fun ten(id: Long, modelWh: Double? = 1526.25) = trip(id, 10.0, 2.5, modelWh)

    @Test fun steadyWhKm_matchesTheMapsBuildsTable() { // C5RangeTest there: 42735 Wh gives 306, 272, 241, 214, 190 km
        assertEquals(listOf(306, 272, 241, 214, 190), (80..120 step 10).map { (42735 / TripEnergy.steadyWhKm(it.toDouble())).roundToInt() })
    }

    @Test fun steadyDrive_addsRoadLoadAndDistance() {
        val e = TripEnergy()
        for (s in 0..400) e.add(s * 1000L, 90.0, 1)
        assertEquals(10.0, e.km, 1e-6)
        assertEquals(10 * TripEnergy.steadyWhKm(90.0), e.wh, 1e-6)
        assertEquals(e.wh, e.usableWh(10.5)!!, 0.0)
        assertNull(e.usableWh(12.0)) // the car counted more than the speed explains
        assertNull(TripEnergy().usableWh(0.0))
    }

    @Test fun standingStill_costsAccessoriesOnly_andSpeedingUpCostsExtra() {
        val still = TripEnergy()
        for (s in 0..3600) still.add(s * 1000L, 0.0, 0)
        assertEquals(1000.0, still.wh, 1e-6)
        val up = TripEnergy(); up.add(0, 0.0, 1); up.add(10_000, 72.0, 1)
        val down = TripEnergy(); down.add(0, 72.0, 4); down.add(10_000, 0.0, 4)
        assertEquals(TripEnergy.ACCEL_LOSS * 0.5 * 1785 * 400 / 3600, up.wh - down.wh, 1e-6)
    }

    @Test fun aGapOrUnknownSpeed_isNotBridged() {
        val e = TripEnergy()
        e.add(0, 90.0, 1); e.add(60_000, 90.0, 1); e.add(65_000, null, 1); e.add(71_000, 90.0, 1)
        assertEquals(0.0, e.km, 0.0)
        e.add(81_000, 90.0, 1)
        assertEquals(0.25, e.km, 1e-9)
    }

    @Test fun charging_makesTheTripUnusable_alsoAfterARestart() {
        val e = TripEnergy()
        for (s in 0..400) e.add(s * 1000L, 90.0, 1)
        val kept = TripEnergy.parse(e.json())
        assertEquals(e.wh, kept.usableWh(10.0)!!, 1e-9)
        e.add(401_000, 0.0, 2)
        assertNull(e.usableWh(10.0))
        assertNull(TripEnergy.parse(e.json()).usableWh(10.0))
        assertEquals(0.0, TripEnergy.parse(null).km, 0.0)
    }

    @Test fun lastNightsChargingValue_atReadyDoesNotSpoilTheTrip() {
        val e = TripEnergy()
        for (s in 0..20) e.add(s * 1000L, 0.0, 2) // CarInfo answers its last value until flow changes
        for (s in 21..421) e.add(s * 1000L, 90.0, 1)
        assertNotNull(e.usableWh(e.km))
    }

    @Test fun learn_needsThreeTripsAndThirtyKm() {
        assertNull(TripEnergy.learn(listOf(ten(1), ten(2))))
        assertNull(TripEnergy.learn(List(3) { trip(it.toLong(), 9.0, 2.5, 1500.0) }))
        val f = TripEnergy.learn(List(3) { ten(it.toLong(), 1526.25 / 1.1) })!!
        assertEquals(1.1, f.value, 1e-9)
        assertEquals(30.0, f.km, 1e-9)
    }

    @Test fun learn_usesTheNewest150KmAndSkipsJunk() {
        val old = List(10) { ten(it.toLong(), 1000.0) }
        val new = List(15) { ten(100L + it, 1526.25) }
        assertEquals(1.0, TripEnergy.learn(old + new)!!.value, 1e-9)
        val junk = listOf(ten(200, null), ten(201, 10.0), ten(202, 50_000.0), trip(203, 10.0, 0.0, 1500.0), trip(204, 0.5, 0.1, 61.0))
        assertEquals(1.0, TripEnergy.learn(new + junk)!!.value, 1e-9)
    }

    @Test fun modelEnergy_survivesStorage_andOldTripsHaveNone() {
        assertEquals(1526.25, TripStore.parse(TripStore.encode(listOf(ten(1)))).single().modelWh!!, 1e-9)
        assertNull(TripStore.parse(TripStore.encode(listOf(ten(1, null)))).single().modelWh)
        val a = ActiveTrip(0, true)
        for (s in 0..400) a.energy.add(s * 1000L, 90.0, 1)
        a.km49.add(0.0); a.km49.add(10.0)
        val back = TripStore.parseActive(TripStore.encodeActive(a))!!
        assertEquals(a.energy.wh, back.finish(400_000, 0.0).modelWh!!, 1e-9)
    }
}
