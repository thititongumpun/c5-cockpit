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
    const val HOOK_OFF_M = 80.0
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
        /** Plan 116: who drew it (`google` | `tomtom`), why not Google ([gerr]) / why no speed limits ([rerr]), Google's route text and step lengths, Google's minutes ([secs]). */
        val src: String? = null, val gerr: String? = null, val rerr: String? = null,
        val desc: String = "", val gsteps: List<Int> = emptyList(), val secs: Int = 0,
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
        val gs = o.optJSONArray("gsteps")
        return Route(DoubleArray(a.length()) { a.getJSONArray(it).getDouble(0) }, DoubleArray(a.length()) { a.getJSONArray(it).getDouble(1) }, jams, steps, lanes, limits,
            o.optString("src").ifEmpty { null }, o.opt("gerr")?.toString(), o.optString("rerr").ifEmpty { null }, o.optString("desc"),
            (0 until (gs?.length() ?: 0)).map { gs!!.optInt(it) }, o.optInt("sec", 0))
    }

    /** #078: the speed limit (km/h) of the stretch [alongM] metres along the line; null between sections or past the end (never guessed). */
    fun limitAt(r: Route, alongM: Double): Int? = r.limits.firstOrNull { r.cum[it.s] <= alongM && alongM < r.cum[it.e] }?.kmh

    // ---- route glance (pure, unit-tested): next lower limit, jam countdown, reroute impact ----

    const val PREVIEW_M = 600.0               // a lower limit this close ahead is previewed next to the sign
    const val JAM_MAX_AGE_MS = 15 * 60_000L   // traffic older than this is not counted down (no refetch is made for it)
    const val JAM_LOG_M = 500                 // jam_progress at most every this many metres
    const val JAM_REENTER_M = 50.0            // a jam whose end was just passed is not entered again this close after it (GPS jitter at a queue's end)
    const val IMPACT_SHOW_MS = 5_000L
    const val IMPACT_SETTLE_MS = 4_000L       // the second reading comes from a later notification at least this long after the first (navinfo: ~3 s)
    const val IMPACT_WAIT_MS = 90_000L        // nothing settled by then: forget that reroute

    /** "450 ม." / "1.8 กม.": metres rounded to 50 so the text changes rarely; null below 25 m (never "0 ม."). */
    fun distText(m: Int): String? { if (m < 25) return null; val q = (m + 25) / 50 * 50; return if (q >= 1000) tr("${"%.1f".format(Locale.US, q / 1000.0)} km", "${"%.1f".format(Locale.US, q / 1000.0)} กม.") else tr("$q m", "$q ม.") }

    /** A jam left at its end [outM] metres along the line is not entered again before [JAM_REENTER_M] past it (NaN = none left yet). */
    fun jamBlocked(outM: Double, alongM: Double) = alongM < outM + JAM_REENTER_M

    /** A countdown shown for the same [key] only goes down (GPS jitter must not make it climb); a new key starts from [m]. */
    fun countDown(prevKey: Any?, prevM: Int?, key: Any?, m: Int?): Int? = if (m != null && prevM != null && key == prevKey) minOf(prevM, m) else m

    /** The nearest limit lower than the one at [alongM] that starts within [aheadM] ahead: (index into limits, kmh, metres); null without a current limit. */
    fun nextLower(r: Route, alongM: Double, aheadM: Double = PREVIEW_M): Triple<Int, Int, Int>? {
        val cur = limitAt(r, alongM) ?: return null
        return r.limits.indices.filter { val d = r.cum[r.limits[it].s] - alongM; d > 0 && d <= aheadM && r.limits[it].kmh < cur }
            .minByOrNull { r.cum[r.limits[it].s] }?.let { Triple(it, r.limits[it].kmh, Math.round(r.cum[r.limits[it].s] - alongM).toInt()) }
    }

    /** Metres left in the jam the car is in (level 1-3; touching sections count as one jam, Google's SLOW/JAM pieces touch); null outside one. */
    fun jamLeft(r: Route, alongM: Double): Int? {
        val js = r.jams.filter { it.level != CLOSED }.sortedBy { r.cum[it.s] }
        var end = js.firstOrNull { r.cum[it.s] <= alongM && alongM < r.cum[it.e] }?.let { r.cum[it.e] } ?: return null
        for (j in js) if (r.cum[j.s] <= end + 1 && r.cum[j.e] > end) end = r.cum[j.e]
        return Math.round(end - alongM).toInt()
    }

    /** "เส้นทางใหม่ +8 นาที · −3% แบต"; only for |Δmin| >= 2 or |Δ%| >= 1, else null (Maps' whole minutes against exact seconds); never "±0 นาที". */
    fun impactText(dMin: Int, dPct: Int?): String? {
        if (abs(dMin) < 2 && abs(dPct ?: 0) < 1) return null
        fun s(v: Int) = if (v < 0) "−${-v}" else if (v > 0) "+$v" else "±0"
        return tr("New route ", "เส้นทางใหม่ ") + listOfNotNull(if (dMin != 0) tr("${s(dMin)} min", "${s(dMin)} นาที") else null, dPct?.takeIf { it != 0 }?.let { tr("${s(it)}% battery", "${s(it)}% แบต") }).joinToString(" · ")
    }

    /**
     * Maps' remaining (seconds, metres) just before a reroute against the new route once it settled: two readings at least
     * [IMPACT_SETTLE_MS] apart, from two different notifications, that agree. The destination identity [id] must not change in between;
     * a new rerouting frame starts over. A reroute given up is returned once with [Impact.drop] (`dest` / `timeout`) so it is logged.
     */
    class Reroute {
        /** [elapsedS] / [drivenM] between the two readings: the old route would have shrunk by that much meanwhile. */
        class Impact(val beforeS: Int, val beforeM: Int, val afterS: Int, val afterM: Int, val elapsedS: Int, val drivenM: Int, val drop: String? = null) {
            val dSecs get() = afterS - (beforeS - elapsedS)
            val dM get() = afterM - (beforeM - drivenM)
        }
        private var last: Pair<Int, Int>? = null; private var lastAt = 0L
        private var seenAt = 0L // the Snap.reroutedAt already handled
        private var base: Pair<Int, Int>? = null; private var baseAt = 0L; private var ident: Any? = null
        private var first: Pair<Int, Int>? = null; private var firstAt = 0L; private var firstSnap: NavState.Snap? = null
        private var driven = 0.0; private var fixAt = 0L
        private fun agrees(a: Pair<Int, Int>, b: Pair<Int, Int>) = abs(a.first - b.first) <= max(60, a.first / 10) && abs(a.second - b.second) <= max(300, a.second / 10)
        private fun steady(sm: Pair<Int, Int>, now: Long): Impact? { base = null; first = null; last = sm; lastAt = now; return null }

        fun onFix(snap: NavState.Snap, id: Any?, speedKmh: Double, now: Long): Impact? {
            if (base != null && fixAt != 0L) driven += speedKmh / 3.6 * (now - fixAt).coerceIn(0L, 2_000L) / 1000.0
            fixAt = now
            if (!snap.active) { last = null; base = null; first = null; return null }
            if (snap.rerouting || snap.reroutedAt > seenAt) { // a rerouting frame can fall between two fixes: reroutedAt still shows it
                seenAt = maxOf(seenAt, snap.reroutedAt)
                if (base == null) { base = last; baseAt = lastAt; ident = id; driven = 0.0 }
                first = null
                if (snap.rerouting || base == null) return null
            }
            val sm = TurnText.parseSub(snap.sub) ?: return null
            val b = base ?: return steady(sm, now)
            val elapsed = ((now - baseAt) / 1000).toInt(); val d = driven.toInt()
            if (id == null || id != ident || now - baseAt > IMPACT_WAIT_MS) {
                steady(sm, now)
                return Impact(b.first, b.second, sm.first, sm.second, elapsed, d, if (id == null || id != ident) "dest" else "timeout")
            }
            val f = first
            if (f == null || !agrees(f, sm)) { first = sm; firstAt = now; firstSnap = snap; return null }
            if (now - firstAt < IMPACT_SETTLE_MS || snap === firstSnap) return null // fixes resample one notification: that is not a second update
            steady(sm, now)
            return Impact(b.first, b.second, sm.first, sm.second, elapsed, d)
        }
    }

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
    class Guide(val then: String?, val lanes: Lanes?, val cur: String, val at: Double)

    /**
     * Maps' current turn is at [alongM] + [mapsTurnM] on our line: the TomTom step nearest that point within max(40 m, 20 %),
     * then the following drawable step if it is <= 500 m after it (Maps shows "then" only for close pairs), and the
     * lanes section that starts within 300 m before the current step (up to 30 m after it). [keepAt] = the step chosen last time: it stays
     * while it still fits, because Maps' distance is rounded ("750 ม.") and the target wanders by half a rounding step (car 2026-12-13).
     */
    fun guide(r: Route, alongM: Double, mapsTurnM: Int?, keepAt: Double? = null): Guide? {
        if (mapsTurnM == null) return null
        val target = alongM + mapsTurnM
        val tol = max(40.0, 0.2 * mapsTurnM)
        val live = r.steps.indices.filter { r.steps[it].at > alongM - 30 }
        val i = live.firstOrNull { r.steps[it].at == keepAt && abs(keepAt - target) <= tol } ?: live.minByOrNull { abs(r.steps[it].at - target) } ?: return null
        val cur = r.steps[i]
        if (abs(cur.at - target) > tol) return null
        val then = r.steps.getOrNull(i + 1)?.takeIf { it.at - cur.at <= 500 }?.let { stepKind(it.m) }
        val lanes = r.lanes.filter { it.at >= cur.at - 300 && it.at <= cur.at + 30 }.minByOrNull { abs(it.at - cur.at) }
        return Guide(then, lanes, cur.m, cur.at)
    }

    // ---- plan 107: junction picture (pure, unit-tested) ----

    const val JV_MAX_M = 520            // a junction is only looked for this close; the page shows it from 500 m
    const val JV_APPROACH_M = 220.0     // the route before the junction that is drawn
    const val JV_DEPART_M = 160.0       // …and after it
    const val JV_PAIR_M = 160.0         // a second turn this close after the first may share the picture
    const val JV_HEADING_DEG = 60.0     // the car must drive along the line at the junction
    const val JV_CORNER_M = 25.0        // a step this far past the line's corner still means that corner
    const val JV_LOOP_DEG = 110.0       // a drawn approach that runs this far off the picture's "up" is a loop ramp: no picture
    const val JV_KEEP = 2.0             // the junction already shown stays within this many times the match tolerance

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

    /** Metres along the line of the corner a left / right step means: the nearest vertex turning >= 30° to that side, from [JV_CORNER_M]
     *  before [at] to 8 m after; else [at] (also for bear / straight on, which have no corner). Google's step metres run along its full line;
     *  ours is simplified and shorter, so far into a trip a step lands past its corner (car log 2026-12-12 16:06, 4.4 km in: the approach
     *  bearing took in part of the way out and the picture was turned ~30°).
     *  shortcut: covers a step up to 25 m late; live lines of 20+ km were up to 78 m late. Upgrade = the Worker places steps on the line it returns. */
    fun cornerAt(r: Route, at: Double, kind: String?): Double {
        val side = when (kind) { "right" -> 1; "left" -> -1; else -> return at }
        return (1 until r.size - 1).filter { r.cum[it] >= at - JV_CORNER_M && r.cum[it] <= at + 8 }.filter {
            val turn = ((bearingDeg(r.lat[it], r.lon[it], r.lat[it + 1], r.lon[it + 1]) - bearingDeg(r.lat[it - 1], r.lon[it - 1], r.lat[it], r.lon[it]) + 540) % 360) - 180
            turn * side >= 30
        }.minByOrNull { abs(r.cum[it] - at) }?.let { r.cum[it] } ?: at
    }

    /**
     * The junction to draw, or null. Maps' current maneuver [g] (a proven code) must match exactly one TomTom step of the same kind within
     * max(40 m, 20 %) of Maps' own distance [mapsTurnM] (<= [JV_MAX_M]) along the line: two candidates = parallel roads / adjacent exits =
     * nothing. Also required: the car drives along the line ([headingDiffDeg] null = parked), Maps' step is long enough to hold that distance,
     * the junction is not at either end of the line. A second turn joins only when TomTom, Maps' "then" kind and Maps' own gap agree.
     * [roadText] = the notification's next road: [Google.road] is shown only when they are the same text.
     * [keep] = the key of the junction shown now: that one stays while it is the only candidate within [JV_KEEP] times the tolerance, so
     * Maps' rounded distance wandering around the edge does not close and reopen the picture (car log 2026-12-15 19:05:49-19:06:52: steps
     * about 45 m late on the line 10 km in, 15 `jv on` rows for two junctions once the tolerance was down to 40 m).
     * No picture when the drawn approach is a loop ([JV_LOOP_DEG]).
     */
    fun junction(r: Route, routeId: Int, tripKey: String?, alongM: Double, mapsTurnM: Int?, g: Google?, headingDiffDeg: Double?, roadText: String?, keep: String? = null): Junction? {
        if (g == null || mapsTurnM == null || mapsTurnM <= 0 || mapsTurnM > JV_MAX_M) return null
        if (headingDiffDeg != null && headingDiffDeg > JV_HEADING_DEG) return null
        if (g.stepM != null && mapsTurnM > g.stepM + max(50.0, 0.1 * g.stepM)) return null
        val target = alongM + mapsTurnM; val tol = max(40.0, 0.2 * mapsTurnM)
        fun near(w: Double) = r.steps.indices.filter { r.steps[it].at > alongM - 10 && abs(r.steps[it].at - target) <= w && stepKind(r.steps[it].m) == g.kind }
        fun keyOf(i: Int) = "${tripKey ?: "-"}|$routeId|$i|${g.id}"
        val hits = near(tol).ifEmpty { near(JV_KEEP * tol).takeIf { keep != null && it.size == 1 && keyOf(it[0]) == keep } ?: return null }
        if (hits.size != 1) return null
        val i = hits[0]; val s = r.steps[i]
        if (s.at < 10.0 || s.at > r.len - 10.0) return null
        val nx = r.steps.getOrNull(i + 1)?.takeIf { stepKind(it.m) != null && it.at - s.at in 15.0..JV_PAIR_M }
        val second = nx?.takeIf { g.then != null && stepKind(it.m) == g.then && g.thenM != null && abs((it.at - s.at) - g.thenM) <= max(30.0, 0.25 * g.thenM) }
        val at = cornerAt(r, s.at, g.kind); val at2 = second?.let { cornerAt(r, it.at, stepKind(it.m)) }
        val a = clip(r, at - JV_APPROACH_M, at)
        val o = clip(r, at, if (at2 != null) at2 + 80.0 else minOf(at + JV_DEPART_M, nx?.at ?: Double.MAX_VALUE))
        val pre = clip(r, at - 30.0, at)
        if (a.size < 2 || o.size < 2 || pre.size < 2) return null
        val c = a.last()
        val brg = bearingDeg(pre.first()[0], pre.first()[1], c[0], c[1])
        // owner sketch + car log 2026-12-15 19:03:14 (left loop ramp, GPS 355 -> 94, then a fork): "up" is the last 30 m before the junction,
        // so the picture opened 500 m out turned ~100-130 deg from the way the car was driving and the route came in from the side and curled.
        // A drawn approach that runs more than JV_LOOP_DEG off "up" has no picture; the ordinary heading-up map stays. Pieces under 2 m have no bearing.
        if ((1 until a.size).any { dist(a[it - 1][0], a[it - 1][1], a[it][0], a[it][1]) >= 2.0 && headingDiff(bearingDeg(a[it - 1][0], a[it - 1][1], a[it][0], a[it][1]), brg) > JV_LOOP_DEG }) return null
        val lanes = g.lanesJs ?: r.lanes.filter { it.at >= s.at - 300 && it.at <= s.at + 30 }.minByOrNull { abs(it.at - s.at) }
            ?.let { "{\"d\":[${it.dirs.joinToString(",") { d -> "\"$d\"" }}],\"f\":[${it.follow.sorted().joinToString(",")}]}" }
        // owner 2026-12-12: no picture for a plain turn, only where there are lanes to choose; owner 2026-12-13: a fork / exit
        // (bear, keep, exit) always gets one, that is where the picture says which branch to take
        if (lanes == null && g.kind != "sleft" && g.kind != "sright") return null
        val road = g.road?.takeIf { roadText != null && it.trim() == roadText.trim() }
        fun pt(p: DoubleArray) = "[%.6f,%.6f]".format(Locale.US, p[0], p[1])
        fun line(l: List<DoubleArray>) = l.joinToString(",", "[", "]", transform = ::pt)
        val key = keyOf(i)
        val n2 = second?.let { "{\"m\":\"${stepKind(it.m)}\",\"c\":${pt(pointAlong(r, at2!!))},\"s\":${(it.at - s.at).toInt()}}" } ?: "null"
        val js = "{\"k\":${JSONObject.quote(key)},\"m\":\"${g.kind}\",\"b\":${"%.1f".format(Locale.US, brg)},\"c\":${pt(c)},\"a\":${line(a)},\"o\":${line(o)}," +
            "\"l\":${lanes ?: "null"},\"r\":${road?.let(JSONObject::quote) ?: "null"},\"n\":$n2}"
        return Junction(key, at, js)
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

    /**
     * [r] runs on the roads of [maps] ahead of the car: every point of Maps' line lies within [ROAD_M] of it. The length alone says nothing
     * about the roads (owner photo 2026-12-22 18:55: 15.4 km against Maps' 15.0, straight on where Maps turned right). 60 m = the other
     * carriageway is the same road. The last 150 m are left out: the lines can end on different sides of the place.
     * shortcut: an expressway right above its road counts as the same road, compare the steps when that shows up.
     */
    fun sameRoads(r: Route, maps: Route, lat: Double, lon: Double): Boolean {
        val from = progress(maps, lat, lon).alongM
        return (0 until maps.size).all { maps.cum[it] <= from || maps.cum[it] > maps.len - 150 || progress(r, maps.lat[it], maps.lon[it]).offM <= ROAD_M }
    }
    private const val ROAD_M = 60.0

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

    // ---- destination matching (plan 116): a text never identifies a place, a pin does ----

    /** A place the app knows: [names] = normalised texts Maps showed for it (matched by equality only), [id] = Google place id when the arrival confirmed it, [src] = book | coord | google | tomtom. */
    data class Pin(val names: Set<String>, val lat: Double, val lon: Double, val id: String? = null, val src: String = "book") {
        val label get() = names.firstOrNull().orEmpty()
    }
    const val ARRIVE_M = 150
    const val ARRIVE_KEEP_MS = 120_000L
    const val MAX_PLACES = 40
    const val SAME_PLACE_M = 150.0

    /** The arrival frame: no title, the destination's name as text, at most 150 m left (car logs 2026-11-21…25). Else null. */
    fun arrivalLabel(s: NavState.Snap): String? {
        val t = s.text?.trim().orEmpty()
        if (!s.active || !s.title.isNullOrBlank() || t.isEmpty() || TurnText.isRerouting(t) || TurnText.road(t) != t) return null
        return t.takeIf { (TurnText.parseSub(s.sub)?.second ?: Int.MAX_VALUE) <= ARRIVE_M }
    }

    fun norm(text: String) = text.lowercase(Locale.ROOT).replace(Regex("""\s+"""), " ").trim()

    /** The whole text, and for a text that ends with ")" also the part before the last "(" and the part inside it. Structure only, no label list. */
    fun parts(text: String): List<String> {
        val t = text.trim()
        val open = t.lastIndexOf('(')
        if (!t.endsWith(")") || open < 0) return listOf(t)
        val outer = t.substring(0, open).trim(); val inner = t.substring(open + 1, t.length - 1).trim()
        return if (outer.isEmpty() || inner.isEmpty()) listOf(t) else listOf(t, outer, inner)
    }

    private val COORD = Regex("""(-?\d{1,2}\.\d{3,})\s*,\s*(-?\d{1,3}\.\d{3,})""")
    private val PLUS = Regex("""\b[23456789CFGHJMPQRVWX]{8}\+[23456789CFGHJMPQRVWX]{2,}""")
    private const val OLC = "23456789CFGHJMPQRVWX"
    private fun inThailand(la: Double, lo: Double) = la in 5.5..20.6 && lo in 97.3..105.7

    /** A destination written as decimal "lat,lon" or a full plus code, inside Thailand; null otherwise. */
    fun coordIn(text: String): Pair<Double, Double>? {
        COORD.find(text)?.let { m -> val la = m.groupValues[1].toDouble(); val lo = m.groupValues[2].toDouble(); if (inThailand(la, lo)) return la to lo }
        val code = PLUS.find(text.uppercase(Locale.ROOT))?.value ?: return null
        val d = code.replace("+", "").take(10).map { OLC.indexOf(it) }
        if (d.size < 10) return null
        var la = -90.0; var lo = -180.0; var res = 20.0
        for (i in 0 until 5) { la += d[2 * i] * res; lo += d[2 * i + 1] * res; if (i < 4) res /= 20 }
        la += res / 2; lo += res / 2
        return (la to lo).takeIf { inThailand(it.first, it.second) }
    }

    /** The pin whose names hold [key] (equality after [norm]); newest first. */
    fun pinFor(book: List<Pin>, key: String): Pin? = norm(key).let { k -> book.firstOrNull { k in it.names } }

    /** Newest first; replaces a pin that shares a name or the Google place id. Distance never merges two pins. */
    fun mergePin(list: List<Pin>, p: Pin, max: Int = MAX_PLACES): List<Pin> =
        (listOf(p) + list.filter { o -> o.names.none { it in p.names } && !(p.id != null && o.id == p.id) }).take(max)

    /** The straight line from the car to the pin is no longer than Maps' remaining road (+2 % + 100 m): a road is never shorter. */
    fun fits(lat: Double, lon: Double, pin: Pin, remainM: Int) = EvStations.haversineKm(lat, lon, pin.lat, pin.lon) * 1000 <= remainM * 1.02 + 100

    fun encodePlaces(list: List<Pin>): String = org.json.JSONArray().also { a ->
        list.forEach { a.put(JSONObject().put("names", org.json.JSONArray(it.names.toList())).put("lat", it.lat).put("lon", it.lon).also { o -> it.id?.let { id -> o.put("id", id) } }) }
    }.toString()
    /** Reads the old shape too: label "A / B" = names {A, B}, a plain label = {label}. */
    fun parsePlaces(raw: String?): List<Pin> = try {
        val a = org.json.JSONArray(raw ?: "[]")
        (0 until a.length()).map { a.getJSONObject(it) }.map { o ->
            val names = o.optJSONArray("names")?.let { n -> (0 until n.length()).map { n.getString(it) } } ?: o.getString("label").split(" / ")
            Pin(names.map(::norm).filter { it.isNotEmpty() }.toCollection(LinkedHashSet()), o.getDouble("lat"), o.getDouble("lon"), o.optString("id").ifEmpty { null })
        }
    } catch (_: Exception) { emptyList() }

    // ---- what Maps shows about the trip, and the one validator every candidate passes ----

    /** Maps' remaining [remainM] / [remainS] (notification), the selected route card's [via] roads and step count, navinfo's last step lengths [tail]. */
    class Maps(val remainM: Int, val remainS: Int? = null, val via: List<String> = emptyList(), val steps: Int? = null, val tail: List<Long>? = null)

    /** Maps shows km with one decimal (step 100 m) below 10 km, whole above: half a display step plus max(100 m, 2 %). */
    fun lenAgrees(routeM: Double, mapsM: Int) = abs(routeM - mapsM) <= (if (mapsM >= 10_000) 500.0 else 50.0) + max(100.0, 0.02 * mapsM)

    private fun road(s: String) = s.lowercase(Locale.ROOT).replace("ซ.", "ซอย").replace("ถ.", "ถนน").replace(Regex("""[\s.]+"""), "")
    /** Every road Maps names for its route appears in the Google route's text; no road on screen = no signal. */
    fun roadsAgree(r: Route, m: Maps) = m.via.isNotEmpty() && road(r.desc).let { d -> m.via.all { road(it) in d } }

    /** Last two step lengths within max(40 m, 20 %) of Maps' own (navinfo). A tie-break and a logged field, not a gate. */
    fun stepsMatch(route: List<Int>, navinfo: List<Long>?): Boolean {
        if (navinfo == null || navinfo.size < 2 || route.size < 2) return false
        return (1..2).all { k -> val a = route[route.size - k].toDouble(); val b = navinfo[navinfo.size - k].toDouble(); abs(a - b) <= max(40.0, 0.2 * b) }
    }

    /** The agreeing signals other than length. */
    fun signals(r: Route, m: Maps): Set<String> = buildSet {
        if (m.remainS != null && r.secs > 0 && abs(r.secs - m.remainS) <= max(120.0, 0.15 * m.remainS)) add("min")
        if (roadsAgree(r, m)) add("roads")
        if (m.steps != null && r.gsteps.isNotEmpty() && abs(r.gsteps.size - m.steps) <= 1) add("steps")
        if (stepsMatch(r.gsteps, m.tail)) add("fp")
    }

    class Eval(val pin: Pin, val route: Route?)
    /** [pick] = index into the candidates or null; [why] = ok | near | no_fit | ambiguous | incomplete; [cut] = metres to cut off the end (near miss longer than Maps). */
    class Verdict(val pick: Int?, val why: String, val sig: Set<String> = emptySet(), val cut: Int = 0)

    /** A TomTom length is no evidence for a pin found by name: only a pin the app already trusts (book, coordinates, hook) may use it. */
    private fun eligible(e: Eval) = e.route != null && (e.route.src != "tomtom" || e.pin.src in setOf("book", "coord", "hook"))

    /**
     * A sibling with no usable route (failed, or only a TomTom length) could be the place Maps goes to: nothing is picked (incomplete).
     * Length (required) picks; no candidate is taken because it came first. One agrees: it wins. Several agree and are > 150 m apart:
     * the one with strictly more other signals, else none (ambiguous). None agrees: a single candidate within max(400 m, 5 %) whose roads agree
     * (an address point a little along the right road), cut to Maps' length when longer.
     */
    fun decide(ev: List<Eval>, m: Maps): Verdict {
        val ok = ev.indices.filter { eligible(ev[it]) }
        if (ev.size > 1 && ok.size < ev.size) return Verdict(null, "incomplete")
        val agree = ok.filter { lenAgrees(ev[it].route!!.len, m.remainM) }
        if (agree.size == 1) return Verdict(agree[0], "ok", signals(ev[agree[0]].route!!, m))
        if (agree.size > 1) {
            val first = ev[agree[0]].pin
            if (agree.all { dist(first.lat, first.lon, ev[it].pin.lat, ev[it].pin.lon) <= SAME_PLACE_M }) return Verdict(agree[0], "ok", signals(ev[agree[0]].route!!, m))
            val sig = agree.associateWith { signals(ev[it].route!!, m) }
            val top = sig.values.maxOf { it.size }
            val best = sig.filter { it.value.size == top }
            return if (best.size == 1 && agree.count { sig[it]!!.size == top } == 1) Verdict(best.keys.first(), "ok", best.values.first()) else Verdict(null, "ambiguous")
        }
        if (ev.size == 1 && ok.size == 1) {
            val r = ev[0].route!!
            if (abs(r.len - m.remainM) <= max(400.0, 0.05 * m.remainM) && roadsAgree(r, m)) return Verdict(0, "near", signals(r, m), max(0, (r.len - m.remainM).toInt()))
        }
        return Verdict(null, "no_fit")
    }

    /** F5: the line cut to [m] metres from its start, with the jams / limits / steps that still lie on it. */
    fun cutRoute(r: Route, m: Double): Route {
        val pts = clip(r, 0.0, m)
        if (pts.size < 2) return r
        val n = pts.size
        return Route(DoubleArray(n) { pts[it][0] }, DoubleArray(n) { pts[it][1] }, r.jams.filter { it.e < n }, r.steps.filter { it.at <= m }, r.lanes.filter { it.at <= m },
            r.limits.filter { it.e < n }, r.src, r.gerr, r.rerr, r.desc, r.gsteps, r.secs)
    }

    // ---- the directions screen / navinfo / voice give the trip key; the Worker geocodes it ----

    const val SCREEN_MS = 600_000L        // a reading older than this is not tied to a navigation that starts now
    const val NAV_MS = 30_000L            // navinfo text age
    const val MAX_CANDS = 3
    const val BUSY_CANDS = 2              // Worker says more than this many Google routes were used today
    const val BUSY_ROUTES = 100

    /** navinfo of our Maps build: the destination text of the navigation that really runs, and its last step lengths. */
    class NavInfo(val dest: String?, val tail: List<Long>?)

    /** Plan 116 C3, from our Maps build (GuideDest): the destination waypoint's own point, Maps' own line ([Route.src] "maps"), the walk's time and nodes. */
    class Hook(val lat: Double, val lon: Double, val line: Route?, val ms: Long = 0, val nodes: Int = 0)

    /** One Worker /geocode result; [kind] "google" (plan 042: [id] = Google place id, [addr] = address) | "poi" | "addr". */
    data class GeoHit(val name: String, val lat: Double, val lon: Double, val kind: String, val score: Int, val id: String, val addr: String)

    fun parseGeoHits(json: String): List<GeoHit> = try {
        val a = JSONObject(json).optJSONArray("results") ?: org.json.JSONArray()
        (0 until a.length()).map { a.getJSONObject(it) }.map {
            GeoHit(it.optString("name"), it.getDouble("lat"), it.getDouble("lon"), it.optString("kind"), it.optInt("score", 0), it.optString("id"), it.optString("addr"))
        }
    } catch (_: Exception) { emptyList() }

    /** Worker body -> (gerr, gused): why Google Places did not answer, and how many Google routes were used today. */
    fun parseGeoMeta(json: String): Pair<String?, Int> = try { JSONObject(json).let { it.opt("gerr")?.toString() to it.optInt("gused", 0) } } catch (_: Exception) { null to 0 }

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
            is Status.NotFound -> "'fail',${q(if (s.why == "no_name" || s.why == "ambiguous") "ไม่พบหมุดที่ตรงกับ Maps" else "ไม่พบเส้นทางที่ตรงกับ Maps")},${q("ใช้ Maps นำทางต่อ")},0"
        }
    }

    // ---- state (unit-tested through Core with a fake clock and fetcher) ----

    class GeoReq(val name: String, val q: String, val lat: Double, val lon: Double, val remain: Int, val gen: Int)
    class Req(val fromLat: Double, val fromLon: Double, val toLat: Double, val toLon: Double, val len: Int?, val why: String, val gen: Int, val hdg: Int? = null, val noTolls: Boolean = false,
              val toId: String? = null, val min: Int? = null, val cand: Int = -1)
    private class Dest(val lat: Double, val lon: Double, val why: String, val setAt: Long, val label: String? = null, val key: String? = null, val pin: Pin? = null)
    private class Reading(val key: String, val from: String, val d: LauncherTap.Directions, val at: Long)
    private class Cand(val pin: Pin, var route: Route? = null, var done: Boolean = false)
    private class Resolve(val key: String, val from: String, val lat: Double, val lon: Double, val maps: Maps, val hdg: Int?, val tolls: Boolean, val gen: Int, val queries: ArrayList<String>) {
        var cands = ArrayList<Cand>(); var pending = 0; var geoWait = false; var evaluated = false
        var hook: Hook? = null; var later: List<Pin> = emptyList() // the hook pin is checked alone first; book / coordinate pins after it
    }

    class Core(
        private val fetch: (Req) -> Unit, private val hasNet: () -> Boolean, private val log: (Map<String, Any?>) -> Unit,
        private val places: () -> List<Pin> = { emptyList() }, private val savePlace: (Pin) -> Unit = {},
        private val geocode: (GeoReq) -> Unit = {},
        private val baseNoTolls: () -> Boolean = { false },
    ) {
        private var reading: Reading? = null   // the one current trip reading (directions screen or voice); replaced by the next valid one
        private var navKey: String? = null     // navinfo's destination text of this navigation (the previous one, for a change)
        private var rs: Resolve? = null        // the destination is being looked for
        private var rGen = 0                   // bumped when the lookup is over or dropped: a late answer is ignored
        private var noNameLogged = false
        private var clock = 0L                 // the last `now` seen: results arrive without one
        private var lastSecs: Int? = null      // Maps' remaining seconds at the last frame
        private var arrive: Pin? = null        // latest arrival frame + the fix it was seen at
        private var arriveAt = 0L
        private var mapsTried = false          // this navigation's destination was already looked for
        private var dest: Dest? = null
        private var trip: Pair<String, Pin>? = null // the resolved key and pin of this navigation: kept past `arrived` until the navigation ends, for the arrival save
        private var roadsOf: Pair<Route, Hook?>? = null // the drawn line and Maps' line last compared: once per new line, not every fix
        private var usedHook: Hook? = null          // the hook point this navigation already looked at
        private var tripNav: String? = null         // navinfo's text of this navigation when it was the key: saved at arrival even when nothing was resolved
        private var gen = 0               // bumped on every new or dropped destination: a late fetch result is ignored
        private var route: Route? = null
        private var rescan = false        // after a fetch: search the whole line once
        private var seg = 0
        private var started = false       // Maps was seen guiding with this destination
        private var goneAt = 0L
        private var shown = false
        private var lenHidden = false     // plan 082: the route exists but lengthOk hides it
        /** Plan 082 route tag: `shown` = line drawn, `mismatch` = hidden because it disagrees with Maps, `none`. */
        val tag get() = if (shown) "shown" else if (lenHidden && route != null) "mismatch" else "none"
        /** Plan 116 B5: who drew the line (`google` / `tomtom`), null when none. */
        val src get() = if (shown) route?.src else null
        private var offAt = 0L
        private var mismatchAt = 0L
        private var lenRefetches = 0
        private var tollFlip = false      // the line is fetched the other toll way: flipped when the length disagrees
        private var want: String? = null  // a refetch waiting for fetchDue
        private var inFlight = false
        private var lastFetchAt = 0L
        private var fails = 0
        private var fetches = 0
        private var pushedAlong = Double.NaN
        private var lastMaps: Int? = null     // Maps' remaining metres at the previous frame
        private var reroutedAt = 0L
        private var arrLogged: Pair<String?, Int?>? = null    // last (trip, pct) seen: the arrival log is written only on a change (#73)
        private var arrLogAt = 0L
        /** What the map should show; MapSpikeService re-sends [js] when [version] changes. */
        var version = 0; private set
        var js = "[]"; private set
        var jamsJs = "[]"; private set     // [[level,[[lat,lon],…]],…] inside the drawn window, same version as [js]
        /** #107: the arrow after Maps' current turn and the junction's lanes ({"d":[…],"f":[…]}); null = nothing. */
        var thenKind: String? = null; private set
        var lanesJs: String? = null; private set
        private var guideAt: Double? = null // the step [guide] chose last
        private fun setGuide(g: Guide?) {
            guideAt = g?.at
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
        val destPoint get() = dest?.takeIf { it.why != "ev" }?.let { doubleArrayOf(it.lat, it.lon) }
        /** #078: the speed limit at the car's place on the line; null = no sign. */
        var limitKmh: Int? = null; private set
        private fun setLimit(kmh: Int?) {
            if (kmh == limitKmh) return
            limitKmh = kmh
            log(linkedMapOf("what" to "limit", "kmh" to kmh))
        }
        /** Route glance: "ลดเหลือ 60 ใน 450 ม." next to the limit sign; null = none. */
        var limitNext: String? = null; private set
        private val previewLogged = HashSet<String>() // "routeId|limit index" already logged; cleared with the destination
        private var previewKey: String? = null; private var previewM: Int? = null // the change on the page and its shown metres
        private fun setPreview(n: Triple<Int, Int, Int>?) {
            val key = n?.let { "$routeId|${it.first}" }
            previewM = countDown(previewKey, previewM, key, n?.third); previewKey = key
            limitNext = n?.let { l -> previewM?.let(::distText)?.let { tr("Limit ${l.second} in $it", "ลดเหลือ ${l.second} ใน $it") } }
            if (n == null || !previewLogged.add(key!!)) return
            log(linkedMapOf("what" to "limit_preview", "kmh" to n.second, "m" to n.third))
        }
        private var routeAt = 0L                 // when [route]'s traffic was fetched
        private var jamM: Int? = null; private var jamLoggedM = 0
        private var jamOut = Double.NaN; private var jamOutRoute = -1 // where the car last left a jam at its end, on which line
        private fun setJam(left: Int?, why: String, alongM: Double = Double.NaN) {
            val was = jamM
            if (left != null && was == null && jamOutRoute == routeId && jamBlocked(jamOut, alongM)) return // the end just passed: no flap
            jamM = countDown("jam", was, "jam", left) // inside one jam the shown distance only goes down
            if (left == null) {
                if (was != null) { if (why == "end") { jamOut = alongM; jamOutRoute = routeId }; log(linkedMapOf("what" to "jam_exit", "why" to why, "m" to was)) }
                return
            }
            if (was == null) { jamLoggedM = left; log(linkedMapOf("what" to "jam_enter", "m" to left)) }
            else if (jamLoggedM - left >= JAM_LOG_M) { jamLoggedM = left; log(linkedMapOf("what" to "jam_progress", "m" to left)) }
        }
        private val reroute = Reroute()
        private var impact: String? = null; private var impactAt = 0L
        /** The line under the car: the reroute impact for [IMPACT_SHOW_MS], else the jam countdown; null = none. */
        val glance get() = impact?.takeIf { clock - impactAt < IMPACT_SHOW_MS } ?: jamM?.let(::distText)?.let { tr("Traffic for $it more", "รถติดอีก $it") }
        /** Milliseconds the impact message has left (0 = the glance is not it): the page hides it by itself then, even with no new fix. */
        val glanceMs get() = if (impact != null && clock - impactAt < IMPACT_SHOW_MS) (IMPACT_SHOW_MS - (clock - impactAt)).toInt() else 0
        private fun onImpact(i: Reroute.Impact, lat: Double, lon: Double, navText: String?, now: Long) {
            val soc = TripRecorder.socNow; val avg = TripRecorder.planAvg
            val pb = TripStore.arrivalPct(soc, i.beforeM - i.drivenM, avg); val pa = TripStore.arrivalPct(soc, i.afterM, avg)
            val dPct = if (pb != null && pa != null) Math.round(pa - pb).toInt() else null
            val dMin = Math.round(i.dSecs / 60.0).toInt()
            // jumped like a new destination with no navinfo to say it is the same one, or the destination cannot be reached on that road: no message
            val why = i.drop ?: when {
                navText == null && destJumped(i.beforeM, i.afterM) -> "jump"
                dest?.let { d -> dist(lat, lon, d.lat, d.lon) > i.afterM * 1.02 + 100 } == true -> "no_fit"
                else -> null
            }
            val text = if (why == null) impactText(dMin, dPct) else null
            if (text != null) { impact = text; impactAt = now }
            log(linkedMapOf("what" to "impact", "beforeMin" to i.beforeS / 60, "afterMin" to i.afterS / 60, "beforeKm" to i.beforeM / 1000.0, "afterKm" to i.afterM / 1000.0,
                "beforePct" to pb?.let { Math.round(it).toInt() }, "afterPct" to pa?.let { Math.round(it).toInt() }, "dMin" to dMin, "dPct" to dPct, "s" to i.elapsedS, "driven" to i.drivenM,
                "shown" to (text != null), "why" to why))
        }
        val hasDest get() = dest != null

        /**
         * Parking: the destination Maps is guiding to once it is confirmed (never a guess being checked), else null. Its Google place id is
         * the pin's own, or (Maps' own point has none) a saved pin's when a name AND the place agree: a name alone is never identity.
         */
        var target: Parking.Target? = null
            private set
        private var parkingKey: String? = null
        /** The lot the owner chose with a P button: guidance to it never gets a parking search of its own (also when Maps renames or resends it). */
        private var parkLeg: Dest? = null
        private var interruptedParking: Dest? = null
        private var lastParkingM: Int? = null

        fun updateParking(session: Parking.Session, snap: NavState.Snap) {
            if (dest == null && !snap.active) parkLeg = null // guidance ended after arrival, even without another GPS fix
            val remain = if (snap.active && !snap.rerouting) TurnText.parseSub(snap.sub)?.second else null
            // A new trip may reuse the Maps notification after the route line has ended.
            // The route can still loop around a block after straight-line arrival.
            val previous = lastParkingM
            val leftArrival = dest == null && previous != null && remain != null &&
                remain > ARRIVE_M && (previous <= ARRIVE_M || remain - previous > ARRIVE_M)
            if (!snap.active || snap.key != parkingKey || leftArrival) target = null
            if (target == null || remain != null) lastParkingM = remain
            session.update(snap.key, target, remain)
        }

        private fun parkingTarget(d: Dest): Parking.Target {
            val label = (d.key ?: d.label)?.takeIf { it.isNotBlank() }
            return Parking.Target(d.lat, d.lon, label, d.pin?.id ?: label?.let { bookId(parts(it).take(2).map(::norm).toSet(), d.lat, d.lon, SAME_PLACE_M) })
        }

        private fun bookId(names: Set<String>, lat: Double, lon: Double, withinM: Double): String? =
            places().firstOrNull { p -> p.id != null && p.names.any { it in names } && dist(lat, lon, p.lat, p.lon) <= withinM }?.id
        /** The search card; MapSpikeService re-sends it when [statusVersion] changes. */
        var status: Status? = null; private set
        var statusVersion = 0; private set
        private var statusAt = 0L

        private fun setStatus(s: Status?, now: Long) {
            if (s == status) return
            status = s; statusAt = now; statusVersion++
            log(linkedMapOf("what" to "status", "status" to s?.javaClass?.simpleName, "why" to (s as? Status.NotFound)?.why, "src" to (s as? Status.Found)?.src)) // no name: it may be a coordinate
        }

        /** Where to draw the car: on the line when it is drawn and the fix is within SNAP_M of it, else the fix itself. When snapped, a third element is the line's bearing there (#69). */
        fun drawPos(lat: Double, lon: Double): DoubleArray {
            val r = route ?: return doubleArrayOf(lat, lon)
            if (!shown) return doubleArrayOf(lat, lon)
            val p = progress(r, lat, lon, seg, SEARCH_SEGS)
            return if (p.offM <= SNAP_M) doubleArrayOf(p.lat, p.lon, p.bearing) else doubleArrayOf(lat, lon)
        }

        /** A destination OJApp itself started a navigation to; replaces any guess. */
        fun setDest(lat: Double, lon: Double, why: String, now: Long) {
            dropGuesses(); setStatus(null, now); start(lat, lon, why, now)
            parkLeg = dest.takeIf { why == "parking" }
        }

        private fun dropGuesses() { rs = null; rGen++; trip = null; tripNav = null }

        /**
         * Maps' own line from the newest hook at this destination, when its remaining length from ([lat], [lon]) fits Maps' text.
         * Only within 150 m of the hook's point and with the car on that line (a line from before a reroute is not used). The place is Maps' own, so the display tolerance [lengthOk] applies, not the first-resolve check [lenAgrees]
         * (car log 2026-12-15 18:21: a 32.8 km line against Maps' 31 km failed lenAgrees and passed lengthOk).
         */
        private fun hookLine(lat: Double, lon: Double, maps: Int?): Route? {
            val d = dest ?: return null
            val h = usedHook ?: return null
            if (dist(d.lat, d.lon, h.lat, h.lon) > SAME_PLACE_M) return null
            val ln = h.line?.takeIf { it.size >= 2 } ?: return null
            val p = progress(ln, lat, lon)
            return ln.takeIf { p.offM <= HOOK_OFF_M && lengthOk(ln.len - p.alongM, maps) }
        }

        /** Maps rerouted to the same place: its own line replaces ours. */
        private fun adoptHook(ln: Route, maps: Int?, prev: Int?, now: Long) {
            log(linkedMapOf("what" to "reroute", "why" to "hook", "maps" to maps, "prev" to prev, "mapsLine" to Math.round(ln.len).toInt()))
            route = ln; routeId++; routeAt = now; rescan = true; offAt = 0; mismatchAt = 0; lenRefetches = 0; pushedAlong = Double.NaN; setJunction(null)
        }

        /** Each length refetch tries the other toll way. */
        private fun wantLen() { want = "len"; lenRefetches++; tollFlip = !tollFlip }

        /** Maps' directions screen (LauncherTapService): a snapshot is a trip reading only when the origin is the car, the destination a real place and the route loaded. Nothing is asked of the network here. */
        fun onDirections(d: LauncherTap.Directions, now: Long) = accept(d, "screen", now)

        /** A destination name with no screen (Gemini "ไป X"): a text-only reading. */
        fun onName(name: String, now: Long) =
            accept(LauncherTap.Directions(LauncherTap.YOUR_LOCATION.first(), name.trim(), true, null, null, null, emptyList(), null, null), "voice", now)

        private fun accept(d: LauncherTap.Directions, from: String, now: Long) {
            if (!d.isTrip) return
            val key = d.dest!!.trim()
            if (key.length < 2) return
            reading = Reading(key, from, d, now)
        }

        private fun fresh(now: Long) = reading?.takeIf { now - it.at <= SCREEN_MS }

        private fun keysAgree(a: String, b: String): Boolean = parts(a).map(::norm).toSet().intersect(parts(b).map(::norm).toSet()).isNotEmpty()

        private fun start(lat: Double, lon: Double, why: String, now: Long, label: String? = null, key: String? = null, pin: Pin? = null) {
            // A new destination mid-navigation: score the old trip's forecasts now, not against the next trip's end.
            if (dest != null) app?.let { runCatching { EnergyForecast.end(it, "new_dest") } }
            reset()
            dest = Dest(lat, lon, why, now, label, key, pin)
            // Only Maps resolving the hand-off can resume it. A new explicit trip always wins.
            interruptedParking?.let { lot ->
                interruptedParking = null
                if (pin != null && now - lot.setAt in 0..PENDING_MS &&
                    dist(lat, lon, lot.lat, lot.lon) <= SAME_PLACE_M) parkLeg = lot
            }
            log(linkedMapOf("what" to "dest", "why" to why))
        }

        /** Arrival frames carry the destination's name: keep the latest with its fix, save it when the navigation ends. */
        private fun learn(lat: Double, lon: Double, snap: NavState.Snap, now: Long) {
            arrivalLabel(snap)?.let { arrive = Pin(linkedSetOf(norm(it)), lat, lon); arriveAt = now }
            if (snap.active) return
            saveArrival(now)
        }

        /**
         * The pin is written only at arrival: names = the arrival label, plus the trip key when the trip was resolved (checked against Maps) or
         * the key is navinfo's (the navigation that really ran), as `X (Y)` and `X`; never the inner `Y` (an address or a branch, shared by
         * other places). The Google place id only when the arrival fix is within 150 m of that Google pin.
         */
        private fun saveArrival(now: Long) {
            arrive?.takeIf { now - arriveAt <= ARRIVE_KEEP_MS }?.let { a ->
                val names = LinkedHashSet(a.names)
                (trip?.first ?: tripNav)?.let { k -> parts(k).take(2).forEach { names += norm(it) } }
                val id = trip?.second?.takeIf { it.id != null && dist(a.lat, a.lon, it.lat, it.lon) <= ARRIVE_M }?.id
                    ?: bookId(names, a.lat, a.lon, ARRIVE_M.toDouble()) // a hook pin has no id: keep the one this place already has
                val p = Pin(names, a.lat, a.lon, id)
                savePlace(p)
                log(linkedMapOf("what" to "learned", "names" to p.names.size, "hasId" to (id != null), "key" to (trip != null)))
            }
            arrive = null
        }

        /** The gauge map stopped (NavBridge stops it when Maps' notification goes), so no more fixes will end this trip. */
        fun onMapStop(now: Long) {
            // Maps can drop its notification long enough to stop the gauge during a hand-off.
            if (dest != null) interruptedParking = parkLeg?.takeIf { now - it.setAt in 0..PENDING_MS }
            target = null; parkLeg = null
            saveArrival(now)
            arrival(NavState.Snap(), now)
            mapsTried = false; navKey = null; noNameLogged = false; dropGuesses(); setStatus(null, now)
            if (dest != null) clear("map_stop")
        }

        /** Battery % at arrival from Maps' remaining metres (#73): low-battery check and log. The status bar distance reads NavState itself. */
        private fun arrival(snap: NavState.Snap, now: Long) {
            val remain = if (snap.active) TurnText.parseSub(snap.sub)?.second else null
            val plan = TripRecorder.planAvg
            val pct = TripStore.arrivalPct(TripRecorder.socNow, remain, plan)
            val r = pct?.let { Math.round(it).toInt() }
            val trip = if (snap.active) TurnText.tripLine(snap.sub) else null
            if (!snap.active) LowBattAlert.reset() else app?.let { LowBattAlert.check(it, r, remain, dest?.lat, dest?.lon, dest?.label) } // plan 077
            if ((trip to r) == arrLogged) return
            arrLogged = trip to r
            if (r != null && now - arrLogAt >= 60_000) {
                arrLogAt = now
                log(linkedMapOf("what" to "arrive", "pct" to r, "soc" to TripRecorder.socNow, "avg" to TripRecorder.avgNow, "plan" to plan, "learn" to TripRecorder.learnedAvg?.first, "conf" to TripRecorder.learnedAvg?.second, "remain" to remain))
            }
        }

        // ---- resolving the key of a Maps-started trip: book / coordinates, then Google Places by the structure of the text ----

        private fun resolveStart(key: String, from: String, lat: Double, lon: Double, hdg: Int?, snap: NavState.Snap, nav: NavInfo?, now: Long, hook: Hook? = null) {
            val (secs, remain) = TurnText.parseSub(snap.sub) ?: return
            val ps = parts(key)
            val rd = reading?.takeIf { keysAgree(it.key, key) }?.d
            val maps = Maps(remain, secs, rd?.via ?: emptyList(), rd?.steps, nav?.tail)
            val tolls = rd?.avoidTolls ?: baseNoTolls()
            val queries = ArrayList<String>().also { q -> if (from == "hook") return@also; q += ps[0]; if (ps.size == 3 && coordIn(key) == null) q += ps[2] }
            val r = Resolve(key, from, lat, lon, maps, hdg, tolls, ++rGen, queries)
            rs = r
            if (from == "navinfo") tripNav = key
            val coord = (coordIn(key) ?: ps.getOrNull(2)?.let(::coordIn))
            if (coord != null) queries.clear()
            val book = places().let { b -> pinFor(b, key) ?: ps.getOrNull(1)?.let { pinFor(b, it) } }
            log(linkedMapOf("what" to "key", "text" to if (coord != null || from == "hook") from else key, "from" to from, "parts" to ps.size, "book" to (book != null), "coord" to (coord != null), "hook" to (hook != null), "maps" to remain))
            val pins = listOfNotNull(book, coord?.let { Pin(linkedSetOf(norm(key)), it.first, it.second, null, "coord") })
            setStatus(Status.Searching(1, 1 + queries.size, key), now)
            if (hook == null) return launch(r, pins, now)
            usedHook = hook; r.hook = hook; r.later = pins
            launch(r, listOf(Pin(if (from == "hook") emptySet() else linkedSetOf(norm(key)), hook.lat, hook.lon, null, "hook")), now)
        }

        /** Checks each pin that can be where Maps goes (straight line <= Maps' road) with one Google route; none left -> the next query. */
        private fun launch(r: Resolve, pins: List<Pin>, now: Long, limit: Int = MAX_CANDS) {
            val ok = pins.filter { fits(r.lat, r.lon, it, r.maps.remainM) }.fold(ArrayList<Pin>()) { acc, p -> // results within 150 m of each other are one candidate
                if (acc.none { dist(it.lat, it.lon, p.lat, p.lon) <= SAME_PLACE_M }) acc += p; acc }.take(limit)
            pins.filter { it !in ok }.forEach { log(linkedMapOf("what" to "pin", "ok" to false, "src" to it.src, "why" to "far")) }
            r.cands = ArrayList(ok.map { Cand(it) }); r.pending = ok.size
            if (ok.isEmpty()) return nextStage(r, now)
            setStatus(Status.Checking(ok.size), now)
            fetchCand(r, 0)
        }

        /** One candidate route at a time: the Worker's daily counters are read-modify-write, so parallel calls would undercount. */
        private fun fetchCand(r: Resolve, i: Int) {
            val p = r.cands[i].pin
            fetch(Req(r.lat, r.lon, p.lat, p.lon, r.maps.remainM, "pin", r.gen, r.hdg, r.tolls, p.id, r.maps.remainS?.let { s -> (s + 30) / 60 }, i))
        }

        private fun nextStage(r: Resolve, now: Long) {
            if (r.hook != null || r.later.isNotEmpty()) { val p = r.later; r.hook = null; r.later = emptyList(); return launch(r, p, now) }
            val q = r.queries.removeFirstOrNull() ?: return finish(r, if (r.evaluated) "no_fit" else "name_not_found", now)
            if (!hasNet()) return finish(r, "no_net", now)
            r.geoWait = true
            geocode(GeoReq(r.key, q, r.lat, r.lon, r.maps.remainM, r.gen))
        }

        private fun finish(r: Resolve, why: String, now: Long) {
            if (rs !== r) return
            rs = null
            setStatus(Status.NotFound(why), now)
            log(linkedMapOf("what" to "end", "why" to why))
        }

        /**
         * Geocode answer, on the main thread. Hits that cannot be where Maps goes drop out; at most 3 are checked (2 when the Worker says
         * Google routes are running out).
         */
        fun onGeocode(q: GeoReq, hits: List<GeoHit>, err: String?, ms: Long, now: Long, gerr: String? = null, gused: Int = 0) {
            val r = rs?.takeIf { it.gen == q.gen && it.geoWait } ?: return
            r.geoWait = false
            val pins = hits.map { Pin(linkedSetOf(norm(r.key)), it.lat, it.lon, it.id.ifEmpty { null }, if (it.kind == "google") "google" else "tomtom") }
            val fit = pins.count { fits(r.lat, r.lon, it, r.maps.remainM) }
            log(linkedMapOf("what" to "geocode", "ok" to (err == null), "q" to if (coordIn(q.q) != null) "coord" else q.q, "n" to hits.size, "fit" to fit, "err" to err, "gerr" to gerr, "src" to hits.firstOrNull()?.kind, "ids" to hits.count { it.id.isNotEmpty() }, "ms" to ms))
            if (err != null) return finish(r, "geocode_failed", now)
            launch(r, pins, now, if (gused > BUSY_ROUTES) BUSY_CANDS else MAX_CANDS)
        }

        private fun onCand(q: Req, rt: Route?, err: String?, ms: Long, now: Long) {
            val r = rs?.takeIf { it.gen == q.gen } ?: return
            val c = r.cands.getOrNull(q.cand)?.takeIf { !it.done } ?: return
            c.done = true; c.route = rt; r.pending--; if (rt != null) r.evaluated = true
            log(linkedMapOf("what" to "fetch", "ok" to (rt != null), "cand" to true, "len" to rt?.len?.toInt(), "src" to rt?.src, "gerr" to rt?.gerr, "rerr" to rt?.rerr, "hasId" to (q.toId != null), "err" to if (rt == null) err else null, "ms" to ms))
            if (r.pending > 0) return fetchCand(r, q.cand + 1)
            val v = decide(r.cands.map { Eval(it.pin, it.route) }, r.maps)
            r.hook?.let { return hookDone(r, it, c, v, now) }
            r.cands.forEachIndexed { i, k ->
                log(linkedMapOf("what" to "pin", "ok" to (v.pick == i), "src" to k.pin.src, "hasId" to (k.pin.id != null), "straight" to EvStations.haversineKm(r.lat, r.lon, k.pin.lat, k.pin.lon).times(1000).toInt(),
                    "route" to k.route?.len?.let { Math.round(it).toInt() }, "maps" to r.maps.remainM, "sig" to (if (v.pick == i) v.sig.joinToString(",") else null), "fp" to (k.route?.let { stepsMatch(it.gsteps, r.maps.tail) }),
                    "why" to if (k.route == null) "no_route" else if (v.pick == i) v.why else if (v.why == "ambiguous" || v.why == "incomplete") v.why else "no_fit", "cut" to if (v.pick == i) v.cut else null))
            }
            val pick = v.pick
            if (pick == null) return if (v.why == "ambiguous" || v.why == "incomplete") finish(r, v.why, now) else nextStage(r, now)
            var pin = r.cands[pick].pin; var route = r.cands[pick].route!!
            if (v.cut > 0) { route = cutRoute(route, r.maps.remainM.toDouble()); pin = pin.copy(lat = route.lat.last(), lon = route.lon.last(), id = null) }
            accept(r, pin, route, now)
        }

        /**
         * The hook pin is Maps' own destination, so the question is only which line: Google's when its length agrees, else Maps' own line
         * when its remaining length (from the car's place on it) agrees, else a TomTom line that agrees. None agrees: the hook may be the
         * wrong object, so the book / coordinates / Places matching takes over (the plan's sanity check).
         */
        private fun hookDone(r: Resolve, h: Hook, c: Cand, v: Verdict, now: Long) {
            val rt = c.route
            val agrees = v.pick != null && v.why == "ok"
            val ml = h.line?.takeIf { it.size >= 2 && lenAgrees(it.len - progress(it, r.lat, r.lon).alongM, r.maps.remainM) }
            val line = when { agrees && rt?.src != "tomtom" -> rt; ml != null -> ml; agrees -> rt; else -> null }
            log(linkedMapOf("what" to "pin", "ok" to (line != null), "src" to "hook", "route" to rt?.len?.let { Math.round(it).toInt() }, "maps" to r.maps.remainM,
                "mapsLine" to h.line?.let { Math.round(it.len).toInt() }, "pts" to h.line?.size, "walkMs" to h.ms, "nodes" to h.nodes,
                "line" to line?.src, "why" to if (line != null) "ok" else if (rt == null) "no_route" else "no_fit"))
            if (line == null) return nextStage(r, now)
            accept(r, c.pin, line, now)
        }

        private fun accept(r: Resolve, pin: Pin, route: Route, now: Long) {
            rs = null
            start(pin.lat, pin.lon, pin.src, now, pin.label, r.key.ifEmpty { null }, pin) // no text: a later navinfo text is not a "change"
            if (r.from != "hook") trip = r.key to pin // a hook-only trip has no text: nothing to learn as a name
            this.route = route; routeId++; routeAt = now; rescan = true; fetches = 1; lastFetchAt = now; tollFlip = r.tolls != baseNoTolls()
            setStatus(Status.Found(r.key.ifEmpty { "ปลายทางของ Maps" }, when (pin.src) { "google", "hook" -> "google"; "tomtom" -> "tomtom"; else -> "saved" }), now)
        }

        private fun reset(keepParking: Boolean = false) {
            if (!keepParking) { target = null; lastParkingM = null }
            impact = null; previewLogged.clear()
            gen++; dest = null; route = null; rescan = false; seg = 0; started = false; goneAt = 0; offAt = 0; mismatchAt = 0; lenHidden = false
            lenRefetches = 0; tollFlip = false; want = null; inFlight = false; lastFetchAt = 0; fails = 0; fetches = 0; lastMaps = null; reroutedAt = 0
            draw(null)
        }

        private fun clear(why: String) { if (why == "nav_end" || why == "never_started") parkLeg = null; app?.let { runCatching { EnergyForecast.end(it, why) } }; reset(keepParking = why == "arrived"); log(linkedMapOf("what" to "end", "why" to why)) }

        private fun draw(pts: List<DoubleArray>?, jams: List<Pair<Int, List<DoubleArray>>> = emptyList()) {
            shown = pts != null
            val next = if (pts == null) "[]" else toJs(pts)
            val nextJams = jamsToJs(jams)
            if (pts == null) { pushedAlong = Double.NaN; setGuide(null); setLimit(null); setJunction(null); setPreview(null); setJam(null, "hidden") }
            if (next != js || nextJams != jamsJs) { js = next; jamsJs = nextJams; version++ }
        }

        fun onFix(lat: Double, lon: Double, speedKmh: Double, bearing: Double, snap: NavState.Snap, now: Long, google: Google? = null, nav: NavInfo? = null, hook: Hook? = null) {
            learn(lat, lon, snap, now)
            arrival(snap, now)
            status?.let { if (it is Status.Found && now - statusAt >= FOUND_MS || it is Status.NotFound && now - statusAt >= NOT_FOUND_MS) setStatus(null, now) }
            val navText = nav?.dest?.trim()?.takeIf { it.length >= 2 }
            // The route line ends at 60 m. Keep parking through the final approach on the same guidance.
            if (dest == null && target != null && (!snap.active || snap.key != parkingKey ||
                    navText != null && target?.label?.let { !keysAgree(navText, it) } == true)) target = null
            // plan 060: the course only while moving (parked = held / stale), so the route starts the way the car drives
            val hdg = if (speedKmh > OFF_KMH && bearing.isFinite()) Math.round(bearing).toInt().mod(360) else null
            lastSecs = TurnText.parseSub(snap.sub)?.first ?: lastSecs
            clock = now
            val hk = hook?.takeIf { it !== usedHook && snap.active && TurnText.parseSub(snap.sub) != null }
            // plan 116 C3: Maps' own destination arrived after this trip was matched by text: it wins unless it is the same place. A saved pin is
            // never "the same place": it is where the car stopped last time, and 150 m from Maps' pin drew another last road (car 2026-12-13). A destination
            // the app itself gave Maps (⌂, voice, phone: no pin) is never moved by it (a hook can be from an abandoned preview).
            if (hk != null && mapsTried && (dest == null || dest?.pin != null)) {
                val u = usedHook // the point already looked at (its check may still be running)
                if (dest?.let { d -> d.pin?.src != "book" && dist(d.lat, d.lon, hk.lat, hk.lon) <= SAME_PLACE_M } == true || u != null && dist(u.lat, u.lon, hk.lat, hk.lon) <= SAME_PLACE_M) usedHook = hk // a new line to the same place
                else { log(linkedMapOf("what" to "dest_changed", "why" to "hook", "from" to dest?.why)); if (dest != null) clear("dest_changed") else target = null; dropGuesses(); mapsTried = false }
            } else if (hk != null && dest != null && dest?.pin == null) usedHook = hk
            if (!snap.active) { mapsTried = false; noNameLogged = false; navKey = null; usedHook = null; dropGuesses(); setStatus(null, now) }
            else if (dest != null) mapsTried = true
            else if (!mapsTried && rs == null) {
                // a trip started inside Maps: the key is navinfo's text, else the directions screen / voice reading, else (our Maps build) no text
                // but Maps' own destination. Nothing is spent before this.
                val key = navText?.let { it to "navinfo" } ?: fresh(now)?.let { it.key to it.from } ?: hk?.let { "" to "hook" }
                if (key == null) {
                    if (!noNameLogged) { noNameLogged = true; setStatus(Status.NotFound("no_name"), now); log(linkedMapOf("what" to "end", "why" to "no_name")) }
                } else if (TurnText.parseSub(snap.sub) != null) { mapsTried = true; resolveStart(key.first, key.second, lat, lon, hdg, snap, nav, now, hk) }
            }
            if (dest == null && !snap.active) parkLeg = null
            // the destination as known now (our pin, else navinfo's text, which can be null between frames): a reroute is reported only when it did not change
            reroute.onFix(snap, dest ?: navText, speedKmh, now)?.let { onImpact(it, lat, lon, navText, now) }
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
            if (target == null) {
                // The same place as the chosen lot (Maps' own point, a resend, a new key after Maps renamed it) is the same leg; any other place ends it.
                if (parkLeg?.let { dist(d.lat, d.lon, it.lat, it.lon) <= SAME_PLACE_M } != true) { parkLeg = null; target = parkingTarget(d) }
            }
            parkingKey = snap.key
            if (dist(lat, lon, d.lat, d.lon) < ARRIVED_M) return clear("arrived")
            val maps = TurnText.parseSub(snap.sub)?.second
            val rerouting = snap.rerouting
            val rerouted = rerouting || snap.reroutedAt > maxOf(reroutedAt, d.setAt)
            if (rerouted) reroutedAt = maxOf(reroutedAt, snap.reroutedAt, if (rerouting) now else 0)
            // F7: navinfo is the navigation that really runs: a text that differs from the previous navinfo text, or from the key this trip resolved, is a new destination.
            // Without navinfo: a new valid reading that is not the trip's key or one of its pin's names (screen readings are not trusted past the first match).
            val navChanged = navText != null && (navKey != null && !keysAgree(navText, navKey!!) || navKey == null && d.key != null && !keysAgree(navText, d.key))
            val screenChanged = navText == null && d.key != null && fresh(now)?.takeIf { it.at > d.setAt }?.let { r -> !keysAgree(r.key, d.key) && norm(r.key) !in (d.pin?.names ?: emptySet()) } == true
            if (navText != null) navKey = navText
            val lastMapsBefore = lastMaps
            val jumped = now - reroutedAt > REROUTE_QUIET_MS && destJumped(lastMapsBefore, maps)
            if (maps != null) lastMaps = maps
            // car log 2026-12-15 18:21: Maps took the expressway, 20 -> 31 km, and its destination hook brought a new line to the SAME place 0.8 s earlier.
            // That is a reroute: keep the destination and draw Maps' new line. No usable hook line = the old rule below.
            if (jumped && !navChanged && !screenChanged) hookLine(lat, lon, maps)?.let { ln ->
                adoptHook(ln, maps, lastMapsBefore, now)
                want = null
                return
            }
            if (navChanged || screenChanged || jumped) {
                log(linkedMapOf("what" to "dest_changed", "why" to if (navChanged) "navinfo" else if (screenChanged) "screen" else "jump", "from" to d.why, "maps" to maps, "prev" to lastMapsBefore))
                clear("dest_changed")
                mapsTried = false; dropGuesses()
                if (jumped && !navChanged && !screenChanged) usedHook = null // the live hook was consumed this frame; let the next frame resolve from it (car log 2026-12-15: it never did)
                return
            }
            if (rerouted) want = "reroute"
            val r = route
            if (r == null) { setJunction(null); if (!rerouting) tryFetch(d, lat, lon, hdg, maps, want ?: "start", now); return }

            val moving = speedKmh > OFF_KMH
            val p = progress(r, lat, lon, if (rescan) 0 else seg, if (rescan) Int.MAX_VALUE else SEARCH_SEGS, bearing.takeIf { moving })
            rescan = false; seg = p.seg
            offAt = offSince(offAt, p.offM, headingDiff(bearing, p.bearing), speedKmh, now)
            if (offAt != 0L && now - offAt >= OFF_MS && want == null) { want = "off"; log(linkedMapOf("what" to "off", "d" to p.offM.toInt(), "s" to (now - offAt) / 1000)) }

            val remain = r.len - p.alongM
            val ok = lengthOk(remain, maps)
            // car log 2026-12-22 18:44: Maps found a shorter way (18 -> 15 km, no jump) and its new line was already here, but the old line was hidden
            // for 32 s. Draw Maps' line at once and ask Google for the same way (jams, limits), the other toll way first as below.
            // The same when the length fits but the roads are not Maps' (photo 18:55).
            val unseen = roadsOf?.let { it.first === r && it.second === usedHook } != true
            if (!ok || unseen) hookLine(lat, lon, maps)?.also { roadsOf = r to usedHook }?.takeIf { it !== r && (!ok || !sameRoads(r, it, lat, lon)) }?.let { ln ->
                adoptHook(ln, maps, lastMapsBefore, now)
                if (want == null) wantLen()
                return
            }
            lenHidden = !ok
            if (ok) mismatchAt = 0L else {
                if (mismatchAt == 0L) mismatchAt = now
                if (now - mismatchAt >= LEN_MS && lenRefetches < MAX_LEN_REFETCH && want == null) wantLen()
            }
            if (!ok && shown) log(linkedMapOf("what" to "hide", "why" to "len", "route" to remain.toInt(), "maps" to maps))
            if (!ok) draw(null)
            else {
                val turnM = TurnText.distanceMeters(snap.title)
                setGuide(guide(r, p.alongM, turnM, guideAt)); setLimit(limitAt(r, p.alongM))
                app?.let { Incidents.tick(it, r, p.alongM, System.currentTimeMillis()) } // plan 109
                app?.let { runCatching { EnergyForecast.tick(it, r, p.alongM) } } // shadow mode: logs only, never breaks the line
                // plan 107: never while a refetch is pending (reroute / off route / length mismatch = the line is suspect) or Maps is rerouting
                val suspect = want != null || rerouting // a refetch is pending or Maps is rerouting: the line may not be the route
                setPreview(if (suspect || offAt != 0L) null else nextLower(r, p.alongM))
                val stale = now - routeAt > JAM_MAX_AGE_MS
                setJam(if (suspect || stale) null else jamLeft(r, p.alongM), if (stale) "stale" else if (suspect) "reroute" else "end", p.alongM)
                setJunction(if (suspect) null else junction(r, routeId, snap.key, p.alongM, turnM, google, if (moving) headingDiff(bearing, p.bearing) else null, snap.text, junctionKey))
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
            fetch(Req(lat, lon, d.lat, d.lon, maps, why, gen, hdg, baseNoTolls() xor tollFlip, d.pin?.id, lastSecs?.let { (it + 30) / 60 }))
        }

        /** Fetch result, on the main thread. [r] null = failed with [err]. */
        fun onResult(q: Req, r: Route?, err: String?, ms: Long) {
            if (q.cand >= 0) return onCand(q, r, err, ms, clock)
            if (q.gen != gen) return
            inFlight = false
            if (r == null) { fails++; log(linkedMapOf("what" to "fetch", "ok" to false, "err" to err, "why" to q.why, "ms" to ms)); return }
            // a pin found by matching is checked again on every new line (plan 035): a route that no longer agrees with Maps within the
            // near-miss tolerance max(400 m, 5 %) means it was the wrong place, so no line rather than a wrong one. The hook pin is Maps' own,
            // and so is a pin at the place Maps' hook gave: there it is Google's road that differs (car log 2026-12-25 11:05: 166 km against 140).
            val pin = dest?.pin
            val confirmed = dest?.let { d -> usedHook?.let { dist(d.lat, d.lon, it.lat, it.lon) <= SAME_PLACE_M } } == true
            if (pin != null && pin.src != "hook" && !confirmed && r.src != "tomtom" && q.len != null && abs(r.len - q.len) > max(400.0, 0.05 * q.len)) { // a TomTom length is no evidence (one Google timeout)
                log(linkedMapOf("what" to "pin", "ok" to false, "src" to pin.src, "hasId" to (pin.id != null), "route" to r.len.toInt(), "maps" to q.len, "why" to "recheck"))
                trip = null; setStatus(Status.NotFound("recheck"), clock)
                return clear("recheck")
            }
            // car log 2026-12-15 18:18:09: Google 21.3 km against Maps' 32 km replaced Maps' own 31.6 km line and the line was hidden.
            // A hook pin is Maps' own place: when this answer disagrees with Maps and the newest hook line agrees, keep the hook line.
            // The same when it takes other roads than Maps.
            val keep = q.len?.let { len -> hookLine(q.fromLat, q.fromLon, len)?.takeIf { !lengthOk(r.len, len) || !sameRoads(r, it, q.fromLat, q.fromLon) } }
            fails = 0; if (keep == null) routeAt = clock; route = keep ?: r; routeId++; setJunction(null)
            rescan = true; want = null; offAt = 0; mismatchAt = 0; pushedAlong = Double.NaN
            if (keep != null && lenRefetches < MAX_LEN_REFETCH) wantLen()
            log(linkedMapOf("what" to "fetch", "ok" to true, "pts" to r.size, "len" to r.len.toInt(), "maps" to q.len, "ms" to ms, "why" to q.why, "hdg" to q.hdg, "noTolls" to q.noTolls, "traffic" to r.jams.size, "delay" to r.jams.sumOf { it.delayS },
                "src" to r.src, "gerr" to r.gerr, "rerr" to r.rerr, "hasId" to (q.toId != null), "kept" to (keep != null)))
        }
    }


    // ---- Android side ----

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var app: Context? = null
    private val core = Core(::startFetch, { app?.let(EvStations::hasNetwork) ?: true }, ::log,
        { app?.let(Prefs::places) ?: emptyList() }, { p -> app?.let { Prefs.setPlaces(it, mergePin(Prefs.places(it), p)) } }, ::startGeocode, { noTolls })

    val version get() = core.version
    fun updateParking(session: Parking.Session, snap: NavState.Snap) = core.updateParking(session, snap)
    val js get() = core.js
    val jamsJs get() = core.jamsJs
    val thenKind get() = core.thenKind
    val lanesJs get() = core.lanesJs
    val junctionJs get() = core.junctionJs
    val junctionKey get() = core.junctionKey
    val tag get() = core.tag
    val src get() = core.src
    val limitKmh get() = core.limitKmh
    val limitNext get() = core.limitNext
    val glance get() = core.glance
    val glanceMs get() = core.glanceMs
    /** The destination OJApp knows for the running navigation, or null (also for a charging stop: no home leg from there). */
    val destPoint get() = core.destPoint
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
    /** SystemClock.elapsedRealtime of [lastFix]; it is never cleared when the gauge map stops. */
    @Volatile var lastFixAt = 0L
        private set

    /** From MapSpikeService.onFix; bounded arithmetic only, never throws into it. */
    fun onFix(c: Context, lat: Double, lon: Double, speedKmh: Double, bearing: Double, snap: NavState.Snap) =
        guard {
            app = c.applicationContext; lastFix = doubleArrayOf(lat, lon); lastFixAt = android.os.SystemClock.elapsedRealtime()
            try { core.onFix(lat, lon, speedKmh, bearing, snap, System.currentTimeMillis(), NavState.google(snap), NavState.info(), NavState.hook()) }
            catch (t: Throwable) { core.setJunction(null); throw t } // plan 107: a failed fix never leaves the last junction picture up
        }

    /** Main thread; returns the fix unchanged on any error. */
    fun drawPos(lat: Double, lon: Double): DoubleArray = try { core.drawPos(lat, lon) } catch (_: Throwable) { doubleArrayOf(lat, lon) }

    /** From LauncherTapService (main thread): Maps' directions screen as one snapshot. */
    fun onDirections(c: Context, d: LauncherTap.Directions) = guard { app = c.applicationContext; core.onDirections(d, System.currentTimeMillis()) }

    /** From VoiceTools (main thread): a destination name with no screen. */
    fun onName(c: Context, name: String) = guard { app = c.applicationContext; core.onName(name, System.currentTimeMillis()) }

    /** From MapSpikeService.onDestroy (main thread). */
    fun onMapStop() = guard { noTolls = false; core.onMapStop(System.currentTimeMillis()) }

    private fun guard(f: () -> Unit) { try { f() } catch (t: Throwable) { try { log(linkedMapOf("what" to "error", "err" to t.toString())) } catch (_: Throwable) {} } }

    /** Blocking GET on the Worker: (body, null) or (null, error). */
    internal fun workerGet(path: String, query: String, connectMs: Int = 10_000, readMs: Int = 15_000): Pair<String?, String?> {
        val base = EvStations.evEndpoint(BuildConfig.UPLOAD_URL, path)
        val token = BuildConfig.UPLOAD_TOKEN
        if (base == null || token.isBlank()) return null to "not_configured"
        return try {
            val conn = URL("$base?$query").openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = connectMs; conn.readTimeout = readMs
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
            var (body, err) = workerGet("/route", "from=${f5(q.fromLat)},${f5(q.fromLon)}&to=${f5(q.toLat)},${f5(q.toLon)}" + (q.len?.let { "&len=$it" } ?: "") + (q.min?.let { "&min=$it" } ?: "") + (q.toId?.let { "&to_id=${java.net.URLEncoder.encode(it, "UTF-8")}" } ?: "") + (q.hdg?.let { "&hdg=$it" } ?: "") + (if (q.noTolls) "&avoid=toll" else ""))
            val r = try { body?.let(::parse) } catch (t: Throwable) { err = t.javaClass.simpleName; null }
            main.post { guard { core.onResult(q, r, err ?: "no points", System.currentTimeMillis() - t0) } }
        }.start()
    }

    private fun startGeocode(q: GeoReq) {
        val t0 = System.currentTimeMillis()
        Thread {
            val (body, err) = workerGet("/geocode", "q=${java.net.URLEncoder.encode(q.q, "UTF-8")}&near=${f5(q.lat)},${f5(q.lon)}&km=${q.remain}")
            val hits = body?.let(::parseGeoHits) ?: emptyList()
            val (gerr, gused) = body?.let(::parseGeoMeta) ?: (null to 0)
            main.post { guard { val now = System.currentTimeMillis(); core.onGeocode(q, hits, err, now - t0, now, gerr, gused) } }
        }.start()
    }

    private fun log(fields: Map<String, Any?>) {
        val c = app ?: return
        ProbeLog.post(c, "route", fields)
        if (fields["what"] == "end" && fields["why"] == "arrived") lastFix?.let { TripResume.onArrived(c, it) }
    }
}
