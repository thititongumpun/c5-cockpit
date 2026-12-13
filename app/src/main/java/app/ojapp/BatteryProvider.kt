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
 * `content://app.ojapp.battery/ev` answers the charging stations C5 App already holds (`lat`, `lon`, `brand`, `kw`,
 * `dc`; nearest first, the AC / DC filter applied), for that build's badges on the map. No rows while the switch is off.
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

    private fun ev(): Cursor {
        val out = MatrixCursor(arrayOf("lat", "lon", "brand", "kw", "dc"))
        val ctx = context ?: return out
        if (!allowed(callingPackage) || !Prefs.evStations(ctx)) return out
        EvStations.filterStations(EvStations.snapshot.stations, Prefs.evFilter(ctx)).sortedBy { it.distKm }
            .forEach { out.addRow(arrayOf<Any>(it.lat, it.lon, it.brand, it.maxKw, if (it.dc) 1 else 0)) }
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
