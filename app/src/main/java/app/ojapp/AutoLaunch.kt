package app.ojapp

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * #29 Auto-launch selected apps at car READY (power mode 2) when the previous car-off (power mode 1)
 * lasted > 60 s. Does not run when OJApp itself starts mid-drive (no prior car-off seen in this process).
 * #70/#29: the last app is left on screen (Maps goes last when picked), checked after 4 s and relaunched once; no HOME.
 */
object AutoLaunch {
    const val MIN_OFF_MS = 60_000L
    const val STEP_DELAY_MS = 1_500L
    const val CHECK_DELAY_MS = 4_000L
    const val BOOT_MS = 180_000L // #70: uptime below this = the head unit just booted = the car just started

    /** Parses comma-separated package names stored in Prefs, preserving order. Pure. */
    fun parsePackages(raw: String?): List<String> =
        raw?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList()

    /** Encodes ordered package names for Prefs storage. Pure. */
    fun encodePackages(pkgs: List<String>): String =
        pkgs.map { it.trim() }.filter { it.isNotEmpty() }.joinToString(",")

    /** Pure trigger check for READY after a car-off period. */
    fun shouldRunAtReady(enabled: Boolean, hasApps: Boolean, offAtMs: Long?, nowMs: Long, minOffMs: Long = MIN_OFF_MS): Boolean =
        enabled && hasApps && offAtMs != null && nowMs >= offAtMs && (nowMs - offAtMs) > minOffMs

    /** #70: Maps goes last so it is the app left on screen; the other apps keep their order. Pure. */
    fun order(apps: List<String>): List<String> = apps.filter { it !in LauncherTap.MAPS_ALL } + apps.filter { it in LauncherTap.MAPS_ALL }

    /** #70/#29: the last app of the sequence stays on screen (Maps when picked, see [order]); owner 2026-11-27: HOME hid Spotify. Pure. */
    fun keep(seq: List<String>): String? = seq.lastOrNull()

    /**
     * Pure power-mode state machine (no Android dependencies, unit-tested).
     * Off time sources: mem (this process saw mode 1, elapsedRealtime), prefs (wall clock kept across a reboot/restart), boot (uptime < BOOT_MS).
     */
    class PowerGate(private val minOffMs: Long = MIN_OFF_MS) {
        private var offAtMs: Long? = null
        var lastOffMs: Long? = null; private set // how long the car was off at the last READY; null = unknown
        var lastSrc: String? = null; private set // mem | prefs | boot | null (no off time at all)
        private var fired = false // plan 101: one start per power cycle, a repeated boot-window READY must not start again

        fun onPower(
            mode: Int, nowMs: Long, enabled: Boolean, hasApps: Boolean,
            persistedOffWall: Long? = null, wallNowMs: Long = 0L, uptimeMs: Long = Long.MAX_VALUE,
        ): Boolean = when (mode) {
            1 -> { fired = false; if (offAtMs == null) offAtMs = nowMs; false }
            2 -> {
                val mem = offAtMs
                offAtMs = null
                val off = mem ?: persistedOffWall?.let { nowMs - (wallNowMs - it) } // wall-clock age mapped onto the elapsed clock
                lastOffMs = off?.let { nowMs - it }
                lastSrc = if (mem != null) "mem" else if (off != null) "prefs" else if (uptimeMs < BOOT_MS) "boot" else null
                val ok = enabled && hasApps
                val run = !fired && (if (lastSrc == "boot") ok else shouldRunAtReady(ok, true, off, nowMs, minOffMs))
                if (run) fired = true
                run
            }
            else -> false
        }
    }

    private val gate = PowerGate()
    private val main = Handler(Looper.getMainLooper())
    private val TOKEN = Any()
    private var running = false
    private var gen = 0 // #70: bumps on every new sequence / cancel so a check thread that finishes late does nothing

