package app.ojapp

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper

/**
 * Plan 106: microG RE (`app.revanced.android.gms`) loses its runtime location grants on an uninstall/swap,
 * and its own AskPermissionActivity crashes on this ROM (no APPLICATION_DETAILS_SETTINGS).
 * C5 App checks the grants at start and resume, warns in red when missing, offers a button to open microG
 * (Self-Check), warns before removing microG in the store, and soft-closes Google client apps after a microG install.
 */
object MicrogCheck {
    const val PKG = "app.revanced.android.gms"
    const val WARN_TEXT = "microG ไม่มีสิทธิ์ตำแหน่ง: Maps หาเส้นทางไม่ได้"
    const val HELP_TEXT = "ตรวจสอบตัวเอง → แตะช่องตำแหน่งทุกช่อง → อนุญาตตลอดเวลา"
    const val DELETE_TITLE = "ลบ microG?"
    const val DELETE_BODY = "ลบ microG = บัญชี Google และสิทธิ์ตำแหน่งหาย · Maps/YouTube จะล็อกอินหลุดและหาเส้นทางไม่ได้จนกว่าจะตั้งใหม่หรือเสียบสายให้สิทธิ์ (ปิด YouTube / Maps ก่อน)"
    const val INSTALLED_TEXT = "microG เปลี่ยนแล้ว: เปิด YouTube / Maps ใหม่"

    private const val RED = 0xFFFF5252.toInt()
    private const val GREEN = 0xFF3DDC84.toInt()

    /** Client apps that cache GmsCore's availability per process (plan 106: YouTube Cast loop at ~229% CPU). */
    val GOOGLE_APPS = listOf(
        "app.morphe.android.youtube" to "YouTube",
        "com.google.android.youtube" to "YouTube",
        "app.morphe.android.apps.youtube.music" to "YouTube Music",
        "com.google.android.apps.youtube.music" to "YouTube Music",
        "app.morphe.android.apps.maps" to "Maps",
        "com.google.android.apps.maps" to "Maps",
    )

    data class Status(val installed: Boolean, val fine: Boolean, val coarse: Boolean, val bg: Boolean) {
        /** Both fine and background location are needed so Maps gets GPS while microG runs in the background. */
        val granted: Boolean get() = installed && fine && bg
        val missing: Boolean get() = installed && !granted
    }

    @Volatile var last: Status? = null; private set

    /** Pure decision: warning text when microG is installed but missing location grants; null otherwise. */
    fun warningText(s: Status?): String? = if (s?.missing == true) WARN_TEXT else null

    /** Pure: whether removing [pkg] in the store requires the microG warning dialog. */
    fun needsDeleteWarning(pkg: String): Boolean = pkg == PKG

    /** Pure: whether a PackageInstaller callback means microG installed cleanly. */
    fun isMicrogInstalled(pkg: String?, status: Int): Boolean = pkg == PKG && status == PackageInstaller.STATUS_SUCCESS

    /** Pure: installed Google client apps to soft-close after a microG install, in order. */
    fun clientsToClose(installedPkgs: Set<String>): List<Pair<String, String>> =
        GOOGLE_APPS.filter { it.first in installedPkgs }

    fun read(ctx: Context): Status {
        val pm = ctx.packageManager
        val installed = try { pm.getPackageInfo(PKG, 0); true } catch (_: Throwable) { false }
        if (!installed) return Status(installed = false, fine = false, coarse = false, bg = false)
        val fine = pm.checkPermission(Manifest.permission.ACCESS_FINE_LOCATION, PKG) == PackageManager.PERMISSION_GRANTED
        val coarse = pm.checkPermission(Manifest.permission.ACCESS_COARSE_LOCATION, PKG) == PackageManager.PERMISSION_GRANTED
        val bg = pm.checkPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION, PKG) == PackageManager.PERMISSION_GRANTED
        return Status(installed = true, fine = fine, coarse = coarse, bg = bg)
    }

    /** Check microG location grants, log `microg what:"location" granted`, and show the red status-bar line when missing. Any thread. */
    fun check(ctx: Context, why: String, showBar: Boolean = true): Status {
        val c = ctx.applicationContext
        val st = read(c)
        last = st
        // plan 112: as Device Owner, grant off the main thread, then check once more ("+owner" stops a loop)
        val fixing = st.missing && !why.endsWith("+owner") && DeviceOwner.isOwner(c)
        if (fixing) Thread { if (DeviceOwner.grantMicrog(c)) check(c, "$why+owner", showBar) }.start()
        ProbeLog.post(c, "microg", linkedMapOf(
            "what" to "location",
            "granted" to st.granted,
            "installed" to st.installed,
            "fine" to st.fine,
            "coarse" to st.coarse,
            "bg" to st.bg,
            "why" to why,
        ))
        val warn = warningText(st)
        if (showBar && warn != null && !fixing) {
            Handler(Looper.getMainLooper()).post {
                StatusPills.say(warn, "!", RED, 12_000L, textColor = RED)
            }
        }
        return st
    }

    /**
     * Open microG's exported launcher (`SettingsActivityLauncher`, where Self-Check lives; `SelfCheckFragment$AsActivity`
     * is not exported). Logs the outcome so car tests show whether the button launched cleanly.
     */
    fun openSelfCheck(ctx: Context): String {
        val c = ctx.applicationContext
        val i = try { c.packageManager.getLaunchIntentForPackage(PKG) } catch (_: Throwable) { null }
        val cmp = i?.component?.flattenToShortString()
        if (i == null) {
            ProbeLog.post(c, "microg", linkedMapOf("what" to "open", "ok" to false, "error" to "no launch intent"))
            return "เปิด microG ไม่ได้: ไม่พบหน้าเปิด"
        }
        return try {
            ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            ProbeLog.post(c, "microg", linkedMapOf("what" to "open", "ok" to true, "component" to cmp))
            HELP_TEXT
        } catch (t: Throwable) {
            ProbeLog.post(c, "microg", linkedMapOf("what" to "open", "ok" to false, "component" to cmp, "error" to t.toString()))
            "เปิด microG ไม่ได้: ${t.message ?: t.javaClass.simpleName}"
        }
    }

    /**
     * Plan 106 fix 3: after a successful microG install, log the post-install location state, show the restart notice
     * when MainActivity isn't attached to receive it, and soft-close YouTube / YouTube Music / Maps one by one.
     */
    fun onMicrogInstalled(ctx: Context, showBar: Boolean) {
        val c = ctx.applicationContext
        check(c, "install", showBar = false)
        val h = Handler(Looper.getMainLooper())
        if (showBar) h.post { StatusPills.say(INSTALLED_TEXT, "\u2713", GREEN, 12_000L) }
        val installed = GOOGLE_APPS.map { it.first }.filter { pkg ->
            try { c.packageManager.getPackageInfo(pkg, 0); true } catch (_: Throwable) { false }
        }.toSet()
        val targets = clientsToClose(installed)
        ProbeLog.post(c, "microg", linkedMapOf("what" to "close-clients", "pkgs" to targets.map { it.first }))
        if (targets.isEmpty()) return
        val results = mutableListOf<String>()
        fun next(idx: Int) {
            if (idx >= targets.size) {
                ProbeLog.post(c, "microg", linkedMapOf("what" to "close-clients-done", "results" to results))
                return
            }
            val (pkg, label) = targets[idx]
            AppCloser.close(c, pkg, label) { msg ->
                results += "$pkg:$msg"
                next(idx + 1)
            }
        }
        h.post { next(0) }
    }
}
