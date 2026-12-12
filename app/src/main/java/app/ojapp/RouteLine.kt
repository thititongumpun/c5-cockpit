package app.ojapp

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max

/**
 * #25: the route to a destination OJApp knows (⌂ home, EV panel), drawn on the gauge map. The Worker's GET /route gives a
 * TomTom line; it is shown only while its remaining length agrees with Google Maps' notification (a wrong line is worse than none).
 * Kotlin owns the route; map.html only draws the next 3 km. All state is main-thread only.
 */
object RouteLine {
    const val AHEAD_M = 3000.0          // z17 full screen shows ~1.3 km
    const val PUSH_STEP_M = 30.0        // re-send the trimmed line after this much progress
    const val SEARCH_SEGS = 50          // nearest-segment search runs forward from the last one
    const val OFF_M = 80.0
    const val ON_M = 40.0
    const val OFF_HEADING = 120.0
    const val OFF_MS = 10_000L
    const val OFF_KMH = 10.0            // parked GPS drift and car parks never count as off-route
    const val FETCH_GAP_MS = 30_000L
    const val MAX_FETCHES = 15          // per navigation
    const val PENDING_MS = 180_000L     // ⌂ tapped but Maps never started guiding (cancelled on the preview)
    const val KEEP_MS = 60_000L         // a notification flap inside this reuses the route
    const val LEN_MS = 30_000L
    const val MAX_LEN_REFETCH = 3
    const val ARRIVED_M = 60.0
    const val SNAP_M = 25.0             // closer than this to the drawn line = draw the car on it
    const val JUMP_MIN_M = 1500          // Maps' remaining distance rising by more than this…
    const val JUMP_PCT = 0.5             // …and by more than this share = a new destination, not a reroute
    const val REROUTE_QUIET_MS = 20_000L // a jump this soon after a rerouting frame is the reroute itself

    /** Maps' remaining metres went up by more than max(1.5 km, 50 %): it is guiding somewhere else now. */
    fun destJumped(prevM: Int?, nowM: Int?): Boolean =
        prevM != null && nowM != null && nowM - prevM > maxOf(JUMP_MIN_M.toDouble(), JUMP_PCT * prevM)

    // ---- pure geometry (unit-tested) ----

    private const val M_LAT = 110_540.0
    private fun mLon(lat: Double) = 111_320.0 * cos(Math.toRadians(lat))
    /** Flat-earth metres; fine for the few km a segment or an off-route check spans. */
    fun dist(lat1: Double, lon1: Double, lat2: Double, lon2: Double) = hypot((lat2 - lat1) * M_LAT, (lon2 - lon1) * mLon((lat1 + lat2) / 2))
    fun headingDiff(a: Double, b: Double) = abs(((a - b + 540) % 360) - 180)

    /** A jam on the line: points [s, e] (indices into the Route's points), level 1-3 = delay magnitude, [CLOSED] = road closure. */
    class Jam(val s: Int, val e: Int, val level: Int, val delayS: Int)

    /** #078: speed limit [kmh] on points [s, e] (indices into the Route's points). */
    class Limit(val s: Int, val e: Int, val kmh: Int)

    /** #107: a TomTom maneuver [m] at [at] metres along the line. */
    class Step(val m: String, val at: Double)
    /** #107: lanes of one junction, leftmost first: direction per lane, the lane indices to use, [at] metres along the line. */
    class Lanes(val at: Double, val dirs: List<String>, val follow: Set<Int>)

    class Route(
        val lat: DoubleArray, val lon: DoubleArray, val jams: List<Jam> = emptyList(),
        val steps: List<Step> = emptyList(), val lanes: List<Lanes> = emptyList(),
        val limits: List<Limit> = emptyList(),
    ) {
        /** metres along the line from its start to point i */
        val cum = DoubleArray(lat.size).also { for (i in 1 until lat.size) it[i] = it[i - 1] + dist(lat[i - 1], lon[i - 1], lat[i], lon[i]) }
        val size get() = lat.size
        val len get() = cum[size - 1]
    }

    /** Worker body {"pts":[[lat,lon],…],"traffic":[{s,e,mag,cat,delay},…]} -> Route; null with fewer than 2 points. Unusable jams are skipped. */
    fun parse(json: String): Route? {
        val o = JSONObject(json)
        val a = o.optJSONArray("pts") ?: return null
        if (a.length() < 2) return null
        val t = o.optJSONArray("traffic")
        val jams = (0 until (t?.length() ?: 0)).mapNotNull { i ->
            val j = t!!.optJSONObject(i) ?: return@mapNotNull null
            val s = j.optInt("s", -1); val e = j.optInt("e", -1)
            val level = if (j.optString("cat") == "ROAD_CLOSURE") CLOSED else j.optInt("mag", 0)
            if (s < 0 || e <= s || e >= a.length() || level !in 1..3 && level != CLOSED) null else Jam(s, e, level, j.optInt("delay", 0))
        }
        val st = o.optJSONArray("steps")
        val steps = (0 until (st?.length() ?: 0)).mapNotNull { i ->
            val j = st!!.optJSONObject(i) ?: return@mapNotNull null
            val m = j.optString("m"); val at = j.optDouble("at", Double.NaN)
            if (m.isEmpty() || at.isNaN()) null else Step(m, at)
        }
        val ln = o.optJSONArray("lanes")
        val lanes = (0 until (ln?.length() ?: 0)).mapNotNull { i ->
            val j = ln!!.optJSONObject(i) ?: return@mapNotNull null
            val d = j.optJSONArray("d"); val f = j.optJSONArray("f"); val at = j.optDouble("at", Double.NaN)
            if (d == null || d.length() == 0 || f == null || f.length() == 0 || at.isNaN()) null
            else Lanes(at, (0 until d.length()).map { d.optString(it) }, (0 until f.length()).map { f.optInt(it, -1) }.filter { it in 0 until d.length() }.toSet())
        }
        val lm = o.optJSONArray("limits")
        val limits = (0 until (lm?.length() ?: 0)).mapNotNull { i ->
            val j = lm!!.optJSONObject(i) ?: return@mapNotNull null
            val s = j.optInt("s", -1); val e = j.optInt("e", -1); val kmh = j.optInt("kmh", 0)
            if (s < 0 || e <= s || e >= a.length() || kmh !in 5..200) null else Limit(s, e, kmh)
        }
        return Route(DoubleArray(a.length()) { a.getJSONArray(it).getDouble(0) }, DoubleArray(a.length()) { a.getJSONArray(it).getDouble(1) }, jams, steps, lanes, limits)
    }

    /** #078: the speed limit (km/h) of the stretch [alongM] metres along the line; null between sections or past the end (never guessed). */
    fun limitAt(r: Route, alongM: Double): Int? = r.limits.firstOrNull { r.cum[it.s] <= alongM && alongM < r.cum[it.e] }?.kmh

    /** #107: TomTom maneuver -> map.html arrow kind (same kinds as LauncherTap.thenKind); null = nothing to draw. */
    fun stepKind(m: String): String? = when {
        m.startsWith("TURN_LEFT") || m == "SHARP_LEFT" -> "left"
        m.startsWith("TURN_RIGHT") || m == "SHARP_RIGHT" -> "right"
        m == "BEAR_LEFT" || m == "KEEP_LEFT" || m == "EXIT_LEFT" || m == "MOTORWAY_EXIT_LEFT" -> "sleft"
        m == "BEAR_RIGHT" || m == "KEEP_RIGHT" || m == "EXIT_RIGHT" || m == "MOTORWAY_EXIT_RIGHT" -> "sright"
        m.startsWith("MAKE_UTURN") || m == "TRY_MAKE_UTURN" -> "uturn"
        m.startsWith("ROUNDABOUT") -> "round"
        m == "STRAIGHT" -> "straight"
        else -> null // DEPART, ARRIVE*, WAYPOINT*, unknown
    }

