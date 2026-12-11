package app.ojapp

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.TimeZone
import kotlin.math.ceil
import kotlin.math.cos

/**
 * Plan 076: voice trip plan. DC stations from the community My Maps list (`tools/ev-dc-list.sh` -> `/store/dc-th.json`),
 * matched to a TomTom route; battery at arrival and at most one suggested charging stop. Pure parts are unit-tested.
 */
object TripPlan {
    data class Dc(val name: String, val provider: String, val lat: Double, val lon: Double, val kw: Int, val avail: Int? = null, val total: Int? = null, val addr: String = "", val prov: String = "")
    data class Along(val dc: Dc, val atM: Double, val offM: Double)
    data class Leg(val stop: Along, val pctAtStop: Double, val chargeTo: Int)
    data class Multi(val arrivePct: Double, val legs: List<Leg>, val reachable: Boolean)
    data class Plan(val arrivePct: Double, val stop: Along?, val pctAtStop: Double?, val chargeTo: Int?, val moreStops: Boolean)

    /** `{"s":[[name, provider, lat, lon, kw],…]}`; bad rows skipped, bad JSON = empty. */
    fun parseStations(json: String): List<Dc> = try {
        val a = JSONObject(json).getJSONArray("s")
        (0 until a.length()).mapNotNull { i ->
            val r = a.optJSONArray(i) ?: return@mapNotNull null
            val lat = r.optDouble(2); val lon = r.optDouble(3)
            if (lat.isNaN() || lon.isNaN()) null else Dc(r.optString(0), r.optString(1), lat, lon, r.optInt(4))
        }
    } catch (_: Throwable) { emptyList() }

