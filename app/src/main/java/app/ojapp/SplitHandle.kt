package app.ojapp

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Live split divider overlay shown between two apps opened by [Freeform.launchSplit].
 * Thin draggable vertical handle (36 dp touch target, 6 dp pill, small ✕) above the dock;
 * release snaps with [Freeform.snapSeam], resizes both windows with [Freeform.moveTo], and saves [Prefs.splitX].
 * Main thread only for views; window-list checks run off the main thread every 2 s (and on accessibility window changes).
 */
object SplitHandle {
    private const val HANDLE_DP = 36 // ~5 mm at density 1.0: grabbable in a moving car
    private const val PILL_DP = 6
    private const val PILL_H_DP = 80
    private const val LINE_DP = 2
    private const val CLOSE_H_DP = 28
    private const val SNAP_DP = 48
    private const val POLL_MS = 3_000L
    private const val GRACE_MS = 4_000L // allow Freeform.launch's 1 s + 2 s moveTo retries to finish settling
    private const val A11Y_DELAY_MS = 300L

    private val OVERLAY_PKGS = setOf(
        LauncherTap.SYSTEMUI,
        "com.desaysv.svhvac",
        "com.iflytek.autofly.sceneengine",
        "android",
    )

    private val main = Handler(Looper.getMainLooper())
    private var wm: WindowManager? = null
    private var view: View? = null
    private var lp: WindowManager.LayoutParams? = null
    private var ctx: Context? = null
    private var leftPkg = ""
    private var rightPkg = ""
    private var seamX = 0
    private var sw = 0
    private var sh = 0
    private var handleW = 0
    private var dragging = false
    private var graceUntil = 0L
    private var generation = 0

    private val pollTask = Runnable { checkAlive(fromA11yPkg = null, fromA11yCls = null) }
    private var pendingA11y: Runnable? = null

    /** Overlay X coordinate so a [handleW]-wide handle sits centered on [seamX], kept inside [0, sw - handleW]. Pure. */
    fun handleX(seamX: Int, handleW: Int, sw: Int): Int =
        (seamX - handleW / 2).coerceIn(0, maxOf(0, sw - handleW))

    /** Seam X during a drag starting at [startSeam] with finger delta [dx], clamped via [Freeform.split]. Pure. */
    fun dragSeam(startSeam: Int, dx: Float, sw: Int, sh: Int): Int =
        Freeform.split(sw, sh, startSeam + dx.roundToInt()).first[2]

    /**
     * Packages with an on-screen activity (`nowVisible=true`) in `dumpsys activity activities`; null when the dump has no activity
     * records (no DUMP). The app's uid gets "Can't find service: window", and recents marks every task visible and keeps its order
     * at HOME (adb 2026-11-26), so this is the source that changes when the split apps leave the screen. Pure.
     */
    fun visiblePkgs(dumpsys: String): Set<String>? {
        var pkg: String? = null
        var any = false
        val out = HashSet<String>()
        val rec = Regex("""ActivityRecord\{\w+ u\d+ ([\w.]+)/""")
        for (l in dumpsys.lineSequence()) {
            rec.find(l)?.let { pkg = it.groupValues[1]; any = true }
            if ("nowVisible=true" in l) pkg?.let { out += it }
        }
        return if (any) out else null
    }

    /** Whether an accessibility window-state change for ([pkg], [cls]) warrants checking if split is gone. Pure. */
    fun shouldCheckOnWindowEvent(pkg: String?, cls: String?, left: String, right: String, selfPkg: String): Boolean {
        if (pkg.isNullOrBlank() || pkg == left || pkg == right || pkg in OVERLAY_PKGS) return false
        if (cls != null && (cls.startsWith("android.widget.") || cls.startsWith("android.inputmethodservice."))) return false
        if (pkg == selfPkg && cls != null && !cls.startsWith(selfPkg)) return false
        return true
    }

    /** Attaches or replaces the live divider overlay after [Freeform.launchSplit]. Any thread. */
    fun show(c: Context, left: String, right: String, seam: Int) {
        val app = c.applicationContext
        main.post { attach(app, left, right, seam) }
    }

    /** Removes the divider overlay if shown. Any thread. */
    fun cancel(reason: String = "replaced") {
        main.post { hide(reason) }
    }

