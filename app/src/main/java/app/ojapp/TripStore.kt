package app.ojapp

import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/** One finished trip. [id] is the start time in ms. [kwh] is null when the car gave no energy figure; [price] is THB/kWh;
 *  [soc0]/[soc1] battery % at start/end (null on trips saved before 2026-11-25). [flowSecs] seconds per [FlowTimeline] state and
 *  [flowLine] its bucket letters (null on older trips). [modelWh] = [TripEnergy]'s Wh for the driven speeds, null when unusable. */
data class Trip(val id: Long, val endMs: Long, val km: Double, val kwh: Double?, val price: Double, val maxKmh: Int, val auto: Boolean,
                val soc0: Double? = null, val soc1: Double? = null, val flowSecs: List<Int>? = null, val flowLine: String? = null, val modelWh: Double? = null) {
    /** THB, null when no energy figure or no price was set. */
    val cost: Double? get() = kwh?.takeIf { price > 0 }?.times(price)
    /** kWh per 100 km, null without energy or distance. */
    val per100: Double? get() = kwh?.takeIf { km > 0 }?.let { it / km * 100 }
}

/** Sums the rises of a counter that may restart from 0 (a smaller reading counts as a fresh start). The first reading only seeds it. */
class Counter(var last: Double? = null, var total: Double = 0.0) {
    fun add(v: Double?) {
        if (v == null) return
        last?.let { total += if (v >= it) v - it else v }
        last = v
    }
}

/** A trip in progress: counters from the car, kept in prefs so a process restart does not lose it. */
class ActiveTrip(val startMs: Long, val auto: Boolean, val km49: Counter = Counter(), val km40: Counter = Counter(), var socFirst: Double? = null, var socLast: Double? = null, var maxKmh: Int = 0,
                 var avg82: Double? = null, var avg81: Double? = null, val flow: FlowTimeline = FlowTimeline(), val energy: TripEnergy = TripEnergy()) {
    /** The larger of cmd 49 (since start) and cmd 40 (since clear): at READY cmd 49 reads 0xFFFFFFFF first, so it can miss
     *  the first 0.1 km that cmd 40 (seeded by the start read) already counted (Argon, car log 2026-11-25). */
    fun km() = maxOf(km49.total, km40.total)
    /** Battery % used ([socFirst] - [socLast]) x the pack size. A rise (charging) counts as 0. Null without two readings. */
    fun socKwh(packKwh: Double = TripStore.PACK_KWH): Double? {
        val a = socFirst ?: return null; val b = socLast ?: return null
        return maxOf(0.0, a - b) / 100.0 * packKwh
    }
    /** Like JaecooApp: km x the car's average kWh/100 km since READY (cmd 82); battery % used when cmd 82 gave nothing. */
    fun kwh(): Double? = avg82?.takeIf { it > 0 && km() > 0 }?.let { km() * it / 100 } ?: socKwh()
    fun addSoc(pct: Double) { if (socFirst == null) socFirst = pct; socLast = pct }
    fun finish(endMs: Long, price: Double) = Trip(startMs, endMs, km(), kwh(), price, maxKmh, auto, socFirst, socLast,
        flowSecs(endMs).takeIf { flow.buckets.isNotEmpty() }, flow.line().ifEmpty { null }, energy.usableWh(km()))
    /** Seconds per flow state; unknown also takes the trip time no sample covered (a process restart, a late tick). */
    fun flowSecs(endMs: Long): List<Int> = flow.secs.toMutableList().also {
        it[FlowTimeline.UNKNOWN] = maxOf(it[FlowTimeline.UNKNOWN], ((endMs - startMs) / 1000).toInt() - it.take(FlowTimeline.UNKNOWN).sum())
    }
}

/** Decoding of the car's trip values (CarInfo 327684, docs/japp-features-research.md §2) and the trip history. Pure, unit-tested. */
object TripStore {
    const val CAP = 200 // same cap as JaecooApp's trip_store
    const val MIN_KM = 0.1 // a trip shorter than the car's 0.1 km resolution is noise (READY then car off)
    // shortcut: Jaecoo J5 EV pack size from public specs, not read from the car; make it a setting if the owner's figure differs
    const val PACK_KWH = 61.05

