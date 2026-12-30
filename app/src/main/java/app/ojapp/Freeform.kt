package app.ojapp

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.provider.Settings
import android.view.WindowManager

/**
 * #31: opens an app as a floating (freeform) window on the centre screen, the way JaecooApp's FloatingAppLauncher does
 * (docs/japp-features-research.md §1): three Settings.Global switches (WRITE_SECURE_SETTINGS), then startActivity with
 * launchBounds + windowingMode 5 on display 0. Size/position come from the size editor (Prefs.freeformRect). No Device Owner. Not done: keeping the window on top (JaecooApp's keeper
 * uses an accessibility service + moveTaskToFront); an app already running fullscreen may just come forward.
 */
object Freeform {
    const val W = 800
    const val H = 450
    const val DOCK_PX = 110 // the car dock covers the bottom of the screen
    // the car status bar: Android keeps a floating window's top below it and pushes the whole window down instead
    // (asked 0,0..960,610 → frame 70..680, 70 px into the dock; owner photo IMG_1592 2026-12-04)
    const val STATUS_PX = 70

    // the dock window's top ~25 px is see-through (its curve starts lower): a window reaching the dock goes 10 px under it (owner 2026-12-04)
    const val DOCK_OVERLAP = 10

    /** Bounds as Android will really draw them: the top starts below the status bar; a bottom at the dock edge of a [screenH] screen goes [DOCK_OVERLAP] lower. Pure. */
    fun onScreen(b: IntArray, screenH: Int = 720): IntArray {
        val dockTop = screenH - DOCK_PX
        return intArrayOf(b[0], maxOf(b[1], STATUS_PX), b[2], if (b[3] >= dockTop) dockTop + DOCK_OVERLAP else maxOf(b[3], STATUS_PX + MIN))
    }
    private fun screenH(c: Context) = c.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds.height()
    const val MIN = 300 // smallest side the size editor allows, px
    val SETTINGS = listOf("enable_freeform_support", "force_resizable_activities", "enable_non_resizable_multi_window")

    /** left, top, right, bottom of a [w]x[h] window in [corner] of an [sw]x[sh] screen, kept above the dock. Pure. */
    fun bounds(corner: Int, sw: Int, sh: Int, w: Int = W, h: Int = H, dock: Int = DOCK_PX): IntArray {
        val ww = minOf(w, sw); val hh = minOf(h, sh - dock)
        val l = if (corner and 1 == 0) 0 else sw - ww
        val t = if (corner and 2 == 0) 0 else sh - dock - hh
        return intArrayOf(l, t, l + ww, t + hh)
    }

    /** [w]x[h] window at [l],[t] kept inside an [sw]x[sh] area (sh = screen minus dock), each side at least [min]. Pure. */
    /** [r] (l, t, r, b) dragged by one corner by dx/dy: only that corner's two edges move, at least [MIN] wide/tall, on screen. Pure. */
    fun resize(r: IntArray, dx: Int, dy: Int, left: Boolean, top: Boolean, sw: Int, sh: Int): IntArray {
        val l = if (left) (r[0] + dx).coerceIn(0, r[2] - MIN) else r[0]
        val rr = if (left) r[2] else (r[2] + dx).coerceIn(r[0] + MIN, sw)
        val t = if (top) (r[1] + dy).coerceIn(0, r[3] - MIN) else r[1]
        val b = if (top) r[3] else (r[3] + dy).coerceIn(r[1] + MIN, sh)
        return intArrayOf(l, t, rr, b)
    }

    fun fit(l: Int, t: Int, w: Int, h: Int, sw: Int, sh: Int, min: Int = MIN): IntArray {
        val ww = w.coerceIn(minOf(min, sw), sw); val hh = h.coerceIn(minOf(min, sh), sh)
        val ll = l.coerceIn(0, sw - ww); val tt = t.coerceIn(0, sh - hh)
        return intArrayOf(ll, tt, ll + ww, tt + hh)
    }

    /** แบ่งจอ: two windows side by side filling an [sw]x[sh] area (sh = screen minus dock), seam at [x], each at least [MIN] wide. Pure. */
    fun split(sw: Int, sh: Int, x: Int): Pair<IntArray, IntArray> {
        val s = x.coerceIn(minOf(MIN, sw / 2), maxOf(sw - MIN, sw / 2))
        return intArrayOf(0, 0, s, sh) to intArrayOf(s, 0, sw, sh)
    }

    /** Seam [x] released within [snap] px of 1/3, 1/2 or 2/3 of [sw] lands exactly on it, else stays. Callers on a scaled preview pass their own reach. Pure. */
    fun snapSeam(x: Int, sw: Int, snap: Int = 48): Int = intArrayOf(sw / 3, sw / 2, sw * 2 / 3).filter { Math.abs(it - x) <= snap }.minByOrNull { Math.abs(it - x) } ?: x

    /** Saved seam (split editor), else the middle of the screen. */
    fun splitX(c: Context): Int = Prefs.splitX(c).takeIf { it > 0 } ?: c.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds.width() / 2

    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private var pendingRight: Runnable? = null