    /** Called by [LauncherTapService] when `TYPE_WINDOW_STATE_CHANGED` fires. */
    fun onWindowChanged(pkg: String?, cls: String?) {
        main.post {
            val app = ctx ?: return@post
            if (view == null || dragging) return@post
            if (!shouldCheckOnWindowEvent(pkg, cls, leftPkg, rightPkg, app.packageName)) return@post
            if (SystemClock.elapsedRealtime() < graceUntil) return@post
            pendingA11y?.let { main.removeCallbacks(it) }
            val r = Runnable {
                pendingA11y = null
                checkAlive(fromA11yPkg = pkg, fromA11yCls = cls)
            }
            pendingA11y = r
            main.postDelayed(r, A11Y_DELAY_MS)
        }
    }

    private fun attach(app: Context, left: String, right: String, seam: Int) {
        hide("replaced", silent = true)
        if (!Settings.canDrawOverlays(app)) return
        val m = app.getSystemService(WindowManager::class.java)
        val bounds = m.maximumWindowMetrics.bounds
        val width = bounds.width()
        val splitHeight = bounds.height() - Freeform.DOCK_PX
        val topInset = m.maximumWindowMetrics.windowInsets
            .getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top
        val overlayH = maxOf(1, splitHeight - topInset)
        val hw = Ui.dp(app, HANDLE_DP)
        val clampedSeam = Freeform.split(width, splitHeight, seam).first[2]

        val guide = View(app).apply {
            setBackgroundColor(0xCC3B82F6.toInt())
            visibility = View.GONE
        }
        val idlePill = Ui.box(0xCC182230.toInt(), Ui.dp(app, 3), Ui.dp(app, 1), 0xCCFFFFFF.toInt())
        val activePill = Ui.box(0xFF3B82F6.toInt(), Ui.dp(app, 3), Ui.dp(app, 1), 0xFFFFFFFF.toInt())
        val pill = View(app).apply { background = idlePill }
        val close = Ui.text(app, "✕", 14f, 0xFFFFFFFF.toInt(), bold = true).apply {
            gravity = Gravity.CENTER
            contentDescription = tr("Close the split divider", "ปิดเส้นแบ่งจอ")
            background = Ui.box(0xCC141A1F.toInt(), Ui.dp(app, 12), Ui.dp(app, 1), 0x80FFFFFF.toInt())
            setOnClickListener { hide("close") }
        }
        val root = FrameLayout(app).apply {
            addView(guide, FrameLayout.LayoutParams(Ui.dp(app, LINE_DP), -1, Gravity.CENTER_HORIZONTAL))
            addView(pill, FrameLayout.LayoutParams(Ui.dp(app, PILL_DP), Ui.dp(app, PILL_H_DP), Gravity.CENTER))
            // bottom, not top: the top sits on the left window's own caption ✕
            addView(close, FrameLayout.LayoutParams(hw, Ui.dp(app, CLOSE_H_DP), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = Ui.dp(app, 6)
            })
        }
        val p = WindowManager.LayoutParams(
            hw,
            overlayH,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = handleX(clampedSeam, hw, width)
            y = topInset
            fitInsetsTypes = 0 // place below the status bar ourselves, don't rely on default inset fitting
        }

        val slop = ViewConfiguration.get(app).scaledTouchSlop
        var downRawX = 0f
        var startSeam = clampedSeam
        var moved = false
        root.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragging = true
                    downRawX = e.rawX
                    startSeam = seamX
                    moved = false
                    guide.visibility = View.VISIBLE
                    pill.background = activePill
                }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(e.rawX - downRawX) > slop) moved = true
                    if (moved) {
                        val preview = dragSeam(startSeam, e.rawX - downRawX, sw, sh)
                        p.x = handleX(preview, handleW, sw)
                        try { m.updateViewLayout(root, p) } catch (_: Throwable) {}
                    }
                }
                MotionEvent.ACTION_UP -> {
                    dragging = false
                    guide.visibility = View.GONE
                    pill.background = idlePill
                    if (moved) {
                        val raw = dragSeam(startSeam, e.rawX - downRawX, sw, sh)
                        val snapped = Freeform.split(sw, sh, Freeform.snapSeam(raw, sw, Ui.dp(app, SNAP_DP))).first[2]
                        seamX = snapped
                        p.x = handleX(snapped, handleW, sw)
                        try { m.updateViewLayout(root, p) } catch (_: Throwable) {}
                        Prefs.setSplitX(app, snapped)
                        resizeSplit(app, leftPkg, rightPkg, sw, sh, snapped)
                        // Freeform.launch's own moveTo retries during the grace period would put the old bounds back
                        val wait = graceUntil - SystemClock.elapsedRealtime()
                        if (wait > 0) main.postDelayed({ if (view === root && seamX == snapped) resizeSplit(app, leftPkg, rightPkg, sw, sh, snapped) }, wait + 200)
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    dragging = false
                    guide.visibility = View.GONE
                    pill.background = idlePill
                    p.x = handleX(seamX, handleW, sw)
                    try { m.updateViewLayout(root, p) } catch (_: Throwable) {}
                }
            }
            true
        }

        try {
            m.addView(root, p)
        } catch (t: Throwable) {
            log(app, "split_handle", linkedMapOf("state" to "attach_failed", "error" to t.toString()))
            return
        }
        wm = m; view = root; lp = p; ctx = app
        leftPkg = left; rightPkg = right; seamX = clampedSeam; sw = width; sh = splitHeight; handleW = hw
        dragging = false
        generation++
        graceUntil = SystemClock.elapsedRealtime() + GRACE_MS
        main.postDelayed(pollTask, POLL_MS)
        log(app, "split_handle", linkedMapOf("state" to "show", "left" to left, "right" to right, "x" to clampedSeam))
    }

    private fun hide(reason: String, silent: Boolean = false) {
        main.removeCallbacks(pollTask)
        pendingA11y?.let { main.removeCallbacks(it) }
        pendingA11y = null
        generation++
        dragging = false
        val v = view
        val app = ctx
        view = null; lp = null; ctx = null
        if (v != null) {
            try { wm?.removeView(v) } catch (_: Throwable) {}
            if (!silent && app != null) {
                log(app, "split_handle", linkedMapOf("state" to "hide", "reason" to reason))
            }
        }
    }

    private fun checkAlive(fromA11yPkg: String?, fromA11yCls: String?) {
        val app = ctx ?: return
        if (view == null) return
        main.removeCallbacks(pollTask)
        if (dragging) {
            main.postDelayed(pollTask, POLL_MS)
            return
        }
        val gen = generation
        val left = leftPkg
        val right = rightPkg
        val pastGrace = SystemClock.elapsedRealtime() >= graceUntil
        Thread {
            val alive = visiblePkgs(AppCloser.dumpsys(app, 512 * 1024, "activity", "activities"))?.let { left in it && right in it }
            main.post {
                if (gen != generation || view == null) return@post
                if (dragging) {
                    main.postDelayed(pollTask, POLL_MS)
                    return@post
                }
                if (pastGrace && alive == false) {
                    hide("gone")
                    return@post
                }
                if (pastGrace && alive == null && fromA11yPkg != null &&
                    (fromA11yPkg == LauncherTap.LAUNCHER || fromA11yCls?.contains('.') == true)
                ) {
                    val active = LauncherTapService.running?.activePkg()
                    if (active != null && active != left && active != right) {
                        hide("gone")
                        return@post
                    }
                }
                main.removeCallbacks(pollTask); main.postDelayed(pollTask, POLL_MS) // keep polling after a window-event check too
            }
        }.start()
    }

    private fun resizeSplit(app: Context, left: String, right: String, width: Int, height: Int, seam: Int) {
        val (lb, rb) = Freeform.split(width, height, seam)
        Thread {
            val recents = AppCloser.dumpsys(app, 256 * 1024, "activity", "recents")
            val lt = Freeform.taskIdFromRecents(recents, left)
            val rt = Freeform.taskIdFromRecents(recents, right)
            main.post {
                val rL = if (lt != null) Freeform.moveTo(app, lt, lb) else "no task"
                val rR = if (rt != null) Freeform.moveTo(app, rt, rb) else "no task"
                log(
                    app,
                    "split_resize",
                    linkedMapOf("left" to left, "right" to right, "x" to seam, "lTask" to lt, "rTask" to rt, "lRes" to rL, "rRes" to rR),
                )
            }
        }.start()
    }

    private fun log(app: Context, what: String, fields: Map<String, Any?>) = ProbeLog.post(app, "freeform", linkedMapOf<String, Any?>("what" to what) + fields)
}
