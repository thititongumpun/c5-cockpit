package app.ojapp

import org.json.JSONObject
import kotlin.math.abs

/**
 * What the road-load model says a trip should cost, from speed alone, to compare with its real SOC drop. The ratio over recent trips
 * ([learn]) is this car's own factor. Replaced the 4 km steady stretches (range_history): 24 days of car logs held none. No location.
 */
class TripEnergy(var wh: Double = 0.0, var km: Double = 0.0, private var charged: Boolean = false) {
    private var lastAt: Long? = null
    private var lastMs = 0.0

    /** Called each second, uses one speed every [STEP_MS]: [ACCEL_LOSS] was checked at that step, and at 1 Hz whole-km/h jitter would count as acceleration. */
    fun add(now: Long, speedKmh: Double?, flow: Int?) {
        if (flow == 2 && km > 0) charged = true // at READY the car may still answer 2 from the last charge
        if (speedKmh == null) { lastAt = null; return }
        val dt = lastAt?.let { now - it }
        if (dt != null && dt in 0 until STEP_MS) return
        val ms = speedKmh / 3.6
        if (dt != null && dt in STEP_MS..2 * STEP_MS) {
            val h = dt / 3_600_000.0
            val mean = (lastMs + ms) / 2
            km += mean * 3.6 * h
            wh += steadyWh(mean, mean * 3.6 * h, h) + ACCEL_LOSS * maxOf(0.0, ms * ms - lastMs * lastMs) * MASS_KG / 2 / 3600
        }
        lastAt = now; lastMs = ms
    }

    /** Null after charging, or when the integrated speed and the car's own [tripKm] differ by more than 10 % (gaps, a restart). */
    fun usableWh(tripKm: Double): Double? = wh.takeIf { !charged && km > 0 && abs(km - tripKm) <= tripKm * 0.1 }

    fun json(): JSONObject = JSONObject().put("wh", wh).put("km", km).put("charged", charged)

    /** Real ÷ modelled energy over [km] of recent trips. */
    data class Factor(val value: Double, val km: Double)

    companion object {
        private const val STEP_MS = 10_000L
        // The Maps build's C5 values (C5BatterySource, BydSpeedRange.c5WhKm): keep both the same. Spec sheet and physics, not measured.
        private const val MASS_KG = 1785.0
        private const val ROLLING_N = 180.0
        private const val DRAG_N = 0.47
        private const val EFFICIENCY = 0.90
        private const val AUX_W = 1000.0
        /** Share of the energy put into speeding up that regen does not return; 0.2-0.3 fitted 43 trips of 2026-11/12 best. */
        const val ACCEL_LOSS = 0.25

        private fun steadyWh(ms: Double, km: Double, h: Double) = (ROLLING_N + DRAG_N * ms * ms) * km / (3.6 * EFFICIENCY) + AUX_W * h

        /** Level road at a constant speed. */
        fun steadyWhKm(kmh: Double) = steadyWh(kmh / 3.6, 1.0, 1 / kmh)

        /** From the newest trips until 150 km are used; null below 3 trips or 30 km. */
        fun learn(trips: List<Trip>): Factor? {
            var km = 0.0; var real = 0.0; var model = 0.0; var n = 0
            for (t in trips.sortedByDescending { it.endMs }) {
                if (km >= 150) break
                val m = t.modelWh ?: continue
                val used = ((t.soc0 ?: continue) - (t.soc1 ?: continue)) * TripStore.PACK_KWH * 10
                if (t.km < 1 || m <= 0 || used / m !in 0.5..2.0) continue
                km += t.km; real += used; model += m; n++
            }
            return if (n < 3 || km < 30) null else Factor(real / model, km)
        }

        fun parse(o: JSONObject?) = o?.let { TripEnergy(it.optDouble("wh", 0.0), it.optDouble("km", 0.0), it.optBoolean("charged")) } ?: TripEnergy()
    }
}
