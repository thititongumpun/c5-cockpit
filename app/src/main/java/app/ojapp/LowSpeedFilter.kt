package app.ojapp

import kotlin.math.abs
import kotlin.math.cos

/** Smooths GPS position at walking/crawl speed (#39): noise of a few metres is larger than the motion, so the glide zig-zags. */
object LowSpeedFilter {
    private const val M_PER_DEG = 111_320.0
    private const val SNAP_M = 25.0 // a bigger jump is a real move (tunnel exit, first fix): follow it at once

    /** EMA weight of the new fix: 1 from 2.5 m/s (9 km/h) up, down to 0.15 when nearly stopped. */
    /** Unknown speed (no GPS speed, NaN) = no smoothing: treating it as "stopped" lags ~28 m at 60 km/h. */
    fun alpha(speedMs: Float): Double = if (speedMs.isNaN()) 1.0 else (speedMs / 2.5).coerceIn(0.15, 1.0)

    /** [prev] = last output (lat, lon) or null; returns the position to draw. */
    fun smooth(prev: Pair<Double, Double>?, lat: Double, lon: Double, speedMs: Float): Pair<Double, Double> {
        if (prev == null) return lat to lon
        val dy = (lat - prev.first) * M_PER_DEG
        val dx = (lon - prev.second) * M_PER_DEG * cos(Math.toRadians(lat))
        if (abs(dx) > SNAP_M || abs(dy) > SNAP_M) return lat to lon
        val a = alpha(speedMs)
        return (prev.first + (lat - prev.first) * a) to (prev.second + (lon - prev.second) * a)
    }
}