    /** Battery % left at the destination (#73): SOC minus remaining km x the car's live average. Null when an input is missing
     *  or the average is junk (cmd 82 reads near 0 for the first metres after READY). */
    fun arrivalPct(socPct: Double?, remainM: Int?, avgPer100: Double?, packKwh: Double = PACK_KWH): Double? {
        if (socPct == null || remainM == null || avgPer100 == null || remainM < 0 || avgPer100 !in 5.0..40.0) return null
        return socPct - remainM / 1000.0 * avgPer100 / 100 / packKwh * 100 // negative = cannot reach (plan 109)
    }

    /** Plan 109: (kWh/100 km, confidence 0..1) learned from the newest trips, until 150 km are used; null without a usable trip. */
    fun learnedAvg(trips: List<Trip>): Pair<Double, Double>? {
        var km = 0.0; var drop = 0.0; var used = 0
        for (t in trips.sortedByDescending { it.endMs }) {
            if (km >= 150) break
            val a = t.soc0 ?: continue; val b = t.soc1 ?: continue
            val d = a - b
            if (t.km < 1 || d <= 0 || PACK_KWH * d / t.km !in 8.0..35.0) continue
            km += t.km; drop += d; used++
        }
        if (used == 0) return null
        return PACK_KWH * drop / km to if (km < 20 || drop < 4) 0.0 else ((km - 20) / 40).coerceIn(0.0, 1.0)
    }

    /** Km driven per 1 % of the battery over the trips [learnedAvg] used (the pack size cancels out); null without its confidence. */
    fun kmPerPct(learned: Pair<Double, Double>?): Double? = learned?.takeIf { it.second > 0 }?.let { PACK_KWH / it.first }

    /** Plan 109: kWh/100 km for the arrival estimate = learned history, blended with the car's cmd 82 (more of it as this trip grows). */
    fun planAvg(learned: Pair<Double, Double>?, carAvg: Double?, tripKm: Double): Double? {
        val car = carAvg?.takeIf { it in 5.0..40.0 }
        val base = if (learned == null || learned.second <= 0) car else if (car == null) learned.first else learned.first * learned.second + car * (1 - learned.second)
        if (car == null || base == null) return base
        val w = ((tripKm - 10) / 30).coerceIn(0.0, 1.0) * 0.5
        return base * (1 - w) + car * w
    }

    /** 4-byte big-endian unsigned value, null when short or 0xFFFFFFFF (invalid). */
    fun u32(v: IntArray): Long? {
        if (v.size < 4) return null
        val x = v.take(4).fold(0L) { a, b -> (a shl 8) or (b.toLong() and 0xFF) }
        return x.takeIf { it != 0xFFFFFFFFL }
    }
    /** Distance cmd 49/40 (x0.1 km) and fuel cmd 24 (x0.1 L). */
    fun tenths(v: IntArray): Double? = u32(v)?.let { it / 10.0 }
    /** 327682 cmd 44 `ID_DISPLAY_SOC`: 2-byte big-endian x0.01 % (car log 2026-11-25: [28,157] = 73.25 %, [27,210] = 71.22 %
     *  after 11.5 km). Outside 0..100 = invalid, null. */
    fun socPct(v: IntArray): Double? {
        if (v.size < 2) return null
        return ((((v[0] and 0xFF) shl 8) or (v[1] and 0xFF)) / 100.0).takeIf { it in 0.0..100.0 }
    }
    /** Average consumption cmd 82 (since READY) / 81 (since clear): [hi, lo, -, sign] x0.1 kWh/100 km, sign 1 = negative,
     *  0xFFFF invalid (vehiclesetting j.java, JaecooApp TripEnergyReader; car logcat 2026-11-22 [0,146,0,0] = 14.6). Cmd 52 reads 0 here. */
    fun avg(v: IntArray): Double? {
        if (v.size < 4) return null
        val raw = ((v[0] and 0xFF) shl 8) or (v[1] and 0xFF)
        if (raw == 0xFFFF) return null
        return raw / 10.0 * if (v[3] == 1) -1 else 1
    }
    /** Speed cmd 119: 2-byte big-endian km/h, 0xFFFF or above 400 = invalid. */
    fun speed(v: IntArray): Int? {
        if (v.size < 2) return null
        return (((v[0] and 0xFF) shl 8) or (v[1] and 0xFF)).takeIf { it <= 400 }
    }

