package app.ojapp

import android.content.Context
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Plan 041: a destination sent from the phone (iOS Shortcut -> Worker `POST /share`). NotifProbeService (always running) polls every
 * [POLL_MS]; a new share (< 30 min old, id not seen before) opens [PhoneShareActivity], which asks before navigating.
 */
object PhoneShare {
    const val POLL_MS = 15_000L
    const val MAX_AGE_MS = 30 * 60_000L

    data class Share(val id: String, val ts: Long, val name: String, val addr: String, val lat: Double, val lon: Double, val placeId: String?)

    private val busy = AtomicBoolean(false)
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private var tick: Runnable? = null

    /** Main thread; restarts the 15 s poll (idempotent). */
    fun start(c: Context) {
        stop()
        if (Edition.PUBLIC) return
        val app = c.applicationContext
        tick = object : Runnable { override fun run() { poll(app); main.postDelayed(this, POLL_MS) } }.also { main.post(it) }
    }

    fun stop() { tick?.let(main::removeCallbacks); tick = null }

    /** `GET /share` body -> the share to ask about, or null (none, already seen, too old, bad JSON). Pure, unit-tested. */
    fun fresh(json: String, lastId: String?, now: Long): Share? = try {
        val o = JSONObject(json)
        val id = o.optString("id")
        val lat = o.optDouble("lat"); val lon = o.optDouble("lon")
        val ts = o.optLong("ts", 0L)
        if (id.isEmpty() || id == lastId || lat.isNaN() || lon.isNaN() || ts <= 0L || now - ts >= MAX_AGE_MS) null
        else Share(id, ts, o.optString("name"), o.optString("addr"), lat, lon, o.optString("placeId").takeIf { it.isNotEmpty() && it != "null" })
    } catch (_: Exception) { null }

    /** Exact Google place when the Worker found one, else the shared point. Pure, unit-tested. */
    fun navUri(s: Share): String = s.placeId?.let { VoiceTools.placeNavUri(s.lat, s.lon, it) }
        ?: "google.navigation:q=${"%.6f".format(Locale.US, s.lat)},${"%.6f".format(Locale.US, s.lon)}&mode=d"

    fun poll(c: Context) {
        if (!busy.compareAndSet(false, true)) return // the previous poll is still waiting on the network
        val app = c.applicationContext
        Thread {
            try {
                val s = RouteLine.workerGet("/share", "").first?.let { fresh(it, Prefs.shareSeen(app), System.currentTimeMillis()) }
                if (s != null) {
                    Prefs.setShareSeen(app, s.id) // never asked twice, even if the card fails to open
                    try { PhoneShareActivity.show(app, s) } catch (t: Throwable) { log(app, "error", s, "error" to t.javaClass.simpleName) }
                }
            } catch (_: Throwable) {
            } finally { busy.set(false) }
        }.start()
    }

    fun log(c: Context, what: String, s: Share?, vararg extra: Pair<String, Any?>) {
        ProbeLog.post(c, "share", linkedMapOf<String, Any?>(
            "what" to what, "id" to s?.id, "name" to s?.name, "placeId" to s?.placeId).apply { putAll(extra) })
    }
}
