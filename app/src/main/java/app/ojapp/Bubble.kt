package app.ojapp

import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import kotlin.math.abs

/**
 * #32: a draggable round button over every app (TYPE_APPLICATION_OVERLAY on the centre screen). Tap it: a row of up to
 * MAX_APPS pinned apps opens beside it; tap an app: it opens full screen or as a floating window (Prefs.bubbleFull). Position is saved in Prefs.
 * ◫ at the end of the row = แบ่งจอ: tap it, then two apps (left, then right): both open side by side (Freeform.launchSplit).
 * ⇆ at the end of the row = #54 Alt-Tab switcher: replaces the row with the last MAX_APPS recently used apps; tap = moveTaskToFront or launch.
 * Main thread only. Attached from the notification listener (same place as StatusPills) and from the Tools switch.
 */
object Bubble {
    const val MAX_APPS = 6
    /** #24: not a package: the mic entry the owner may add in `แอปในวง` (absent by default). Tap = start / stop a voice session. */
    const val MIC = "ojapp:mic"
    /** #65: command tiles share the app list as "ojapp:act:<Action name>", like MIC. */
    const val ACT_PREFIX = "ojapp:act:"
    fun actionKey(a: GestureActions.Action) = ACT_PREFIX + a.name
    fun actionOf(key: String): GestureActions.Action? =
        if (!key.startsWith(ACT_PREFIX)) null else GestureActions.Action.entries.firstOrNull { it.name == key.removePrefix(ACT_PREFIX) }
    /** Offered in the picker: everything except NONE, HOME (⌂ is always there) and VOICE (the mic tile does it). */
    fun pickableActions(public: Boolean = Edition.PUBLIC) = Edition.actions(public).filter { it != GestureActions.Action.NONE && it != GestureActions.Action.HOME && it != GestureActions.Action.VOICE }
    /** Green tile = the feature is on. */
    fun tileOn(a: GestureActions.Action, gauge: Boolean, ev: Boolean, dockHidden: Boolean) = when (a) {
        GestureActions.Action.GAUGE_MAP_TOGGLE -> gauge
        GestureActions.Action.EV_TOGGLE -> ev
        GestureActions.Action.DOCK_TOGGLE -> dockHidden
        else -> false
    }
    private const val SIZE = 72
    private const val ITEM = 72
    private const val GAP = 18 // owner 2026-11-25: icons sat touching each other
    private const val SWITCHER_TIMEOUT_MS = 6000L
    private const val USAGE_WINDOW_MS = 24L * 60L * 60L * 1000L
    private var wm: WindowManager? = null
    private var bubble: View? = null
    private var row: View? = null
    private var lp: WindowManager.LayoutParams? = null
    private var ctx: Context? = null
    private val main = Handler(Looper.getMainLooper())
    private val autoDismiss = Runnable { closeRow() }
    private var rowGeneration = 0
    private var closedByOutsideAt = 0L
    private var loadingSwitcher = false

    /** Default spot (owner 2026-11-25): bottom-right, [lift] px above the car dock, [edge] px from the right. Pure. */
    fun homeSpot(sw: Int, sh: Int, size: Int, edge: Int, lift: Int) = Pair(sw - size - edge, sh - Freeform.DOCK_PX - size - lift)

    /** Left edge of the app row: right of the bubble, or left of it when that would run off the screen. Pure. */
    fun rowLeft(bx: Int, bubble: Int, rowW: Int, sw: Int, gap: Int) = if (bx + bubble + gap + rowW <= sw) bx + bubble + gap else maxOf(0, bx - gap - rowW)

    /**
     * #54: picks up to [limit] recently used packages in MRU order, excluding [excluded] (self, launcher, system UI)
     * and duplicates. Prefers [recents] (open tasks); falls back to [usageFallback] when [recents] yields nothing. Pure.
     */
    fun pickRecentPackages(
        recents: List<String>,
        usageFallback: List<String> = emptyList(),
        excluded: Set<String> = emptySet(),
        limit: Int = MAX_APPS,
        allowed: ((String) -> Boolean)? = null,
    ): List<String> {
        fun select(src: List<String>) = src.asSequence()
            .filter { it.isNotBlank() && it !in excluded && (allowed == null || allowed(it)) }
            .distinct()
            .take(limit)
            .toList()
        return select(recents).ifEmpty { select(usageFallback) }
    }

