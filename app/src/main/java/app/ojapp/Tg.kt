package app.ojapp

import android.content.Context
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale

/** Plan 087: texts and the snapshot body for the Worker's Telegram bot. Pure, unit-tested. */
object TgText {
    private val MONTHS = listOf("ม.ค.", "ก.พ.", "มี.ค.", "เม.ย.", "พ.ค.", "มิ.ย.", "ก.ค.", "ส.ค.", "ก.ย.", "ต.ค.", "พ.ย.", "ธ.ค.")

    private fun f1(v: Double) = "%.1f".format(Locale.US, v)

    /** `ทริป 18.2 กม. · 2.6 kWh · ฿12 · แบต 80.1→72.4% · 12V 13.1 V`; missing kWh, cost, battery or 12 V readings are left out; a low resting 12 V gets ⚠️. */
    fun trip(t: Trip, v12: Double? = null): String {
        val parts = mutableListOf("ทริป ${f1(t.km)} กม.")
        t.kwh?.let { parts += "${f1(it)} kWh" }
        t.cost?.let { parts += "฿${Math.round(it)}" }
        if (t.soc0 != null && t.soc1 != null) parts += "แบต ${f1(t.soc0)}→${f1(t.soc1)}%"
        v12?.let { parts += if (Telemetry.restLowV12(it)) "⚠️ 12V ต่ำ ${f1(it)} V ควรเช็คแบต" else "12V ${f1(it)} V" }
        return parts.joinToString(" · ")
    }

    private const val PARK = " · จอด " // marks the owner's opt-in parking suffix; never in a trip summary

    /** ` · จอด 15 ธ.ค. 18:02 https://maps.google.com/?q=lat,lon`, dated with the fix time; "" with no point. */
    fun parkingLink(point: ParkedCar.Point?, fmt: java.text.DateFormat = java.text.SimpleDateFormat("d MMM HH:mm", Locale("th"))): String =
        point?.let { "$PARK${fmt.format(java.util.Date(it.atMs))} https://maps.google.com/?q=${"%.6f".format(Locale.US, it.lat)},${"%.6f".format(Locale.US, it.lon)}" } ?: ""

    /** The single car-off message: the trip summary, plus the parking link only when the owner opted in. */
    fun tripMessage(t: Trip, parked: ParkedCar.Point?, share: Boolean, fmt: java.text.DateFormat? = null): String =
        trip(t) + when {
            !share -> ""
            parked == null -> PARK + "ไม่มีพิกัด"
            fmt == null -> parkingLink(parked)
            else -> parkingLink(parked, fmt)
        }

    fun stripParking(text: String) = text.substringBefore(PARK)
    fun scrub(outbox: List<String>) = outbox.map(::stripParking)
    /** A failed send joins the outbox as is, or as the summary only once sharing was revoked. */
    fun queue(outbox: List<String>, text: String, keepLink: Boolean) = outbox + if (keepLink) text else stripParking(text)

    /** The resting 12 V, 3 min after car off: `12V 13.1 V (ดับรถแล้ว 3 นาที)`, or the ⚠️ alert when low. */
    fun rest(v: Double): String =
        if (Telemetry.restLowV12(v)) "⚠️ แบต 12V ต่ำ ${f1(v)} V (ดับรถแล้ว 3 นาที) ควรเช็คแบต" else "12V ${f1(v)} V (ดับรถแล้ว 3 นาที)"

    /** `พ.ย. 2026: 42 ทริป · 812 กม. · 118 kWh · ฿555` */
    fun month(label: String, t: TripStore.Totals) =
        "$label: ${t.count} ทริป · ${Math.round(t.km)} กม. · ${Math.round(t.kwh)} kWh · ฿${Math.round(t.cost)}"

    /** The previous calendar month of [nowMs]: its start (inclusive), the start of this month (exclusive), "YYYY-MM" and the label. */
    class Month(val fromMs: Long, val untilMs: Long, val key: String, val label: String)

    fun prevMonth(nowMs: Long): Month {
        val until = TripStore.startOfMonth(nowMs)
        val from = TripStore.startOfMonth(until - 1)
        val c = Calendar.getInstance().apply { timeInMillis = from }
        val y = c.get(Calendar.YEAR); val m = c.get(Calendar.MONTH)
        return Month(from, until, "%04d-%02d".format(Locale.US, y, m + 1), "${MONTHS[m]} $y")
    }

    /** Body of POST /status. Unknown values are JSON null; [last] = the newest saved trip. */
    fun statusJson(ts: Long, soc: Double?, v12: Double?, tireMask: Int?, power: Int?, lat: Double?, lon: Double?, last: Trip?): String =
        JSONObject().put("ts", ts).put("soc", soc ?: JSONObject.NULL).put("v12", v12 ?: JSONObject.NULL)
            .put("tireMask", tireMask ?: JSONObject.NULL).put("power", power ?: JSONObject.NULL)
            .put("lat", lat ?: JSONObject.NULL).put("lon", lon ?: JSONObject.NULL)
            .put("lastTrip", last?.let { JSONObject().put("km", it.km).put("kwh", it.kwh ?: JSONObject.NULL).put("cost", it.cost ?: JSONObject.NULL).put("endMs", it.endMs) } ?: JSONObject.NULL)
            .toString()
}

/** Plan 087 runtime: car snapshot and push messages to the Worker, all off the main thread, failures only logged. */
object Tg {
    private fun log(c: Context, what: String, err: String?) = ProbeLog.post(c, "tg", linkedMapOf("what" to what, "ok" to (err == null), "err" to err))

