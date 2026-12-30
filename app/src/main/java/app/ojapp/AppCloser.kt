package app.ojapp

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.media.session.MediaSessionManager
import android.os.Handler
import android.os.Looper

/**
 * #21 soft close. The car has no Recents and a real Force stop needs a signature permission, so: stop the app's media, send it
 * to the background, killBackgroundProcesses, then read back whether its process died and say so. An app that keeps a foreground
 * service (JaecooApp, Maps while navigating) stays alive; the report says that too. Never used on system packages.
 */
object AppCloser {
    // AOSP 11 `dumpsys activity recents`: "* Recent #0: Task{… A=10123:com.x U=0 …}" plus per-task "realActivity=com.x/.Main" / "cmp=com.x/.Main"
    private val TASK = Regex("""(?:cmp=|realActivity=\{?|mActivityComponent=|\bI=|\bA=\d+:)([A-Za-z][\w.]*)""")

    /** Packages (or task affinities) of the open tasks, most recent first, no repeats. Unknown format -> empty. Pure. */
    fun openApps(recents: String): List<String> = TASK.findAll(recents).map { it.groupValues[1] }.distinct().toList()

    /**
     * `dumpsys activity processes`: is "ProcessRecord{1a2b3c 4321:com.x/u0a123}" (or "com.x:remote/…") in it?
     * null = the text has no ProcessRecord at all (no DUMP grant, other format): not known. Pure.
     */
    fun alive(procs: String, pkg: String): Boolean? =
        if (!procs.contains("ProcessRecord{")) null else Regex("""ProcessRecord\{\w+ \d+:${Regex.escape(pkg)}[:/]""").containsMatchIn(procs)

    /** The list to show: open apps in recents order; when recents gave nothing usable, every launchable app. Pure. */
    fun pick(recents: List<String>, launchable: List<Pair<String, String>>, hidden: Set<String>): List<Pair<String, String>> {
        val ok = launchable.filter { it.first !in hidden }
        val open = recents.mapNotNull { r -> ok.firstOrNull { it.first == r } }
        return open.ifEmpty { ok }
    }

    /** Banner text; the wording decides the banner's mark (Ui.result). Pure. */
    fun report(label: String, alive: Boolean?): String = when (alive) {
        false -> tr("$label closed", "ปิด $label แล้ว")
        true -> tr("Closing $label failed: it still runs in the background", "ปิด $label ไม่สำเร็จ: แอปยังทำงานเบื้องหลัง")
        null -> tr("$label closed (the car gives no way to check)", "ปิด $label แล้ว (รถไม่ให้ตรวจซ้ำ)") // car 2026-11-25: dumpsys activity needs PACKAGE_USAGE_STATS
    }

    /** Runs `dumpsys <args>` with the DUMP grant; "" without it or on any error. Blocking: call off the main thread. */
    fun dumpsys(c: Context, maxBytes: Long, vararg args: String): String = try {
        if (c.checkSelfPermission("android.permission.DUMP") != PackageManager.PERMISSION_GRANTED) "" else {
            val p = Runtime.getRuntime().exec(arrayOf("dumpsys") + args)
            Thread { try { Thread.sleep(10_000) } catch (_: InterruptedException) {}; p.destroy() }.start()
            val out = java.io.ByteArrayOutputStream()
            try { Capture.copy(p.inputStream, out, maxBytes) } finally { p.destroy() }
            out.toString("UTF-8")
        }
    } catch (_: Throwable) { "" }

    /** Closable apps as (package, label). Blocking (dumpsys). */
    fun list(c: Context): List<Pair<String, String>> {
        val launchable = AutoLaunch.queryLaunchableApps(c)
        val system = launchable.map { it.first }.filter { try { c.packageManager.getApplicationInfo(it, 0).uid < android.os.Process.FIRST_APPLICATION_UID } catch (_: Throwable) { true } }
        return pick(openApps(dumpsys(c, 256 * 1024, "activity", "recents")), launchable, system.toSet() + c.packageName + LauncherTap.LAUNCHER)
    }

    private fun stopMedia(c: Context, pkg: String): Int = try { // exact package: a prefix match could stop another app's player
        c.getSystemService(MediaSessionManager::class.java).getActiveSessions(ComponentName(c, NotifProbeService::class.java))
            .filter { it.packageName == pkg }.onEach { it.transportControls.stop() }.size
    } catch (_: Throwable) { 0 } // notification access off: no sessions to stop

    /** Main thread. [done] gets the banner text on the main thread ~2.5 s later. */
    fun close(ctx: Context, pkg: String, label: String, done: (String) -> Unit) {
        val c = ctx.applicationContext
        val h = Handler(Looper.getMainLooper())
        val media = stopMedia(c, pkg)
        val svc = LauncherTapService.running
        val home = svc != null && svc.activePkg() == pkg && svc.home() // only when it is the app on screen
        h.postDelayed({ // players need a moment to drop their foreground service after stop()
            val killed = try { c.getSystemService(ActivityManager::class.java).killBackgroundProcesses(pkg); true } catch (_: Throwable) { false }
            Thread {
                try { Thread.sleep(1000) } catch (_: InterruptedException) {}
                val alive = alive(dumpsys(c, 2L shl 20, "activity", "processes"), pkg)
                log(c, linkedMapOf("pkg" to pkg, "media" to media, "home" to home, "killed" to killed, "alive" to alive))
                h.post { done(report(label, alive)) }
            }.start()
        }, 1500)
    }

    fun log(c: Context, fields: Map<String, Any?>) {
        val app = c.applicationContext
        ProbeLog.post(app, "close", fields)
    }
}
