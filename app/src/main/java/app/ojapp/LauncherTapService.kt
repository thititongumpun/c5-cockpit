package app.ojapp

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent

/** #107 probe: Maps draws its guidance card (turn, "แล้ว" chip, lanes) in the top of the 720 px screen. */
private const val CARD_PX = 420

/** The launcher's nav card starts a hidden TurboDog explicitly; the only hook is seeing the click and opening Maps ourselves. */
class LauncherTapService : AccessibilityService() {
    private var logged = 0

    private var clicks = 0
    private var seenUntil = 0L

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var destScan = false // a look at Maps' screen is already scheduled
    // node searches block until Maps answers (seconds when it is busy): never on the main thread the gauge map runs on
    private val scan by lazy { Handler(android.os.HandlerThread("ojapp-dest-scan").apply { start() }.looper) }

    /** One search call in Maps' window for "จุดหมาย, <name>" (directions screen); nothing is tapped. */
    private fun scanDest() {
        if (NavState.current.active) return
        try {
            val root = rootInActiveWindow ?: return
            if (root.packageName?.toString() !in LauncherTap.MAPS) return
            val name = root.findAccessibilityNodeInfosByText(RouteLine.DEST_PREFIX.trim())
                ?.firstNotNullOfOrNull { RouteLine.screenDest(it.contentDescription?.toString()) } ?: return
            main.post { RouteLine.onScreenName(this, name) }
        } catch (_: Throwable) {}
    }

    private var lastRoutes: String? = null
    private var routesAt = 0L
    private var routesLogged = 0

    /** Plan 083 probe, nothing tapped: on Maps' directions / route-options screen log every node (id|class|text|desc|bounds|clickable),
     *  the nodes that look like a route card (time, km, toll) with their parent chain, and a full-screen JPEG. Change-only. */
    private fun scanRoutes() {
        try {
            val root = rootInActiveWindow ?: return
            val inMaps = root.packageName?.toString() in LauncherTap.MAPS
            val all = if (inMaps) nodes(root).toList() else emptyList()
            val hasDest = all.any { RouteLine.screenDest(it.contentDescription?.toString()) != null }
            val r = android.graphics.Rect()
            val rows = all.map { n ->
                n.getBoundsInScreen(r)
                listOf(n.viewIdResourceName?.substringAfter(":id/"), n.className?.toString()?.substringAfterLast('.'), n.text?.toString()?.take(120),
                    n.contentDescription?.toString()?.take(120), "${r.left},${r.top},${r.right},${r.bottom}", n.isClickable).joinToString("|")
            }
            val shape = all.joinToString(";") { "${it.viewIdResourceName}|${it.text}|${it.contentDescription}" } // bounds left out: the sheet slides
            val now = android.os.SystemClock.elapsedRealtime()
            if (!LauncherTap.routesProbeDue(inMaps, NavState.current.active, hasDest, shape != lastRoutes, routesAt, now, routesLogged)) return
            lastRoutes = shape; routesAt = now; routesLogged++
            val img = routesShot()
            navRow(linkedMapOf("what" to "routes", "n" to rows.size, "nodes" to rows, "img" to img))
            val hits = all.filter { LauncherTap.isRouteHit(it.text?.toString()) || LauncherTap.isRouteHit(it.contentDescription?.toString()) }.take(30).map { n ->
                val path = generateSequence(n.parent) { it.parent }.take(6).joinToString("<") { "${it.viewIdResourceName?.substringAfter(":id/")}|${it.className?.toString()?.substringAfterLast('.')}" }
                "${n.viewIdResourceName?.substringAfter(":id/")}|${n.text?.toString()?.take(120)}|${n.contentDescription?.toString()?.take(120)} < $path"
            }
            navRow(linkedMapOf("what" to "routes_hits", "n" to hits.size, "hits" to hits))
        } catch (_: Throwable) {}
    }