    /** Plan 081: Worker `/ev/along` `{"src":"google","s":[{name,lat,lon,kw,total,avail,at}]}` -> Along list; entries without `at` dropped. */
    fun parseGoogle(json: String): List<Along> = try {
        val a = JSONObject(json).getJSONArray("s")
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            if (!o.has("at") || o.isNull("at")) return@mapNotNull null
            val at = o.optDouble("at", Double.NaN)
            val lat = o.optDouble("lat", Double.NaN); val lon = o.optDouble("lon", Double.NaN)
            val name = o.optString("name").trim()
            if (at.isNaN() || lat.isNaN() || lon.isNaN() || name.isEmpty()) return@mapNotNull null
            val avail = if (o.has("avail") && !o.isNull("avail")) o.optInt("avail") else null
            val total = if (o.has("total") && !o.isNull("total")) o.optInt("total") else null
            Along(Dc(name, "Google", lat, lon, o.optInt("kw", 0), avail, total, o.optString("addr"), o.optString("prov")), at, 0.0)
        }
    } catch (_: Throwable) { emptyList() }

    /** Plan 081: all Google stations + KML stations not within 200 m (straight line) of a Google one, sorted by atM, 300 m-along deduped (avail / higher kW wins). */
    fun merge(google: List<Along>, kml: List<Along>): List<Along> {
        val combined = (google + kml.filter { k -> google.none { g -> RouteLine.dist(g.dc.lat, g.dc.lon, k.dc.lat, k.dc.lon) <= 200.0 } }).sortedBy { it.atM }
        val out = ArrayList<Along>()
        fun better(a: Along, b: Along) = (a.dc.avail != null && b.dc.avail == null) || ((a.dc.avail != null) == (b.dc.avail != null) && a.dc.kw > b.dc.kw)
        for (h in combined) {
            val last = out.lastOrNull()
            if (last != null && h.atM - last.atM < 300) { if (better(h, last)) out[out.size - 1] = h } else out += h
        }
        return out
    }

    /** Stations within [maxOffM] of the route, sorted by metres along it; of two within 300 m along, the higher kW stays. */
    fun along(route: RouteLine.Route, all: List<Dc>, maxOffM: Double = 2000.0): List<Along> {
        if (route.size < 2) return emptyList()
        val pad = 0.03
        val minLat = route.lat.min() - pad; val maxLat = route.lat.max() + pad
        val minLon = route.lon.min() - pad; val maxLon = route.lon.max() + pad
        val hits = all.asSequence().filter { it.lat in minLat..maxLat && it.lon in minLon..maxLon }.mapNotNull { s ->
            // flat earth around the station: metres east / north
            val kx = 111_320.0 * cos(Math.toRadians(s.lat)); val ky = 110_540.0
            var best = Double.MAX_VALUE; var at = 0.0
            for (i in 0 until route.size - 1) {
                val ax = (route.lon[i] - s.lon) * kx; val ay = (route.lat[i] - s.lat) * ky
                val bx = (route.lon[i + 1] - s.lon) * kx; val by = (route.lat[i + 1] - s.lat) * ky
                val dx = bx - ax; val dy = by - ay; val l2 = dx * dx + dy * dy
                val t = if (l2 == 0.0) 0.0 else (-(ax * dx + ay * dy) / l2).coerceIn(0.0, 1.0)
                val px = ax + t * dx; val py = ay + t * dy
                val d = Math.hypot(px, py)
                if (d < best) { best = d; at = route.cum[i] + t * (route.cum[i + 1] - route.cum[i]) }
            }
            if (best <= maxOffM) Along(s, at, best) else null
        }.sortedBy { it.atM }.toList()
        val out = ArrayList<Along>()
        for (h in hits) {
            val last = out.lastOrNull()
            if (last != null && h.atM - last.atM < 300) { if (h.dc.kw > last.dc.kw) out[out.size - 1] = h } else out += h
        }
        return out
    }

    /** % of the pack used per km at [avg] kWh/100 km. */
    private fun perKm(avg: Double) = avg / 100 / TripStore.PACK_KWH * 100

    /** Plan 092: every charging stop to the destination. Each stop is reached with [reserveMin]..[reserveMax] % left (highest kW, tie = farther;
     *  none in the window = the farthest one still above [reserveMin]); charge to what the rest needs (+ reserve, up to 5 %), at most [chargeCap]. */
    fun planStops(socPct: Double, avgPer100: Double, lenM: Double, stops: List<Along>, reserveMin: Double = 20.0, reserveMax: Double = 30.0,
                  chargeCap: Double = 80.0, maxStops: Int = 4): Multi {
        val k = perKm(avgPer100)
        val sorted = stops.sortedBy { it.atM }
        val legs = ArrayList<Leg>()
        var pos = 0.0; var soc = socPct
        fun pct(m: Double) = soc - (m - pos) / 1000 * k
        fun up5(v: Double) = (ceil(v).toInt() + 4) / 5 * 5
        while (true) {
            if (pct(lenM) >= reserveMin) return Multi(pct(lenM).coerceAtLeast(0.0), legs, true)
            if (legs.size >= maxStops) return Multi(pct(lenM).coerceAtLeast(0.0), legs, false)
            val ok = sorted.filter { it.atM > pos && pct(it.atM) >= reserveMin }
            if (ok.isEmpty()) return Multi(pct(lenM).coerceAtLeast(0.0), legs, false)
            val win = ok.filter { pct(it.atM) <= reserveMax }
            val stop = if (win.isEmpty()) ok.last() else win.maxWith(compareBy<Along> { it.dc.kw }.thenBy { it.atM })
            val arr = pct(stop.atM)
            // never below what is left on arrival (rounded up to 5)
            val to = minOf(maxOf(up5(reserveMin + (lenM - stop.atM) / 1000 * k), up5(arr)), chargeCap.toInt())
            legs += Leg(stop, arr, to)
            pos = stop.atM; soc = maxOf(to.toDouble(), arr)
        }
    }

    /** The first stop of [planStops], for LowBattAlert / trip_stops. [arrivePct] = arrival with no charging. */
    fun plan(socPct: Double, avgPer100: Double, lenM: Double, stops: List<Along>, reservePct: Double = 20.0, maxChargePct: Double = 80.0): Plan {
        val m = planStops(socPct, avgPer100, lenM, stops, reservePct, reservePct + 10, maxChargePct)
        val first = m.legs.firstOrNull()
        return Plan((socPct - lenM / 1000 * perKm(avgPer100)).coerceAtLeast(0.0), first?.stop, first?.pctAtStop, first?.chargeTo, m.legs.size > 1 || !m.reachable)
    }

    // shortcut: fixed 16 kWh/100 km when the car has no live average yet; upgrade to a per-speed model if trip tests are off by > 5 points
    fun avgFor(avgNow: Double?): Double = avgNow?.takeIf { it in 5.0..40.0 } ?: 16.0

    private fun dur(sec: Int): String { val m = (sec + 30) / 60; return if (m >= 60) "${m / 60} ชม. ${m % 60} นาที" else "$m นาที" }

    /** The one Thai line Gemini speaks. [m] null = no SOC. */
    fun speak(destName: String, lenM: Double, sec: Int, nowMs: Long, socPct: Double?, m: Multi?, stopsCount: Int, zone: TimeZone): String {
        val eta = java.text.SimpleDateFormat("H:mm", Locale.US).apply { timeZone = zone }.format(java.util.Date(nowMs + sec * 1000L))
        val head = "ไป $destName ${Math.round(lenM / 1000)} กม. ประมาณ ${dur(sec)} ถึงราว $eta"
        val n = "ระหว่างทางมีสถานี DC $stopsCount แห่ง"
        if (socPct == null || m == null) return "$head อ่านแบตไม่ได้ $n"
        val sb = StringBuilder("$head แบตตอนนี้ ${Math.round(socPct)}%")
        m.legs.forEachIndexed { i, l ->
            val d = l.stop.dc
            val kw = if (d.kw > 0) ", ${d.kw} kW" else ""
            val av = if (d.avail != null && d.total != null) " หัวว่าง ${d.avail}/${d.total}" else ""
            val prov = d.prov.removePrefix("จังหวัด").trim()
            val where = (if (prov.isNotEmpty() && !d.addr.endsWith(prov)) " จังหวัด $prov" else "") + (if (d.addr.isNotEmpty()) " ${d.addr}" else "")
            sb.append(" จุดที่ ${i + 1}: ${d.name} (${d.provider.ifEmpty { "DC" }}$kw)$av$where อีก ${Math.round(l.stop.atM / 1000)} กม. ถึงตอนนั้นเหลือราว ${Math.round(l.pctAtStop)}% ชาร์จถึง ${l.chargeTo}%")
        }
        sb.append(when {
            !m.reachable -> " ไม่มีสถานีที่ไปถึงได้ อาจต้องชาร์จ AC ระหว่างทาง"
            m.legs.isEmpty() -> " ถึงแล้วเหลือราว ${Math.round(m.arrivePct)}% ไม่ต้องแวะชาร์จ"
            else -> " ถึง $destName เหลือราว ${Math.round(m.arrivePct)}%"
        })
        sb.append(" $n")
        if (m.legs.isNotEmpty()) sb.append(" ให้ถามผู้ใช้ว่าจะแวะชาร์จไหม แล้วเรียก trip_go")
        return sb.toString()
    }

    /** Plan 081: up to 5 stations still reachable above [reservePct], closest to [plannedStop] (or the farthest reachable stop). */
    fun pickStops(stops: List<Along>, socPct: Double?, avgPer100: Double, plannedStop: Along?, reservePct: Double = 20.0): List<Along> {
        val k = perKm(avgPer100)
        val ok = if (socPct == null) stops else stops.filter { socPct - it.atM / 1000 * k >= reservePct }
        val target = plannedStop?.atM ?: ok.lastOrNull()?.atM ?: return emptyList()
        return ok.sortedBy { kotlin.math.abs(it.atM - target) }.take(5).sortedBy { it.atM }
    }

    /** Plan 081: the numbered list Gemini reads for `trip_stops`. */
    fun stopsLine(choices: List<Along>): String {
        if (choices.isEmpty()) return "ไม่มีสถานีชาร์จ DC ที่ไปถึงได้โดยแบตเหลือเกิน 20%"
        return "สถานีชาร์จที่แวะได้: " + choices.mapIndexed { i, s ->
            val kw = if (s.dc.kw > 0) " ${s.dc.kw} kW" else ""
            val av = if (s.dc.avail != null && s.dc.total != null) " · หัวว่าง ${s.dc.avail}/${s.dc.total}" else ""
            "${i + 1}) ${s.dc.name}$kw · อีก ${Math.round(s.atM / 1000)} กม.$av"
        }.joinToString(" ") + " ให้บอกผู้ใช้แล้วถามว่าจะแวะที่ไหน แล้วเรียก trip_go พร้อม number"
    }

    private const val MAX_AGE_MS = 7 * 24 * 3600_000L

    /** filesDir/dc-th.json, refreshed from the Worker when missing or older than 7 days (old file kept on failure). Blocking: off the main thread. */
    fun stations(c: Context): List<Dc> {
        val f = File(c.filesDir, "dc-th.json")
        if (!f.exists() || System.currentTimeMillis() - f.lastModified() > MAX_AGE_MS) {
            RouteLine.workerGet("/store/dc-th.json", "").first?.takeIf { parseStations(it).isNotEmpty() }?.let { body ->
                val tmp = File(c.filesDir, "dc-th.json.part"); tmp.writeText(body); tmp.renameTo(f)
            }
        }
        return if (f.exists()) parseStations(f.readText()) else emptyList()
    }
}
