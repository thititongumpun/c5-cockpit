package app.ojapp

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock

/**
 * Owner only: the last reliable GPS fix at a car-off that saved a trip. While a trip runs a light GPS subscription
 * (15 s, existing permission, only the latest fix kept in memory) gives a fix even when Maps / the gauge map ask for none;
 * at car off the newest fresh, accurate one of it and Android's cached fix wins. A stale, coarse or missing fix never
 * becomes a point. Kept in its own private prefs file: not in Backup, never logged.
 */
object ParkedCar {
    private const val MAX_AGE_MS = 120_000L
    private const val MAX_ACCURACY_M = 50f
    private const val FILE = "parked_car"
    private const val WATCH_MS = 15_000L
    @Volatile private var live: Location? = null
    private var listener: LocationListener? = null

    data class Point(val lat: Double, val lon: Double, val atMs: Long)
    /** [point] = last reliable fix; [failedAtMs] = a later car-off that had none (the point is then older than the latest trip). */
    data class Fix(val ageMs: Long, val accuracyM: Float?, val lat: Double, val lon: Double)
    data class State(val point: Point?, val failedAtMs: Long?)

    private fun valid(lat: Double, lon: Double) =
        lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0 && !(lat == 0.0 && lon == 0.0)

    fun accept(ageMs: Long, accuracyM: Float?, lat: Double, lon: Double): Boolean =
        ageMs in 0..MAX_AGE_MS && accuracyM != null && accuracyM.isFinite() && accuracyM in 0f..MAX_ACCURACY_M && valid(lat, lon)

    /** Only a car off that saved a trip; a stop in traffic or a manual end never records. */
    fun shouldCapture(keep: Boolean, why: String) = keep && why == "car off"

    /** The newest acceptable fix, timed back from [nowMs]; null when none qualifies. */
    fun best(fixes: List<Fix?>, nowMs: Long): Point? =
        fixes.filterNotNull().filter { accept(it.ageMs, it.accuracyM, it.lat, it.lon) }.minByOrNull { it.ageMs }?.let { Point(it.lat, it.lon, nowMs - it.ageMs) }

    fun ageMs(nowNanos: Long, fixNanos: Long) = (nowNanos - fixNanos) / 1_000_000

    fun after(prev: State, fix: Point?, nowMs: Long) = if (fix != null) State(fix, null) else State(prev.point, nowMs)

    fun encode(s: State) = "${s.point?.lat ?: ""},${s.point?.lon ?: ""},${s.point?.atMs ?: ""},${s.failedAtMs ?: ""}"

    fun decode(raw: String?): State {
        val f = raw?.split(',') ?: return State(null, null)
        if (f.size != 4) return State(null, null)
        val lat = f[0].toDoubleOrNull(); val lon = f[1].toDoubleOrNull(); val at = f[2].toLongOrNull()
        val point = if (lat != null && lon != null && at != null && valid(lat, lon)) Point(lat, lon, at) else null
        return State(point, f[3].toLongOrNull())
    }

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    fun state(c: Context) = decode(prefs(c).getString("s", null))
    fun clear(c: Context) { prefs(c).edit().clear().apply() }

    /** Reads GPS once and stores the result. Returns the new point, or null (stored as "no fix this time"). Never throws. */
    fun capture(c: Context): Point? {
        if (Edition.PUBLIC) return null
        val fix = try { read(c) } catch (_: Exception) { null } // SecurityException, provider off: trip saving goes on
        prefs(c).edit().putString("s", encode(after(state(c), fix, System.currentTimeMillis()))).apply()
        return fix
    }

    private fun granted(c: Context) = c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    private fun lm(c: Context) = c.getSystemService(Context.LOCATION_SERVICE) as LocationManager

    private fun fix(l: Location?, nowNanos: Long) = l?.let { Fix(ageMs(nowNanos, it.elapsedRealtimeNanos), if (it.hasAccuracy()) it.accuracy else null, it.latitude, it.longitude) }

    private fun read(c: Context): Point? {
        if (!granted(c)) return null
        val now = SystemClock.elapsedRealtimeNanos()
        val cached = try { lm(c).getLastKnownLocation(LocationManager.GPS_PROVIDER) } catch (_: Exception) { null }
        return best(listOf(fix(live, now), fix(cached, now)), System.currentTimeMillis())
    }

    fun shouldWatch(public: Boolean, granted: Boolean, registered: Boolean) = !public && granted && !registered

    /** Main thread, trip start / resume. Owner only; no permission (or no GPS) = nothing registered, capture falls back. Never throws. */
    fun watch(c: Context) {
        if (!shouldWatch(Edition.PUBLIC, granted(c), listener != null)) return
        val l = LocationListener { live = it }
        try { lm(c).requestLocationUpdates(LocationManager.GPS_PROVIDER, WATCH_MS, 0f, l, Looper.getMainLooper()); listener = l } catch (_: Exception) {}
    }

    /** Main thread, every trip end. Drops the subscription and the in-memory fix (no history). Never blocks or throws. */
    fun unwatch(c: Context) {
        val l = listener; listener = null; live = null
        if (l != null) try { lm(c).removeUpdates(l) } catch (_: Exception) {}
    }
}