    /** Full screen, 60 % size JPEG, into probe/img (uploaded with the logs). File name, or null when skipped. */
    private fun routesShot(): String? {
        if (Edition.PUBLIC || android.os.Build.VERSION.SDK_INT < 30) return null // public: no probe/ files
        val name = "routes-${System.currentTimeMillis()}.jpg"
        takeScreenshot(android.view.Display.DEFAULT_DISPLAY, java.util.concurrent.Executor { scan.post(it) }, object : TakeScreenshotCallback {
            override fun onSuccess(s: ScreenshotResult) {
                try {
                    val hb = s.hardwareBuffer
                    val full = android.graphics.Bitmap.wrapHardwareBuffer(hb, s.colorSpace)?.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
                    hb.close()
                    full ?: return
                    val small = android.graphics.Bitmap.createScaledBitmap(full, full.width * 3 / 5, full.height * 3 / 5, true)
                    val f = java.io.File(java.io.File(getExternalFilesDir(null), "probe/img").apply { mkdirs() }, name)
                    f.outputStream().use { small.compress(android.graphics.Bitmap.CompressFormat.JPEG, 75, it) }
                } catch (t: Throwable) { navRow(linkedMapOf("what" to "routes_shot", "err" to t.toString())) }
            }
            override fun onFailure(code: Int) { navRow(linkedMapOf("what" to "routes_shot", "err" to "code $code")) }
        })
        return name
    }

    @Volatile private var confirmScan = false // a look for Maps' leave-navigation dialog is already scheduled
    @Volatile private var thenScan = false
    private var lastThen: String? = null

    /** Visible nodes of [root] breadth-first, depth <= 25, at most 400 nodes. */
    private fun nodes(root: android.view.accessibility.AccessibilityNodeInfo): Sequence<android.view.accessibility.AccessibilityNodeInfo> = sequence {
        val q = ArrayDeque(listOf(root to 0))
        var n = 0
        while (q.isNotEmpty() && n++ < 400) {
            val (node, d) = q.removeFirst()
            yield(node)
            if (d < 25) for (i in 0 until node.childCount) node.getChild(i)?.let { q.addLast(it to d + 1) }
        }
    }

    /** #107 probe: during navigation with Maps in front, log the next-step chip (text, desc, id, class) and its siblings' descriptions (the arrow icon). Change-only. */
    private fun scanThen() {
        try {
            val root = rootInActiveWindow ?: return
            if (root.packageName?.toString() !in LauncherTap.MAPS) return
            val hits = nodes(root).filter { LauncherTap.isThenLabel(it.text?.toString()) || LauncherTap.isThenLabel(it.contentDescription?.toString()) }.take(3).map { n ->
                val p = n.parent
                val sib = if (p == null) emptyList() else (0 until minOf(p.childCount, 6)).mapNotNull { p.getChild(it) }
                    .map { "${it.viewIdResourceName}|${it.className}|${(it.contentDescription ?: it.text)?.toString()?.take(40)}" }
                linkedMapOf("text" to n.text?.toString()?.take(60), "desc" to n.contentDescription?.toString()?.take(60),
                    "id" to n.viewIdResourceName, "cls" to n.className?.toString(), "sib" to sib)
            }.toList()
            val key = hits.toString()
            NavState.setThen(hits.firstNotNullOfOrNull { LauncherTap.thenKind(it["desc"] as String?) }) // #107 chip on the cluster pill
            if (key == lastThen) return
            lastThen = key
            navRow(linkedMapOf("what" to "then", "n" to hits.size, "hits" to hits, "title" to NavState.current.title))
        } catch (_: Throwable) {}
    }

    private var lastCard: String? = null
    private var lastShape: String? = null
    private var shotAt = 0L
    private var shots = 0