    /**
     * แบ่งจอ (real split screen is a no-go on this car: no divider in SystemUI, split needs a system permission): [left] and
     * [right] open as two floating windows on the two halves. Not a locked split: each keeps its caption bar and can be moved.
     * An app whose old task is reused is moved to its half with moveTaskToFront (#50).
     */
    fun launchSplit(ctx: Context, left: String, right: String): String {
        val c = ctx.applicationContext
        if (left == right) return tr("Split screen: pick 2 different apps", "แบ่งจอ: ต้องเป็น 2 แอปที่ต่างกัน")
        val s = c.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
        val seam = split(s.width(), s.height() - DOCK_PX, splitX(c)).first[2]
        val (l, r) = split(s.width(), s.height() - DOCK_PX, seam)
        pendingRight?.let { main.removeCallbacks(it) }
        pendingRight = null
        SplitHandle.cancel()
        val first = launch(c, left, l, "split-left")
        if ("failed" in first || "no launch intent" in first) return first.replace("หน้าต่างลอย", tr("Floating window", "หน้าต่างลอย")) // shown to the user; the log keeps the Thai
        val rTask = Runnable {
            pendingRight = null
            val second = launch(c, right, r, "split-right")
            if ("failed" !in second && "no launch intent" !in second) SplitHandle.show(c, left, right, seam)
        }
        pendingRight = rTask
        main.postDelayed(rTask, 1500) // the second start must not race the first
        return tr("Split screen: opened 2 apps (${l[2]} | ${r[2] - r[0]} px)", "แบ่งจอ: เปิด 2 แอป (${l[2]} | ${r[2] - r[0]} px)")
    }

    /** Task id of [pkg] in `dumpsys activity recents` ("* Recent #0: Task{1a2b3c #12 … A=10123:com.x …}"). Pure. */
    fun taskIdFromRecents(recents: String, pkg: String): Int? = recents.lineSequence()
        .firstOrNull { "Task{" in it && " sz=0" !in it && Regex("""[:=/{ ]${Regex.escape(pkg)}[/ }]""").containsMatchIn(it) } // sz=0 = no activity left: moving it shows nothing
        ?.let { Regex("""Task\{\w+ #(\d+)""").find(it)?.groupValues?.get(1)?.toIntOrNull() }

    internal fun moveTo(c: Context, taskId: Int, bounds: IntArray): String = try {
        val b = onScreen(bounds, screenH(c))
        val opts = ActivityOptions.makeBasic().setLaunchBounds(Rect(b[0], b[1], b[2], b[3])).toBundle()
        opts.putInt("android.activity.windowingMode", 5)
        c.getSystemService(android.app.ActivityManager::class.java).moveTaskToFront(taskId, 0, opts)
        "ok"
    } catch (t: Throwable) { "failed: $t" }

    /** #63: presses the app's caption maximize button once it is the focused window (1 s, retried at 2.5 s); off the main thread, node searches block while the app is busy. */
    private fun maximizeSoon(c: Context, pkg: String, done: (String) -> Unit) = Thread {
        fun tryOnce(): String = LauncherTapService.running?.maximize(pkg) ?: "no a11y"
        try {
            Thread.sleep(1000)
            val r1 = tryOnce()
            done(if (r1 == "ok" || r1 == "no caption" || r1 == "no a11y") r1 else { Thread.sleep(1500); "$r1, ${tryOnce()}" })
        } catch (_: InterruptedException) {}
    }.start()

    /**
     * #54: brings an existing task for [pkg] to the front via moveTaskToFront, preserving its current windowing mode.
     * Falls back to launching via Freeform (respecting Prefs.bubbleFull) when no task exists or moveTaskToFront fails.
     */
    fun bringToFront(ctx: Context, pkg: String, taskId: Int? = null): String {
        val c = ctx.applicationContext
        if (taskId != null) {
            val res = try {
                c.getSystemService(android.app.ActivityManager::class.java).moveTaskToFront(taskId, 0)
                "front"
            } catch (t: Throwable) { "failed: $t" }
            fun row(max: String?) = ProbeLog.post(c, "freeform", linkedMapOf("what" to "switch", "pkg" to pkg, "task" to taskId, "result" to res, "max" to max))
            // bubble set to full screen: a window left in a split half comes back full (#63)
            if (res == "front" && Prefs.bubbleFull(c)) maximizeSoon(c, pkg) { row(it) } else row(null)
            if (res == "front") return "สลับแอป: $pkg"
        }
        return if (Prefs.bubbleFull(c)) full(c, pkg) else launch(c, pkg)
    }

    /** Saved floating-window bounds (owner sets them in the size editor), else bottom-right 800x450; re-fitted to the screen. */
    fun rect(c: Context): IntArray {
        val s = c.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
        val sw = s.width(); val sh = s.height() - DOCK_PX
        val r = Prefs.freeformRect(c) ?: bounds(3, sw, s.height())
        return fit(r[0], r[1], r[2] - r[0], r[3] - r[1], sw, sh)
    }

