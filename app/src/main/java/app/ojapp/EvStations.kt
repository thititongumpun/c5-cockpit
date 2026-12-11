package app.ojapp

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class EvConnector(val type: String, val kw: Double)

enum class EvFilter(val label: String) {
    ALL("ทั้งหมด"),
    AC("AC"),
    DC("DC");

    companion object {
        fun fromName(raw: String?): EvFilter = values().firstOrNull { it.name == raw } ?: ALL
    }
}

data class EvStation(
    val id: String,
    val name: String,
    val brand: String,
    val address: String,
    val lat: Double,
    val lon: Double,
    val distKm: Double,
    val maxKw: Double,
    val dc: Boolean,
    val connectors: List<EvConnector>,
    val avail: String? = null,
)

data class EvAvail(val type: String, val available: Int, val total: Int)

/**
 * Fetches nearby EV charging stations via the Worker's `/ev` proxy when `Prefs.evStations` is on and the gauge map runs.
 * Keeps the last result in memory and refetches when the car moves > 3 km from the last fetch centre.
 */
object EvStations {
    const val REFETCH_KM = 3.0
    const val LIST_LIMIT = 30
    private const val ERROR_RETRY_MS = 30_000L

    enum class State { IDLE, WAITING_GPS, LOADING, OK, EMPTY, NO_NET, ERROR }

    data class Snapshot(
        val state: State = State.IDLE,
        val stations: List<EvStation> = emptyList(),
        val fetchedAtMs: Long = 0L,
        val lastLat: Double? = null,
        val lastLon: Double? = null,
        val error: String? = null,
        val version: Int = 0,
    )

    @Volatile var snapshot = Snapshot()
        private set
    @Volatile var liveLat: Double? = null
        private set
    @Volatile var liveLon: Double? = null
        private set
    @Volatile private var inFlight = false
    @Volatile private var fixtureMode = false
    @Volatile private var lastFailAtMs = 0L
    @Volatile private var lastFailLat: Double? = null
    @Volatile private var lastFailLon: Double? = null

    val listeners = CopyOnWriteArrayList<() -> Unit>()

    private fun notifyListeners() {
        listeners.forEach { try { it() } catch (_: Throwable) {} }
    }

    // ---- Pure helpers (unit-tested) ----