    /** What the pill adds: the arrow after the current turn ([then]), the lanes of the current junction ([lanes]), the current step's maneuver ([cur]). */
    class Guide(val then: String?, val lanes: Lanes?, val cur: String)

    /**
     * Maps' current turn is at [alongM] + [mapsTurnM] on our line: the TomTom step nearest that point within max(40 m, 20 %),
     * then the following drawable step if it is <= 500 m after it (Maps shows "then" only for close pairs), and the
     * lanes section that starts within 300 m before the current step (up to 30 m after it).
     */
    fun guide(r: Route, alongM: Double, mapsTurnM: Int?): Guide? {
        if (mapsTurnM == null) return null
        val target = alongM + mapsTurnM
        val tol = max(40.0, 0.2 * mapsTurnM)
        val i = r.steps.indices.filter { r.steps[it].at > alongM - 30 }.minByOrNull { abs(r.steps[it].at - target) } ?: return null
        val cur = r.steps[i]
        if (abs(cur.at - target) > tol) return null
        val then = r.steps.getOrNull(i + 1)?.takeIf { it.at - cur.at <= 500 }?.let { stepKind(it.m) }
        val lanes = r.lanes.filter { it.at >= cur.at - 300 && it.at <= cur.at + 30 }.minByOrNull { abs(it.at - cur.at) }
        return Guide(then, lanes, cur.m)
    }

    // ---- plan 107: junction picture (pure, unit-tested) ----

    const val JV_MAX_M = 520            // a junction is only looked for this close; the page shows it from 500 m
    const val JV_APPROACH_M = 220.0     // the route before the junction that is drawn
    const val JV_DEPART_M = 160.0       // …and after it
    const val JV_PAIR_M = 160.0         // a second turn this close after the first may share the picture
    const val JV_HEADING_DEG = 60.0     // the car must drive along the line at the junction

    /** What Maps' navinfo says about its current step (NavState.google): [kind] = map.html arrow kind (MapsGuide.maneuverKind, proven codes only),
     *  [stepM] = that step's own length (Maps' distance from the previous maneuver), [road] = its outgoing road, [then] / [thenM] = the next
     *  step's kind and distance from this one, [lanesJs] = its lane row, [id] = identity of the step data (changes when the step does). */
    class Google(val kind: String, val stepM: Long?, val road: String?, val then: String?, val thenM: Long?, val lanesJs: String?, val id: String)

    /** A junction both Maps and the TomTom line agree on: [js] is the page payload (geometry, step, lanes, road), [at] metres along the line. */
    class Junction(val key: String, val at: Double, val js: String)