    /** Opens [pkg] full screen (bubble default, owner 2026-11-25); an app already open comes forward. */
    fun full(ctx: Context, pkg: String, deep: Intent? = null): String {
        val c = ctx.applicationContext
        val r = try {
            val intent = deep ?: c.packageManager.getLaunchIntentForPackage(pkg) ?: return "no launch intent for $pkg"
            val opts = ActivityOptions.makeBasic().setLaunchDisplayId(0).toBundle()
            opts.putInt("android.activity.windowingMode", 1) // WINDOWING_MODE_FULLSCREEN: a task left floating opens full again
            c.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), opts)
            // a reused task ignores the windowingMode above and stays in its split / float window (#63, car 2026-11-26): press its maximize
            maximizeSoon(c, pkg) { log(c, pkg, "full", "-", "ok", "max $it") }
            return "เต็มจอ: $pkg ok"
        } catch (t: Throwable) { "failed: $t" }
        log(c, pkg, "full", "-", r)
        return "เต็มจอ: $pkg $r"
    }

    /** The three original values as "1,0,-1" (-1 = the key was absent), in SETTINGS order. Pure. */
    fun encodeOrig(values: List<Int>): String = values.joinToString(",")
    /** Inverse of [encodeOrig]; null when malformed or not exactly one value per setting. Pure. */
    fun decodeOrig(s: String?): List<Int>? =
        s?.split(',')?.map { it.trim().toIntOrNull() ?: return null }?.takeIf { it.size == SETTINGS.size }

    /** Turns the three switches on (only writes what differs). Returns what happened. */
    fun enable(c: Context): String {
        if (Prefs.serviceMode(c)) return "blocked: โหมดก่อนเข้าศูนย์"
        if (c.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") != PackageManager.PERMISSION_GRANTED) return "blocked: no WRITE_SECURE_SETTINGS (run tools/install.sh)"
        return try {
            // remember what the car had before our first write, for ServiceMode
            if (Prefs.freeformOrig(c) == null) Prefs.setFreeformOrig(c, encodeOrig(SETTINGS.map { Settings.Global.getInt(c.contentResolver, it, -1) }))
            val off = SETTINGS.filter { Settings.Global.getInt(c.contentResolver, it, 0) != 1 }
            off.forEach { Settings.Global.putInt(c.contentResolver, it, 1) }
            if (off.isEmpty()) "already on" else "turned on ${off.joinToString()}"
        } catch (t: Throwable) { "failed: $t" }
    }

    /** Opens [pkg] as a floating window at [bounds] (default: the saved bounds). Returns a status line for the banner. */
    fun launch(ctx: Context, pkg: String, bounds: IntArray? = null, mode: String = "float"): String {
        val c = ctx.applicationContext
        val en = enable(c)
        val r = try {
            val intent = c.packageManager.getLaunchIntentForPackage(pkg) ?: return "หน้าต่างลอย: no launch intent for $pkg".also { log(c, pkg, mode, en, it) }
            val b = onScreen(bounds ?: rect(c), screenH(c))
            val opts = ActivityOptions.makeBasic().setLaunchBounds(Rect(b[0], b[1], b[2], b[3])).setLaunchDisplayId(0).toBundle()
            opts.putInt("android.activity.windowingMode", 5) // WINDOWING_MODE_FREEFORM, hidden API constant
            val h = android.os.Handler(android.os.Looper.getMainLooper())
            fun task() = taskIdFromRecents(AppCloser.dumpsys(c, 256 * 1024, "activity", "recents"), pkg)
            // an open app is moved, never started a second time: a second YouTube task drew white (owner 2026-12-04, split = tasks #15825 + #15830)
            fun move(task: Int, how: String) = h.post {
                val r1 = moveTo(c, task, b)
                // a fullscreen task still switching to freeform ignores the first move (#50): repeat at ~3 s, harmless when it stuck
                h.postDelayed({ log(c, pkg, mode, en, "ok ${b.joinToString(",")}", "$how $r1, ${moveTo(c, task, b)}") }, 2000)
            }
            Thread {
                val open = task()
                if (open != null) { move(open, "existing"); return@Thread }
                h.post { try { c.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), opts) } catch (t: Throwable) { log(c, pkg, mode, en, "failed: $t") } }
                try { Thread.sleep(1000) } catch (_: InterruptedException) {}
                task()?.let { move(it, "new") } ?: log(c, pkg, mode, en, "ok ${b.joinToString(",")}", "no task")
            }.start()
            return "หน้าต่างลอย: $pkg ok ${b.joinToString(",")}"
        } catch (t: Throwable) { "failed: $t" }
        log(c, pkg, mode, en, r)
        return "หน้าต่างลอย: $pkg $r"
    }

    private fun log(c: Context, pkg: String, mode: String, en: String, result: String, moved: String? = null) =
        ProbeLog.post(c, "freeform", linkedMapOf<String, Any?>("what" to "launch", "pkg" to pkg, "mode" to mode, "settings" to en, "result" to result) + (moved?.let { mapOf("moved" to it) } ?: emptyMap()))
}
