package app.ojapp

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.os.SystemClock
import java.io.File
import java.security.MessageDigest

class MapFile(val file: String, val bytes: Long, val sha256: String, val maxzoom: Int)

/** Plan 009: the Thailand PMTiles file for the gauge map. Wi-Fi only, resumable (.part + HTTP Range), SHA-256 checked, served to the WebView by MapSpikeService. */
object OfflineMap {
    const val URL_BASE = "${Updater.BASE}/maps"
    private const val MIN_FREE_EXTRA = 200_000_000L
    private val NAME_RE = Regex("""^thailand-\d{8}-z\d{1,2}\.pmtiles$""")
    private val SHA_RE = Regex("^[0-9a-fA-F]{64}$")
    private val main = Handler(Looper.getMainLooper())
    @Volatile var running = false
    @Volatile private var lastAuto = 0L

    // shortcut: regex parse assumes flat map.json with no escaped quotes, fine for our own file (same as Updater.parse).
    fun parse(json: String): MapFile? {
        fun s(k: String) = Regex("\"$k\"\\s*:\\s*\"([^\"]*)\"").find(json)?.groupValues?.get(1)
        fun n(k: String) = Regex("\"$k\"\\s*:\\s*(\\d+)").find(json)?.groupValues?.get(1)
        val file = s("file")?.takeIf { NAME_RE.matches(it) } ?: return null
        val sha = s("sha256")?.takeIf { SHA_RE.matches(it) } ?: return null
        val bytes = n("bytes")?.toLongOrNull()?.takeIf { it > 0 } ?: return null
        return MapFile(file, bytes, sha, n("maxzoom")?.toIntOrNull() ?: return null)
    }

    /** "bytes=a-b" / "bytes=a-" clamped to a file of [size] bytes; null when absent, malformed or unsatisfiable. */
    fun parseRange(header: String?, size: Long): LongRange? {
        val m = Regex("^bytes=(\\d+)-(\\d*)$").find(header?.trim() ?: return null) ?: return null
        val a = m.groupValues[1].toLongOrNull() ?: return null
        val b = if (m.groupValues[2].isEmpty()) size - 1 else minOf(m.groupValues[2].toLongOrNull() ?: return null, size - 1)
        return if (a in 0..b) a..b else null
    }

    fun dir(ctx: Context) = File(ctx.filesDir, "maps")

    /** The verified file: a *.pmtiles with its `.ok` marker next to it (written only after the SHA matched). */
    fun current(ctx: Context): File? = dir(ctx).listFiles { f -> f.name.endsWith(".pmtiles") && File(f.path + ".ok").exists() }?.maxByOrNull { it.name } // newest name wins while the old file is still being deleted

    /** "20261125" from a map file name, null when it is not one. */
    fun dateOf(file: String?): String? = file?.takeIf { NAME_RE.matches(it) }?.substring(9, 17)

    /** #66: [latest] is a valid map name, differs from [cur] and has a later date. cur == null (no map yet) counts as older. Pure. */
    fun isNewer(latest: String, cur: String?): Boolean {
        val l = dateOf(latest) ?: return false
        if (cur == null) return true
        if (latest == cur) return false
        return l > (dateOf(cur) ?: return false)
    }

    private val MONTHS get() = tr("Jan,Feb,Mar,Apr,May,Jun,Jul,Aug,Sep,Oct,Nov,Dec", "ม.ค.,ก.พ.,มี.ค.,เม.ย.,พ.ค.,มิ.ย.,ก.ค.,ส.ค.,ก.ย.,ต.ค.,พ.ย.,ธ.ค.").split(",")
    /** "thailand-20261125-z13.pmtiles" -> "25 พ.ย. 2026" (Gregorian year, as the owner asked); null for anything else. Pure. */
    fun thaiDate(file: String?): String? {
        val d = dateOf(file) ?: return null
        val m = d.substring(4, 6).toInt(); val day = d.substring(6, 8).toInt()
        if (m !in 1..12 || day !in 1..31) return null
        return "$day ${MONTHS[m - 1]} ${d.substring(0, 4)}"
    }

    /** ProbeLog row event map_update (no location data). Own thread: callers may be on the main thread. */
    fun log(ctx: Context, what: String, file: String? = null, note: String? = null) {
        ProbeLog.post(ctx, "map_update", mapOf("what" to what, "file" to file, "note" to note))
    }