    /** #107 probe: Maps' guidance card (turn, "แล้ว" chip, lane row) = nodes in the top [CARD_PX] with an id, text or desc.
     *  Change-only row; on a change also a cropped screenshot (lanes may be drawn with no node), >= 15 s apart, <= 20 per run. */
    private fun scanCard() {
        try {
            val root = rootInActiveWindow ?: return
            if (root.packageName?.toString() !in LauncherTap.MAPS) return
            val r = android.graphics.Rect()
            val items = nodes(root).mapNotNull { n ->
                n.getBoundsInScreen(r)
                val id = n.viewIdResourceName?.substringAfter(":id/"); val t = n.text?.toString()?.take(40); val d = n.contentDescription?.toString()?.take(60)
                if (r.isEmpty || r.top >= CARD_PX || (id == null && t == null && d == null)) null
                else "$id|${n.className?.toString()?.substringAfterLast('.')}|$t|$d" to "${r.left},${r.top},${r.right},${r.bottom}"
            }.take(40).toList()
            val key = items.joinToString(";") { it.first } // bounds left out: the card slides a few px while driving
            if (key == lastCard) return
            lastCard = key
            // shoot only when the card's shape changes (node ids / classes, step card height): lanes add a row; distance text alone does not
            val step = items.firstOrNull { it.first.startsWith("pager_step_container|") }?.second?.split(',')?.let { it[3].toInt() - it[1].toInt() }
            val shape = items.filter { !it.first.startsWith("null|") }.joinToString(";") { it.first.split('|').take(2).joinToString("|") } + "#" + step // id-less map labels come and go
            val img = if (shape != lastShape) { lastShape = shape; cardShot() } else null
            navRow(linkedMapOf("what" to "card", "n" to items.size, "nodes" to items.map { "${it.first}|${it.second}" }, "img" to img, "stepH" to step, "title" to NavState.current.title))
        } catch (_: Throwable) {}
    }

    /** Top [CARD_PX] of the screen, 60 % size JPEG, into probe/img (uploaded with the logs). File name, or null when skipped. */
    private fun cardShot(): String? {
        val now = android.os.SystemClock.elapsedRealtime()
        if (Edition.PUBLIC || shots >= 20 || now - shotAt < 15_000 || android.os.Build.VERSION.SDK_INT < 30) return null
        shotAt = now; shots++
        val name = "guide-${System.currentTimeMillis()}.jpg"
        takeScreenshot(android.view.Display.DEFAULT_DISPLAY, java.util.concurrent.Executor { scan.post(it) }, object : TakeScreenshotCallback {
            override fun onSuccess(s: ScreenshotResult) {
                try {
                    val hb = s.hardwareBuffer
                    val full = android.graphics.Bitmap.wrapHardwareBuffer(hb, s.colorSpace)?.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
                    hb.close()
                    full ?: return
                    val top = android.graphics.Bitmap.createBitmap(full, 0, 0, full.width, minOf(CARD_PX, full.height))
                    val small = android.graphics.Bitmap.createScaledBitmap(top, top.width * 3 / 5, top.height * 3 / 5, true)
                    val f = java.io.File(java.io.File(getExternalFilesDir(null), "probe/img").apply { mkdirs() }, name)
                    f.outputStream().use { small.compress(android.graphics.Bitmap.CompressFormat.JPEG, 75, it) }
                } catch (t: Throwable) { navRow(linkedMapOf("what" to "card_shot", "err" to t.toString())) }
            }
            override fun onFailure(code: Int) { navRow(linkedMapOf("what" to "card_shot", "err" to "code $code")) }
        })
        return name
    }

    /** #83: tap Maps' confirm button once, only within CONFIRM_MS after OJApp's own nav intent. */
    private fun confirmExit() {
        try {
            if (!LauncherTap.confirmWindow(LauncherTap.navSentAt, android.os.SystemClock.elapsedRealtime())) return
            val root = rootInActiveWindow ?: return
            if (root.packageName?.toString() !in LauncherTap.MAPS) return
            val b = nodes(root).firstOrNull { it.isClickable && it.isVisibleToUser &&
                LauncherTap.isConfirm(it.viewIdResourceName, (it.text ?: it.contentDescription)?.toString()) } ?: return
            LauncherTap.navSentAt = 0 // once per intent
            val result = tapCentre(b)
            navRow(linkedMapOf("what" to "confirm", "id" to b.viewIdResourceName, "text" to (b.text ?: b.contentDescription)?.toString(), "result" to result))
        } catch (_: Throwable) {}
    }

