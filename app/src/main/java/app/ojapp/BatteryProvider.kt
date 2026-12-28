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
import kotlin.math.roundToInt

/**
 * The car's battery for the Maps Automotive build (plan 117): `content://app.ojapp.battery/soc` answers one row,
 * `soc` (dashboard percent) and `elapsed` (SystemClock.elapsedRealtime of the car read). No row = no reading; never a
 * guessed percent. Read-only, and only for that Maps package. Each query reads the car again (CarInfo 327682/44) unless
 * the last read is under 5 s old. Two more columns for Maps' battery card, null when unknown: `outside_c` (outside temperature)
 * and `km_per_pct` (km per 1 % of the battery over the newest trips, [TripStore.kmPerPct]).
 * `content://app.ojapp.battery/ev` answers TomTom's stations around the car (`EvStations`, Worker `/ev`, the EV screen's
 * filter applied; owner 2026-12-18: the community KML list stopped being updated, so it was dropped): `lat`, `lon`, `label`,
 * `color`, `dc`, nearest to the car first, for that build's badges on the map. No rows while its own switch
 * (`Prefs.evMapsBadges`, default on) is off. Maps asks every 30 s, which also feeds the car's position to `EvStations`, so
 * the list follows the car (refetched past 3 km) with the gauge map off. The short name and colour are chosen here, so
 * the brand table changes with a C5 App update, not a Maps rebuild. The nearest DC stations also carry their free plugs (`PTT 120 2/4`).
 * `content://app.ojapp.battery/speed` answers one row, `kmh`: the dashboard speed the running trip holds, null without one.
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
        private const val OUTSIDE_FRESH_MS = 30_000L // three of Maps' polls

        fun allowed(caller: String?): Boolean = caller == MAPS_AUTO

        // Own colours and short names, no operator logos. First match wins: the brand starts with the key or has it as a word.
        private val BRANDS = listOf(
            Triple("pea", "PEA", 0x7b2d8e), Triple("volta", "PEA", 0x7b2d8e), Triple("mea", "MEA", 0xe65100),
            Triple("ea", "EA", 0x00963f), Triple("elex", "EleX", 0xb8860b), Triple("ptt", "PTT", 0x1e4fa3),
            Triple("ev station", "PTT", 0x1e4fa3), Triple("evolt", "EVolt", 0x00897b), Triple("shell", "Shell", 0xc62828),
            Triple("sharge", "Sharge", 0x00707d), Triple("rever", "Rever", 0x37474f), Triple("mg", "MG", 0x8e0000),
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

        private const val MAX_LABEL = 16 // Maps drops a station with a longer one (C5EvPins)

        /** Nearest to the car first; list order with no fix. */
        fun nearest(stations: List<EvStation>, lat: Double?, lon: Double?): List<EvStation> =
            if (lat == null || lon == null) stations else stations.sortedBy { EvStations.haversineKm(lat, lon, it.lat, it.lon) }

        /** One row per station, [nearest] first: lat, lon, label (`PEA 120` with a known power, `PEA 120 2/4` with free plugs), colour, dc 1/0. */
        fun evRows(stations: List<EvStation>, lat: Double?, lon: Double?, free: Map<String, EvStations.MapFree> = emptyMap(), now: Long = 0): List<Array<Any>> =
            nearest(stations, lat, lon).map {
                val (name, color) = badge(it.brand.ifBlank { it.name })
                val kw = it.maxKw.roundToInt()
                val label = if (kw >= 1) "$name $kw" else name
                val plugs = it.avail?.let(free::get)?.takeIf { f -> f.total > 0 && now - f.at <= EvStations.MAP_FREE_KEEP_MS }
                val full = plugs?.let { f -> "$label ${f.free}/${f.total}" }?.takeIf { l -> l.length <= MAX_LABEL } ?: label
                arrayOf<Any>(it.lat, it.lon, full, color, if (it.dc) 1 else 0)
            }

        val SOC_COLUMNS = arrayOf("soc", "elapsed", "outside_c", "km_per_pct")

        /** The `/soc` row at [now]; [soc] and [outside] with the time of their read. An unknown extra is null, never a guess. */
        fun socRow(soc: Pair<Double, Long>, outside: Pair<Double, Long>?, learned: Pair<Double, Double>?, now: Long): Array<Any?> =
            arrayOf(soc.first, soc.second, outside?.takeIf { now - it.second <= OUTSIDE_FRESH_MS }?.first, TripStore.kmPerPct(learned))

        fun speedRow(kmh: Double?): Array<Any?> = arrayOf(kmh)

        /** Debug builds only: `adb shell setprop debug.c5.soc 80` stands in for the car on the emulator; `debug.c5.kmh` likewise. */
        fun parseDebug(s: String): Double? = s.trim().toDoubleOrNull()?.takeIf { it in 0.0..100.0 }
    }

    @Volatile private var last: Pair<Double, Long>? = null
    @Volatile private var outside: Pair<Double, Long>? = null

    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, sort: String?): Cursor {
        if (uri.lastPathSegment == "ev") return ev()
        // Twice a second while Maps' speed pill shows: a held value, never a car read.
        if (uri.lastPathSegment == "speed") return MatrixCursor(arrayOf("kmh")).apply { if (allowed(callingPackage)) addRow(speedRow((if (BuildConfig.DEBUG) parseDebug(debugProp("debug.c5.kmh")) else null) ?: TripRecorder.speedNow())) }
        val out = MatrixCursor(SOC_COLUMNS)
        if (!allowed(callingPackage)) return out
        val ctx = context ?: return out
        read()?.let { out.addRow(socRow(it, outside, TripRecorder.learnedAvg(ctx), SystemClock.elapsedRealtime())) }
        return out
    }

    @Volatile private var evSaid = ""

    private fun ev(): Cursor {
        val out = MatrixCursor(arrayOf("lat", "lon", "label", "color", "dc"))
        val ctx = context ?: return out
        val ok = allowed(callingPackage)
        val on = Prefs.evMapsBadges(ctx)
        if (ok && on) {
            EvStations.mapsPolledAt = SystemClock.elapsedRealtime()
            // Starts a fetch on its own thread when due; this answer has what is already there, the next one the new list.
            // A network or stale fix only seeds the first list; after that only fresh GPS moves it.
            EvStations.lastKnown(ctx, fallback = EvStations.snapshot.lastLat == null)?.let { EvStations.onLocation(ctx, it[0], it[1]) }
            val lat = EvStations.liveLat
            val lon = EvStations.liveLon
            val list = EvStations.filterStations(EvStations.snapshot.stations, Prefs.evFilter(ctx))
            evRows(list, lat, lon, EvStations.freeForMaps(ctx, nearest(list, lat, lon)), SystemClock.elapsedRealtime()).forEach(out::addRow)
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
        var soc: Double? = if (BuildConfig.DEBUG) parseDebug(debugProp("debug.c5.soc")) else null
        if (soc == null) {
            val done = CountDownLatch(1)
            Handler(Looper.getMainLooper()).post {
                // Not waited for: a late answer goes out with the next query. Not Telemetry.outC, which is empty until the app or its service ran.
                CarInfoBus.get(ctx, Telemetry.HVAC, Telemetry.OUT_T) { v, msg ->
                    // "get …" = the car answered, also with nothing; a failed read keeps the last value until it is too old.
                    if (msg.startsWith("get ")) outside = Telemetry.tempC(v)?.let { it to SystemClock.elapsedRealtime() }
                }
                CarInfoBus.get(ctx, NEW_ENERGY, SOC) { v, _ -> soc = v?.let(TripStore::socPct); done.countDown() }
            }
            if (!done.await(WAIT_S, TimeUnit.SECONDS)) return null
        }
        return soc?.let { (it to SystemClock.elapsedRealtime()).also { r -> last = r } }
    }

    private fun debugProp(name: String): String = try {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java, String::class.java)
            .invoke(null, name, "") as? String ?: ""
    } catch (_: Throwable) { "" }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0
}
