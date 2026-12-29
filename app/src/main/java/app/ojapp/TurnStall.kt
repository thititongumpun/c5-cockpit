package app.ojapp

import android.content.Context
import android.content.pm.PackageManager
import kotlin.concurrent.thread

/** Diagnostic only. ETA may change while the turn itself stays frozen (2026-12-18, 190 m). */
internal class TurnStall {
    private var anchor: NavState.Snap? = null
    private var startLat = 0.0
    private var startLon = 0.0
    private var since = 0L
    private var last = 0L
    private var reported = false

    fun update(now: Long, s: NavState.Snap?, metres: Int?, lat: Double, lon: Double): String? {
        val prev = anchor
        val continuous = now - last in 0..5_000
        last = now
        val wasStalled = reported && continuous && prev != null && prev.key == s?.key
        if (s == null || s.key?.contains("|${BatteryProvider.MAPS_AUTO}|") != true ||
            metres == null || metres !in 1..999 || s.rerouting) {
            anchor = null
            reported = false
            return if (wasStalled) "changed" else null
        }
        if (!continuous || prev == null || prev.key != s.key || prev.title != s.title ||
            prev.text != s.text || prev.iconHash != s.iconHash || prev.reroutedAt != s.reroutedAt) {
            anchor = s
            startLat = lat
            startLon = lon
            since = now
            reported = false
            return if (wasStalled) "changed" else null
        }
        // Require displacement, not accumulated GPS drift at traffic lights.
        if (reported || now - since < 30_000 || RouteLine.dist(startLat, startLon, lat, lon) < 120) return null
        reported = true
        return "suspect"
    }

    fun record(c: Context, what: String, metres: Int?) {
        val app = c.applicationContext
        val onTop = LauncherTapService.running?.activePkg()?.let { it == BatteryProvider.MAPS_AUTO }
        val guide = NavState.googleAlive()
        val step = NavState.google()?.stepM
        val at = System.currentTimeMillis()
        thread(name = "turn-stall") {
            val pkg = BatteryProvider.MAPS_AUTO
            fun granted(p: String) = runCatching {
                app.packageManager.checkPermission("android.permission.$p", pkg) == PackageManager.PERMISSION_GRANTED
            }.getOrNull()
            // On API 30 --package needs INTERACT_ACROSS_USERS. Never log the raw dump.
            val ops = locationOps(AppCloser.dumpsys(app, 256 * 1024, "appops", "--op", "FINE_LOCATION"))
            ProbeLog.post(app, "turnStall", mapOf("what" to what, "at" to at, "turnM" to metres,
                "mapsOnTop" to onTop, "guideAlive" to guide, "guideM" to step,
                "fine" to granted("ACCESS_FINE_LOCATION"), "background" to granted("ACCESS_BACKGROUND_LOCATION"),
                "mapsFineOps" to ops))
        }
    }

    companion object {
        private val timing = Regex("""^(Access|Reject): \[([a-z-]+)][^(]*\(([-+0-9dhms]+)\)""")
        fun locationOps(dump: String): List<String>? {
            val lines = dump.lineSequence().map { it.trim() }.iterator()
            while (lines.hasNext()) {
                if (lines.next() != "Package ${BatteryProvider.MAPS_AUTO}:") continue
                return lines.asSequence().takeWhile { it.isNotBlank() && !it.startsWith("Package ") && !it.startsWith("Uid ") }
                    .mapNotNull { timing.find(it)?.groupValues?.drop(1)?.joinToString(" ") }.take(16).toList()
            }
            return null
        }
    }
}