    /** Called by [LauncherTap.markNav]: log Maps' clickable nodes once, 2 s later (shows the dialog's real ids/texts). */
    fun afterNav() { scan.postDelayed({ dumpButtons() }, 2000) }

    private fun dumpButtons() {
        try {
            val root = rootInActiveWindow ?: return
            val buttons = nodes(root).filter { it.isClickable }.take(12)
                .map { "${it.viewIdResourceName}|${(it.text ?: it.contentDescription)?.toString()?.take(40)}" }.toList()
            navRow(linkedMapOf("what" to "after", "pkg" to root.packageName?.toString(), "buttons" to buttons))
        } catch (_: Throwable) {}
    }

    private fun navRow(f: Map<String, Any?>) =
        ProbeLog.post(this, "nav", f)

    private var launcherTop: String? = null // class of the launcher's last opened activity window

    /** True while the launcher's card / wallpaper editor is the window on screen (WallpaperGuard closes it with BACK). */
    fun deskEditorOpen(): Boolean = LauncherTap.isDeskEditor(launcherTop) && activePkg() == LauncherTap.LAUNCHER
    fun closeDeskEditor(): Boolean { launcherTop = null; return back() }

    /** The window list is read by CarPanelGuard while our own dock is up (no events needed for that); off otherwise. */
    fun applyBounds() {
        val flag = android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        serviceInfo = serviceInfo?.apply { flags = if (OwnDock.isUp()) flags or flag else flags and flag.inv() }
    }


    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            // activities only: a popup's class (android.widget.…) must not hide that the editor is still open
            if (e.packageName == LauncherTap.LAUNCHER) e.className?.toString()?.takeIf { it.startsWith("com.") }?.let { launcherTop = it }
            SplitHandle.onWindowChanged(e.packageName?.toString(), e.className?.toString())
        }
        if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || e.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            // #25 path B: Maps' screen changed and no navigation runs yet: one look, 0.7 s later, for the destination field
            if (!destScan && e.packageName?.toString() in LauncherTap.MAPS && !NavState.current.active) {
                destScan = true
                scan.postDelayed({ scanDest(); scanRoutes(); destScan = false }, 1500) // at most one look per 1.5 s however many events Maps sends
            }
            // #107 probe: during navigation, one look per 2 s for Maps' "แล้ว" chip (log only)
            if (!thenScan && e.packageName?.toString() in LauncherTap.MAPS && NavState.current.active) {
                thenScan = true
                scan.postDelayed({ scanThen(); scanCard(); thenScan = false }, 2000)
            }
            // #83: right after our own nav intent Maps may ask to leave the current navigation: one look per 300 ms
            if (!confirmScan && e.packageName?.toString() in LauncherTap.MAPS &&
                LauncherTap.confirmWindow(LauncherTap.navSentAt, android.os.SystemClock.elapsedRealtime())) {
                confirmScan = true
                scan.postDelayed({ confirmExit(); confirmScan = false }, 300)
            }
            return
        }
        // learning mode: while a Capture runs, log every tap so view ids (camera icon, gesture settings…) can be read from the upload
        if (e.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED && Capture.active()) logClick(e)
        if (e.eventType != AccessibilityEvent.TYPE_VIEW_CLICKED || (e.packageName != LauncherTap.LAUNCHER && e.packageName != LauncherTap.SYSTEMUI)) return
        val src = e.source
        val id = src?.viewIdResourceName
        @Suppress("DEPRECATION") src?.recycle()
        if (!LauncherTap.isNavCard(e.packageName?.toString(), id)) return // non-nav clicks aren't logged: they'd eat the 200-row cap
        if (LauncherTap.opensOjApp(id)) {
            log(id, "ojapp")
            Handler(Looper.getMainLooper()).postDelayed({
                try { startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)) }
                catch (t: Throwable) { log(null, "launch-failed ${t.javaClass.simpleName}") }
            }, 200)
            return
        }
        // a suspended TurboDog (it came back suspended on 2026-11-23 19:41) cannot navigate either: still open Maps
        val turbodog = try { packageManager.getApplicationInfo("com.astrob.turbodog", 0).let { it.enabled && it.flags and android.content.pm.ApplicationInfo.FLAG_SUSPENDED == 0 } } catch (_: PackageManager.NameNotFoundException) { false }
        if (turbodog) { log(id, "skip-turbodog"); return }
        val nav = LauncherTap.homeNav(id, Prefs.home(this))
        log(id, if (nav != null) "maps-home" else "maps")
        // wait so our start lands after the launcher's own (failing) TurboDog start
        Handler(Looper.getMainLooper()).postDelayed({ launch(nav) }, 200)
    }

    private fun launch(nav: String?) {
        try {
            val pkg = LauncherTap.pickMaps { packageManager.getLaunchIntentForPackage(it) != null } ?: return log(null, "no-maps-installed")
            val i = if (nav != null) Intent(Intent.ACTION_VIEW, android.net.Uri.parse(nav)).setPackage(pkg) else packageManager.getLaunchIntentForPackage(pkg)!!
            startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            if (nav != null) LauncherTap.markNav() // #83
            if (nav != null) RouteLine.setDest(this, Prefs.home(this), "home") // #25: the gauge map draws the way there
        } catch (t: Throwable) { log(null, "launch-failed ${t.javaClass.simpleName}") }
    }

    override fun onInterrupt() {}

    override fun onServiceConnected() { super.onServiceConnected(); running = this; applyBounds() }
    override fun onDestroy() { running = null; super.onDestroy() }

    /** Package of the focused window (FavKey closes the car's Favorite picker with it). */
    fun activePkg(): String? = try { rootInActiveWindow?.packageName?.toString() } catch (_: Throwable) { null }
    fun back(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)
    fun home(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)

    /**
     * #63: a task once floating stays floating on this ROM (no start flag or moveTaskToFront makes it full screen, adb 2026-11-26),
     * but a touch on its caption's maximize button does (needs canPerformGestures). [pkg] must be the focused window; "no caption" = already full screen.
     */
    fun maximize(pkg: String): String {
        try {
            val root = rootInActiveWindow ?: return "no window"
            if (root.packageName?.toString() != pkg) return "front=${root.packageName}"
            val b = root.findAccessibilityNodeInfosByViewId("android:id/maximize_window").firstOrNull() ?: return "no caption"
            // the caption maximizes only on a real touch (DecorCaptionView handles the tap itself; ACTION_CLICK returns true and does nothing, adb 2026-11-26)
            return tapCentre(b)
        } catch (t: Throwable) { return "failed: $t" }
    }

    /** A real 50 ms touch at the node's centre (needs canPerformGestures). */
    private fun tapCentre(node: android.view.accessibility.AccessibilityNodeInfo): String {
        val r = android.graphics.Rect().also { node.getBoundsInScreen(it) }
        val path = android.graphics.Path().apply { moveTo(r.exactCenterX(), r.exactCenterY()) }
        val g = android.accessibilityservice.GestureDescription.Builder().addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(path, 0, 50)).build()
        return if (dispatchGesture(g, null, null)) "ok" else "tap failed"
    }

    companion object {
        @Volatile var running: LauncherTapService? = null
    }

    private fun logClick(e: AccessibilityEvent) {
        if (Capture.until != seenUntil) { seenUntil = Capture.until; clicks = 0 } // cap is per capture
        if (clicks++ >= 300) return
        try {
            val src = e.source
            val id = src?.viewIdResourceName
            @Suppress("DEPRECATION") src?.recycle()
            val f = linkedMapOf("pkg" to e.packageName?.toString(), "id" to id, "cls" to e.className?.toString(), "text" to e.text?.joinToString(" ")?.take(80))
            ProbeLog.post(this, "click", f)
        } catch (_: Throwable) {}
    }

    private fun log(id: String?, action: String) {
        if (logged++ >= 200) return
        ProbeLog.post(this, "launcher", linkedMapOf("id" to (id ?: ""), "action" to action))
    }
}