    fun bearingDeg(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double =
        (Math.toDegrees(atan2((lon2 - lon1) * mLon((lat1 + lat2) / 2), (lat2 - lat1) * M_LAT)) + 360) % 360

    private fun pointAlong(r: Route, d: Double): DoubleArray { var i = 0; while (i < r.size - 2 && r.cum[i + 1] <= d) i++; return at(r, i, d) }

    /** The line between [a] and [b] metres along it (clamped to the line), with every vertex in between kept; empty when shorter than 1 m. */
    fun clip(r: Route, a: Double, b: Double): List<DoubleArray> {
        val lo = a.coerceIn(0.0, r.len); val hi = b.coerceIn(0.0, r.len)
        if (hi - lo < 1.0) return emptyList()
        var i = 0; while (i < r.size - 2 && r.cum[i + 1] <= lo) i++
        val out = ArrayList<DoubleArray>(); out += at(r, i, lo)
        var k = i + 1; while (k < r.size && r.cum[k] < hi) { out += doubleArrayOf(r.lat[k], r.lon[k]); k++ }
        out += at(r, (k - 1).coerceIn(i, r.size - 2), hi)
        return out
    }

    /**
     * The junction to draw, or null. Maps' current maneuver [g] (a proven code) must match exactly one TomTom step of the same kind within
     * max(40 m, 20 %) of Maps' own distance [mapsTurnM] (<= [JV_MAX_M]) along the line: two candidates = parallel roads / adjacent exits =
     * nothing. Also required: the car drives along the line ([headingDiffDeg] null = parked), Maps' step is long enough to hold that distance,
     * the junction is not at either end of the line. A second turn joins only when TomTom, Maps' "then" kind and Maps' own gap agree.
     * [roadText] = the notification's next road: [Google.road] is shown only when they are the same text.
     */
    fun junction(r: Route, routeId: Int, tripKey: String?, alongM: Double, mapsTurnM: Int?, g: Google?, headingDiffDeg: Double?, roadText: String?): Junction? {
        if (g == null || mapsTurnM == null || mapsTurnM <= 0 || mapsTurnM > JV_MAX_M) return null
        if (headingDiffDeg != null && headingDiffDeg > JV_HEADING_DEG) return null
        if (g.stepM != null && mapsTurnM > g.stepM + max(50.0, 0.1 * g.stepM)) return null
        val target = alongM + mapsTurnM; val tol = max(40.0, 0.2 * mapsTurnM)
        val hits = r.steps.indices.filter { r.steps[it].at > alongM - 10 && abs(r.steps[it].at - target) <= tol && stepKind(r.steps[it].m) == g.kind }
        if (hits.size != 1) return null
        val i = hits[0]; val s = r.steps[i]
        if (s.at < 10.0 || s.at > r.len - 10.0) return null
        val nx = r.steps.getOrNull(i + 1)?.takeIf { stepKind(it.m) != null && it.at - s.at in 15.0..JV_PAIR_M }
        val second = nx?.takeIf { g.then != null && stepKind(it.m) == g.then && g.thenM != null && abs((it.at - s.at) - g.thenM) <= max(30.0, 0.25 * g.thenM) }
        val a = clip(r, s.at - JV_APPROACH_M, s.at)
        val o = clip(r, s.at, if (second != null) second.at + 80.0 else s.at + minOf(JV_DEPART_M, (nx?.let { it.at - s.at } ?: JV_DEPART_M)))
        val pre = clip(r, s.at - 30.0, s.at)
        if (a.size < 2 || o.size < 2 || pre.size < 2) return null
        val c = a.last()
        val brg = bearingDeg(pre.first()[0], pre.first()[1], c[0], c[1])
        val lanes = g.lanesJs ?: r.lanes.filter { it.at >= s.at - 300 && it.at <= s.at + 30 }.minByOrNull { abs(it.at - s.at) }
            ?.let { "{\"d\":[${it.dirs.joinToString(",") { d -> "\"$d\"" }}],\"f\":[${it.follow.sorted().joinToString(",")}]}" }
        val road = g.road?.takeIf { roadText != null && it.trim() == roadText.trim() }
        fun pt(p: DoubleArray) = "[%.6f,%.6f]".format(Locale.US, p[0], p[1])
        fun line(l: List<DoubleArray>) = l.joinToString(",", "[", "]", transform = ::pt)
        val key = "${tripKey ?: "-"}|$routeId|$i|${g.id}"
        val n2 = second?.let { "{\"m\":\"${stepKind(it.m)}\",\"c\":${pt(pointAlong(r, it.at))},\"s\":${(it.at - s.at).toInt()}}" } ?: "null"
        val js = "{\"k\":${JSONObject.quote(key)},\"m\":\"${g.kind}\",\"b\":${"%.1f".format(Locale.US, brg)},\"c\":${pt(c)},\"a\":${line(a)},\"o\":${line(o)}," +
            "\"l\":${lanes ?: "null"},\"r\":${road?.let(JSONObject::quote) ?: "null"},\"n\":$n2}"
        return Junction(key, s.at, js)
    }

    /** Page gate: a junction shows when Maps' dead-reckoned distance [est] is within 0 < est <= 500 m. Once up it stays to 520 m so one jump
     *  in Maps' distance text does not flap it; est <= 0 (no distance, or passed) always clears. */
    fun junctionVisible(est: Float, shown: Boolean) = est > 0f && est <= if (shown) 520f else 500f

    /** MapSpikeService's confirm-or-retry state for what the page was sent: [due] = push [want]; a lost / reloaded page is [reset] and gets it again. */
    class JunctionSender {
        private var sent: String? = UNSET
        private var key: String? = null
        val shown get() = sent != null && sent != UNSET
        /** [k] is the junction on the page: only that one gets the 520 m stay, a different junction enters at 500 m. */
        fun shows(k: String?) = shown && k != null && k == key
        fun due(want: String?) = want != sent
        fun sent(want: String?, k: String? = null) { sent = want; key = k.takeIf { want != null } }
        fun reset() { sent = UNSET; key = null }
        private companion object { const val UNSET = "\u0000unset" }
    }

    /** The car projected on the line: segment, projected point, distance off the line, metres along it, the segment's bearing. */
    data class Progress(val seg: Int, val lat: Double, val lon: Double, val offM: Double, val alongM: Double, val bearing: Double)

    /**
     * Nearest point on segments [fromSeg, fromSeg + span). With [carBearing] a segment pointing the other way (the return leg of a
     * U-turn 20 m beside the car) costs 60 m extra, so the search does not jump ahead to it.
     */
    fun progress(r: Route, lat: Double, lon: Double, fromSeg: Int = 0, span: Int = Int.MAX_VALUE, carBearing: Double? = null): Progress {
        val k = mLon(lat)
        val first = fromSeg.coerceIn(0, r.size - 2)
        val end = minOf(r.size - 1L, first.toLong() + span).toInt()
        var bi = first; var bt = 0.0; var bo = 0.0; var bb = 0.0; var bs = Double.MAX_VALUE
        for (i in first until end) {
            val ax = (r.lon[i] - lon) * k; val ay = (r.lat[i] - lat) * M_LAT
            val dx = (r.lon[i + 1] - r.lon[i]) * k; val dy = (r.lat[i + 1] - r.lat[i]) * M_LAT
            val l2 = dx * dx + dy * dy
            val t = if (l2 == 0.0) 0.0 else (-(ax * dx + ay * dy) / l2).coerceIn(0.0, 1.0)
            val off = hypot(ax + t * dx, ay + t * dy)
            val brg = (Math.toDegrees(atan2(dx, dy)) + 360) % 360
            val score = off + if (carBearing != null && headingDiff(carBearing, brg) > 90) 60 else 0
            if (score < bs) { bs = score; bi = i; bt = t; bo = off; bb = brg }
        }
        return Progress(bi, r.lat[bi] + bt * (r.lat[bi + 1] - r.lat[bi]), r.lon[bi] + bt * (r.lon[bi + 1] - r.lon[bi]), bo,
            r.cum[bi] + bt * (r.cum[bi + 1] - r.cum[bi]), bb)
    }

    /** The line agrees with Google Maps when the remaining lengths are within max(700 m, 15 %). No Maps distance counts as agreeing. */
    fun lengthOk(routeRemainM: Double, mapsRemainM: Int?, minM: Double = 700.0, pct: Double = 0.15) =
        mapsRemainM == null || abs(routeRemainM - mapsRemainM) <= max(minM, pct * mapsRemainM)

    /** What map.html draws: the projected car point, then the line up to [aheadM] further (the last point is cut to exactly that). */
    fun window(r: Route, p: Progress, aheadM: Double = AHEAD_M): List<DoubleArray> {
        val out = ArrayList<DoubleArray>()
        out += doubleArrayOf(p.lat, p.lon)
        val limit = p.alongM + aheadM
        for (i in p.seg + 1 until r.size) {
            if (r.cum[i] <= limit) { out += doubleArrayOf(r.lat[i], r.lon[i]); continue }
            val t = (limit - r.cum[i - 1]) / (r.cum[i] - r.cum[i - 1])
            if (t > 0) out += doubleArrayOf(r.lat[i - 1] + t * (r.lat[i] - r.lat[i - 1]), r.lon[i - 1] + t * (r.lon[i] - r.lon[i - 1]))
            break
        }
        return out
    }

    const val CLOSED = 9 // jam level of a road closure (1-3 = TomTom magnitudeOfDelay; 0 unknown and 4 undefined are not drawn)

    /** The point [d] metres along the line, on segment [i]..i+1. */
    private fun at(r: Route, i: Int, d: Double): DoubleArray {
        val l = r.cum[i + 1] - r.cum[i]
        val t = if (l == 0.0) 0.0 else ((d - r.cum[i]) / l).coerceIn(0.0, 1.0)
        return doubleArrayOf(r.lat[i] + t * (r.lat[i + 1] - r.lat[i]), r.lon[i] + t * (r.lon[i + 1] - r.lon[i]))
    }

    /**
     * The jams inside the same window [window] draws: each jam clipped to [car, car + aheadM] along the line (metres, so it stays
     * consistent with the trimmed line however the car moves), as level to points.
     */
    fun jamWindow(r: Route, p: Progress, aheadM: Double = AHEAD_M): List<Pair<Int, List<DoubleArray>>> {
        val hi = p.alongM + aheadM
        return r.jams.mapNotNull { j ->
            val a = max(r.cum[j.s], p.alongM); val b = minOf(r.cum[j.e], hi)
            if (b <= a) return@mapNotNull null
            var i = j.s; while (i < j.e - 1 && r.cum[i + 1] <= a) i++ // segment holding a
            var m = i; while (m < j.e - 1 && r.cum[m + 1] < b) m++    // segment holding b
            val pts = ArrayList<DoubleArray>()
            pts += at(r, i, a)
            for (k in i + 1..m) pts += doubleArrayOf(r.lat[k], r.lon[k])
            pts += at(r, m, b)
            j.level to pts
        }
    }

    fun jamsToJs(jams: List<Pair<Int, List<DoubleArray>>>) = jams.joinToString(",", "[", "]") { (level, pts) -> "[$level,${toJs(pts)}]" }

    fun toJs(pts: List<DoubleArray>) = pts.joinToString(",", "[", "]") { "[%.5f,%.5f]".format(Locale.US, it[0], it[1]) }

    /**
     * Off-route timer: returns when the car went off (0 = on the route). Off = more than 80 m from the line, or driving more than
     * 120° against it, above 10 km/h. Below 40 m (and not against it) or below 10 km/h resets. The caller acts once it lasted OFF_MS.
     */
    fun offSince(since: Long, offM: Double, headingDiffDeg: Double, speedKmh: Double, now: Long): Long = when {
        speedKmh <= OFF_KMH -> 0L
        offM > OFF_M || headingDiffDeg > OFF_HEADING -> if (since == 0L) now else since
        offM < ON_M -> 0L
        else -> since
    }

    /** 30 s between fetches; after failures 30 s, 60 s, 120 s, then 5 min; at most 15 fetches per navigation; one at a time. */
    fun fetchDue(now: Long, lastAt: Long, fails: Int, count: Int, inFlight: Boolean): Boolean {
        if (inFlight || count >= MAX_FETCHES) return false
        val gap = when (fails) { 0, 1 -> FETCH_GAP_MS; 2 -> 60_000L; 3 -> 120_000L; else -> 300_000L }
        return lastAt == 0L || now - lastAt >= gap
    }

    // ---- learned destinations (gmaps-dest path A): trips started inside Google Maps give no destination, but Maps names it at
    // arrival and the car has a GPS fix there. Next time the trip's remaining km picks the saved place. ----

    data class Place(val label: String, val lat: Double, val lon: Double)
    const val ARRIVE_M = 150
    const val ARRIVE_KEEP_MS = 120_000L
    const val MAX_PLACES = 40

    /** The arrival frame: no title, the destination's name as text, at most 150 m left (car logs 2026-11-21…25). Else null. */
    fun arrivalLabel(s: NavState.Snap): String? {
        val t = s.text?.trim().orEmpty()
        if (!s.active || !s.title.isNullOrBlank() || t.isEmpty() || t.startsWith(TurnText.REROUTING) || TurnText.road(t) != t) return null
        return t.takeIf { (TurnText.parseSub(s.sub)?.second ?: Int.MAX_VALUE) <= ARRIVE_M }
    }

    /** Newest first; [p] replaces a place with the same label or within 150 m ("บ้าน (…)" and its street address are one place). */
    fun mergePlace(list: List<Place>, p: Place, max: Int = MAX_PLACES): List<Place> =
        (listOf(p) + list.filter { it.label != p.label && dist(it.lat, it.lon, p.lat, p.lon) > ARRIVE_M }).take(max)

    /**
     * Saved places that can be where Maps is going: the straight line to it is not longer than Maps' remaining [remainM], and the
     * road is at most ~2.5x the straight line. Best first (a road is typically 1.3x the straight line), at most [max].
     */
    fun candidates(list: List<Place>, lat: Double, lon: Double, remainM: Int, max: Int = 3): List<Place> =
        list.map { it to EvStations.haversineKm(lat, lon, it.lat, it.lon) * 1000 }
            .filter { (_, d) -> d > 300 && d <= remainM * 1.02 + 100 && remainM <= d * 2.5 + 1500 }
            .sortedBy { (_, d) -> abs(remainM - 1.3 * d) }.take(max).map { it.first }

    /** A well-named place (Google / name score) only has to be no farther in a straight line than Maps' road km: a detour (one-way soi,
     *  U-turn on a divided road) can make the road far longer (car 2026-12-12: ตลาดตัวอย่าง 743 m away, Maps 3.4 km). The route length check still decides. */
    fun namedFits(list: List<Place>, lat: Double, lon: Double, remainM: Int): List<Place> =
        list.filter { EvStations.haversineKm(lat, lon, it.lat, it.lon) * 1000 <= remainM * 1.02 + 100 }

    /** A guessed destination must fit much tighter than a known one: within max(400 m, 5 %), and Maps must show a distance. */
    fun learnedOk(routeRemainM: Double, mapsRemainM: Int?) = mapsRemainM != null && lengthOk(routeRemainM, mapsRemainM, 400.0, 0.05)

    fun encodePlaces(list: List<Place>): String = org.json.JSONArray().also { a ->
        list.forEach { a.put(JSONObject().put("label", it.label).put("lat", it.lat).put("lon", it.lon)) }
    }.toString()
    fun parsePlaces(raw: String?): List<Place> = try {
        val a = org.json.JSONArray(raw ?: "[]")
        (0 until a.length()).map { a.getJSONObject(it) }.map { Place(it.getString("label"), it.getDouble("lat"), it.getDouble("lon")) }
    } catch (_: Exception) { emptyList() }

    // ---- destination name from Maps' own screen (gmaps-dest path B): the directions screen (before Start) shows the destination
    // field with the content description "จุดหมาย, <name>" (car tree dump 2026-11-25). The Worker geocodes the name; the result
    // is only a guess and must pass learnedOk like a saved place. A saved place with that name wins without a geocode call. ----

    const val DEST_PREFIX = "จุดหมาย, "
    const val SCREEN_MS = 600_000L        // a name read longer ago than this is not tied to a navigation that starts now

    fun screenDest(desc: String?): String? =
        desc?.takeIf { it.startsWith(DEST_PREFIX) }?.substring(DEST_PREFIX.length)?.trim()?.takeIf { it.length >= 2 }

    /** Maps' bare saved-place label with no place in it ("ที่ทำงาน", "บ้าน"): useless to geocode. */
    fun isBareLabel(name: String) = name.trim() in setOf("บ้าน", "ที่ทำงาน", "Home", "Work")

    /** Maps' own home label, bare or wrapped around the address ("บ้าน (441 …)"). */
    fun isHomeLabel(name: String) = name.trim().let { it == "บ้าน" || it.equals("Home", true) || Regex("""^(?:บ้าน|Home)\s*\(""").containsMatchIn(it) }

    /** "lat,lng" from the Home button -> a place, null when unset or unreadable. */
    fun homePlace(raw: String?): Place? = raw?.split(",")?.takeIf { it.size == 2 }?.let { (a, b) -> a.trim().toDoubleOrNull()?.let { la -> b.trim().toDoubleOrNull()?.let { Place("บ้าน", la, it) } } }

    /** What to geocode: "ที่ทำงาน (อาคารตัวอย่าง …)" / "บ้าน (…)" are Maps' own labels wrapped around the place. */
    fun geoQuery(name: String): String = Regex("""^(?:บ้าน|ที่ทำงาน)\s*\((.+)\)$""").find(name.trim())?.groupValues?.get(1)?.trim() ?: name.trim()

    /** A saved place's label and a screen name are the same place when one contains the other (arrival labels add "/ address"). */
    fun sameName(a: String, b: String): Boolean {
        fun n(s: String) = s.lowercase(Locale.ROOT).replace(Regex("""\s+"""), " ").trim()
        val x = n(a); val y = n(b)
        return minOf(x.length, y.length) >= 4 && (x.contains(y) || y.contains(x))
    }

    /** Worker body {"results":[{"lat":…,"lon":…},…]} -> places named [label], best first. */

    /** Same, with the Worker's name score (plan 039: 3 same name, 2 one contains the other, 1 same start, 0 none; missing = 0). */
    fun parseGeocodeScored(json: String, label: String): List<Pair<Place, Int>> = parseGeoHits(json).map { Place(label, it.lat, it.lon) to it.score }

    /** One Worker /geocode result; [kind] "google" (plan 042: [id] = Google place id, [addr] = address) | "poi" | "addr". */
    data class GeoHit(val name: String, val lat: Double, val lon: Double, val kind: String, val score: Int, val id: String, val addr: String)

    fun parseGeoHits(json: String): List<GeoHit> = try {
        val a = JSONObject(json).optJSONArray("results") ?: org.json.JSONArray()
        (0 until a.length()).map { a.getJSONObject(it) }.map {
            GeoHit(it.optString("name"), it.getDouble("lat"), it.getDouble("lon"), it.optString("kind"), it.optInt("score", 0), it.optString("id"), it.optString("addr"))
        }
    } catch (_: Exception) { emptyList() }

    /** A geocode result whose name matches this well is a known place: normal tolerance (lengthOk), not learnedOk. */
    const val NAMED_SCORE = 2
    const val FOUND_MS = 4_000L
    const val NOT_FOUND_MS = 6_000L

    /** What the cluster card shows while a Maps-started trip's destination is looked for (plan 039). */
    sealed class Status {
        data class Searching(val step: Int, val of: Int, val name: String) : Status()
        data class Checking(val n: Int) : Status()
        data class Found(val name: String, val src: String) : Status() // src "saved" | "google" | "tomtom"
        data class NotFound(val why: String) : Status()
    }

    /** JS arguments for map.html setSearch(kind, line1, line2, step); kind null hides the card. */
    fun searchArgs(s: Status?): String {
        fun q(v: String) = JSONObject.quote(v)
        return when (s) {
            null -> "null,'','',0"
            is Status.Searching -> "'search',${q("กำลังค้นหาปลายทาง…")},${q("${s.name} · ${s.step}/${s.of}")},${s.step}"
            is Status.Checking -> "'check',${q("ตรวจเส้นทาง…")},${q("พบ ${s.n} แห่ง")},2"
            is Status.Found -> "'found',${q("พบ: ${s.name}")},${q(when (s.src) { "saved" -> "ที่บันทึกไว้"; "google" -> "Google · ตรงกับ Maps"; else -> "TomTom · ตรงกับ Maps" })},3"
            is Status.NotFound -> "'fail',${q("ไม่พบเส้นทางที่ตรงกับ Maps")},${q("ใช้ Maps นำทางต่อ")},0"
        }
    }

    // ---- state (unit-tested through Core with a fake clock and fetcher) ----

    class GeoReq(val name: String, val q: String, val lat: Double, val lon: Double, val remain: Int, val gen: Int)
    class Req(val fromLat: Double, val fromLon: Double, val toLat: Double, val toLon: Double, val len: Int?, val why: String, val gen: Int, val hdg: Int? = null, val noTolls: Boolean = false)
    private class Dest(val lat: Double, val lon: Double, val why: String, val setAt: Long, val label: String? = null)

    class Core(
        private val fetch: (Req) -> Unit, private val hasNet: () -> Boolean, private val log: (Map<String, Any?>) -> Unit,
        private val places: () -> List<Place> = { emptyList() }, private val savePlace: (Place) -> Unit = {},
        private val geocode: (GeoReq) -> Unit = {},
        private val baseNoTolls: () -> Boolean = { false },
        private val home: () -> Place? = { null },
    ) {
        private var screenName: String? = null // destination name last read from Maps' directions screen
        private var screenAt = 0L
        private var geoGen = 0                 // bumped when the navigation it was asked for is over: a late answer is ignored
        private var geoWait = false
        private val fromScreen = HashSet<Place>()
        private val fromGoogle = HashSet<Place>() // plan 042: geocode hits from Google Places (card says Google)
        private var arrive: Place? = null     // latest arrival frame + the fix it was seen at
        private var arriveAt = 0L
        private var mapsTried = false         // this navigation's destination was already looked for among the saved places
        private val queue = ArrayList<Place>()
        private var learned: Place? = null    // the destination is a guess from the saved places…
        private var verified = false          // …that passed learnedOk
        private val named = HashSet<Place>() // the saved place matching the trip's name, geocode hits with a name score >= 2: normal tolerance
        private var tripName: String? = null // the name (screen or voice) this Maps-started trip goes to; saved with the arrival
        private var dest: Dest? = null
        private var gen = 0               // bumped on every new or dropped destination: a late fetch result is ignored
        private var route: Route? = null
        private var rescan = false        // after a fetch: search the whole line once
        private var seg = 0
        private var started = false       // Maps was seen guiding with this destination
        private var goneAt = 0L
        private var shown = false
        private var lenHidden = false     // plan 082: the route exists but lengthOk hides it
        /** Plan 082 route tag: `shown` = TomTom line drawn, `mismatch` = hidden because it disagrees with Maps, `none`. */
        val tag get() = if (shown) "shown" else if (lenHidden && route != null) "mismatch" else "none"
        private var offAt = 0L
        private var mismatchAt = 0L
        private var lenRefetches = 0
        private var tollFlip = false      // the line is fetched the other toll way (Maps' own "avoid tolls" is not readable): flipped when the length disagrees
        private var want: String? = null  // a refetch waiting for fetchDue
        private var inFlight = false
        private var lastFetchAt = 0L
        private var fails = 0
        private var fetches = 0
        private var pushedAlong = Double.NaN
        private var lastMaps: Int? = null     // Maps' remaining metres at the previous frame
        private var reroutedAt = 0L
        private var arrShown: Pair<String?, Int?>? = null     // battery % at arrival shown in the status bar (#73)
        private var arrLogAt = 0L
        /** What the map should show; MapSpikeService re-sends [js] when [version] changes. */
        var version = 0; private set
        var js = "[]"; private set
        var jamsJs = "[]"; private set     // [[level,[[lat,lon],…]],…] inside the drawn window, same version as [js]
        /** #107: the arrow after Maps' current turn and the junction's lanes ({"d":[…],"f":[…]}), from the TomTom steps; null = nothing. */
        var thenKind: String? = null; private set
        var lanesJs: String? = null; private set
        private fun setGuide(g: Guide?) {
            val t = g?.then
            val l = g?.lanes?.let { "{\"d\":[${it.dirs.joinToString(",") { d -> "\"$d\"" }}],\"f\":[${it.follow.sorted().joinToString(",")}]}" }
            if (t == thenKind && l == lanesJs) return
            thenKind = t; lanesJs = l
            log(linkedMapOf("what" to "guide", "then" to t, "lanes" to g?.lanes?.dirs?.size, "cur" to g?.cur))
        }
        /** Plan 107: the verified junction payload (map.html setJunction), null = none; [junctionKey] changes with trip / route generation / step. */
        var junctionJs: String? = null; private set
        var junctionKey: String? = null; private set
        private var routeId = 0 // bumped for every route that arrives: a junction of the old line is never reused
        fun setJunction(j: Junction?) {
            if (j?.js == junctionJs) return
            junctionJs = j?.js; junctionKey = j?.key
            log(linkedMapOf("what" to "junction", "key" to j?.key, "at" to j?.at?.toInt()))
        }
        /** #078: the speed limit at the car's place on the line; null = no sign. */
        var limitKmh: Int? = null; private set
        private fun setLimit(kmh: Int?) {
            if (kmh == limitKmh) return
            limitKmh = kmh
            log(linkedMapOf("what" to "limit", "kmh" to kmh))
        }
        val hasDest get() = dest != null
        /** The search card; MapSpikeService re-sends it when [statusVersion] changes. */
        var status: Status? = null; private set
        var statusVersion = 0; private set
        private var statusAt = 0L
        private var foundFor: Place? = null   // the guess the Found card was shown for: a refetch re-check shows it once only

        private fun setStatus(s: Status?, now: Long) {
            if (s == status) return
            status = s; statusAt = now; statusVersion++
            log(linkedMapOf("what" to "status", "status" to s?.toString()))
        }

        /** Where to draw the car: on the line when it is drawn and the fix is within SNAP_M of it, else the fix itself. When snapped, a third element is the line's bearing there (#69). */
        fun drawPos(lat: Double, lon: Double): DoubleArray {
            val r = route ?: return doubleArrayOf(lat, lon)
            if (!shown) return doubleArrayOf(lat, lon)
            val p = progress(r, lat, lon, seg, SEARCH_SEGS)
            return if (p.offM <= SNAP_M) doubleArrayOf(p.lat, p.lon, p.bearing) else doubleArrayOf(lat, lon)
        }

        /** A destination OJApp itself started a navigation to; replaces any guess. */
        fun setDest(lat: Double, lon: Double, why: String, now: Long) { dropGuesses(); setStatus(null, now); start(lat, lon, why, now) }

        private fun dropGuesses() { queue.clear(); fromScreen.clear(); fromGoogle.clear(); named.clear(); tripName = null; foundFor = null; geoWait = false; geoGen++ }

        /** Maps' directions screen names the destination (LauncherTapService); used by the next trip started inside Maps. */
        fun onScreenName(name: String, now: Long) {
            // car 2026-12-01 08:15: "อาคารตัวอย่าง …" then 2 s later the bare saved label "ที่ทำงาน", which Google geocoded to another place
            if (isBareLabel(name) && screenName?.let { !isBareLabel(it) && now - screenAt <= SCREEN_MS } == true) { screenAt = now; return }
            if (name != screenName) log(linkedMapOf("what" to "screen", "name" to name))
            screenName = name; screenAt = now
        }

        /**
         * Geocode answer, on the main thread: plausible results go in front of the saved-place guesses, in the Worker's order (name
         * ranking, plan 039). [strong] = results whose name matches well (score >= NAMED_SCORE): checked with the normal tolerance.
         */
        fun onGeocode(q: GeoReq, found: List<Place>, err: String?, ms: Long, now: Long, strong: Set<Place> = emptySet(), google: Set<Place> = emptySet()) {
            if (q.gen != geoGen || !geoWait) return
            geoWait = false
            val plausible = candidates(found, q.lat, q.lon, q.remain, max = found.size).toSet() + namedFits(found.filter { it in strong }, q.lat, q.lon, q.remain)
            val fit = found.filter { it in plausible }.take(3)
            log(linkedMapOf("what" to "geocode", "ok" to (err == null), "name" to q.name, "q" to q.q, "n" to found.size, "fit" to fit.size, "named" to fit.count { it in strong }, "err" to err, "ms" to ms))
            fromScreen += fit; fromGoogle += fit.filter { it in google }; named += fit.filter { it in strong }; queue.addAll(0, fit)
            if (fit.isNotEmpty()) setStatus(Status.Checking(fit.size), now)
            if (dest == null) nextCandidate(now)
        }

        private fun start(lat: Double, lon: Double, why: String, now: Long, label: String? = null) {
            reset()
            dest = Dest(lat, lon, why, now, label)
            log(linkedMapOf("what" to "dest", "why" to why, "lat" to lat, "lon" to lon))
        }

        /** Arrival frames carry the destination's name: keep the latest with its fix, save it when the navigation ends. */
        private fun learn(lat: Double, lon: Double, snap: NavState.Snap, now: Long) {
            arrivalLabel(snap)?.let { arrive = Place(it, lat, lon); arriveAt = now }
            if (snap.active) return
            saveArrival(now)
        }

        /**
         * The trip's name (screen or voice) goes into the saved label ("<name> / <arrival label>") so it hits by name next time with
         * no network call; one place, because mergePlace keeps one place per 150 m.
         */
        private fun saveArrival(now: Long) {
            arrive?.takeIf { now - arriveAt <= ARRIVE_KEEP_MS }?.let { a ->
                val p = tripName?.takeIf { !sameName(it, a.label) }?.let { a.copy(label = "$it / ${a.label}") } ?: a
                savePlace(p)
                log(linkedMapOf("what" to "learned", "label" to p.label, "lat" to p.lat, "lon" to p.lon))
            }
            arrive = null
        }

        /** The gauge map stopped (NavBridge stops it when Maps' notification goes), so no more fixes will end this trip. */
        fun onMapStop(now: Long) {
            saveArrival(now)
            arrival(NavState.Snap(), now)
            mapsTried = false; dropGuesses(); setStatus(null, now)
            if (dest != null) clear("map_stop")
        }

        /** Battery % at arrival from Maps' remaining metres, shown only when the rounded value changes (#73). */
        private fun arrival(snap: NavState.Snap, now: Long) {
            val remain = if (snap.active) TurnText.parseSub(snap.sub)?.second else null
            val plan = TripRecorder.planAvg
            val pct = TripStore.arrivalPct(TripRecorder.socNow, remain, plan)
            val r = pct?.let { Math.round(it).toInt() }
            val trip = if (snap.active) TurnText.tripLine(snap.sub) else null
            if (!snap.active) LowBattAlert.reset() else app?.let { LowBattAlert.check(it, r, remain, dest?.lat, dest?.lon, dest?.label) } // plan 077
            if ((trip to r) == arrShown) return
            arrShown = trip to r
            StatusPills.arrival(trip, r)
            if (r != null && now - arrLogAt >= 60_000) {
                arrLogAt = now
                log(linkedMapOf("what" to "arrive", "pct" to r, "soc" to TripRecorder.socNow, "avg" to TripRecorder.avgNow, "plan" to plan, "learn" to TripRecorder.learnedAvg?.first, "conf" to TripRecorder.learnedAvg?.second, "remain" to remain))
            }
        }

        private fun nextCandidate(now: Long) {
            val c = queue.removeFirstOrNull()
            if (c == null) {
                // a known name that nothing fits means the trip is not to a saved place: no km-only guess (plan 039, ตลาดตัวอย่าง → ร้านอาหารตัวอย่าง)
                val why = if (tripName != null) "name_not_found" else if (learned != null) "learned_none" else return
                setStatus(Status.NotFound(why), now)
                return clear(why)
            }
            start(c.lat, c.lon, if (c in fromScreen) "screen" else "learned", now, c.label)
            learned = c
        }

        private fun reset() {
            gen++; dest = null; route = null; rescan = false; seg = 0; started = false; goneAt = 0; offAt = 0; mismatchAt = 0; lenHidden = false
            lenRefetches = 0; tollFlip = false; want = null; inFlight = false; lastFetchAt = 0; fails = 0; fetches = 0; learned = null; verified = false; lastMaps = null; reroutedAt = 0
            draw(null)
        }

        private fun clear(why: String) { reset(); log(linkedMapOf("what" to "end", "why" to why)) }

        private fun draw(pts: List<DoubleArray>?, jams: List<Pair<Int, List<DoubleArray>>> = emptyList()) {
            shown = pts != null
            val next = if (pts == null) "[]" else toJs(pts)
            val nextJams = jamsToJs(jams)
            if (pts == null) { pushedAlong = Double.NaN; setGuide(null); setLimit(null); setJunction(null) }
            if (next != js || nextJams != jamsJs) { js = next; jamsJs = nextJams; version++ }
        }

        fun onFix(lat: Double, lon: Double, speedKmh: Double, bearing: Double, snap: NavState.Snap, now: Long, google: Google? = null) {
            learn(lat, lon, snap, now)
            arrival(snap, now)
            status?.let { if (it is Status.Found && now - statusAt >= FOUND_MS || it is Status.NotFound && now - statusAt >= NOT_FOUND_MS) setStatus(null, now) }
            if (!snap.active) { mapsTried = false; dropGuesses(); setStatus(null, now) }
            else if (dest != null) mapsTried = true
            else if (!mapsTried) TurnText.parseSub(snap.sub)?.second?.let { remain -> // a trip started inside Maps
                mapsTried = true
                val saved = places()
                val name = screenName?.takeIf { now - screenAt <= SCREEN_MS }
                screenName = null // one navigation per reading
                tripName = name
                // car 2026-12-12 11:02: Maps' "บ้าน" matched saved "ร้านบ้านตัวอย่าง …" and "… หมู่บ้าน…" by substring; home is the Home button's point
                val byName = name?.let { n -> if (isHomeLabel(n)) home() else saved.firstOrNull { !isBareLabel(n) && sameName(it.label, n) } }
                byName?.let { named += it }
                // km-only saved-place guesses only when the trip has no name at all (plan 039)
                queue += listOfNotNull(byName) + if (name == null) candidates(saved, lat, lon, remain) else emptyList()
                log(linkedMapOf("what" to "cands", "n" to queue.size, "maps" to remain, "labels" to queue.map { it.label }, "screen" to name, "byName" to byName?.label))
                if (name != null && byName == null && hasNet()) {
                    geoWait = true; setStatus(Status.Searching(1, 3, name), now)
                    geocode(GeoReq(name, geoQuery(name), lat, lon, remain, geoGen))
                }
                else nextCandidate(now)
            }
            val d = dest ?: return
            // also covers a tap made while the gauge map was off: a destination older than 3 min is never tied to a later trip
            if (!started && now - d.setAt > PENDING_MS) return clear("never_started")
            if (!snap.active) {
                setJunction(null)
                if (shown) draw(null) // the line goes at once; the route is kept for a notification flap
                if (started) { if (goneAt == 0L) goneAt = now; if (now - goneAt > KEEP_MS) clear("nav_end") }
                return
            }
            started = true; goneAt = 0
            if (dist(lat, lon, d.lat, d.lon) < ARRIVED_M) return clear("arrived")
            val maps = TurnText.parseSub(snap.sub)?.second
            val rerouting = snap.rerouting
            val rerouted = rerouting || snap.reroutedAt > maxOf(reroutedAt, d.setAt)
            if (rerouted) reroutedAt = maxOf(reroutedAt, snap.reroutedAt, if (rerouting) now else 0)
            val nameChanged = d.label != null && screenName?.let { now - screenAt <= SCREEN_MS && !sameName(it, d.label) } == true
            val lastMapsBefore = lastMaps
            val jumped = now - reroutedAt > REROUTE_QUIET_MS && destJumped(lastMapsBefore, maps)
            if (maps != null) lastMaps = maps
            if (nameChanged || jumped) {
                log(linkedMapOf("what" to "dest_changed", "why" to if (nameChanged) "screen" else "jump", "from" to (d.label ?: d.why), "maps" to maps, "prev" to lastMapsBefore))
                clear("dest_changed")
                mapsTried = false; dropGuesses()
                return
            }
            if (rerouted) want = "reroute"
            // plan 060: the course only while moving (parked = held / stale), so TomTom starts the route the way the car drives
            val hdg = if (speedKmh > OFF_KMH && bearing.isFinite()) Math.round(bearing).toInt().mod(360) else null
            val r = route
            if (r == null) { setJunction(null); if (!rerouting) tryFetch(d, lat, lon, hdg, maps, want ?: "start", now); return }

            val moving = speedKmh > OFF_KMH
            val p = progress(r, lat, lon, if (rescan) 0 else seg, if (rescan) Int.MAX_VALUE else SEARCH_SEGS, bearing.takeIf { moving })
            rescan = false; seg = p.seg
            offAt = offSince(offAt, p.offM, headingDiff(bearing, p.bearing), speedKmh, now)
            if (offAt != 0L && now - offAt >= OFF_MS && want == null) { want = "off"; log(linkedMapOf("what" to "off", "d" to p.offM.toInt(), "s" to (now - offAt) / 1000)) }

            val remain = r.len - p.alongM
            val guess = learned
            if (guess != null && !verified) {
                setJunction(null)
                if (maps == null) return // nothing to check the guess against yet: draw nothing
                verified = if (guess in named) lengthOk(remain, maps) else learnedOk(remain, maps)
                log(linkedMapOf("what" to "learned", "ok" to verified, "label" to guess.label, "named" to (guess in named), "route" to remain.toInt(), "maps" to maps))
                if (!verified && !tollFlip) { // the guess may be right with Maps avoiding tolls (or not): one fetch the other way first
                    tollFlip = true; route = null; lastFetchAt = 0
                    log(linkedMapOf("what" to "toll_retry", "label" to guess.label, "tolls" to !(baseNoTolls() xor tollFlip)))
                    return
                }
                if (!verified) return nextCandidate(now)
                if (guess != foundFor) { foundFor = guess; setStatus(Status.Found(guess.label, when (guess) { in fromGoogle -> "google"; in fromScreen -> "tomtom"; else -> "saved" }), now) }
            }
            val ok = lengthOk(remain, maps)
            lenHidden = !ok
            if (ok) mismatchAt = 0L else {
                if (mismatchAt == 0L) mismatchAt = now
                if (now - mismatchAt >= LEN_MS && lenRefetches < MAX_LEN_REFETCH && want == null) { want = "len"; lenRefetches++; tollFlip = !tollFlip } // each length refetch tries the other toll way
            }
            if (!ok && shown) log(linkedMapOf("what" to "hide", "why" to "len", "route" to remain.toInt(), "maps" to maps))
            if (!ok) draw(null)
            else {
                val turnM = TurnText.distanceMeters(snap.title)
                setGuide(guide(r, p.alongM, turnM)); setLimit(limitAt(r, p.alongM))
                app?.let { Incidents.tick(it, r, p.alongM, System.currentTimeMillis()) } // plan 109
                // plan 107: never while a refetch is pending (reroute / off route / length mismatch = the line is suspect) or Maps is rerouting
                setJunction(if (want != null || rerouting) null else junction(r, routeId, snap.key, p.alongM, turnM, google, if (moving) headingDiff(bearing, p.bearing) else null, snap.text))
            }
            if (ok && (!shown || pushedAlong.isNaN() || abs(p.alongM - pushedAlong) >= PUSH_STEP_M)) { pushedAlong = p.alongM; draw(window(r, p), jamWindow(r, p)) }
            // the old line stays up until the new one arrives; a rerouting frame has no distance yet, so wait for the next one
            want?.let { if (!rerouting) tryFetch(d, lat, lon, hdg, maps, it, now) }
        }

        private fun tryFetch(d: Dest, lat: Double, lon: Double, hdg: Int?, maps: Int?, why: String, now: Long) {
            if (!fetchDue(now, lastFetchAt, fails, fetches, inFlight)) return
            lastFetchAt = now
            if (!hasNet()) { fails++; log(linkedMapOf("what" to "fetch", "ok" to false, "err" to "no_net", "why" to why)); return }
            inFlight = true; fetches++
            fetch(Req(lat, lon, d.lat, d.lon, maps, why, gen, hdg, baseNoTolls() xor tollFlip))
        }

        /** Fetch result, on the main thread. [r] null = failed with [err]. */
        fun onResult(q: Req, r: Route?, err: String?, ms: Long) {
            if (q.gen != gen) return
            inFlight = false
            if (r == null) { fails++; log(linkedMapOf("what" to "fetch", "ok" to false, "err" to err, "why" to q.why, "ms" to ms)); return }
            fails = 0; route = r; routeId++; setJunction(null)
            if (learned != null) verified = false // every new line for a guess is checked again: a wrong guess drifts away after the first turn
            rescan = true; want = null; offAt = 0; mismatchAt = 0; pushedAlong = Double.NaN
            log(linkedMapOf("what" to "fetch", "ok" to true, "pts" to r.size, "len" to r.len.toInt(), "maps" to q.len, "ms" to ms, "why" to q.why, "hdg" to q.hdg, "noTolls" to q.noTolls, "traffic" to r.jams.size, "delay" to r.jams.sumOf { it.delayS }))
        }
    }

    // ---- Android side ----

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var app: Context? = null
    private val core = Core(::startFetch, { app?.let(EvStations::hasNetwork) ?: true }, ::log,
        { app?.let(Prefs::places) ?: emptyList() }, { p -> app?.let { Prefs.setPlaces(it, mergePlace(Prefs.places(it), p)) } }, ::startGeocode, { noTolls }, { homePlace(app?.let(Prefs::home)) })

    val version get() = core.version
    val js get() = core.js
    val jamsJs get() = core.jamsJs
    val thenKind get() = core.thenKind
    val lanesJs get() = core.lanesJs
    val junctionJs get() = core.junctionJs
    val junctionKey get() = core.junctionKey
    val tag get() = core.tag
    val limitKmh get() = core.limitKmh
    val statusVersion get() = core.statusVersion
    val searchJs get() = searchArgs(if (Edition.PUBLIC) null else core.status) // public: no Worker geocode, so no search card

    /** A navigation OJApp starts: remember where to. Main thread. [latLon] is "lat,lon" (Prefs.home). */
    fun setDest(c: Context, latLon: String?, why: String, noTolls: Boolean = false) {
        val p = latLon?.split(",")?.mapNotNull { it.trim().toDoubleOrNull() }?.takeIf { it.size == 2 } ?: return
        setDest(c, p[0], p[1], why, noTolls)
    }
    fun setDest(c: Context, lat: Double, lon: Double, why: String, noTolls: Boolean = false) =
        guard { app = c.applicationContext; this.noTolls = noTolls; core.setDest(lat, lon, why, System.currentTimeMillis()) }

    /** #111: the user told Gemini to avoid tollways, so the TomTom line avoids them too. Set by every [setDest] and by a voice
     *  trip Maps searches by name. shortcut: a later trip started inside Maps keeps it until the gauge map stops or a new setDest. */
    @Volatile var noTolls = false

    /** The last car fix MapSpikeService gave (plan 042: biases the voice geocode); null until the gauge map has had one. */
    @Volatile var lastFix: DoubleArray? = null
        private set

    /** From MapSpikeService.onFix; bounded arithmetic only, never throws into it. */
    fun onFix(c: Context, lat: Double, lon: Double, speedKmh: Double, bearing: Double, snap: NavState.Snap) =
        guard {
            app = c.applicationContext; lastFix = doubleArrayOf(lat, lon)
            try { core.onFix(lat, lon, speedKmh, bearing, snap, System.currentTimeMillis(), NavState.google(snap)) }
            catch (t: Throwable) { core.setJunction(null); throw t } // plan 107: a failed fix never leaves the last junction picture up
        }

    /** Main thread; returns the fix unchanged on any error. */
    fun drawPos(lat: Double, lon: Double): DoubleArray = try { core.drawPos(lat, lon) } catch (_: Throwable) { doubleArrayOf(lat, lon) }

    /** From LauncherTapService (main thread): the destination name on Maps' directions screen. */
    fun onScreenName(c: Context, name: String) = guard { app = c.applicationContext; core.onScreenName(name, System.currentTimeMillis()) }

    /** From MapSpikeService.onDestroy (main thread). */
    fun onMapStop() = guard { noTolls = false; core.onMapStop(System.currentTimeMillis()) }

    private fun guard(f: () -> Unit) { try { f() } catch (t: Throwable) { try { log(linkedMapOf("what" to "error", "err" to t.toString())) } catch (_: Throwable) {} } }

    /** Blocking GET on the Worker: (body, null) or (null, error). */
    internal fun workerGet(path: String, query: String): Pair<String?, String?> {
        val base = EvStations.evEndpoint(BuildConfig.UPLOAD_URL, path)
        val token = BuildConfig.UPLOAD_TOKEN
        if (base == null || token.isBlank()) return null to "not_configured"
        return try {
            val conn = URL("$base?$query").openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 10_000; conn.readTimeout = 15_000
                conn.setRequestProperty("Authorization", "Bearer $token")
                val code = conn.responseCode
                if (code != 200) null to "http $code" else conn.inputStream.bufferedReader().use { it.readText() } to null
            } finally { conn.disconnect() }
        } catch (t: Throwable) { null to t.javaClass.simpleName }
    }

    /** Blocking POST on the Worker: (body, null) or (null, error). */
    internal fun workerPost(path: String, jsonBody: String, timeoutMs: Int = 8_000): Pair<String?, String?> {
        val base = EvStations.evEndpoint(BuildConfig.UPLOAD_URL, path)
        val token = BuildConfig.UPLOAD_TOKEN
        if (base == null || token.isBlank()) return null to "not_configured"
        return try {
            val bytes = jsonBody.toByteArray(Charsets.UTF_8)
            val conn = URL(base).openConnection() as HttpURLConnection
            try {
                conn.requestMethod = "POST"; conn.doOutput = true
                conn.connectTimeout = timeoutMs; conn.readTimeout = timeoutMs
                conn.setRequestProperty("Authorization", "Bearer $token")
                conn.setRequestProperty("Content-Type", "application/json")
                conn.setFixedLengthStreamingMode(bytes.size)
                conn.outputStream.use { it.write(bytes) }
                val code = conn.responseCode
                // 2xx: POST /status answers 204 with no body
                if (code !in 200..299) null to "http $code" else (if (code == 204) "" else conn.inputStream.bufferedReader().use { it.readText() }) to null
            } finally { conn.disconnect() }
        } catch (t: Throwable) { null to t.javaClass.simpleName }
    }

    private fun f5(v: Double) = "%.5f".format(Locale.US, v)

    private fun startFetch(q: Req) {
        val t0 = System.currentTimeMillis()
        Thread {
            var (body, err) = workerGet("/route", "from=${f5(q.fromLat)},${f5(q.fromLon)}&to=${f5(q.toLat)},${f5(q.toLon)}" + (q.len?.let { "&len=$it" } ?: "") + (q.hdg?.let { "&hdg=$it" } ?: "") + (if (q.noTolls) "&avoid=toll" else ""))
            val r = try { body?.let(::parse) } catch (t: Throwable) { err = t.javaClass.simpleName; null }
            main.post { guard { core.onResult(q, r, err ?: "no points", System.currentTimeMillis() - t0) } }
        }.start()
    }

    private fun startGeocode(q: GeoReq) {
        val t0 = System.currentTimeMillis()
        Thread {
            val (body, err) = workerGet("/geocode", "q=${java.net.URLEncoder.encode(q.q, "UTF-8")}&near=${f5(q.lat)},${f5(q.lon)}&km=${q.remain}")
            val hits = body?.let(::parseGeoHits) ?: emptyList()
            val found = hits.map { Place(q.name, it.lat, it.lon) }
            val strong = found.filterIndexed { i, _ -> hits[i].score >= NAMED_SCORE }.toSet()
            val google = found.filterIndexed { i, _ -> hits[i].kind == "google" }.toSet()
            main.post { guard { val now = System.currentTimeMillis(); core.onGeocode(q, found, err, now - t0, now, strong, google) } }
        }.start()
    }

    private fun log(fields: Map<String, Any?>) {
        val c = app ?: return
        ProbeLog.post(c, "route", fields)
    }
}
