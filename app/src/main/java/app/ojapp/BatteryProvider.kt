package app.ojapp

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The car's battery for the Maps Automotive build (plan 117): `content://app.ojapp.battery/soc` answers one row,
 * `soc` (dashboard percent) and `elapsed` (SystemClock.elapsedRealtime of the car read). No row = no reading; never a
 * guessed percent. Read-only, and only for that Maps package. Each query reads the car again (CarInfo 327682/44) unless
 * the last read is under 5 s old.
 * `content://app.ojapp.battery/ev` answers the nationwide DC charger list C5 App already keeps for trip planning
 * (`TripPlan.stations`, the community My Maps list compiled by Piyamate Wisanuvej): `lat`, `lon`, `label`, `color`, `dc`,
 * nearest to the car first, for that build's badges on the map. No rows while its own switch (`Prefs.evMapsBadges`, default on) is off. TomTom's list
 * stays on the driver's screen only (owner 2026-12-13). The short name and colour are chosen here, so the brand table
 * changes with a C5 App update, not a Maps rebuild.
 * shortcut: CarInfo answers its last value, so `elapsed` is the time we asked, not the time the car reported it;
 * a car that stopped reporting is not detected. Upgrade when the event's own time is decoded (CarInfoBus.readPayload).
 */
class BatteryProvider : ContentProvider() {
    companion object {
        const val MAPS_AUTO = "app.morphe.android.apps.maps.automotive"
        private const val NEW_ENERGY = 327682
        private const val SOC = 44
        private const val REUSE_MS = 5000L
        private const val WAIT_S = 3L

        fun allowed(caller: String?): Boolean = caller == MAPS_AUTO

        // Own colours and short names, no operator logos. First match wins: the brand starts with the key or has it as a word.
        private val BRANDS = listOf(
            Triple("pea", "PEA", 0x7b2d8e), Triple("volta", "PEA", 0x7b2d8e), Triple("mea", "MEA", 0xe65100),
            Triple("ea", "EA", 0x00963f), Triple("elex", "EleX", 0xb8860b), Triple("ptt", "PTT", 0x1e4fa3),
            Triple("ev station", "PTT", 0x1e4fa3), Triple("evolt", "EVolt", 0x00897b), Triple("shell", "Shell", 0xc62828),
            Triple("sharge", "Sharge", 0x0097a7), Triple("rever", "Rever", 0x37474f), Triple("mg", "MG", 0x8e0000),
            Triple("igreen", "iGreen", 0x558b2f), Triple("i green", "iGreen", 0x558b2f), Triple("charge24", "C24", 0x5d4037),
            Triple("tesla", "Tesla", 0xb71c1c), Triple("gwm", "GWM", 0x424242), Triple("altervim", "Alter", 0x3949ab),
            Triple("ginka", "Ginka", 0xad1457), Triple("galvanic", "Galv", 0x00695c), Triple("onecharge", "One", 0x4527a0),
        )

        /** Short name and opaque colour for a brand; an unknown brand keeps its first word (6 letters) in grey. */
        fun badge(brand: String): Pair<String, Int> {
            val low = brand.trim().lowercase()
            BRANDS.firstOrNull { low.startsWith(it.first) || " ${it.first}" in low }?.let { return it.second to (it.third or 0xff000000.toInt()) }
            return brand.trim().split(Regex("\\s+")).first().take(6).ifEmpty { "EV" } to 0xff455a64.toInt()
        }

        /** One row per station, nearest to the car first (list order with no fix): lat, lon, label (`PEA 120` with a known power), colour, dc 1. */
        fun evRows(stations: List<TripPlan.Dc>, lat: Double?, lon: Double?): List<Array<Any>> =
            (if (lat == null || lon == null) stations else stations.sortedBy { EvStations.haversineKm(lat, lon, it.lat, it.lon) }).map {
                val (name, color) = badge(it.provider)
                arrayOf<Any>(it.lat, it.lon, if (it.kw >= 1) "$name ${it.kw}" else name, color, 1)
            }

        /** Debug builds only: `adb shell setprop debug.c5.soc 80` stands in for the car on the emulator. */
        fun parseDebug(s: String): Double? = s.trim().toDoubleOrNull()?.takeIf { it in 0.0..100.0 }
    }

    @Volatile private var last: Pair<Double, Long>? = null

    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, sort: String?): Cursor {
        if (uri.lastPathSegment == "ev") return ev()
        val out = MatrixCursor(arrayOf("soc", "elapsed"))
        if (!allowed(callingPackage)) return out
        read()?.let { out.addRow(arrayOf<Any>(it.first, it.second)) }
        return out
    }

    @Volatile private var dc: Pair<List<TripPlan.Dc>, Long>? = null

    // Binder thread, so the first read may fetch the list from the Worker; the parsed list is kept for an hour.
    @Volatile private var evSaid = ""

    private fun ev(): Cursor {
        val out = MatrixCursor(arrayOf("lat", "lon", "label", "color", "dc"))
        val ctx = context ?: return out
        val ok = allowed(callingPackage)
        val on = Prefs.evMapsBadges(ctx)
        if (ok && on) {
            val now = SystemClock.elapsedRealtime()
            val list = dc?.takeIf { now - it.second < 3600_000L }?.first
                ?: TripPlan.stations(ctx).also { if (it.isNotEmpty()) dc = it to now }
            evRows(list, EvStations.liveLat, EvStations.liveLon).forEach(out::addRow)
        }
        // Maps asks every 30 s: one row per change, so a car log says why no badge shows.
        val said = "$ok $on ${out.count}"
        if (said != evSaid) { evSaid = said; EvStations.log(ctx, mapOf("what" to "maps", "caller" to ok, "on" to on, "n" to out.count)) }
        return out
    }

    // Binder thread: CarInfoBus answers on the main thread, so waiting here cannot block it.
    private fun read(): Pair<Double, Long>? {
        last?.let { if (SystemClock.elapsedRealtime() - it.second < REUSE_MS) return it }
        val ctx = context ?: return null
        var soc: Double? = if (BuildConfig.DEBUG) parseDebug(debugProp()) else null
        if (soc == null) {
            val done = CountDownLatch(1)
            Handler(Looper.getMainLooper()).post {
                CarInfoBus.get(ctx, NEW_ENERGY, SOC) { v, _ -> soc = v?.let(TripStore::socPct); done.countDown() }
            }
            if (!done.await(WAIT_S, TimeUnit.SECONDS)) return null
        }
        return soc?.let { (it to SystemClock.elapsedRealtime()).also { r -> last = r } }
    }

    private fun debugProp(): String = try {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java, String::class.java)
            .invoke(null, "debug.c5.soc", "") as? String ?: ""
    } catch (_: Throwable) { "" }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0
}