    private const val DAY_MS = 24 * 3600_000L
    @Volatile private var checking = false

    /**
     * #66: fetch map.json (148 bytes, any network) at most once a day (force = ignore that) and tell [done] on the main thread
     * with the newer map, or null (+ failed). Non-force stays silent: no callback unless a newer map needs asking.
     * A file the owner chose to wait for ([Prefs.mapWanted]) downloads by itself once on unmetered Wi-Fi.
     * No map yet: only a forced check reports; the automatic first download is start(auto = true).
     */
    fun check(ctx0: Context, force: Boolean, done: (MapFile?, Boolean) -> Unit) {
        val ctx = ctx0.applicationContext
        val now = System.currentTimeMillis()
        val wanted = Prefs.mapWanted(ctx)
        val last = Prefs.mapCheckAt(ctx)
        val due = now - last >= DAY_MS || now < last
        if (checking || (!force && (running || !(due || (wanted != null && unmeteredWifi(ctx)))))) return
        checking = true
        Thread {
            try {
                val mf = try { c0Latest() } catch (_: Exception) { null }
                if (mf == null) { log(ctx, "fail", note = "check"); if (force) main.post { done(null, true) }; return@Thread }
                Prefs.setMapCheckAt(ctx, now)
                val cur = current(ctx)?.name
                log(ctx, "check", mf.file, cur)
                if (!isNewer(mf.file, cur) || (cur == null && !force)) {
                    if (cur == mf.file) Prefs.setMapWanted(ctx, null)
                    if (force) main.post { done(null, false) }
                    return@Thread
                }
                log(ctx, "found", mf.file, cur)
                if (!force && wanted == mf.file) { if (unmeteredWifi(ctx)) start(ctx, auto = false) } // already chosen: silent on Wi-Fi, no second question
                else if (!running) main.post { done(mf, false) }
            } finally { checking = false }
        }.start()
    }

    private fun c0Latest(): MapFile? {
        val c0 = Updater.open("$URL_BASE/map.json")
        return try { check(c0.responseCode == 200) { "map.json HTTP ${c0.responseCode}" }; parse(c0.inputStream.bufferedReader().readText()) } finally { c0.disconnect() }
    }

