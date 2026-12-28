package app.ojapp

import org.junit.Assert.*
import org.junit.Test

class EnergyForecastTest {
    private val dLat = 1 / 110_540.0 // one metre north in degrees
    /** 10 km north, a point every km; 90 km/h on the first 5 km, no limit after. */
    private fun line(jams: List<RouteLine.Jam> = emptyList(), limits: List<RouteLine.Limit> = listOf(RouteLine.Limit(0, 5, 90))) =
        RouteLine.Route(DoubleArray(11) { 13.8 + it * 1000 * dLat }, DoubleArray(11) { 100.5 }, jams, limits = limits)
    private val wh90 = 1.2 * TripEnergy.steadyWhKm(90.0) // this car learned 1.2 x the model

    @Test fun expectedKmh_isTheLimitSlowedByTheJamDelay() {
        assertEquals(90.0, EnergyForecast.expectedKmh(line(), 0)!!, 1e-9)
        assertNull(EnergyForecast.expectedKmh(line(), 7)) // no limit
        val slow = line(listOf(RouteLine.Jam(0, 2, 2, 36)), listOf(RouteLine.Limit(0, 10, 100)))
        assertEquals(66.67, EnergyForecast.expectedKmh(slow, 1)!!, 0.1) // 2 km: 72 s free + 36 s delay
        assertEquals(100.0, EnergyForecast.expectedKmh(slow, 3)!!, 1e-9)
        assertNull(EnergyForecast.expectedKmh(line(listOf(RouteLine.Jam(0, 2, RouteLine.CLOSED, 0))), 0))
    }

    @Test fun forecast_usesTheLearnedFactorAndFallsBackToTheBaseline() {
        val f = EnergyForecast.forecast(line(), 0.0, 80.0, 15.0, 1.2)!!
        assertEquals(10.0, f.km, 0.01)
        assertEquals(10 * 150 / (TripStore.PACK_KWH * 10), f.basePct, 0.01)
        assertEquals((5 * wh90 + 5 * 150) / (TripStore.PACK_KWH * 10), f.personalPct, 0.01)
        assertEquals(0.5, f.coverage, 0.01)
    }

    @Test fun forecast_countsOnlyTheRestOfTheRoute() {
        val f = EnergyForecast.forecast(line(), 2500.0, 80.0, 15.0, 1.2)!!
        assertEquals(7.5, f.km, 0.01)
        assertEquals(2.5 / 7.5, f.coverage, 0.01)
        val past = EnergyForecast.forecast(line(), 7500.0, 80.0, 15.0, 1.2)!!
        assertEquals(0.0, past.coverage, 1e-9)
        assertEquals(past.basePct, past.personalPct, 0.01)
    }

    @Test fun forecast_withoutLearnedDataEqualsTheBaseline() {
        val f = EnergyForecast.forecast(line(), 0.0, 80.0, 15.0, null)!!
        assertEquals(0.0, f.coverage, 1e-9)
        assertEquals(f.basePct, f.personalPct, 0.01)
        assertNull(EnergyForecast.forecast(line(), 0.0, 80.0, null, 1.2))
    }

    @Test fun forecast_modelsOnlySectionsAround80To120() {
        val slow = EnergyForecast.forecast(line(limits = listOf(RouteLine.Limit(0, 5, 60))), 0.0, 80.0, 15.0, 1.2)!!
        assertEquals(0.0, slow.coverage, 1e-9)
        assertEquals(slow.basePct, slow.personalPct, 0.01)
    }

    @Test fun tally_isDueEveryFiveKmAndGivesBiasAndRmse() {
        val t = EnergyForecast.Tally()
        assertTrue(t.due(10.0))
        t.add(EnergyForecast.Forecast(10.0, 3.0, 2.0, 0.4), 80.0)
        assertFalse(t.due(6.0))
        assertTrue(t.due(5.0))
        assertTrue(t.due(15.5)) // rerouted onto a longer line
        t.add(EnergyForecast.Forecast(5.0, 1.0, 1.5, 0.6), 78.0)
        val c = t.check(76.0) // real cost 4 and 2
        assertEquals(2, c["n"])
        assertEquals(-1.0, c["base_bias"])
        assertEquals(1.0, c["base_rmse"])
        assertEquals(-1.25, c["personal_bias"])
        assertEquals(1.46, c["personal_rmse"])
        assertEquals(0.5, c["coverage"])
        assertEquals(80.0, c["soc0"])
        assertNull(t.check(null)["base_bias"])
    }
}
