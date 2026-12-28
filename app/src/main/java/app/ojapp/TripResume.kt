package app.ojapp

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONObject

/**
 * Resume a voice trip plan after its DC stop. `trip_go stop=true` keeps the destination on disk (own prefs file, not in Backup),
 * so a charge at that stop offers "ไปต่อ" even after a process restart. Pure parts are unit-tested.
 * shortcut: a charge is seen only as car off -> READY (ChargeLog); charging with the car left on is missed, add cmd 65 flow if the car shows it.
 */
object TripResume {
    const val KEEP_MS = 12 * 3_600_000L     // same as VoiceTools' lastTrip
    const val MAX_CHARGE_MS = 3 * 3_600_000L // car off -> READY; longer is an overnight or unrelated charge
    const val NEAR_M = 1_000.0               // the car must still be at the chosen stop

    /** [restM] = route metres from the stop to the destination; [placeId] = the Google place, else Maps gets [lat],[lon] when [saved], else [name]. */
    data class Pending(val name: String, val lat: Double, val lon: Double, val saved: Boolean, val home: Boolean, val placeId: String?, val addr: String,
                       val stopLat: Double, val stopLon: Double, val restM: Double, val avg: Double, val at: Long)

    fun encode(p: Pending): String = JSONObject().put("name", p.name).put("lat", p.lat).put("lon", p.lon).put("saved", p.saved).put("home", p.home)
        .put("id", p.placeId).put("addr", p.addr).put("slat", p.stopLat).put("slon", p.stopLon).put("rest", p.restM).put("avg", p.avg).put("at", p.at).toString()

    fun parse(s: String?): Pending? = try {
        JSONObject(s ?: "").let { o ->
            Pending(o.getString("name"), o.getDouble("lat"), o.getDouble("lon"), o.getBoolean("saved"), o.getBoolean("home"),
                o.optString("id").ifEmpty { null }, o.optString("addr"), o.getDouble("slat"), o.getDouble("slon"), o.getDouble("rest"), o.getDouble("avg"), o.getLong("at"))
        }
    } catch (_: Exception) { null }

    /** Why this charge does not resume [p] (`resume_skip` reason), or null when it does: plan not expired, charge began after it and car off
     *  -> READY took at most 3 h, car within [NEAR_M] of the stop (no fix = no offer). */
    fun skipReason(p: Pending?, ch: Charge, car: DoubleArray?, now: Long): String? = when {
        p == null -> "no_plan"
        now - p.at !in 0..KEEP_MS -> "expired"
        ch.startMs < p.at -> "charge_before_plan"
        ch.endMs - ch.startMs !in 0..MAX_CHARGE_MS -> "car_off_too_long"
        car == null -> "no_fix"
        RouteLine.dist(car[0], car[1], p.stopLat, p.stopLon) > NEAR_M -> "far"
        else -> null
    }

    /** No plan = every ordinary charge (home, overnight): no row. */
    fun skipLogged(why: String) = why != "no_plan"

    /** Voice-session ends where the driver never got to answer: the offer is made once more after [RETRY_MS]. */
    private val FAILED = setOf("error", "handshake_timeout", "audio_error")
    const val RETRY_MS = 60_000L
    fun retry(reason: String, tries: Int) = reason in FAILED && tries == 0

    /** `trip_go stop=false` to [lat],[lon] with a pending plan: "other_dest" clears it; the pending destination while a retry
     *  waits is the driver resuming on their own ("resume_accepted"); else nothing (no charge yet). */
    fun onGoAction(p: Pending, lat: Double, lon: Double, retryWaiting: Boolean): String? = when {
        RouteLine.dist(lat, lon, p.lat, p.lon) > NEAR_M -> "other_dest"
        retryWaiting -> "resume_accepted"
        else -> null
    }

    fun line(p: Pending, ch: Charge): String {
        val pct = TripStore.arrivalPct(ch.toPct, p.restM.toInt(), p.avg)
        val arrive = if (pct == null || pct < 0) "แบตอาจไม่พอถึง" else "ถึงแล้วเหลือประมาณ ${Math.round(pct)}%"
        return "ชาร์จ ${Math.round(ch.fromPct)} → ${Math.round(ch.toPct)}% ไป${p.name}ต่อไหม $arrive"
    }

    internal fun opening(line: String) =
        "ระบบรถแจ้งเตือน (ไม่ใช่ผู้ใช้พูด): $line. ถามผู้ขับสั้นๆ ว่าจะไปต่อไหม ถ้าตอบไป เรียก trip_go stop=false ถ้าไม่ไป ไม่ต้องเรียกอะไร"