    /** Owner 2026-11-26: Wi-Fi only. A phone hotspot reports metered, so it does not count; any cellular transport does not either. */
    fun unmeteredWifi(ctx: Context): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val c = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) && !c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
    }

    /**
     * Background download with progress and the result in the car's status bar (StatusPills.say). auto = started by opening OJApp:
     * silent without Wi-Fi, at most one try per 10 min and never again in this process after a bad SHA. Success turns the offline map on.
     */
    fun start(ctx0: Context, auto: Boolean, allowMetered: Boolean = false) {
        val ctx = ctx0.applicationContext
        if (running) return
        if (auto) {
            val now = SystemClock.elapsedRealtime()
            if (current(ctx) != null || (lastAuto != 0L && now - lastAuto < 600_000)) return
            if (!unmeteredWifi(ctx)) return
            lastAuto = now
        } else if (!allowMetered && !unmeteredWifi(ctx)) { say(ctx, tr("Connect to Wi-Fi first (the offline map does not download over mobile data)", "ต่อ Wi-Fi ก่อน (แผนที่ออฟไลน์ไม่โหลดผ่านเน็ตมือถือ)"), "!"); return }
        running = true
        val upd = current(ctx) != null // an update: the old file stays in use until the new one verifies
        Thread {
            val r = try { download(ctx, allowMetered) { say(ctx, it, "…", 3000) } } catch (e: Exception) { "Map download stopped: ${e.message} (resumes on Wi-Fi)" }
            running = false
            if (r.contains("mismatch")) lastAuto = Long.MAX_VALUE / 2
            if (r == READY) {
                Prefs.setMapWanted(ctx, null)
                if (!upd) Prefs.setOfflineMap(ctx, true)
                else if (Prefs.offlineMap(ctx)) main.post { MapSpikeService.restart(ctx) } // the running gauge map re-reads the new file
                log(ctx, "ready", current(ctx)?.name)
            } else if (!r.startsWith("Offline map up")) log(ctx, "fail", note = r)
            say(ctx, if (r == READY) (if (upd) tr("New map is ready", "แผนที่ใหม่พร้อมแล้ว") else tr("Offline map is ready · used the next time the cluster map opens", "แผนที่ออฟไลน์พร้อมแล้ว · ใช้ตอนเปิดแผนที่หน้าปัดครั้งหน้า")) else r, if (r == READY || r.startsWith("Offline map up")) "✓" else "!", 8000)
        }.start()
    }

    private const val READY = "Offline map ready"
    private fun say(ctx: Context, text: String, mark: String, ms: Long = 6000) {
        Updater.status = text
        val color = when (mark) { "✓" -> 0xFF3DDC84; "…" -> 0xFFFFC400; else -> 0xFFFF5252 }.toInt()
        main.post { StatusPills.say(text, mark, color, ms) }
    }

    /** Blocking, off the main thread. Throws on a network error and keeps the .part file so the next try resumes. */
    fun download(ctx: Context, allowMetered: Boolean = false, progress: (String) -> Unit): String {
        val c0 = Updater.open("$URL_BASE/map.json")
        val mf = try { check(c0.responseCode == 200) { "map.json HTTP ${c0.responseCode}" }; parse(c0.inputStream.bufferedReader().readText()) } finally { c0.disconnect() }
            ?: return "Bad map.json"
        if (current(ctx)?.name == mf.file) return "Offline map up to date"
        val dir = dir(ctx).apply { mkdirs() }
        val part = File(dir, mf.file + ".part")
        dir.listFiles { f -> f.name.endsWith(".part") && f.name != part.name }?.forEach { it.delete() } // a part of an older map
        var have = if (part.exists()) part.length() else 0L
        if (have > mf.bytes) { part.delete(); have = 0 }
        val need = mf.bytes - have + MIN_FREE_EXTRA
        if (StatFs(ctx.filesDir.path).availableBytes < need)
            return if (current(ctx) != null) tr("Not enough space for the new map (need ${need / 1_000_000} MB)", "ที่ว่างไม่พอโหลดแผนที่ใหม่ (ต้องการ ${need / 1_000_000} MB)") else "Not enough space (need ${need / 1_000_000} MB)"
        log(ctx, "start", mf.file, current(ctx)?.name)
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(65536)
        if (have > 0) part.inputStream().use { i -> while (true) { val n = i.read(buf); if (n < 0) break; md.update(buf, 0, n) } }
        if (have < mf.bytes) {
            val c = Updater.open("$URL_BASE/${mf.file}").apply {
                setRequestProperty("Accept-Encoding", "identity") // gzip would break Range and Content-Length
                if (have > 0) setRequestProperty("Range", "bytes=$have-")
            }
            try {
                val code = c.responseCode
                check(code == 206 || code == 200) { "map HTTP $code" }
                if (code == 200 && have > 0) { md.reset(); have = 0 } // server ignored Range: start over
                var pct = -1; var checked = SystemClock.elapsedRealtime()
                java.io.FileOutputStream(part, have > 0).use { o -> c.inputStream.use { i ->
                    while (true) {
                        val n = i.read(buf); if (n < 0) break
                        md.update(buf, 0, n); o.write(buf, 0, n); have += n
                        val p = (have * 100 / mf.bytes).toInt()
                        if (p != pct) { pct = p; progress("Map download $p%") }
                        val now = SystemClock.elapsedRealtime()
                        if (now - checked > 1000) { checked = now; if (!allowMetered && !unmeteredWifi(ctx)) return "Map download paused: no Wi-Fi (resumes on Wi-Fi)" }
                    }
                } }
            } finally { c.disconnect() }
        }
        if (part.length() != mf.bytes) return "Map download incomplete ${part.length() / 1_000_000} of ${mf.bytes / 1_000_000} MB (resumes on Wi-Fi)"
        if (!Updater.shaMatches(md.digest().joinToString("") { "%02x".format(it) }, mf.sha256)) { part.delete(); return "Map SHA-256 mismatch, discarded" }
        val f = File(dir, mf.file)
        check(part.renameTo(f)) { "rename failed" }
        File(f.path + ".ok").createNewFile()
        // markers first: current() never sees an old .ok next to a half-deleted file
        dir.listFiles { x -> x.name != f.name && x.name != f.name + ".ok" }?.sortedByDescending { it.name.endsWith(".ok") }?.forEach { it.delete() }
        return READY
    }
}
