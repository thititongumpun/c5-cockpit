package app.ojapp

import android.Manifest
import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager

/** Plan 112: set by cable with `dpm set-device-owner app.ojapp/.DoAdmin`. */
class DoAdmin : DeviceAdminReceiver()

/** `adb shell am broadcast -a app.ojapp.DO_RELEASE -n app.ojapp/.DoReleaseReceiver`. The manifest requires DUMP from the sender. */
class DoReleaseReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == "app.ojapp.DO_RELEASE") DeviceOwner.release(context, "adb")
    }
}

/** Plan 112: what C5 App does as the car's Device Owner (hide native maps, grant microG location, give the role back). */
object DeviceOwner {
    /** Same list as JaecooApp's NativeMapsManager. */
    val NATIVE_MAPS = listOf("com.autonavi.amapauto", "com.liontech.autonavi", "com.astrob.turbodog", "com.telenav.app.arp")
    private val MICROG_PERMS = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_BACKGROUND_LOCATION)

    /** Pure: packages that still block a release (a hidden package can never be unhidden once the role is gone). */
    fun releaseBlockedBy(hidden: Map<String, Boolean>): List<String> = hidden.filterValues { it }.keys.toList()

    /** Pure: value text of the ระบบ row. */
    fun label(owner: Boolean, hiddenCount: Int): String =
        if (!owner) tr("Off (cable / web setup)", "ไม่ได้เป็น (ตั้งผ่านสาย / หน้าเว็บ)") else if (hiddenCount > 0) tr("On · $hiddenCount stock map apps hidden", "เป็นอยู่ · ซ่อนแผนที่เดิม $hiddenCount แอป") else tr("On", "เป็นอยู่")

    private fun dpm(c: Context) = c.getSystemService(DevicePolicyManager::class.java)
    private fun admin(c: Context) = ComponentName(c, DoAdmin::class.java)

    fun isOwner(c: Context): Boolean = try { dpm(c).isDeviceOwnerApp(c.packageName) } catch (_: Throwable) { false }

    /** Live state from Android; all false when not owner. */
    fun hidden(c: Context): Map<String, Boolean> = NATIVE_MAPS.associateWith { p ->
        isOwner(c) && installed(c, p) && try { dpm(c).isApplicationHidden(admin(c), p) } catch (_: Throwable) { false }
    }

    /** Installed for this user, hidden ones included (isApplicationHidden says true for a package that does not exist). */
    private fun installed(c: Context, p: String) = try { c.packageManager.getApplicationInfo(p, PackageManager.MATCH_UNINSTALLED_PACKAGES).flags and ApplicationInfo.FLAG_INSTALLED != 0 } catch (_: Throwable) { false }
    /** The car's own map apps that can still run: there for this user, enabled and not hidden. */
    fun stockMaps(c: Context) = NATIVE_MAPS.filter { try { c.packageManager.getApplicationInfo(it, 0).enabled } catch (_: Throwable) { false } }
    fun mapsHidden(c: Context) = hidden(c).any { it.value }

    /** Hide or show the car's native map apps. Returns a status line. */
    fun setMapsHidden(c: Context, hide: Boolean, why: String): String {
        if (!isOwner(c)) return tr("Cannot: not Device Owner yet", "ยังไม่ได้เป็น Device Owner")
        for (p in NATIVE_MAPS.filter { installed(c, it) }) try { dpm(c).setApplicationHidden(admin(c), p, hide) } catch (_: Throwable) { }
        val left = releaseBlockedBy(hidden(c))
        ProbeLog.post(c, "owner", linkedMapOf("what" to "hide", "hide" to hide, "why" to why, "hidden" to left.joinToString(",")))
        return when {
            !hide && left.isNotEmpty() -> tr("Showing the stock map failed: still hidden $left", "แสดงแผนที่เดิมไม่สำเร็จ: ยังซ่อนอยู่ $left")
            !hide -> tr("Stock car map is shown again", "แสดงแผนที่เดิมของรถแล้ว")
            left.isEmpty() -> tr("Cannot hide: no stock map app is installed for this user", "ไม่มีแอปแผนที่เดิมให้ซ่อน (ยังไม่ได้ติดตั้งให้ผู้ใช้นี้)")
            else -> tr("Stock car map hidden (${left.size} apps)", "ซ่อนแผนที่เดิมของรถแล้ว ${left.size} แอป")
        }
    }

    /** Grant each microG that Maps uses its three location permissions. False when not owner or microG refuses one. */
    fun grantMicrog(c: Context): Boolean {
        if (!isOwner(c)) return false
        val t0 = System.currentTimeMillis()
        val ok = MicrogCheck.locationMicrogs(c).flatMap { microg -> MICROG_PERMS.map { microg to it } }.map { (microg, perm) ->
            try { dpm(c).setPermissionGrantState(admin(c), microg, perm, DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED) } catch (_: Throwable) { false }
        }.all { it }
        ProbeLog.post(c, "owner", linkedMapOf("what" to "microg", "ok" to ok, "ms" to System.currentTimeMillis() - t0))
        return ok
    }

    /** Unhide everything, then give the role back. Refuses while any package is still hidden. */
    @Suppress("DEPRECATION")
    fun release(c: Context, why: String): String {
        if (!isOwner(c)) return tr("Cannot remove: already not Device Owner", "ไม่ได้เป็น Device Owner อยู่แล้ว")
        setMapsHidden(c, false, "release")
        val left = releaseBlockedBy(hidden(c))
        if (left.isNotEmpty()) {
            ProbeLog.post(c, "owner", linkedMapOf("what" to "release", "ok" to false, "left" to left.joinToString(","), "why" to why))
            return tr("Cannot remove: still hidden $left", "ปลดไม่ได้: ยังซ่อนอยู่ $left")
        }
        var err: String? = null
        try { dpm(c).clearDeviceOwnerApp(c.packageName) } catch (t: Throwable) { err = "$t" }
        // without this the app may stay un-uninstallable
        try { dpm(c).removeActiveAdmin(admin(c)) } catch (t: Throwable) { if (err == null) err = "$t" }
        val done = !isOwner(c)
        ProbeLog.post(c, "owner", linkedMapOf("what" to "release", "ok" to done, "why" to why))
        val cause = err ?: tr("unknown reason", "ไม่ทราบสาเหตุ")
        return if (done) tr("Device Owner removed", "ปลด Device Owner แล้ว") else tr("Removing failed: $cause", "ปลดไม่สำเร็จ: $cause")
    }
}
