package app.ojapp

import android.content.Context
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/** Plan 109: Longdo's public traffic events (no key) that sit on the shown route line within 2 km ahead. Main thread, except the fetch. */
object Incidents {
    data class Incident(val id: String, val title: String, val kind: String, val lat: Double, val lon: Double, val startMs: Long, val stopMs: Long)

    private const val URL_FEED = "https://event.longdo.com/feed/json"
    private const val FETCH_MS = 5 * 60_000L
    private const val AHEAD_M = 2000.0
    private const val ON_LINE_M = 60.0
    private const val MAX_AGE_MS = 24 * 3_600_000L // long roadworks would nag every day
    private const val STOP_GRACE_MS = 30 * 60_000L
    private val shown = HashSet<String>()
    @Volatile private var list = emptyList<Incident>()
    @Volatile private var fetching = false
    private var fetchedAt = 0L

    fun parse(json: String): List<Incident> {
        val f = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("Asia/Bangkok") }
        val a = try { JSONArray(json) } catch (_: Throwable) { return emptyList() }
        return (0 until a.length()).mapNotNull { i ->
            try {
                val o = a.getJSONObject(i)
                Incident(o.getString("eid"), o.optString("title"), o.optString("icon"), o.getString("latitude").toDouble(), o.getString("longitude").toDouble(),
                    f.parse(o.getString("start"))!!.time, o.optString("stop").takeIf { it.isNotEmpty() }?.let { f.parse(it)!!.time } ?: 0L)
            } catch (_: Throwable) { null }
        }
    }

    /** The nearest event on the line, 0..2000 m ahead of [alongM], with its metres ahead. */
    fun ahead(list: List<Incident>, route: RouteLine.Route, alongM: Double, nowMs: Long): Pair<Incident, Int>? =
        list.filter { it.startMs <= nowMs && nowMs - it.startMs <= MAX_AGE_MS && (it.stopMs == 0L || nowMs <= it.stopMs + STOP_GRACE_MS) }
            .mapNotNull { i ->
                val p = RouteLine.progress(route, i.lat, i.lon)
                (p.alongM - alongM).takeIf { p.offM <= ON_LINE_M && it in 0.0..AHEAD_M }?.let { i to it.toInt() }
            }.minByOrNull { it.second }

    private fun kindText(k: String) = when (k) { "accident" -> tr("Accident", "อุบัติเหตุ"); "fire" -> tr("Fire", "เพลิงไหม้"); "flood" -> tr("Flood", "น้ำท่วม"); "roadclosed" -> tr("Road closed", "ถนนปิด"); "diversion" -> tr("Traffic diversion", "เบี่ยงจราจร"); else -> tr("Incident", "เหตุการณ์") }

    fun tick(c: Context, route: RouteLine.Route, alongM: Double, now: Long) {
        if (!fetching && now - fetchedAt >= FETCH_MS) {
            fetching = true; fetchedAt = now
            Thread {
                var n = -1
                try {
                    val cn = URL(URL_FEED).openConnection() as HttpURLConnection
                    cn.connectTimeout = 6000; cn.readTimeout = 6000; cn.setRequestProperty("User-Agent", "Mozilla/5.0")
                    list = parse(cn.inputStream.bufferedReader().use { it.readText() }); n = list.size
                } catch (_: Throwable) { }
                ProbeLog.post(c, "incident", linkedMapOf("what" to "fetch", "n" to n, "ok" to (n >= 0)))
                fetching = false
            }.apply { isDaemon = true; name = "ojapp-incidents" }.start()
        }
        val (i, m) = ahead(list, route, alongM, now) ?: return
        if (!shown.add(i.id)) return
        val km = "%.1f".format(Locale.US, m / 1000.0)
        StatusPills.say(tr("${kindText(i.kind)} in $km km · ${i.title}", "${kindText(i.kind)} ข้างหน้า $km กม. · ${i.title}"), "!", 0xFFFFC400.toInt(), 10_000L)
        ProbeLog.post(c, "incident", linkedMapOf("what" to "ahead", "id" to i.id, "kind" to i.kind, "m" to m, "title" to i.title))
    }
}