    fun onPowerMode(ctx: Context, mode: Int) {
        val c = ctx.applicationContext
        val now = SystemClock.elapsedRealtime()
        if (mode == 1 && running) {
            main.removeCallbacksAndMessages(TOKEN); gen++
            running = false
            log(c, linkedMapOf("what" to "cancelled", "reason" to "car off"))
        }
        val apps = Prefs.autoLaunchApps(c)
        val on = Prefs.autoLaunch(c)
        val wall = System.currentTimeMillis()
        val saved = Prefs.carOffAt(c).takeIf { it > 0L }
        if (mode == 1 && saved == null) Prefs.setCarOffAt(c, wall) // wall clock: elapsedRealtime restarts at boot
        val run = gate.onPower(mode, now, on, apps.isNotEmpty(), saved, wall, now)
        if (mode == 2) Prefs.setCarOffAt(c, 0L) // used
        if (run) runSequence(c, "ready", order(apps), gate.lastSrc)
        else if (mode == 2 && on && apps.isNotEmpty()) log(c, linkedMapOf("what" to "not_run", "offMs" to gate.lastOffMs, "src" to gate.lastSrc)) // #70: says why a start launched nothing
    }

    /** Runs the configured auto-launch sequence right now (Tools "ทดลอง" button). */
    fun test(ctx: Context): String {
        val c = ctx.applicationContext
        val apps = Prefs.autoLaunchApps(c)
        if (apps.isEmpty()) return "Auto-launch: no apps selected"
        runSequence(c, "test", order(apps))
        return "Auto-launch: launching ${apps.size} app(s)..."
    }

    private fun launch(c: Context, pkg: String) {
        val intent = try { c.packageManager.getLaunchIntentForPackage(pkg)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) } catch (_: Throwable) { null }
        if (intent == null) { log(c, linkedMapOf("what" to "skip", "pkg" to pkg, "reason" to "no launch intent")); return }
        try {
            c.startActivity(intent)
            log(c, linkedMapOf("what" to "launch", "pkg" to pkg, "ok" to true))
        } catch (t: Throwable) {
            log(c, linkedMapOf("what" to "launch", "pkg" to pkg, "ok" to false, "error" to t.toString()))
        }
    }

    /**
     * #70: is [pkg] really the window on screen? startActivity reports ok even when the system drops a background start
     * or the launcher comes back on top. One relaunch, then only the row. top null = accessibility off or no focused window.
     */
    private fun check(c: Context, pkg: String, retry: Boolean) {
        val g = gen
        Thread { // off the main thread: the window lookup blocks while Maps is busy starting
            val top = try { LauncherTapService.running?.activePkg() } catch (_: Throwable) { null }
            main.postDelayed({
                if (g != gen) return@postDelayed
                log(c, linkedMapOf("what" to "check", "pkg" to pkg, "top" to top, "retry" to retry))
                if (top == pkg || !retry) running = false
                else { launch(c, pkg); main.postDelayed({ check(c, pkg, false) }, TOKEN, CHECK_DELAY_MS) }
            }, TOKEN, 0L)
        }.start()
    }

    private fun runSequence(c: Context, trigger: String, seq: List<String>, src: String? = null) {
        main.removeCallbacksAndMessages(TOKEN); gen++
        running = true
        val k = keep(seq)
        log(c, linkedMapOf("what" to "start", "trigger" to trigger, "apps" to seq, "keep" to k, "src" to src, "gen" to gen))
        seq.forEachIndexed { idx, pkg -> main.postDelayed({ launch(c, pkg) }, TOKEN, idx * STEP_DELAY_MS) }
        k?.let { main.postDelayed({ check(c, it, true) }, TOKEN, (seq.size - 1) * STEP_DELAY_MS + CHECK_DELAY_MS) }
    }

    fun appRowLabel(label: String, pkg: String): String = label.ifBlank { pkg }

    /** Launchable apps (MAIN/LAUNCHER) sorted by display label; OJApp itself only when [includeSelf] (the bubble). */
    fun queryLaunchableApps(ctx: Context, includeSelf: Boolean = false): List<Pair<String, String>> {
        val pm = ctx.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val seen = HashSet<String>()
        return pm.queryIntentActivities(intent, 0)
            .mapNotNull { ri ->
                val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
                if ((pkg == ctx.packageName && !includeSelf) || !seen.add(pkg)) return@mapNotNull null
                val label = try { ri.loadLabel(pm).toString().trim() } catch (_: Throwable) { pkg }
                pkg to appRowLabel(label, pkg)
            }
            .sortedBy { it.second.lowercase() }
    }

    private fun log(c: Context, fields: Map<String, Any?>) {
        val app = c.applicationContext
        ProbeLog.post(app, "autolaunch", fields)
    }
}
