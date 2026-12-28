package app.ojapp

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Owner only: per-wheel pressure snapshot the owner's Worker keeps from HA-Carlinko (`GET /owner/tpms`).
 * Cloud data, shown only when the owner opens it; the car's own 327684/95 warning (Telemetry / StatusPills) stays the
 * offline authority and never reads from here.
 */
object OwnerTpms {
    data class Snap(val at: Long, val online: Boolean?, val kpa: List<Double?>)

    sealed interface Res {
        data class Ok(val s: Snap) : Res
        object None : Res // 404: the Worker has no snapshot
        data class Err(val why: String) : Res
    }

    enum class Unit(val label: String) {
        PSI("PSI"), KPA("kPa"), BAR("bar");
        companion object { fun of(s: String?) = entries.firstOrNull { it.name == s } ?: PSI }
    }

    // shortcut: fixed 1 h; Carlinko's real update interval is unknown, tune once car logs show it
    const val STALE_MS = 3_600_000L
    private const val PREFS = "owner_tpms" // own file: Backup copies only "ojapp", so this never leaves the car

    /** Exact `{"at":ms,"online":bool|null,"kpa":[FL,FR,RL,RR]}`, each kPa 1..350 or null; anything else throws. */
    fun parse(json: String): Snap {
        val o = JSONObject(json)
        require(o.length() == 3 && o.has("at") && o.has("online") && o.has("kpa")) { "keys" }
        val at = o.get("at")
        require((at is Int || at is Long) && (at as Number).toLong() > 0) { "at" }
        val on = o.get("online")
        require(on is Boolean || on == JSONObject.NULL) { "online" }
        val a = o.get("kpa") as? JSONArray ?: throw IllegalArgumentException("kpa")
        require(a.length() == 4) { "kpa" }
        val kpa = (0 until 4).map { i ->
            val v = a.get(i)
            if (v == JSONObject.NULL) null
            else (v as? Number)?.toDouble()?.takeIf { it in 1.0..350.0 } ?: throw IllegalArgumentException("kpa")
        }
        return Snap((at as Number).toLong(), on as? Boolean, kpa)
    }

    fun result(code: Int, body: String?): Res = when (code) {
        200 -> runCatching { Res.Ok(parse(body.orEmpty())) }.getOrElse { Res.Err("ข้อมูลผิดรูปแบบ") }
        404 -> Res.None
        401, 403 -> Res.Err("สิทธิ์ไม่ผ่าน")
        in 300..399 -> Res.Err("ถูกเปลี่ยนเส้นทาง (ไม่ส่งต่อ)")
        else -> Res.Err("HTTP $code")
    }

    fun endpoint(uploadUrl: String) = EvStations.evEndpoint(uploadUrl, "/owner/tpms")

    fun fmt(kpa: Double?, u: Unit): String = when {
        kpa == null -> "ไม่มีข้อมูล"
        u == Unit.KPA -> "${kpa.roundToInt()} kPa"
        u == Unit.PSI -> "${(kpa * 0.1450377).roundToInt()} PSI"
        else -> String.format(Locale.US, "%.1f bar", kpa / 100)
    }

    /** Row note from the cache only (no network). */
    fun summary(c: Context, now: Long = System.currentTimeMillis()): String {
        val s = cached(c) ?: return "แตะเพื่อดู"
        // Keep the row short enough for the full label, including when a wheel is missing.
        return when {
            s.at > now + 60_000 -> "เช็กเวลารถ"
            now - s.at > STALE_MS -> "ค่าเดิมเกิน 1 ชม."
            else -> "HA · ${TpmsPanel.age(now - s.at)}"
        }
    }

    fun encode(s: Snap): String = JSONObject().put("at", s.at).put("online", s.online ?: JSONObject.NULL)
        .put("kpa", JSONArray(s.kpa.map { it ?: JSONObject.NULL })).toString()

    fun p(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE) // StatusPills listens for unit and snapshot changes
    fun unit(c: Context) = Unit.of(p(c).getString("unit", null))
    fun setUnit(c: Context, u: Unit) = p(c).edit().putString("unit", u.name).apply()
    fun cached(c: Context): Snap? = p(c).getString("snap", null)?.let { runCatching { parse(it) }.getOrNull() }

    /** Blocking GET; call off the main thread. Stores the snapshot on success. Never logs the URL, token or body. */
    @Synchronized // Serialize overlapping opens so an older response cannot replace a newer cache.
    fun fetch(c: Context, timeoutMs: Int = 10_000): Res {
        if (Edition.PUBLIC) return Res.Err("ไม่มีในรุ่นนี้")
        val url = endpoint(BuildConfig.UPLOAD_URL)
        val token = BuildConfig.UPLOAD_TOKEN
        if (url == null || token.isBlank()) return Res.Err("ยังไม่ได้ตั้งค่า")
        val r = try {
            val conn = URL(url).openConnection() as HttpURLConnection
            try {
                conn.instanceFollowRedirects = false // the bearer must never follow a redirect
                conn.useCaches = false
                conn.connectTimeout = timeoutMs; conn.readTimeout = timeoutMs
                conn.setRequestProperty("Authorization", "Bearer $token")
                val code = conn.responseCode
                result(code, if (code == 200) conn.inputStream.bufferedReader().use { r ->
                    buildString { val buf = CharArray(1024); while (length <= 4096) { val n = r.read(buf); if (n < 0) break; append(buf, 0, n) } } // capped: an over-long body fails parse
                } else null)
            } finally { conn.disconnect() }
        } catch (_: Throwable) { Res.Err("เชื่อมต่อไม่ได้") }
        if (r is Res.Ok) p(c).edit().putString("snap", encode(r.s)).apply()
        return r
    }
}
