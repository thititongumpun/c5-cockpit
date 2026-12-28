package app.ojapp

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** One charge: battery % at car off vs. % at the next READY (plan 086). kWh is an estimate from the pack size. */
data class Charge(val startMs: Long, val endMs: Long, val fromPct: Double, val toPct: Double, val kwh: Double)

/** Charge history from the battery % between drives, stored beside the trips in "trip_store". Pure parts are unit-tested. */
object ChargeLog {
    const val CAP = 100
    const val MIN_GAIN = 2.0 // a smaller rise is sensor noise or a trip's regen, not a charge

    /** [off] / [on] = (time ms, battery %). Null unless the % rose by at least [MIN_GAIN] between them. */
    fun entry(off: Pair<Long, Double>?, on: Pair<Long, Double>?): Charge? {
        if (off == null || on == null || on.first <= off.first || on.second - off.second < MIN_GAIN) return null
        return Charge(off.first, on.first, off.second, on.second, (on.second - off.second) / 100.0 * TripStore.PACK_KWH)
    }

    fun encode(list: List<Charge>): String = JSONArray().also { a -> list.forEach {
        a.put(JSONObject().put("s", it.startMs).put("e", it.endMs).put("f", it.fromPct).put("t", it.toPct).put("kwh", it.kwh))
    } }.toString()

    /** Bad or missing JSON gives an empty list. */
    fun parse(json: String?): List<Charge> = try {
        val a = JSONArray(json ?: "[]")
        (0 until a.length()).map { i -> a.getJSONObject(i).let { Charge(it.getLong("s"), it.getLong("e"), it.getDouble("f"), it.getDouble("t"), it.getDouble("kwh")) } }
    } catch (_: Exception) { emptyList() }

    /** Newest first, at most [CAP]. */
    fun add(list: List<Charge>, c: Charge) = (listOf(c) + list).take(CAP)

    private fun store(c: Context) = c.applicationContext.getSharedPreferences("trip_store", Context.MODE_PRIVATE)
    fun charges(c: Context) = parse(store(c).getString("charges", null))
    fun clear(c: Context) = store(c).edit().remove("charges").apply()

    /** The % seen at the last car off, kept until the next READY compares it (survives a process restart). */
    fun saveOff(c: Context, pct: Double) = store(c).edit().putLong("off_ms", System.currentTimeMillis()).putFloat("off_pct", pct.toFloat()).apply()
    private fun savedOff(c: Context): Pair<Long, Double>? = store(c).let { if (it.contains("off_ms")) it.getLong("off_ms", 0) to it.getFloat("off_pct", 0f).toDouble() else null }
    private fun dropOff(c: Context) = store(c).edit().remove("off_ms").remove("off_pct").apply()

    /** At READY: compare [soc] with the saved car-off value and store a charge when there is one (returned). The snapshot is used once. */
    fun onReady(c: Context, soc: Double?): Charge? {
        if (soc == null) return null
        val off = savedOff(c)
        dropOff(c)
        val e = entry(off, System.currentTimeMillis() to soc) ?: return null
        store(c).edit().putString("charges", encode(add(charges(c), e))).apply()
        ProbeLog.post(c, "trip", linkedMapOf("what" to "charge", "from" to e.fromPct, "to" to e.toPct, "kwh" to e.kwh))
        return e
    }
}
