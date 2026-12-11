package app.ojapp

import android.content.Context

/**
 * Networks the owner wants joined only on a tap (plan 072): name + password kept here, NOT registered with Android.
 * Own prefs file so Backup (which uploads the main prefs file) never carries a password off the car.
 */
object WifiManual {
    private const val FILE = "wifi_manual"
    const val ACTIVE = "_active"

    /** Saved names from a raw prefs map: drops the reserved [ACTIVE] key and non-String values, sorted. Pure. */
    fun entries(map: Map<String, *>): List<String> = map.filter { it.key != ACTIVE && it.value is String }.keys.sorted()

    private fun p(c: Context) = c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    fun list(c: Context): List<String> = entries(p(c).all)
    fun password(c: Context, ssid: String): String? = if (ssid == ACTIVE) null else p(c).getString(ssid, null)
    fun put(c: Context, ssid: String, pass: String) { if (ssid != ACTIVE) p(c).edit().putString(ssid, pass).apply() }
    fun remove(c: Context, ssid: String) { if (ssid != ACTIVE) p(c).edit().remove(ssid).apply() }
    fun active(c: Context): String? = p(c).getString(ACTIVE, null)
    fun setActive(c: Context, ssid: String?) { p(c).edit().apply { if (ssid == null) remove(ACTIVE) else putString(ACTIVE, ssid) }.apply() }
}