    fun encode(trips: List<Trip>): String = JSONArray().also { a -> trips.forEach { t ->
        a.put(JSONObject().put("id", t.id).put("end", t.endMs).put("km", t.km).put("kwh", t.kwh ?: JSONObject.NULL)
            .put("price", t.price).put("max", t.maxKmh).put("auto", t.auto).put("soc0", t.soc0 ?: JSONObject.NULL).put("soc1", t.soc1 ?: JSONObject.NULL).put("model", t.modelWh ?: JSONObject.NULL)
            .apply { if (t.flowSecs != null && t.flowLine != null) put("flow", JSONObject().put("secs", JSONArray(t.flowSecs)).put("line", t.flowLine)) })
    } }.toString()

    /** Bad or missing JSON gives an empty list. */
    fun parse(s: String?): List<Trip> = try {
        val a = JSONArray(s ?: "[]")
        (0 until a.length()).map { i -> a.getJSONObject(i).let { o ->
            Trip(o.getLong("id"), o.getLong("end"), o.getDouble("km"), if (o.isNull("kwh")) null else o.getDouble("kwh"), o.getDouble("price"), o.getInt("max"), o.getBoolean("auto"), num(o, "soc0"), num(o, "soc1"), modelWh = num(o, "model")).let { t ->
                flow(o)?.let { (secs, line) -> t.copy(flowSecs = secs, flowLine = line) } ?: t
            }
        } }
    } catch (_: Exception) { emptyList() }

    private fun num(o: JSONObject, k: String): Double? = if (!o.has(k) || o.isNull(k)) null else o.getDouble(k)
    /** A bad timeline drops only itself, never the trip (or the whole list). */
    private fun flow(o: JSONObject): Pair<List<Int>, String>? = try {
        o.optJSONObject("flow")?.let { f -> f.getJSONArray("secs").let { s -> List(5) { s.getInt(it) } } to f.getString("line").also { require(it.isNotEmpty()) } }
    } catch (_: Exception) { null }

    /** Newest first, at most [CAP]. */
    fun add(trips: List<Trip>, t: Trip) = (listOf(t) + trips).take(CAP)
    fun remove(trips: List<Trip>, id: Long) = trips.filter { it.id != id }

    fun encodeActive(a: ActiveTrip) = JSONObject().put("start", a.startMs).put("auto", a.auto).put("max", a.maxKmh)
        .put("c49", cnt(a.km49)).put("c40", cnt(a.km40)).put("soc0", a.socFirst ?: JSONObject.NULL).put("soc1", a.socLast ?: JSONObject.NULL)
        .put("avg82", a.avg82 ?: JSONObject.NULL).put("avg81", a.avg81 ?: JSONObject.NULL).put("flow", a.flow.json()).put("energy", a.energy.json()).toString()
    private fun cnt(c: Counter) = JSONObject().put("last", c.last ?: JSONObject.NULL).put("total", c.total)
    private fun cnt(o: JSONObject) = Counter(if (o.isNull("last")) null else o.getDouble("last"), o.getDouble("total"))
    fun parseActive(s: String?): ActiveTrip? = try {
        s?.let { JSONObject(it).let { o -> ActiveTrip(o.getLong("start"), o.getBoolean("auto"), cnt(o.getJSONObject("c49")), cnt(o.getJSONObject("c40")), num(o, "soc0"), num(o, "soc1"), o.getInt("max"), num(o, "avg82"), num(o, "avg81"),
            FlowTimeline.parse(o.optJSONObject("flow")) ?: FlowTimeline(), TripEnergy.parse(o.optJSONObject("energy"))) } }
    } catch (_: Exception) { null }

    class Totals(val count: Int, val km: Double, val kwh: Double, val cost: Double)
    /** Sum of the trips that started in [sinceMs, untilMs). A trip without an energy figure adds 0 kWh. */
    fun totals(trips: List<Trip>, sinceMs: Long, untilMs: Long = Long.MAX_VALUE): Totals = trips.filter { it.id in sinceMs until untilMs }.let { t ->
        Totals(t.size, t.sumOf { it.km }, t.sumOf { it.kwh ?: 0.0 }, t.sumOf { it.cost ?: 0.0 })
    }

    fun startOfDay(ms: Long): Long = Calendar.getInstance().apply { timeInMillis = ms; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
    fun startOfMonth(ms: Long): Long = Calendar.getInstance().apply { timeInMillis = startOfDay(ms); set(Calendar.DAY_OF_MONTH, 1) }.timeInMillis
}
