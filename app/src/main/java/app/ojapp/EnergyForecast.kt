package app.ojapp

import android.content.Context
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Shadow mode, nothing shown: battery % the rest of a navigated route will cost, the arrival-% baseline vs the road-load
 * model x this car's learned factor ([TripEnergy]), checked against the real SOC drop when the navigation ends. No location kept, no API calls.
 * Main thread (RouteLine's fix handler).
 */
object EnergyForecast {
    const val STEP_KM = 5.0
    private val MODELLED = 75.0..125.0 // steady driving; slower traffic costs more than a steady-speed model says

    class Forecast(val km: Double, val basePct: Double, val personalPct: Double, val coverage: Double)

    /** Expected km/h on points [i, i+1]: the speed limit, slowed by a jam's delay spread over the jam; null without a limit or on a closure. */
    fun expectedKmh(r: RouteLine.Route, i: Int): Double? {
        val limit = RouteLine.limitAt(r, (r.cum[i] + r.cum[i + 1]) / 2) ?: return null
        val jam = r.jams.firstOrNull { it.s <= i && i < it.e } ?: return limit.toDouble()
        if (jam.level == RouteLine.CLOSED) return null
        return 1 / (1.0 / limit + jam.delayS / 3600.0 / ((r.cum[jam.e] - r.cum[jam.s]) / 1000))
    }

    /** Null when the baseline has no input (SOC or average). Sections outside [MODELLED], or all without a [factor], use the baseline's Wh/km. */
    fun forecast(r: RouteLine.Route, alongM: Double, socPct: Double, planAvg: Double?, factor: Double?): Forecast? {
        val remainM = (r.len - alongM).coerceAtLeast(0.0)
        val arrive = TripStore.arrivalPct(socPct, remainM.roundToInt(), planAvg) ?: return null
        val baseWhKm = (planAvg ?: return null) * 10
        var wh = 0.0
        var learnedM = 0.0
        for (i in 0 until r.size - 1) {
            val m = r.cum[i + 1] - maxOf(r.cum[i], alongM)
            if (m <= 0) continue
            val model = factor?.let { f -> expectedKmh(r, i)?.takeIf { it in MODELLED }?.let { f * TripEnergy.steadyWhKm(it) } }
            if (model != null) learnedM += m
            wh += m / 1000 * (model ?: baseWhKm)
        }
        return Forecast(remainM / 1000, socPct - arrive, wh / (TripStore.PACK_KWH * 10), if (remainM > 0) learnedM / remainM else 0.0)
    }

    /**
     * Aggregates only. Error = predicted cost - (SOC at the forecast - SOC at the end) = (pred - socAt) + socEnd,
     * so n, sum and sum of squares of (pred - socAt) per model give the bias and RMSE without keeping each forecast.
     */
    class Tally {
        var n = 0
            private set
        private var lastKm: Double? = null
        var leftKm: Double? = null
        private var socFirst = 0.0
        private var coverage = 0.0
        private val base = DoubleArray(2)
        private val personal = DoubleArray(2)

        fun due(remainKm: Double) = lastKm?.let { abs(it - remainKm) >= STEP_KM } ?: true

        fun add(f: Forecast, soc: Double) {
            if (n == 0) socFirst = soc
            n++; lastKm = f.km; coverage += f.coverage
            for ((sums, pred) in listOf(base to f.basePct, personal to f.personalPct)) {
                val a = pred - soc
                sums[0] += a; sums[1] += a * a
            }
        }

        fun check(socEnd: Double?): Map<String, Any?> {
            fun bias(s: DoubleArray) = socEnd?.let { r2(s[0] / n + it) }
            fun rmse(s: DoubleArray) = socEnd?.let { r2(sqrt(((s[1] + 2 * it * s[0]) / n + it * it).coerceAtLeast(0.0))) }
            return linkedMapOf("n" to n, "left_km" to leftKm?.let(::r2), "soc0" to socFirst, "soc1" to socEnd,
                "base_bias" to bias(base), "base_rmse" to rmse(base), "personal_bias" to bias(personal), "personal_rmse" to rmse(personal),
                "coverage" to r2(coverage / n))
        }
    }

    private var tally = Tally()

    fun tick(c: Context, r: RouteLine.Route, alongM: Double) {
        val remainKm = (r.len - alongM) / 1000
        tally.leftKm = remainKm
        if (!tally.due(remainKm)) return
        val soc = TripRecorder.socNow ?: return
        if (TripRecorder.planAvg == null) return // the baseline needs it
        val factor = TripRecorder.energyFactor?.value
        val f = forecast(r, alongM, soc, TripRecorder.planAvg, factor) ?: return
        tally.add(f, soc)
        ProbeLog.post(c, "energy", linkedMapOf("what" to "forecast", "km" to r2(f.km), "base" to r2(f.basePct),
            "personal" to r2(f.personalPct), "coverage" to r2(f.coverage), "soc" to soc, "factor" to factor?.let(::r2)))
    }

    /** Navigation ended ([why] = RouteLine's end reason; only `arrived` / a small left_km makes the errors comparable). */
    fun end(c: Context, why: String) {
        val t = tally
        tally = Tally()
        if (t.n > 0) ProbeLog.post(c, "energy", linkedMapOf<String, Any?>("what" to "forecast_check", "why" to why) + t.check(TripRecorder.socNow))
    }

    private fun r2(x: Double) = (x * 100).roundToInt() / 100.0
}