    /** #54: reject placeholders as well as packages with no launch intent. Pure for unit tests. */
    fun keepSwitcherIcon(hasLaunchIntent: Boolean, isDefaultIcon: Boolean) = hasLaunchIntent && !isDefaultIcon

    /** Orders (packageName, lastTimeUsed) pairs most-recently-used first, dropping unused (<= 0) and duplicates. Pure. */
    fun orderUsagePackages(entries: List<Pair<String, Long>>): List<String> =
        entries.asSequence()
            .filter { it.first.isNotBlank() && it.second > 0L }
            .sortedByDescending { it.second }
            .map { it.first }
            .distinct()
            .toList()

    private fun layout(x: Int, y: Int, w: Int, h: Int, watchOutside: Boolean = false) = WindowManager.LayoutParams(
        w, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            if (watchOutside) (WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH) else 0,
        PixelFormat.TRANSLUCENT
    ).apply { gravity = Gravity.TOP or Gravity.START; this.x = x; this.y = y }

    /** Makes the bubble match Prefs.bubble and the overlay permission. */
    fun sync(c: Context) {
        if (Prefs.bubble(c) && Settings.canDrawOverlays(c)) attach(c.applicationContext)
        else detach()
        if (bubble == null) Dock.on(c, Dock.Event.BUBBLE_GONE, "bubble off") // #52: the bubble is the way back to a hidden dock (also when attach failed)
    }

    fun isAttached() = bubble != null

