package app.ojapp

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** #59: settings + trips copied to the private R2 bucket via the Worker's PUT/GET /backup, restored after a reinstall. */
object Backup {
    /** Device / session state: never written to a backup and never restored from one. */
    val EXCLUDE = setOf("tbtSession", "skippedUpdate", "mapCheckAt", "mapWanted", "serviceMode", "serviceSnapshot",
        "dockHidden", "hvacPanelHeal", "favOrig", "freeformOrig", "bubbleX2", "bubbleY2",
        "tgOutbox", "tgParking", "tgParkScrub") // queued Telegram texts may hold a parking link; the opt-in is this car's own consent
    private const val MAX_BYTES = 256 * 1024
    const val STALE_MS = 7 * 24 * 3_600_000L
    private const val PREFS = "ojapp"
    private const val TRIPS = "trip_store"

    data class Decoded(val at: Long, val prefs: Map<String, Any>, val trips: Map<String, Any>)

    @Volatile var restoreChecked = false

    private fun enc(x: Map<String, *>) = JSONObject().also { o ->
        for ((k, v) in x) {
            if (k in EXCLUDE) continue
            val e = when (v) {
                is Boolean -> "b" to v
                is Int -> "i" to v
                is Long -> "l" to v
                is Float -> "f" to v.toDouble()
                is String -> "s" to v
                is Set<*> -> "ss" to JSONArray(v.map { it.toString() })
                else -> continue
            }
            o.put(k, JSONObject().put("t", e.first).put("v", e.second))
        }
    }

    fun encode(prefs: Map<String, *>, trips: Map<String, *>, at: Long): String =
        JSONObject().put("v", 1).put("at", at).put("prefs", enc(prefs)).put("trips", enc(trips)).toString()

    private fun dec(o: JSONObject): Map<String, Any> {
        val m = LinkedHashMap<String, Any>()
        for (k in o.keys()) {
            if (k in EXCLUDE) continue
            val e = o.getJSONObject(k)
            m[k] = when (e.getString("t")) {
                "b" -> e.getBoolean("v")
                "i" -> e.getInt("v")
                "l" -> e.getLong("v")
                "f" -> e.getDouble("v").toFloat()
                "s" -> e.getString("v")
                "ss" -> e.getJSONArray("v").let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }
                else -> throw IllegalArgumentException("type")
            }
        }
        return m
    }

    /** Null when malformed or not version 1. */
    fun decode(s: String): Decoded? = try {
        val o = JSONObject(s)
        if (o.getInt("v") != 1) null else Decoded(o.getLong("at"), dec(o.getJSONObject("prefs")), dec(o.getJSONObject("trips")))
    } catch (_: Exception) { null }

    private fun url(): String? {
        val u = BuildConfig.UPLOAD_URL
        return if (u.startsWith("https://") && BuildConfig.UPLOAD_TOKEN.isNotEmpty()) u.removeSuffix("/upload") + "/backup" else null
    }

    private fun log(c: Context, what: String, code: Int) {
        try { ProbeLog.append(c, ProbeJson.row(System.currentTimeMillis(), "backup", linkedMapOf("what" to what, "code" to code))) } catch (_: Throwable) {}
    }

    /** The JSON to upload, read now (call before switches change). Cheap, any thread.
     *  The `wifi_manual` prefs file (tap-to-join Wi-Fi passwords) is deliberately NOT backed up: passwords must not leave the car. */
    fun snapshot(c: Context): String = encode(
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).all,
        c.getSharedPreferences(TRIPS, Context.MODE_PRIVATE).all, System.currentTimeMillis())

    /** Blocking; off the main thread. Returns a status line. */
    fun send(c: Context, body: String): String {
        val u = url() ?: return "backup not configured"
        val bytes = body.toByteArray()
        if (bytes.size > MAX_BYTES) { log(c, "put", 413); return "backup ใหญ่เกิน 256 KB (${bytes.size} B)" }
        val code = try {
            val h = URL(u).openConnection() as HttpURLConnection
            try {
                h.requestMethod = "PUT"; h.doOutput = true; h.connectTimeout = 15000; h.readTimeout = 30000
                h.setRequestProperty("Authorization", "Bearer ${BuildConfig.UPLOAD_TOKEN}")
                h.setRequestProperty("Content-Type", "application/json")
                h.setFixedLengthStreamingMode(bytes.size)
                h.outputStream.use { it.write(bytes) }
                h.responseCode
            } finally { h.disconnect() }
        } catch (_: Exception) { -1 }
        log(c, "put", code)
        if (code != 201) return "สำรองไม่สำเร็จ: HTTP $code"
        Prefs.setBackupAt(c, System.currentTimeMillis())
        return "สำรองแล้ว"
    }

    /** Blocking; off the main thread. */
    fun upload(c: Context): String = send(c, snapshot(c))

    /** Blocking; off the main thread. HTTP code (-1 = exception) and the parsed backup (only on 200 with a valid body). */
    fun download(c: Context): Pair<Int, Decoded?> {
        val u = url() ?: return -1 to null
        return try {
            val h = URL(u).openConnection() as HttpURLConnection
            try {
                h.connectTimeout = 15000; h.readTimeout = 30000
                h.setRequestProperty("Authorization", "Bearer ${BuildConfig.UPLOAD_TOKEN}")
                val code = h.responseCode
                log(c, "get", code)
                code to (if (code != 200) null else decode(h.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }))
            } finally { h.disconnect() }
        } catch (_: Exception) { -1 to null }
    }

    enum class Action { NONE, UPLOAD, ASK_RESTORE }

    /** What to do at app start. [getCode] = the GET /backup status, only fetched when [backupAt] == 0 (never backed up from this install).
     *  Upload only when the server said 404 (no backup at all); any other failure does nothing, so a backup is never overwritten unseen. Pure. */
    fun startAction(backupAt: Long, now: Long, getCode: Int?, hasBackup: Boolean): Action = when {
        backupAt == 0L -> when { getCode == 404 -> Action.UPLOAD; getCode == 200 && hasBackup -> Action.ASK_RESTORE; else -> Action.NONE }
        now - backupAt > STALE_MS -> Action.UPLOAD
        else -> Action.NONE
    }

    /** Puts each key back (no clear, so device keys that were excluded survive). */
    fun apply(c: Context, d: Decoded) {
        fun put(name: String, m: Map<String, Any>) {
            val e = c.getSharedPreferences(name, Context.MODE_PRIVATE).edit()
            for ((k, v) in m) if (k !in EXCLUDE) when (v) {
                is Boolean -> e.putBoolean(k, v); is Int -> e.putInt(k, v); is Long -> e.putLong(k, v)
                is Float -> e.putFloat(k, v); is String -> e.putString(k, v)
                is Set<*> -> e.putStringSet(k, v.map { it.toString() }.toSet())
            }
            e.commit()
        }
        put(PREFS, d.prefs); put(TRIPS, d.trips)
        log(c, "apply", 0)
    }
}