    fun haversineKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * r * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }

    fun shouldFetch(
        lastLat: Double?,
        lastLon: Double?,
        lat: Double,
        lon: Double,
        thresholdKm: Double = REFETCH_KM,
    ): Boolean = lastLat == null || lastLon == null || haversineKm(lastLat, lastLon, lat, lon) > thresholdKm

    /**
     * Decides whether a GPS fix should trigger a fetch:
     * - After a failure (NO_NET/ERROR), wait [retryMs] before retrying at the same spot (unless moved > [thresholdKm]).
     * - Otherwise fetch on first fix or after moving > [thresholdKm] from the last successful fetch centre.
     */
    fun dueToFetch(
        state: State,
        lastSuccessLat: Double?,
        lastSuccessLon: Double?,
        lastFailLat: Double?,
        lastFailLon: Double?,
        lastFailAtMs: Long,
        lat: Double,
        lon: Double,
        nowMs: Long,
        thresholdKm: Double = REFETCH_KM,
        retryMs: Long = ERROR_RETRY_MS,
    ): Boolean {
        if (state == State.NO_NET || state == State.ERROR) {
            val movedFromFail = lastFailLat != null && lastFailLon != null &&
                haversineKm(lastFailLat, lastFailLon, lat, lon) > thresholdKm
            return movedFromFail || (nowMs - lastFailAtMs >= retryMs)
        }
        return shouldFetch(lastSuccessLat, lastSuccessLon, lat, lon, thresholdKm)
    }

    fun evEndpoint(uploadUrl: String, path: String = "/ev"): String? {
        val trimmed = uploadUrl.trim()
        if (!trimmed.startsWith("https://")) return null
        return try {
            URI(trimmed).resolve(path).toString()
        } catch (_: Exception) {
            null
        }
    }

    fun parseAvail(jsonText: String): List<EvAvail> {
        val arr = JSONObject(jsonText).optJSONArray("connectors") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.map {
            EvAvail(it.optString("type", "Type2"), it.optInt("available", 0), it.optInt("total", 0))
        }
    }

    fun availText(list: List<EvAvail>): String =
        if (list.isEmpty()) "ไม่มีข้อมูลหัวว่าง" else list.joinToString(" · ") { "${it.type} ว่าง ${it.available}/${it.total} หัว" }

    /** Panel line for one station's charger availability; fetches when it has `avail` and the line is > 60 s old (failed: > 5 s). */
    private class AvailState(val id: String, val line: String, val atMs: Long, val failed: Boolean)
    @Volatile private var availState: AvailState? = null

    fun availFor(app: Context, avail: String?): String {
        if (avail == null) return "ไม่มีข้อมูลหัวว่าง"
        val now = System.currentTimeMillis()
        val cur = availState
        if (cur != null && cur.id == avail && now - cur.atMs < (if (cur.failed) 5_000 else 60_000)) return cur.line
        val mine = AvailState(avail, if (cur?.id == avail && !cur.failed) cur.line else "กำลังเช็กหัวว่าง…", now, false)
        availState = mine
        val base = evEndpoint(BuildConfig.UPLOAD_URL, "/ev/avail")
        val token = BuildConfig.UPLOAD_TOKEN
        if (base == null || token.isBlank()) { availState = AvailState(avail, "เช็กหัวว่างไม่ได้", now, true); return "เช็กหัวว่างไม่ได้" }
        Thread {
            val got = fetchAvail(avail)
            val ok = got != null; val list = got.orEmpty()
            // one atomic swap: a result for a station no longer shown (or a newer fetch) is dropped
            synchronized(this) {
                if (availState === mine) availState = AvailState(avail, if (ok) availText(list) else "เช็กหัวว่างไม่ได้", System.currentTimeMillis(), !ok)
            }
            log(app, linkedMapOf("avail" to avail, "ok" to ok, "available" to list.sumOf { it.available }, "total" to list.sumOf { it.total }))
            notifyListeners()
        }.start()
        return mine.line
    }

    /** Blocking `/ev/avail` call (counts in the Worker's TomTom cap); null = failed. Not on the main thread. */
    fun fetchAvail(id: String, timeoutMs: Int = 10_000): List<EvAvail>? {
        val base = evEndpoint(BuildConfig.UPLOAD_URL, "/ev/avail") ?: return null
        val token = BuildConfig.UPLOAD_TOKEN.takeIf { it.isNotBlank() } ?: return null
        return try {
            val conn = URL("$base?id=${java.net.URLEncoder.encode(id, "UTF-8")}").openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = timeoutMs; conn.readTimeout = timeoutMs
                conn.setRequestProperty("Authorization", "Bearer $token")
                if (conn.responseCode == 200) parseAvail(conn.inputStream.bufferedReader().use { it.readText() }) else null
            } finally { conn.disconnect() }
        } catch (_: Throwable) { null }
    }

    fun parseStations(jsonText: String): List<EvStation> {
        val trimmed = jsonText.trim()
        val arr = if (trimmed.startsWith("[")) JSONArray(trimmed) else JSONObject(trimmed).optJSONArray("stations") ?: JSONArray()
        val out = ArrayList<EvStation>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val lat = o.optDouble("lat", Double.NaN)
            val lon = o.optDouble("lon", Double.NaN)
            if (lat.isNaN() || lon.isNaN()) continue
            val conArr = o.optJSONArray("connectors")
            val connectors = if (conArr != null) {
                (0 until conArr.length()).mapNotNull { j ->
                    conArr.optJSONObject(j)?.let { c ->
                        EvConnector(c.optString("type", "Type2"), c.optDouble("kw", 0.0).let { if (it.isNaN()) 0.0 else it })
                    }
                }
            } else emptyList()
            val maxKw = o.optDouble("maxKw", 0.0).let { if (it.isNaN() || it < 0) 0.0 else it }
            val distKm = o.optDouble("distKm", 0.0).let { if (it.isNaN() || it < 0) 0.0 else it }
            out.add(
                EvStation(
                    id = o.optString("id", "$lat,$lon"),
                    name = o.optString("name", ""),
                    brand = o.optString("brand", ""),
                    address = o.optString("address", ""),
                    lat = lat,
                    lon = lon,
                    distKm = distKm,
                    maxKw = maxKw,
                    dc = o.optBoolean("dc", false),
                    connectors = connectors,
                    avail = o.optString("avail", "").ifBlank { null },
                )
            )
        }
        return out
    }

    fun toMapJson(stations: List<EvStation>): String {
        val arr = JSONArray()
        for (s in stations) {
            arr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("name", s.name)
                    .put("brand", s.brand)
                    .put("lat", s.lat)
                    .put("lon", s.lon)
                    .put("distKm", s.distKm)
                    .put("maxKw", s.maxKw)
                    .put("dc", s.dc)
            )
        }
        return arr.toString()
    }

    fun filterStations(list: List<EvStation>, f: EvFilter): List<EvStation> = when (f) {
        EvFilter.ALL -> list
        EvFilter.AC -> list.filter { !it.dc }
        EvFilter.DC -> list.filter { it.dc }
    }

    fun emptyFilterText(f: EvFilter): String? =
        if (f == EvFilter.ALL) null else "ไม่มีสถานี ${f.label} ในรัศมี"

    fun nearest(stations: List<EvStation>, lat: Double?, lon: Double?, limit: Int = LIST_LIMIT): List<EvStation> {
        val list = if (lat != null && lon != null) {
            stations.map { s ->
                val d = (haversineKm(lat, lon, s.lat, s.lon) * 100.0).roundToInt() / 100.0
                s.copy(distKm = d)
            }
        } else stations
        return list.sortedBy { it.distKm }.take(limit)
    }

    fun formatKw(kw: Double): String = when {
        kw <= 0.0 -> "ไม่ทราบ kW"
        kw == kw.toLong().toDouble() -> "${kw.toLong()} kW"
        else -> "${"%.1f".format(Locale.US, kw)} kW"
    }

    fun formatDist(km: Double): String = "${"%.1f".format(Locale.US, km)} กม."

    fun ageText(fetchedAtMs: Long, nowMs: Long): String {
        if (fetchedAtMs <= 0L) return ""
        val sec = ((nowMs - fetchedAtMs).coerceAtLeast(0L)) / 1000L
        return when {
            sec < 60L -> "เมื่อสักครู่"
            sec < 3600L -> "${sec / 60L} นาทีที่แล้ว"
            else -> "${sec / 3600L} ชม.ที่แล้ว"
        }
    }

    fun navUri(lat: Double, lon: Double): String =
        "google.navigation:q=${"%.6f".format(Locale.US, lat)},${"%.6f".format(Locale.US, lon)}&mode=d"

    fun isDcConnector(c: EvConnector): Boolean =
        c.kw >= 43.0 || c.type.equals("CCS", true) || c.type.equals("CHAdeMO", true)

    /** Groups identical connectors into `(isDc, label)` chips, e.g. `"DC CCS 120 kW ×2"`. */
    fun connectorChips(connectors: List<EvConnector>): List<Pair<Boolean, String>> {
        if (connectors.isEmpty()) return emptyList()
        data class Key(val dc: Boolean, val type: String, val kw: Double)
        val counts = LinkedHashMap<Key, Int>()
        for (c in connectors) {
            val k = Key(isDcConnector(c), c.type.ifBlank { "Type2" }, c.kw)
            counts[k] = (counts[k] ?: 0) + 1
        }
        return counts.entries.map { (k, count) ->
            val cur = if (k.dc) "DC" else "AC"
            val kwStr = formatKw(k.kw)
            val mult = if (count > 1) " ×$count" else ""
            k.dc to "$cur ${k.type} $kwStr$mult"
        }
    }

    fun statusText(snap: Snapshot, switchOn: Boolean, hasGps: Boolean, nowMs: Long): String? {
        if (!switchOn) return null
        return when (snap.state) {
            State.LOADING -> "กำลังหาสถานี…"
            State.NO_NET -> if (snap.stations.isNotEmpty() && snap.fetchedAtMs > 0L) {
                "ไม่มีเน็ต · แสดงผลล่าสุด (${ageText(snap.fetchedAtMs, nowMs)})"
            } else {
                "ไม่มีเน็ต"
            }
            State.ERROR -> if (snap.stations.isNotEmpty() && snap.fetchedAtMs > 0L) {
                "โหลดไม่สำเร็จ (${snap.error ?: "error"}) · แสดงผลล่าสุด (${ageText(snap.fetchedAtMs, nowMs)})"
            } else {
                "โหลดไม่สำเร็จ (${snap.error ?: "error"})"
            }
            State.EMPTY -> "ไม่พบสถานีใน 25 กม."
            State.OK -> "อัปเดต ${ageText(snap.fetchedAtMs, nowMs)} · โหลดใหม่ทุก 3 กม."
            State.IDLE, State.WAITING_GPS -> if (hasGps) "กำลังหาสถานี…" else "รอ GPS…"
        }
    }

    // ---- Runtime fetch lifecycle ----

    fun onFilterChanged(ctx: Context, filter: EvFilter) {
        log(ctx.applicationContext, linkedMapOf("filter" to filter.name))
        notifyListeners()
    }

    fun onSwitchChanged(ctx: Context, on: Boolean) {
        val app = ctx.applicationContext
        log(app, linkedMapOf("switch" to on))
        if (!on) {
            fixtureMode = false
            lastFailAtMs = 0L
            lastFailLat = null
            lastFailLon = null
            snapshot = Snapshot(state = State.IDLE, version = snapshot.version + 1)
            notifyListeners()
            return
        }
        val lat = liveLat
        val lon = liveLon
        if (lat == null || lon == null) {
            snapshot = snapshot.copy(state = State.WAITING_GPS, version = snapshot.version + 1)
            notifyListeners()
        } else {
            onLocation(app, lat, lon)
        }
    }

    fun onLocation(ctx: Context, lat: Double, lon: Double) {
        val app = ctx.applicationContext
        liveLat = lat
        liveLon = lon
        if (!Prefs.evStations(app) || fixtureMode || inFlight) return
        val snap = snapshot
        val now = System.currentTimeMillis()
        if (!dueToFetch(snap.state, snap.lastLat, snap.lastLon, lastFailLat, lastFailLon, lastFailAtMs, lat, lon, now)) return
        startFetch(app, lat, lon)
    }

    /** Retries a failed fetch immediately (e.g. when the user opens the EV screen). */
    fun retryIfNeeded(ctx: Context) {
        val app = ctx.applicationContext
        if (!Prefs.evStations(app) || fixtureMode || inFlight) return
        val lat = liveLat ?: return
        val lon = liveLon ?: return
        val snap = snapshot
        if (snap.state == State.NO_NET || snap.state == State.ERROR || snap.state == State.WAITING_GPS || snap.state == State.IDLE) {
            startFetch(app, lat, lon)
        }
    }

    fun applyFixture(ctx: Context, jsonText: String) {
        val app = ctx.applicationContext
        val list = parseStations(jsonText)
        fixtureMode = true
        val now = System.currentTimeMillis()
        snapshot = Snapshot(
            state = if (list.isEmpty()) State.EMPTY else State.OK,
            stations = list,
            fetchedAtMs = now,
            lastLat = liveLat,
            lastLon = liveLon,
            error = null,
            version = snapshot.version + 1,
        )
        log(app, linkedMapOf("fixture" to true, "count" to list.size))
        notifyListeners()
    }

    internal fun hasNetwork(ctx: Context): Boolean = try {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    } catch (_: Throwable) {
        true
    }

    private fun recordFailure(lat: Double, lon: Double) {
        lastFailAtMs = System.currentTimeMillis()
        lastFailLat = lat
        lastFailLon = lon
    }

    private fun startFetch(app: Context, lat: Double, lon: Double) {
        val base = evEndpoint(BuildConfig.UPLOAD_URL)
        val token = BuildConfig.UPLOAD_TOKEN
        if (base == null || token.isBlank()) {
            recordFailure(lat, lon)
            snapshot = snapshot.copy(state = State.ERROR, error = "not configured", version = snapshot.version + 1)
            log(app, linkedMapOf("ok" to false, "err" to "not_configured"))
            notifyListeners()
            return
        }
        if (!hasNetwork(app)) {
            recordFailure(lat, lon)
            snapshot = snapshot.copy(state = State.NO_NET, error = "no_net", version = snapshot.version + 1)
            log(app, linkedMapOf("ok" to false, "err" to "no_net"))
            notifyListeners()
            return
        }
        inFlight = true
        snapshot = snapshot.copy(state = State.LOADING, error = null, version = snapshot.version + 1)
        notifyListeners()

        Thread {
            try {
                val url = URL("$base?lat=${"%.5f".format(Locale.US, lat)}&lon=${"%.5f".format(Locale.US, lon)}")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 10_000
                    readTimeout = 15_000
                    setRequestProperty("Authorization", "Bearer $token")
                }
                try {
                    val code = conn.responseCode
                    if (code != 200) {
                        recordFailure(lat, lon)
                        if (Prefs.evStations(app) && !fixtureMode) {
                            snapshot = snapshot.copy(state = State.ERROR, error = "HTTP $code", version = snapshot.version + 1)
                            notifyListeners()
                        }
                        log(app, linkedMapOf("ok" to false, "http" to code, "lat" to lat, "lon" to lon))
                        return@Thread
                    }
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    val list = parseStations(body)
                    val now = System.currentTimeMillis()
                    lastFailAtMs = 0L; lastFailLat = null; lastFailLon = null
                    if (Prefs.evStations(app) && !fixtureMode) {
                        snapshot = Snapshot(
                            state = if (list.isEmpty()) State.EMPTY else State.OK,
                            stations = list,
                            fetchedAtMs = now,
                            lastLat = lat,
                            lastLon = lon,
                            error = null,
                            version = snapshot.version + 1,
                        )
                        notifyListeners()
                    }
                    log(app, linkedMapOf("ok" to true, "count" to list.size, "lat" to lat, "lon" to lon))
                } finally {
                    conn.disconnect()
                }
            } catch (e: IOException) {
                recordFailure(lat, lon)
                if (Prefs.evStations(app) && !fixtureMode) {
                    snapshot = snapshot.copy(state = State.NO_NET, error = e.javaClass.simpleName, version = snapshot.version + 1)
                    notifyListeners()
                }
                log(app, linkedMapOf("ok" to false, "err" to e.javaClass.simpleName, "msg" to (e.message ?: "")))
            } catch (t: Throwable) {
                recordFailure(lat, lon)
                if (Prefs.evStations(app) && !fixtureMode) {
                    snapshot = snapshot.copy(state = State.ERROR, error = t.javaClass.simpleName, version = snapshot.version + 1)
                    notifyListeners()
                }
                log(app, linkedMapOf("ok" to false, "err" to t.javaClass.simpleName, "msg" to (t.message ?: "")))
            } finally {
                inFlight = false
            }
        }.start()
    }

    fun log(ctx: Context, fields: Map<String, Any?>) {
        val app = ctx.applicationContext
        ProbeLog.post(app, "ev", fields)
    }
}
