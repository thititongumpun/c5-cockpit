package app.ojapp

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Base64
import java.io.File

/**
 * Plan 069/070: our own Maps build (`MAPS_GUIDE=1`) broadcasts its navinfo protobuf (steps, maneuver,
 * structured lanes) as `app.ojapp.MAPS_GUIDE` extra `navinfo`. First car step: log only, so the field
 * mapping in plans/069-maps-guide-hook-findings.md can be checked against real data before drawing it.
 * Anyone can send this broadcast (no sender check on API 30): the bytes are size-capped and only logged.
 */
class MapsGuide : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.hasExtra("dest_lat")) onHook(c, i) // plan 116 C2/C3: GuideDest's broadcast, no navinfo in it
        i.getByteArrayExtra("navstate")?.let { return onNavState(c, it) } // plan 117: Maps Automotive's cluster navigation state
        val b = i.getByteArrayExtra("navinfo") ?: return
        if (b.size > MAX_BYTES) return log(c, linkedMapOf("what" to "too_big", "len" to b.size))
        save(c, b)
        val st = runCatching { steps(b) }.getOrDefault(emptyList())
        val then = thenText(st)
        val lanes = lanesJs(st)
        NavState.setThen(LauncherTap.thenKind(then)) // #107: Google's next step on the cluster pill, also with Maps covered
        NavState.setLanes(lanes)
        NavState.setGoogle(google(st)) // plan 107: the junction picture needs the current maneuver, not only its lanes
        NavState.setInfo(runCatching { destText(b) }.getOrNull(), st.mapNotNull { it.m }.takeLast(2).takeIf { it.size == 2 }) // plan 116: the destination text of the navigation that runs + its last step lengths
        val now = SystemClock.elapsedRealtime()
        if (b.contentEquals(last) || now - lastAt < MIN_GAP_MS) return
        last = b; lastAt = now
        log(c, linkedMapOf("what" to "navinfo", "len" to b.size, "then" to then, "lanes" to lanes, "dump" to dump(b),
            "b64" to Base64.encodeToString(b, Base64.NO_WRAP).take(B64_MAX)))
    }

    private fun log(c: Context, f: Map<String, Any?>) = ProbeLog.post(c, "guide", f)

    private fun onNavState(c: Context, b: ByteArray) {
        if (b.size > MAX_BYTES) return log(c, linkedMapOf("what" to "too_big", "len" to b.size))
        val st = runCatching { navSteps(b) }.getOrDefault(emptyList())
        val then = navThen(st)
        val lanes = lanesJs(st.take(1))
        NavState.setThen(then)
        NavState.setLanes(lanes)
        NavState.setGoogle(navGoogle(st))
        // the distances count down every second: a row only when the steps, the lanes or the next-step chip change
        val key = "${st.map { it.man }}|$lanes|$then"
        if (key == lastNav) return
        lastNav = key
        log(c, linkedMapOf("what" to "navstate", "len" to b.size, "then" to then, "lanes" to lanes, "dump" to dump(b),
            "b64" to Base64.encodeToString(b, Base64.NO_WRAP).take(B64_MAX)))
    }

    private fun onHook(c: Context, i: Intent) {
        val h = hookOf(i.getDoubleExtra("dest_lat", Double.NaN), i.getDoubleExtra("dest_lon", Double.NaN), i.getIntArrayExtra("line"), i.getLongExtra("walk_ms", -1), i.getIntExtra("walk_nodes", -1))
        if (h != null) NavState.setHook(h)
        // no coordinates and no name in the log: whether it was usable, Maps' line size, the walk's cost on the car
        log(c, linkedMapOf("what" to "dest", "hook" to if (h != null) "ok" else "bad", "named" to !i.getStringExtra("dest_name").isNullOrBlank(),
            "line" to h?.line?.size, "len" to h?.line?.len?.toInt(), "ms" to i.getLongExtra("walk_ms", -1), "nodes" to i.getIntExtra("walk_nodes", -1)))
    }

    /** Plan 082: the whole message (the `b64` row is cut at 6000 chars) as probe/img/navinfo-<ms>.bin, uploaded with the logs; tools/navinfo-scan.py reads it. */
    private fun save(c: Context, b: ByteArray) {
        if (Edition.PUBLIC) return // public: NavState is still fed, no probe/ file
        val dest = runCatching { destText(b) }.getOrNull()
        val now = SystemClock.elapsedRealtime()
        if (!shouldSave(dest != lastDest, lastSaveAt, now, saved)) return
        val name = "navinfo-${System.currentTimeMillis()}.bin"
        val ok = runCatching { File(File(c.getExternalFilesDir(null), "probe/img").apply { mkdirs() }, name).writeBytes(b) }.isSuccess
        if (!ok) return log(c, linkedMapOf("what" to "save_failed", "len" to b.size))
        lastDest = dest; lastSaveAt = now; saved++
        log(c, linkedMapOf("what" to "saved", "file" to name, "len" to b.size))
    }

    companion object {
        private var lastNav: String? = null
        const val MAX_BYTES = 32 * 1024
        const val MAX_LINE_PTS = 2000

        /** GuideDest's extras -> a hook: the point must be a finite point in Thailand; Maps' line ([line] = pairs of 2^30 Mercator lon, lat)
         *  is kept only when every point decodes inside Thailand and it is not oversized (anyone can send this broadcast). */
        fun hookOf(lat: Double, lon: Double, line: IntArray?, ms: Long, nodes: Int): RouteLine.Hook? {
            if (!th(lat, lon)) return null
            val route = line?.takeIf { it.size >= 4 && it.size % 2 == 0 && it.size / 2 <= MAX_LINE_PTS }?.let { a ->
                val n = a.size / 2
                val la = DoubleArray(n) { mLat(a[2 * it + 1]) }; val lo = DoubleArray(n) { mLon(a[2 * it]) }
                RouteLine.Route(la, lo, src = "maps").takeIf { (0 until n).all { k -> th(la[k], lo[k]) } }
            }
            return RouteLine.Hook(lat, lon, route, ms, nodes)
        }
        private fun th(la: Double, lo: Double) = la in 5.0..21.0 && lo in 97.0..106.0
        private fun mLon(a: Int) = (a / 1073741824.0 + 0.5) * 360 - 180
        private fun mLat(b: Int) = Math.toDegrees(2 * Math.atan(Math.exp(b / 1073741824.0 * 2 * Math.PI)) - Math.PI / 2)
        const val MIN_GAP_MS = 2000L
        const val B64_MAX = 6000
        const val SAVE_GAP_MS = 120_000L
        const val SAVE_MAX = 8
        @Volatile private var last: ByteArray? = null
        @Volatile private var lastAt = 0L
        private var lastDest: String? = null
        private var lastSaveAt = 0L
        private var saved = 0

        /** Save on a new destination, else at most every [SAVE_GAP_MS]; never more than [SAVE_MAX] files per process run. */
        fun shouldSave(destChanged: Boolean, lastAtMs: Long, nowMs: Long, count: Int) =
            count < SAVE_MAX && (destChanged || nowMs - lastAtMs >= SAVE_GAP_MS)

        /** navinfo 3 → 2 → 1 → 1: the destination text (car dump 2026-11-30). */
        fun destText(b: ByteArray): String? {
            val route = fields(b).firstOrNull { it.first == 3 }?.second as? ByteArray ?: return null
            val list = fields(route).firstOrNull { it.first == 2 }?.second as? ByteArray ?: return null
            val d = fields(list).firstOrNull { it.first == 1 }?.second as? ByteArray ?: return null
            return (fields(d).firstOrNull { it.first == 1 }?.second as? ByteArray)?.toString(Charsets.UTF_8)
        }

        const val NEAR_M = 500L

        /** One navinfo step (car dump 2026-11-30): 3.1 = metres from the previous maneuver (none on the start step), 10 = Maps' "แล้ว …" text. */
        data class Step(val m: Long?, val then: String?, val lanes: List<Pair<String, Boolean>> = emptyList(), val man: Long? = null, val road: String? = null)

        /** Maps' maneuver numbers, the same in the phone navinfo and the Automotive cluster state. Table read from Maps Automotive 26.10's own
         *  name switch (class `hha`, number = its key - 2) and it agrees with every car reading (5 เบี่ยงซ้ายเล็กน้อย, 6 เบี่ยงขวาเล็กน้อย, 7 เลี้ยวซ้าย,
         *  8 เลี้ยวขวา, 13 เบี่ยงซ้ายเข้าทางลาด, 33 a roundabout, 47 ขับตรงไป, 52 the destination on the left, 54 a merge):
         *  3/4 keep, 5/6 slight, 7/8 normal, 9/10 sharp, 11/12 U-turn, 13-18 on-ramp (slight, normal, sharp), 19/20 on-ramp U-turn, 21-24 off-ramp
         *  (slight, normal), 25/26 fork, 29-46 and 55/56 roundabouts, 47 straight. No arrow for 1 depart, 2 name change, 27/28/54 merge, 48/49 ferry,
         *  50-53 destination. */
        fun kind(code: Long?): String? = when (code) {
            3L, 5L, 13L, 21L, 25L -> "sleft"; 4L, 6L, 14L, 22L, 26L -> "sright"
            7L, 9L, 15L, 17L, 23L -> "left"; 8L, 10L, 16L, 18L, 24L -> "right"
            11L, 12L, 19L, 20L -> "uturn"; in 29L..46L, 55L, 56L -> "round"; 47L -> "straight"
            else -> null
        }

        /** Plan 107: the current maneuver as a map.html arrow kind for the junction picture; a U-turn or a roundabout has no picture. */
        fun maneuverKind(code: Long?): String? = kind(code)?.takeIf { it != "uturn" && it != "round" }

        /** The outgoing road of a step: the text part tagged {2:1, 3:1} inside its field 1 (car dump 2026-12-04: `1:{1:{1:{1:{1:"ถนน ตัวอย่าง" 2:1 3:1}}}}`). */
        fun roadName(b: ByteArray, depth: Int = 0): String? {
            if (depth > 8) return null
            val f = runCatching { fields(b) }.getOrNull() ?: return null
            val s = f.firstOrNull { it.first == 1 }?.second as? ByteArray
            if (s != null && f.any { it.first == 2 && it.second == 1L } && f.any { it.first == 3 && it.second == 1L }) return s.toString(Charsets.UTF_8).takeIf { it.isNotBlank() }
            return f.mapNotNull { it.second as? ByteArray }.firstNotNullOfOrNull { roadName(it, depth + 1) }
        }

        /** What the junction picture needs of Maps' current step (same "first step with a distance" shortcut as [thenText]); null when its maneuver is unproven. */
        fun google(steps: List<Step>): RouteLine.Google? {
            val i = steps.indexOfFirst { it.m != null }.takeIf { it >= 0 } ?: return null
            val c = steps[i]
            val kind = maneuverKind(c.man) ?: return null
            val next = steps.getOrNull(i + 1)
            return RouteLine.Google(kind, c.m, c.road, LauncherTap.thenKind(thenText(steps)), next?.m, lanesJs(steps), "${c.man}:${c.road}") // no metres in the id: the current step's count down (car log 2026-12-12: a new key every second rebuilt the picture 496 times in 12 junctions)
        }

        /** Lane shape ids = how far the lane turns, not which way (car 2026-11-30: shape 5 on a "เลี้ยวซ้าย" lane 0 in the morning,
         *  on a "เลี้ยวขวา" last lane in the evening; 3 on the last lane of "เบี่ยงขวาเล็กน้อย"). */
        private val SHAPES = mapOf(3L to "SLIGHT", 4L to "SLIGHT", 5L to "", 6L to "", 7L to "SHARP", 8L to "SHARP", 9L to "U_TURN", 10L to "U_TURN")

        /** Side of a turning lane: lanes left of the middle turn left, right of it turn right; the middle lane takes the
         *  maneuver's side (step 2.1: 3/5/7 = keep / slight / turn left, 6/8 = slight / turn right; odd = left). */
        fun laneDir(shape: Long?, i: Int, n: Int, maneuver: Long?): String {
            val kind = SHAPES[shape] ?: return "STRAIGHT"
            val left = when {
                2 * i + 1 < n -> true
                2 * i + 1 > n -> false
                else -> maneuver != null && maneuver in 3..10 && maneuver % 2 == 1L
            }
            val side = if (left) "LEFT" else "RIGHT"
            return if (kind.isEmpty()) side else "${kind}_$side"
        }

        /** Step field 7 = lanes left to right; each lane 1 = repeated direction {1: shape, 3: 1 = use this lane}. Lane shown as its used direction, else its first. */
        private fun lanes(f7: ByteArray, maneuver: Long?): List<Pair<String, Boolean>> {
            val raw = fields(f7).mapNotNull { (n, lane) ->
                if (n != 1 || lane !is ByteArray) return@mapNotNull null
                val dirs = fields(lane).filter { it.first == 1 }.mapNotNull { (_, d) -> (d as? ByteArray)?.let(::fields) }
                val use = dirs.firstOrNull { d -> d.any { it.first == 3 && it.second == 1L } }
                ((use ?: dirs.firstOrNull())?.firstOrNull { it.first == 1 }?.second as? Long) to (use != null)
            }
            return raw.mapIndexed { i, (shape, use) -> laneDir(shape, i, raw.size, maneuver) to use }
        }

        /** The current step's lane row as map.html setLanes JSON; null when it has no lanes or none to use. */
        fun lanesJs(steps: List<Step>): String? {
            val l = steps.firstOrNull { it.m != null }?.lanes?.takeIf { r -> r.any { it.second } } ?: return null
            return "{\"d\":[${l.joinToString(",") { "\"${it.first}\"" }}],\"f\":[${l.indices.filter { l[it].second }.joinToString(",")}]}"
        }

        /** navinfo 3 → 2 → repeated 2 = the route's steps in order. */
        fun steps(b: ByteArray): List<Step> {
            val route = fields(b).firstOrNull { it.first == 3 }?.second as? ByteArray ?: return emptyList()
            val list = fields(route).firstOrNull { it.first == 2 }?.second as? ByteArray ?: return emptyList()
            return fields(list).filter { it.first == 2 }.mapNotNull { (_, v) ->
                val f = fields(v as? ByteArray ?: return@mapNotNull null)
                val dist = f.firstOrNull { it.first == 3 }?.second as? ByteArray
                val man = (f.firstOrNull { it.first == 2 }?.second as? ByteArray)?.let { m -> fields(m).firstOrNull { it.first == 1 }?.second as? Long }
                Step(dist?.let { d -> fields(d).firstOrNull { it.first == 1 }?.second as? Long },
                    (f.firstOrNull { it.first == 10 }?.second as? ByteArray)?.toString(Charsets.UTF_8),
                    (f.firstOrNull { it.first == 7 }?.second as? ByteArray)?.let { l -> lanes(l, man) }.orEmpty(),
                    man, (f.firstOrNull { it.first == 1 }?.second as? ByteArray)?.let { roadName(it) })
            }
        }

        /** Plan 117, Maps Automotive's cluster navigation state (car capture 2026-12-13 14:40-14:55, the shape of the public
         *  NavigationStateProto): 1 = repeated step {1: {1: metres from the car} · 2: {1: maneuver type, 2: roundabout exit} ·
         *  3: repeated lane {1: repeated direction {1: shape, 2: use this lane}} · 5: {2: cue text}}. The car sent the current
         *  step and the next one. [Step.then] carries the step's own kind here (there is no "แล้ว" text). */
        fun navSteps(b: ByteArray): List<Step> = fields(b).filter { it.first == 1 }.mapNotNull { (_, v) ->
            val f = fields(v as? ByteArray ?: return@mapNotNull null)
            fun msg(n: Int) = (f.firstOrNull { it.first == n }?.second as? ByteArray)?.let(::fields)
            val man = msg(2)
            val type = man?.firstOrNull { it.first == 1 }?.second as? Long
            val lanes = f.filter { it.first == 3 }.mapNotNull { (_, lane) ->
                val dirs = fields(lane as? ByteArray ?: return@mapNotNull null).filter { it.first == 1 }.mapNotNull { (_, d) -> (d as? ByteArray)?.let(::fields) }
                val use = dirs.firstOrNull { d -> d.any { it.first == 2 && it.second == 1L } }
                (NAV_SHAPES[(use ?: dirs.firstOrNull())?.firstOrNull { it.first == 1 }?.second as? Long] ?: "STRAIGHT") to (use != null)
            }
            Step(msg(1)?.firstOrNull { it.first == 1 }?.second as? Long, navKind(type, man?.any { it.first == 2 } == true), lanes, type,
                (msg(5)?.firstOrNull { it.first == 2 }?.second as? ByteArray)?.toString(Charsets.UTF_8))
        }

        /** Lane shapes: 1 / 2 / 3 seen on the car (straight, slight left on a left ramp, slight right before a right turn); 4-9 from the public enum, unproven. */
        private val NAV_SHAPES = mapOf(1L to "STRAIGHT", 2L to "SLIGHT_LEFT", 3L to "SLIGHT_RIGHT", 4L to "LEFT", 5L to "RIGHT",
            6L to "SHARP_LEFT", 7L to "SHARP_RIGHT", 8L to "U_TURN_LEFT", 9L to "U_TURN_RIGHT")

        /** The cluster state's maneuver as an arrow kind ([kind]); a roundabout also shows by its exit number. */
        fun navKind(type: Long?, exit: Boolean = false): String? = if (exit) "round" else kind(type)

        /** Metres from the current maneuver to the next one (both distances are from the car). */
        private fun navGap(st: List<Step>): Long? {
            val a = st.getOrNull(0)?.m ?: return null
            val b = st.getOrNull(1)?.m ?: return null
            return (b - a).takeIf { it >= 0 }
        }

        /** The next step's kind when it follows the current one within [NEAR_M], like [thenText]. */
        fun navThen(st: List<Step>): String? = st.getOrNull(1)?.then?.takeIf { (navGap(st) ?: return null) <= NEAR_M }

        /** [google] for the cluster navigation state; a roundabout has no junction picture. */
        fun navGoogle(st: List<Step>): RouteLine.Google? {
            val c = st.firstOrNull() ?: return null
            val kind = c.then?.takeIf { it != "round" } ?: return null
            return RouteLine.Google(kind, c.m, c.road, navThen(st), navGap(st), lanesJs(st.take(1)), "${c.man}:${c.road}")
        }

        /** The step after the current one when it comes within [NEAR_M] (Maps' own chip shows only close pairs).
         *  shortcut: current = first step with a distance, assumes Maps drops passed steps; check with a drive log (`then` in `guide` rows). */
        fun thenText(steps: List<Step>): String? {
            val cur = steps.indexOfFirst { it.m != null }.takeIf { it >= 0 } ?: return null
            val next = steps.getOrNull(cur + 1) ?: return null
            return next.then.takeIf { next.m != null && next.m <= NEAR_M }
        }

        /** Top-level fields of one message: varint as Long, length-delimited as ByteArray; fixed 32/64 skipped as null. */
        private fun fields(b: ByteArray): List<Pair<Int, Any?>> {
            val out = ArrayList<Pair<Int, Any?>>(); var p = 0
            fun varint(): Long { var r = 0L; var s = 0; while (p < b.size) { val x = b[p++].toInt(); r = r or ((x and 0x7f).toLong() shl s); if (x >= 0) return r; s += 7 }; throw IllegalArgumentException() }
            while (p < b.size) {
                val key = varint(); val f = (key ushr 3).toInt()
                out += f to when ((key and 7).toInt()) {
                    0 -> varint()
                    1 -> { p += 8; null }
                    5 -> { p += 4; null }
                    2 -> { val n = varint().toInt(); require(n >= 0 && p + n <= b.size); b.copyOfRange(p, p + n).also { p += n } }
                    else -> throw IllegalArgumentException()
                }
            }
            return out
        }

        /** Generic protobuf walk: `field:value` with nested messages in {}; strings quoted. Unknown schema on purpose. */
        fun dump(b: ByteArray, from: Int = 0, to: Int = b.size, depth: Int = 0): String {
            val sb = StringBuilder()
            var p = from
            fun varint(): Long { var r = 0L; var s = 0; while (p < to) { val x = b[p++].toInt(); r = r or ((x and 0x7f).toLong() shl s); if (x >= 0) return r; s += 7; if (s > 63) break }; throw IllegalArgumentException() }
            try {
                while (p < to) {
                    val key = varint(); val f = (key ushr 3).toInt()
                    if (sb.isNotEmpty()) sb.append(' ')
                    when ((key and 7).toInt()) {
                        0 -> sb.append(f).append(':').append(varint())
                        1 -> { if (p + 8 > to) throw IllegalArgumentException(); sb.append(f).append(":x64"); p += 8 }
                        5 -> { if (p + 4 > to) throw IllegalArgumentException()
                            val v = (b[p].toInt() and 0xff) or ((b[p + 1].toInt() and 0xff) shl 8) or ((b[p + 2].toInt() and 0xff) shl 16) or (b[p + 3].toInt() shl 24)
                            sb.append(f).append(':').append(java.lang.Float.intBitsToFloat(v)).append('f'); p += 4 }
                        2 -> {
                            val n = varint().toInt(); if (n < 0 || p + n > to) throw IllegalArgumentException()
                            val inner = if (depth < 8) runCatching { dump(b, p, p + n, depth + 1) }.getOrNull() else null
                            val s = String(b, p, n, Charsets.UTF_8)
                            sb.append(f).append(':')
                            if (inner != null && n > 0 && !looksText(s, n)) sb.append('{').append(inner).append('}')
                            else sb.append('"').append(s.take(80)).append('"')
                            p += n
                        }
                        else -> throw IllegalArgumentException()
                    }
                }
            } catch (e: IllegalArgumentException) {
                if (depth > 0) throw e
                if (sb.isNotEmpty() && !sb.endsWith(" ")) sb.append(' '); sb.append("!bad@").append(p)
            }
            return sb.toString()
        }

        /** Valid UTF-8 (round-trips to the same byte count) with no control characters: Thai marks included. */
        private fun looksText(s: String, n: Int) = s.toByteArray(Charsets.UTF_8).size == n && s.none { it < ' ' || it == '\uFFFD' }
    }
}