    /** Blocking POST /status (call off the main thread). */
    fun postStatus(c: Context) {
        if (Edition.PUBLIC) return
        val fix = RouteLine.lastFix
        val lat = fix?.get(0) ?: EvStations.liveLat
        val lon = fix?.get(1) ?: EvStations.liveLon
        val body = TgText.statusJson(System.currentTimeMillis(), TripRecorder.socNow, Telemetry.v12, Telemetry.tireMask, Telemetry.power, lat, lon, TripRecorder.trips(c).firstOrNull())
        log(c, "status", RouteLine.workerPost("/status", body).second)
    }

    /** Blocking POST /notify; true when the Worker sent it. */
    private fun notify(c: Context, what: String, text: String): Boolean {
        if (Edition.PUBLIC) return false
        val err = RouteLine.workerPost("/notify", JSONObject().put("text", text).toString()).second
        log(c, what, err)
        return err == null
    }

    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private const val REST_MS = 3 * 60_000L // the head unit stays awake ~5 min after car off; by 3 min the DC-DC has stopped

    private val outboxLock = Any()
    private val parkGen = java.util.concurrent.atomic.AtomicInteger() // bumped by every opt-out / deletion

    /** A parking link may still go out: opted in, no revocation since [gen] was read, no scrub pending (persisted). */
    private fun keepLink(c: Context, gen: Int) = Prefs.tgParking(c) && !Prefs.tgParkScrub(c) && parkGen.get() == gen

    /** Under [outboxLock]: finish a pending scrub, also one left by a process that died before it ran. */
    private fun scrubIfPending(c: Context) {
        if (!Prefs.tgParkScrub(c)) return
        Prefs.setTgOutbox(c, TgText.scrub(Prefs.tgOutbox(c))); Prefs.setTgParkScrub(c, false)
    }

    /** Blocking: send [text], or keep it in the outbox for [flush] when there is no network (car 2026-12-12 11:06: a delayed trip message died with UnknownHostException). */
    private fun send(c: Context, what: String, text: String, gen: Int = parkGen.get()) {
        val body = if (keepLink(c, gen)) text else TgText.stripParking(text)
        if (!notify(c, what, body)) synchronized(outboxLock) { Prefs.setTgOutbox(c, TgText.queue(Prefs.tgOutbox(c), body, keepLink(c, gen))) }
    }

    /** Blocking, from each log upload (AutoUpload): resend what failed earlier, oldest first; stops at the first failure. */
    fun flush(c: Context) = synchronized(outboxLock) {
        scrubIfPending(c)
        val left = Prefs.tgOutbox(c).toMutableList()
        while (left.isNotEmpty()) {
            val t = if (keepLink(c, parkGen.get())) left.first() else TgText.stripParking(left.first())
            if (!notify(c, "outbox", t)) break
            left.removeAt(0)
        }
        Prefs.setTgOutbox(c, left)
    }

    /** Main thread, on opt-out or parked-point deletion: unsent parking links leave the outbox (trip summaries stay).
     *  The scrub waits for the outbox lock on its own thread, so the UI never waits on a send; sends meanwhile drop the link. */
    fun revokeParking(c: Context) {
        val app = c.applicationContext
        Prefs.setTgParkScrub(app, true); parkGen.incrementAndGet()
        Thread { try { synchronized(outboxLock) { scrubIfPending(app) } } catch (_: Throwable) {} }.start()
    }

    @Volatile private var tripWaits = false // owner 2026-12-12: the resting 12 V follows every trip message, not only a low one

    /** A few minutes after car off: try /status with the resting 12 V; after a trip (or when low) it is queued as a message (usually sent at the next start). */
    private fun rest(c: Context) {
        postStatus(c)
        val v = Telemetry.v12 ?: return
        val afterTrip = tripWaits.also { tripWaits = false }
        if (Prefs.tgNotify(c) && (afterTrip || Telemetry.restLowV12(v))) send(c, "batt", TgText.rest(v))
    }

    /** Main thread, after every power change: car off sends the snapshot; READY sends last month's totals once. */
    fun onPower(c: Context, mode: Int) {
        if (mode == 1) Thread { try { postStatus(c) } catch (_: Throwable) {} }.start()
        if (mode == 1) main.postDelayed({ if (Telemetry.power != 2) Thread { try { rest(c) } catch (_: Throwable) {} }.start() }, REST_MS)
        else if (mode == 2) { tripWaits = false; if (Prefs.tgNotify(c)) monthly(c) }
    }

    private fun monthly(c: Context) {
        val m = TgText.prevMonth(System.currentTimeMillis())
        if (Prefs.tgMonthSent(c) == m.key) return
        val totals = TripStore.totals(TripRecorder.trips(c), m.fromMs, m.untilMs)
        if (totals.count == 0) { Prefs.setTgMonthSent(c, m.key); return }
        Thread { try { if (notify(c, "month", TgText.month(m.label, totals))) Prefs.setTgMonthSent(c, m.key) } catch (_: Throwable) {} }.start()
    }

    /** Main thread, from [TripRecorder.end] once a car-off trip is saved. */
    fun tripSaved(c: Context, t: Trip, parked: ParkedCar.Point? = null) {
        if (!Prefs.tgNotify(c)) return
        tripWaits = true
        val gen = parkGen.get()
        val text = TgText.tripMessage(t, parked, Prefs.tgParking(c)) // snapshot now; [parked] = this car off's own capture only
        Thread { try { send(c, "trip", text, gen) } catch (_: Throwable) {} }.start() // at once: the Wi-Fi is gone seconds after car off
    }
}
