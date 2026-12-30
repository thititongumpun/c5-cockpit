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
 *
 * Two microG packages live side by side: [PKG] (7.x) for Maps, Maps Automotive up to c5.4 and older YouTube builds, [PKG8] (8.x) for
 * YouTube / YouTube Music built with Morphe patches 2.8.0 and Maps Automotive from c5.5. Google TTS from c5.3 takes either ([NEEDS_ANY]),
 * older ones [PKG]. Location (check, grants) concerns the ones the installed Maps apps use.
 */
object MicrogCheck {
    const val PKG = "app.revanced.android.gms"
    const val PKG8 = "app.morphe.android.gms"
    val ALL = setOf(PKG, PKG8)
    private const val TTS = "com.google.android.tts"
    private val MAPS = listOf("app.morphe.android.apps.maps", "app.morphe.android.apps.maps.automotive")
    /** Manifest meta-data of an app that works with any one of the packages in its value (comma-separated, the preferred one first). */
    const val NEEDS_ANY = "app.ojapp.NEEDS_ANY"
    val WARN_TEXT get() = tr("microG has no location permission: Maps cannot find routes", "microG ไม่มีสิทธิ์ตำแหน่ง: Maps หาเส้นทางไม่ได้")
    val HELP_TEXT get() = tr("Self-Check → tap every location item → Allow all the time", "ตรวจสอบตัวเอง → แตะช่องตำแหน่งทุกช่อง → อนุญาตตลอดเวลา")
    private val DELETE_BODY get() = tr("Deleting microG removes the Google account and location permission · Maps and YouTube get signed out and cannot find routes until you set it up again or grant permission with the cable (close YouTube / Maps first)", "ลบ microG = บัญชี Google และสิทธิ์ตำแหน่งหาย · Maps/YouTube จะล็อกอินหลุดและหาเส้นทางไม่ได้จนกว่าจะตั้งใหม่หรือเสียบสายให้สิทธิ์ (ปิด YouTube / Maps ก่อน)")
    val INSTALLED_TEXT get() = tr("microG changed: reopen YouTube / Maps", "microG เปลี่ยนแล้ว: เปิด YouTube / Maps ใหม่")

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
        "app.morphe.android.apps.maps.automotive" to "Maps Automotive",
    )

    fun label(microg: String): String = if (microg == PKG8) "MicroG 8" else "MicroG 7"

    /** Pure: "a,b" -> the microG packages in it, the preferred one first; anything unknown makes it empty. */
    fun parseNeeds(value: String?): List<String> = value.orEmpty().split(",").takeIf { all -> all.all { it in ALL } }.orEmpty()

    /** Pure: the microG packages an installed app works with (any one is enough), from its manifest meta-data; an old TTS carries no marker. Empty = needs none. */
    fun neededBy(pkg: String, metaData: Set<String>, needsAny: String? = null): List<String> =
        parseNeeds(needsAny).ifEmpty { listOfNotNull(ALL.firstOrNull { "$it.SPOOFED_PACKAGE_NAME" in metaData } ?: PKG.takeIf { pkg == TTS }) }

    /** Pure: the microG packages a store row works with; rows from before the `needs` field are all microG 7 builds. */
    fun neededBy(app: StoreApp): List<String> = app.needs.ifEmpty {
        listOfNotNull(PKG.takeIf { app.pkg == TTS || (app.pkg.startsWith("app.morphe.") && GOOGLE_APPS.any { it.first == app.pkg }) })
    }

    /** The microG packages the installed [pkg] works with; empty when it needs none or is not installed. */
    fun installedNeed(ctx: Context, pkg: String): List<String> = try {
        val meta = ctx.packageManager.getApplicationInfo(pkg, PackageManager.GET_META_DATA).metaData
        neededBy(pkg, meta?.keySet() ?: emptySet(), meta?.getString(NEEDS_ANY))
    } catch (_: Throwable) { emptyList() }

    /** Pure: whether an app with these [needs] stops working when [microg] goes: it uses it and has no other of its choices [installed]. */
    fun dependsOn(needs: List<String>, microg: String, installed: Set<String>): Boolean = microg in needs && needs.none { it != microg && it in installed }

    /** Labels of the installed apps that stop working without [microg]. */
    fun dependents(ctx: Context, microg: String): List<String> {
        val installed = ALL.filter { isInstalled(ctx, it) }.toSet()
        return (GOOGLE_APPS + (TTS to "Google TTS")).filter { dependsOn(installedNeed(ctx, it.first), microg, installed) }.map { it.second }.distinct()
    }

    internal fun isInstalled(ctx: Context, pkg: String) = try { ctx.packageManager.getPackageInfo(pkg, 0); true } catch (_: Throwable) { false }

    /** The microG packages that give the installed Maps apps their location; [PKG] when no Maps names one. */
    fun locationMicrogs(ctx: Context): List<String> = MAPS.flatMap { installedNeed(ctx, it) }.distinct().ifEmpty { listOf(PKG) }

    fun deleteTitle(microg: String) = tr("Delete ${label(microg)}?", "ลบ ${label(microg)}?")

    /** Pure. */
    fun deleteBody(microg: String, dependents: List<String>): String =
        (if (dependents.isEmpty()) "" else tr("Apps in the car that use it: ${dependents.joinToString(", ")}\n\n", "แอปในรถที่ใช้ตัวนี้อยู่: ${dependents.joinToString(", ")}\n\n")) +
            if (microg == PKG8) tr("Deleting MicroG 8 removes the Google account and location permission in MicroG 8 · the YouTube / YouTube Music / Maps Automotive versions that use MicroG 8 cannot open until you install it again (normal Maps uses MicroG 7 and is not affected)", "ลบ MicroG 8 = บัญชี Google และสิทธิ์ตำแหน่งใน MicroG 8 หาย · YouTube / YouTube Music / Maps Automotive รุ่นที่ใช้ MicroG 8 เปิดไม่ได้จนกว่าจะลงใหม่ (Maps ตัวธรรมดาใช้ MicroG 7 ไม่เกี่ยวกัน)") else DELETE_BODY

    data class Status(val installed: Boolean, val fine: Boolean, val coarse: Boolean, val bg: Boolean, val pkg: String = PKG) {
        /** Both fine and background location are needed so Maps gets GPS while microG runs in the background. */
        val granted: Boolean get() = installed && fine && bg
        val missing: Boolean get() = installed && !granted
    }

    @Volatile var last: Status? = null; private set

    /** Pure decision: warning text when microG is installed but missing location grants; null otherwise. */
    fun warningText(s: Status?): String? = if (s?.missing == true) WARN_TEXT else null

    /** Pure: whether removing [pkg] in the store requires the microG warning dialog. */
    fun needsDeleteWarning(pkg: String): Boolean = pkg in ALL

    /** Pure: whether a PackageInstaller callback means microG installed cleanly. */
    fun isMicrogInstalled(pkg: String?, status: Int): Boolean = pkg in ALL && status == PackageInstaller.STATUS_SUCCESS

    /** Pure: Google client apps to soft-close after [microg] was installed, in order. [needs] = installed app -> the microG packages it works with. */
    fun clientsToClose(needs: Map<String, List<String>>, microg: String): List<Pair<String, String>> =
        GOOGLE_APPS.filter { microg in needs[it.first].orEmpty() }

    /** The first of [locationMicrogs] without its grants, else the first one. */
    fun read(ctx: Context): Status = locationMicrogs(ctx).map { read(ctx, it) }.let { all -> all.firstOrNull { it.missing } ?: all.first() }

    private fun read(ctx: Context, microg: String): Status {
        val pm = ctx.packageManager
        if (!isInstalled(ctx, microg)) return Status(installed = false, fine = false, coarse = false, bg = false, pkg = microg)
        val fine = pm.checkPermission(Manifest.permission.ACCESS_FINE_LOCATION, microg) == PackageManager.PERMISSION_GRANTED
        val coarse = pm.checkPermission(Manifest.permission.ACCESS_COARSE_LOCATION, microg) == PackageManager.PERMISSION_GRANTED
        val bg = pm.checkPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION, microg) == PackageManager.PERMISSION_GRANTED
        return Status(installed = true, fine = fine, coarse = coarse, bg = bg, pkg = microg)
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
            "microg" to st.pkg,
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
        val i = try { c.packageManager.getLaunchIntentForPackage(last?.pkg ?: PKG) } catch (_: Throwable) { null }
        val cmp = i?.component?.flattenToShortString()
        if (i == null) {
            ProbeLog.post(c, "microg", linkedMapOf("what" to "open", "ok" to false, "error" to "no launch intent"))
            return tr("Could not open microG: no launch screen", "เปิด microG ไม่ได้: ไม่พบหน้าเปิด")
        }
        return try {
            ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            ProbeLog.post(c, "microg", linkedMapOf("what" to "open", "ok" to true, "component" to cmp))
            HELP_TEXT
        } catch (t: Throwable) {
            ProbeLog.post(c, "microg", linkedMapOf("what" to "open", "ok" to false, "component" to cmp, "error" to t.toString()))
            tr("Could not open microG: ${t.message ?: t.javaClass.simpleName}", "เปิด microG ไม่ได้: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    /**
     * Plan 106 fix 3: after a successful microG install, log the post-install location state, show the restart notice
     * when MainActivity isn't attached to receive it, and soft-close YouTube / YouTube Music / Maps one by one.
     */
    fun onMicrogInstalled(ctx: Context, microg: String, showBar: Boolean) {
        val c = ctx.applicationContext
        check(c, "install", showBar = false)
        val h = Handler(Looper.getMainLooper())
        if (showBar) h.post { StatusPills.say(INSTALLED_TEXT, "\u2713", GREEN, 12_000L) }
        val targets = clientsToClose(GOOGLE_APPS.associate { it.first to installedNeed(c, it.first) }, microg)
        ProbeLog.post(c, "microg", linkedMapOf("what" to "close-clients", "microg" to microg, "pkgs" to targets.map { it.first }))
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