    private class Offer(val p: Pending, val line: String, val tries: Int)
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var offer: Offer? = null
    @Volatile private var retryTask: Runnable? = null
    private fun store(c: Context) = c.applicationContext.getSharedPreferences("trip_resume", Context.MODE_PRIVATE)
    private fun raw(c: Context) = parse(store(c).getString("pending", null))
    private fun log(c: Context, fields: Map<String, Any?>) = ProbeLog.post(c, "trip", fields)

    fun save(c: Context, p: Pending) = store(c).edit().putString("pending", encode(p)).apply()

    /** The pending plan; an expired one is dropped on read. */
    fun load(c: Context): Pending? = raw(c)?.takeIf { System.currentTimeMillis() - it.at in 0..KEEP_MS } ?: run { clear(c, null); null }

    /** Drops the pending plan; [why] logged as `plan_cleared` when there was one. */
    fun clear(c: Context, why: String?) {
        if (!store(c).contains("pending")) return
        store(c).edit().remove("pending").apply()
        if (why != null) log(c, linkedMapOf("what" to "plan_cleared", "why" to why))
    }

    /** After [ChargeLog.onReady] stored [ch]. The plan stays on disk until accepted, dismissed or expired. */
    fun onCharge(c: Context, ch: Charge) {
        val p = raw(c)
        val why = skipReason(p, ch, p?.let { EvStations.lastKnown(c) }, System.currentTimeMillis())
        if (why != null) {
            if (skipLogged(why)) log(c, linkedMapOf("what" to "resume_skip", "reason" to why))
            if (why == "expired") clear(c, null)
            return
        }
        VoiceTools.restoreTrip(p!!)
        log(c, linkedMapOf("what" to "plan_restored", "dest" to p.name, "from" to ch.fromPct, "to" to ch.toPct,
            "min" to (ch.endMs - ch.startMs) / 60_000, "rest" to p.restM.toInt()))
        offer(c, Offer(p, line(p, ch), 0))
    }

    private fun offer(c: Context, o: Offer) {
        offer = o
        val voice = !Edition.PUBLIC && !VoiceAssistant.isRunning() // a running session gets the status line and ends the offer when it ends
        main.post {
            StatusPills.say("${o.line} (สั่งเสียงว่า ไปต่อ)", "⚡", 0xFF00C853.toInt(), 15_000L)
            if (voice) VoiceAssistant.start(c, opening(o.line))
        }
    }

    /** `trip_go` after the offer: the restored trip has no stops, so either value navigates to the destination. */
    fun onTripGo(c: Context, stop: Boolean) {
        offer ?: return
        offer = null
        log(c, linkedMapOf("what" to "resume_accepted", "stop" to stop))
        clear(c, null)
    }

    /** The voice session ended without `trip_go`: a failed session retries once, anything else is a dismissal. */
    fun onVoiceEnd(c: Context, reason: String) {
        val o = offer ?: return
        offer = null
        if (retry(reason, o.tries)) {
            log(c, linkedMapOf("what" to "resume_retry", "reason" to reason))
            val task = Runnable { retryTask = null; if (offer == null && load(c) != null) offer(c, Offer(o.p, o.line, o.tries + 1)) }
            retryTask = task
            main.postDelayed(task, RETRY_MS)
            return
        }
        log(c, linkedMapOf("what" to "dismissed", "reason" to reason))
        clear(c, null)
    }

    /** A new voice trip plan replaces the pending one. */
    fun onNewPlan(c: Context) { offer = null; clear(c, "new_plan") }

    /** `trip_go stop=false` to [lat],[lon]: another destination ends the pending plan. */
    fun onGoTo(c: Context, lat: Double, lon: Double) {
        val p = load(c) ?: return
        val task = retryTask
        when (onGoAction(p, lat, lon, task != null)) {
            "other_dest" -> clear(c, "other_dest")
            "resume_accepted" -> {
                main.removeCallbacks(task!!); retryTask = null
                log(c, linkedMapOf("what" to "resume_accepted", "stop" to false, "by" to "driver"))
                clear(c, null)
            }
        }
    }

    /** Navigation arrived with the car at [car]: at the pending destination, the plan is done. */
    fun onArrived(c: Context, car: DoubleArray) {
        val p = load(c) ?: return
        if (RouteLine.dist(car[0], car[1], p.lat, p.lon) <= NEAR_M) clear(c, "arrived")
    }
}