    private fun attach(c: Context) {
        if (bubble != null) return
        ctx = c
        val m = c.getSystemService(WindowManager::class.java)
        val size = Ui.dp(c, SIZE)
        val v = FrameLayout(c).apply {
            // dark glass, green ring: reads on any app without hiding what is under it
            background = Ui.box(0xB3141A1F.toInt(), size / 2, Ui.dp(c, 3), 0xFF33D17A.toInt())
            elevation = Ui.dp(c, 6).toFloat()
            addView(Ui.text(c, "☰", 32f, 0xFFFFFFFF.toInt(), bold = true), FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        }
        val screen = m.maximumWindowMetrics.bounds
        val (x0, y0) = homeSpot(screen.width(), screen.height(), size, Ui.dp(c, 24), Ui.dp(c, 36))
        val p = layout(Prefs.bubbleX(c).takeIf { it >= 0 } ?: x0, Prefs.bubbleY(c).takeIf { it >= 0 } ?: y0, size, size)
        val slop = ViewConfiguration.get(c).scaledTouchSlop
        var dx = 0f; var dy = 0f; var sx = 0; var sy = 0; var moved = false; var suppressToggle = false
        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dx = e.rawX; dy = e.rawY; sx = p.x; sy = p.y; moved = false
                    // ACTION_OUTSIDE on the row and ACTION_DOWN on the bubble fire from the same tap; don't reopen right after closing
                    suppressToggle = row != null || (e.eventTime - closedByOutsideAt) < 150L
                }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(e.rawX - dx) > slop || abs(e.rawY - dy) > slop) moved = true
                    if (moved) {
                        closeRow()
                        val s = m.maximumWindowMetrics.bounds
                        p.x = (sx + (e.rawX - dx)).toInt().coerceIn(0, s.width() - size)
                        p.y = (sy + (e.rawY - dy)).toInt().coerceIn(0, s.height() - Freeform.DOCK_PX - size)
                        m.updateViewLayout(v, p)
                    }
                }
                MotionEvent.ACTION_UP -> when {
                    moved -> Prefs.setBubblePos(c, p.x, p.y)
                    suppressToggle -> closeRow()
                    else -> openRow(c)
                }
            }
            true
        }
        // #52: the system removed our window (overlay permission revoked, …): the way back to a hidden dock is gone
        v.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(x: View) {}
            override fun onViewDetachedFromWindow(x: View) { if (bubble === v) { bubble = null; lp = null; closeRow(); log("lost"); Dock.on(c, Dock.Event.BUBBLE_GONE, "bubble lost") } }
        })
        try { m.addView(v, p) } catch (t: Throwable) { log("attach failed: $t"); return }
        wm = m; bubble = v; lp = p
        log("on")
    }

    fun detach() {
        closeRow()
        val v = bubble; bubble = null; lp = null // cleared first: our own removal is not a "lost" bubble
        v?.let { try { wm?.removeView(it) } catch (_: Throwable) {}; log("off") }
    }

    private fun closeRow() {
        main.removeCallbacks(autoDismiss)
        loadingSwitcher = false
        rowGeneration++
        row?.let { try { wm?.removeView(it) } catch (_: Throwable) {} }
        row = null; splitMode = false; splitLeft = null
    }

    private var splitMode = false // ◫ tapped: the next two app taps are the left and right pane
    private var splitLeft: String? = null

    private const val TILE = 0x26FFFFFF
    /** A soft rounded tile behind each row icon, icon inset so neighbours never touch. */
    private fun tile(v: ImageView, item: Int) {
        v.background = Ui.box(TILE, item / 4); v.scaleType = ImageView.ScaleType.FIT_CENTER
        val pad = item / 8; v.setPadding(pad, pad, pad, pad)
    }

    private fun showRow(c: Context, r: LinearLayout, w: Int, timeoutMs: Long = 0L) {
        val m = wm ?: return; val p = lp ?: return
        closeRow()
        val gap = Ui.dp(c, GAP)
        val h = Ui.dp(c, ITEM) + 2 * gap // centred on the bubble, kept above the dock
        val screen = m.maximumWindowMetrics.bounds
        val x = rowLeft(p.x, Ui.dp(c, SIZE), w, screen.width(), gap)
        val y = (p.y - (h - Ui.dp(c, SIZE)) / 2).coerceIn(0, maxOf(0, screen.height() - Freeform.DOCK_PX - h))
        r.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                closedByOutsideAt = e.eventTime // same tap = same event time, whatever the handling delay
                closeRow()
            }
            false
        }
        try {
            m.addView(r, layout(x, y, -2, h, watchOutside = true))
            row = r
            if (timeoutMs > 0L) main.postDelayed(autoDismiss, timeoutMs)
        } catch (t: Throwable) { log("row failed: $t") }
    }

    private fun openRow(c: Context) {
        val pm = c.packageManager
        val item = Ui.dp(c, ITEM); val gap = Ui.dp(c, GAP)
        val picked = Prefs.bubbleApps(c)
        val mic = MIC in picked && Edition.shows(OwnerRow.VOICE)
        val acts = picked.mapNotNull { actionOf(it) }.filter { it in Edition.actions() } // plan 114: a tile saved before the public build hid it is not shown
        val dockHidden = Prefs.dockHidden(c)
        val apps = picked.mapNotNull { pkg -> try { pkg to pm.getApplicationIcon(pkg) } catch (_: Throwable) { null } }
        val r = LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.box(0xE6202428.toInt(), Ui.dp(c, SIZE) / 2)
            setPadding(gap / 2, gap / 2, gap / 2, gap / 2)
            if (dockHidden) addView(Ui.text(c, tr("Dock", "แถบล่าง"), 17f, 0xFFFFFFFF.toInt(), bold = true).apply { // #52: the way back when the car's dock is hidden
                contentDescription = tr("Show the dock", "แสดงแถบล่าง")
                gravity = Gravity.CENTER
                background = Ui.box(0xFF1E8E3E.toInt(), item / 4)
                setOnClickListener { closeRow(); Dock.on(c, Dock.Event.USER_OFF, "bubble") }
            }, LinearLayout.LayoutParams(item, item).apply { marginStart = gap / 2; marginEnd = gap / 2 })
            addView(Ui.text(c, "⌂", 40f, 0xFFFFFFFF.toInt(), bold = true).apply { // owner 2026-11-27: one tap back to the car's home screen
                contentDescription = tr("Go home", "กลับหน้าหลัก")
                gravity = Gravity.CENTER
                background = Ui.box(TILE, item / 4)
                setOnClickListener { closeRow(); goHome(c) }
            }, LinearLayout.LayoutParams(item, item).apply { marginStart = gap / 2; marginEnd = gap / 2 })
            if (mic) addView(ImageView(c).apply {
                setImageResource(android.R.drawable.ic_btn_speak_now)
                contentDescription = "ผู้ช่วยเสียง"
                tile(this, item)
                if (VoiceAssistant.isRunning()) background = Ui.box(0xFF1E8E3E.toInt(), item / 2) // green = a session is running, tap stops it
                setOnClickListener { closeRow(); if (VoiceAssistant.isRunning()) VoiceAssistant.stop("user") else VoiceAssistant.start(c) }
            }, LinearLayout.LayoutParams(item, item).apply { marginStart = gap / 2; marginEnd = gap / 2 })
            for (a in acts) addView(Ui.text(c, GestureActions.shortLabel(a), 17f, 0xFFFFFFFF.toInt(), bold = true).apply {
                contentDescription = a.label
                gravity = Gravity.CENTER
                maxLines = 2
                val on = tileOn(a, Prefs.gaugeMapAlways(c), Prefs.evStations(c), dockHidden)
                background = Ui.box(if (on) 0xFF1E8E3E.toInt() else TILE, item / 4)
                setOnClickListener { closeRow(); GestureCam.runAction(c, a, -1) }
            }, LinearLayout.LayoutParams(item, item).apply { marginStart = gap / 2; marginEnd = gap / 2 })
            if (apps.isEmpty() && !mic && acts.isEmpty()) addView(Ui.text(c, tr("No apps picked yet (C5 App > Windows > Bubble apps)", "ยังไม่เลือกแอป (Tools > ทริป)"), 24f, 0xFFFFFFFF.toInt(), bold = true).apply {
                setPadding(gap / 2, 0, gap / 2, 0)
            })
            for ((pkg, icon) in apps) addView(ImageView(c).apply {
                setImageDrawable(icon)
                tile(this, item)
                setOnClickListener {
                    val first = splitLeft
                    when {
                        !splitMode -> { closeRow(); if (Prefs.bubbleFull(c)) Freeform.full(c, pkg) else Freeform.launch(c, pkg) }
                        first == null -> { splitLeft = pkg; alpha = 0.4f } // left pane chosen; the same app cannot be both
                        first != pkg -> { closeRow(); Prefs.setSplitApps(c, listOf(first, pkg)); Freeform.launchSplit(c, first, pkg) }
                    }
                }
            }, LinearLayout.LayoutParams(item, item).apply { marginStart = gap / 2; marginEnd = gap / 2 })
            if (apps.size >= 2) addView(Ui.text(c, "◫", 40f, 0xFFFFFFFF.toInt(), bold = true).apply {
                gravity = Gravity.CENTER
                background = Ui.box(TILE, item / 4)
                setOnClickListener {
                    splitMode = !splitMode; splitLeft = null
                    background = Ui.box(if (splitMode) 0xFF1E8E3E.toInt() else TILE, item / 4)
                    (parent as? LinearLayout)?.let { p -> for (i in 0 until p.childCount) p.getChildAt(i).alpha = 1f }
                }
            }, LinearLayout.LayoutParams(item, item).apply { marginStart = gap / 2; marginEnd = gap / 2 })
            addView(Ui.text(c, "⇆", 40f, 0xFFFFFFFF.toInt(), bold = true).apply {
                contentDescription = tr("Switch apps", "สลับแอป")
                gravity = Gravity.CENTER
                background = Ui.box(TILE, item / 4)
                setOnClickListener { openSwitcherRow(c) }
            }, LinearLayout.LayoutParams(item, item).apply { marginStart = gap / 2; marginEnd = gap / 2 })
        }
        val w = if (apps.isEmpty() && !mic && acts.isEmpty()) Ui.dp(c, 420) + (if (dockHidden) 3 else 2) * (item + gap) else (apps.size + acts.size + (if (mic) 1 else 0) + (if (dockHidden) 1 else 0) + (if (apps.size >= 2) 1 else 0) + 2) * (item + gap) + gap
        showRow(c, r, w)
    }

    /** Same as the HOME key (accessibility), else the launcher's HOME intent; freeform windows go behind it too. */
    internal fun goHome(c: Context) {
        val ok = LauncherTapService.running?.home() == true || try {
            c.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
        } catch (_: Throwable) { false }
        log("home $ok")
    }

    private data class RecentEntry(val pkg: String, val icon: Drawable, val label: String, val taskId: Int?)

    private fun excludedPackages(c: Context): Set<String> {
        val homes = try {
            c.packageManager.queryIntentActivities(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0
            ).mapNotNull { it.activityInfo?.packageName }
        } catch (_: Throwable) { emptyList() }
        return setOf(c.packageName, LauncherTap.LAUNCHER, LauncherTap.SYSTEMUI) + homes
    }

    private fun queryUsagePackages(c: Context): List<String> {
        return try {
            val usm = c.getSystemService(UsageStatsManager::class.java) ?: return emptyList()
            val now = System.currentTimeMillis()
            val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - USAGE_WINDOW_MS, now) ?: return emptyList()
            orderUsagePackages(stats.map { it.packageName to it.lastTimeUsed })
        } catch (_: Throwable) { emptyList() }
    }

    private fun openSwitcherRow(c: Context) {
        if (loadingSwitcher) return
        loadingSwitcher = true
        val gen = rowGeneration
        Thread {
            val recentsText = AppCloser.dumpsys(c, 256 * 1024, "activity", "recents")
            val recentsPkgs = AppCloser.openApps(recentsText)
            val usagePkgs = queryUsagePackages(c)
            val excluded = excludedPackages(c)
            val pm = c.packageManager
            val launchable = AutoLaunch.queryLaunchableApps(c, includeSelf = true).map { it.first }.toSet()
            val resolved = HashMap<String, RecentEntry>()
            val pkgs = pickRecentPackages(recentsPkgs, usagePkgs, excluded, MAX_APPS) { pkg ->
                val taskId = Freeform.taskIdFromRecents(recentsText, pkg)
                val canLaunch = pkg in launchable && pm.getLaunchIntentForPackage(pkg) != null
                if (!canLaunch) return@pickRecentPackages false
                val icon = try { pm.getApplicationIcon(pkg) } catch (_: Throwable) { null } ?: return@pickRecentPackages false
                val defaultIcon = try { pm.defaultActivityIcon.constantState == icon.constantState } catch (_: Throwable) { false }
                if (!keepSwitcherIcon(true, defaultIcon)) { log("switch dropped pkg=$pkg reason=default-icon"); return@pickRecentPackages false }
                val label = try { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() } catch (_: Throwable) { pkg }
                resolved[pkg] = RecentEntry(pkg, icon, label, taskId)
                true
            }
            val entries = pkgs.mapNotNull { resolved[it] }
            main.post {
                loadingSwitcher = false
                if (bubble == null || rowGeneration != gen) return@post
                showSwitcherRow(c, entries)
            }
        }.start()
    }

    private fun showSwitcherRow(c: Context, entries: List<RecentEntry>) {
        val item = Ui.dp(c, ITEM); val gap = Ui.dp(c, GAP)
        val r = LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.box(0xE6202428.toInt(), Ui.dp(c, SIZE) / 2)
            setPadding(gap / 2, gap / 2, gap / 2, gap / 2)
            if (entries.isEmpty()) {
                addView(Ui.text(c, tr("No open apps", "ไม่มีแอปที่เปิดอยู่"), 24f, 0xFFFFFFFF.toInt(), bold = true).apply {
                    setPadding(gap / 2, 0, gap / 2, 0)
                    setOnClickListener { closeRow() }
                })
            } else {
                for (entry in entries) addView(ImageView(c).apply {
                    setImageDrawable(entry.icon)
                    contentDescription = entry.label
                    tile(this, item)
                    setOnClickListener {
                        closeRow()
                        Freeform.bringToFront(c, entry.pkg, entry.taskId)
                    }
                }, LinearLayout.LayoutParams(item, item).apply { marginStart = gap / 2; marginEnd = gap / 2 })
            }
        }
        val w = if (entries.isEmpty()) Ui.dp(c, 300) else entries.size * (item + gap) + gap
        showRow(c, r, w, SWITCHER_TIMEOUT_MS)
    }

    private fun log(what: String) {
        val app = ctx ?: return
        ProbeLog.post(app, "freeform", linkedMapOf("what" to "bubble", "state" to what))
    }
}
