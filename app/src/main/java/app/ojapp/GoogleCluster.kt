package app.ojapp

import android.app.ActivityManager
import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.widget.FrameLayout

/**
 * Maps Automotive's own cluster map on the driver display instead of the map we draw. The car's map app keeps a window there above every
 * activity, so Google's activity runs on a virtual display that is drawn inside our own window, which lies above both. [MapSpikeService] runs
 * it: its page covers Google's picture with our own map until that is really there, and again when it is not (Maps missing, refused, crashed).
 * Android refuses to start another app on our virtual display but moves a running task there, so it starts on the driver display. Main thread.
 */
object GoogleCluster {
    private const val DISPLAY = 2
    private const val ACTIVITY = "com.google.android.apps.gmm.car.embedded.auxiliarymap.EmbeddedClusterActivity"
    private const val CHECK_MS = 4000L
    private const val MOVED_MS = 1000L
    private const val WATCH_MS = 8_000L
    private const val REDRAW_MS = 500L
    private const val COVER_MS = 50L // the cover is on screen before the picture changes size
    private const val UNCOVER_MS = 1200L // Google's map was there again 0.8-1.1 s after a change (car, 2026-12-30)
    private const val MAX_TRIES = 6 // opens and moves
    // Hidden DisplayManager flag, no permission needed: Google's map ends with the display (off, our app killed) instead of jumping to the centre screen.
    private const val DESTROY_CONTENT_ON_REMOVAL = 1 shl 8
    private const val FULL_END = 656 // of 720 while Maps guides: the car draws its assist icons over the lowest 64 px, right on Google's arrival bar (owner photo 2026-12-28); map.html fills them
    // The box is a round window on the real display: about y 105-635, centre 370 (measured with a grid, 2026-12-30). The car's own hint and music card cover y 450-585.
    private const val BOX_TOP = 100
    private const val BOX_BOTTOM = 445 // the arrival bar ends here while Maps guides; map.html fills the rest
    private const val BOX_NAV_TOP = 78 // Maps leaves the arrival bar out of a window lower than 360 dp (car, 2026-12-30), so it reaches up behind the window's edge
    private const val BOX_END = 640 // without a route there is no arrival bar: the map fills the round window

    internal enum class Step { OPEN, MOVE, SHOW, KEEP, GIVE_UP }

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private var run = 0 // a newer start or stop ends the older loop
    /** The last thing that happened, for a problem report. */
    @Volatile internal var last: String? = null; private set
    private var tries = 0 // since Google's map last stayed for a whole WATCH_MS
    private var view: SurfaceView? = null
    private var cover: View? = null // over the picture while it changes size: the old one stayed for some frames, with the car's own map around it (car, 2026-12-30)
    private var placed: List<Int>? = null
    private var screen: VirtualDisplay? = null // outlives [view]: a restarted page must not end Google's map

    /** Maps Automotive is there; one too old or not from our store refuses the start, and our map stays. */
    fun available(c: Context) = MicrogCheck.isInstalled(c, BatteryProvider.MAPS_AUTO)
    fun wanted(c: Context) = available(c) && Prefs.googleMap(c)

    fun start(c: Context) {
        tries = 0
        onFull()
        view?.visibility = View.VISIBLE
        look(c.applicationContext, ++run)
    }

    fun stop(c: Context) {
        val r = ++run
        MapSpikeService.showGoogle(false)
        view?.visibility = View.GONE
        tasks(c.applicationContext) { app, dump ->
            if (r != run) return@tasks
            if (taskOn(dump, DISPLAY, ACTIVITY) != null) move(app, dump) // stopped before it was moved: another app's activity can only be ended with our display
            screen?.release(); screen = null
            log(app, "close", "ok")
        }
    }

    /** Google's part of our window, under the page. */
    fun createView(c: Context) = FrameLayout(c).also { f ->
        val v = SurfaceView(c)
        val show = Runnable { if (view === v && v.holder.surface.isValid) screen?.surface = v.holder.surface }
        view = v
        placed = null
        v.visibility = View.GONE
        v.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(h: SurfaceHolder) {}
            // Maps keeps drawing at the size it started with when its display grows; without a surface for a moment it stops and starts at the new one
            override fun surfaceChanged(h: SurfaceHolder, format: Int, width: Int, height: Int) {
                screen?.surface = null
                screen?.resize(width, height, v.resources.displayMetrics.densityDpi)
                main.removeCallbacks(show); main.postDelayed(show, REDRAW_MS)
            }
            override fun surfaceDestroyed(h: SurfaceHolder) { if (view === v) screen?.surface = null }
        })
        f.addView(v)
        cover = View(c).apply { setBackgroundColor(MapSpikeService.PAGE_BG); visibility = View.GONE }.also(f::addView)
    }

    private val uncover = Runnable { cover?.visibility = View.GONE }
    private val resize = Runnable {
        placed?.let { a -> view?.layoutParams = FrameLayout.LayoutParams(a[2], a[3]).apply { leftMargin = a[0]; topMargin = a[1] } }
        main.postDelayed(uncover, UNCOVER_MS)
    }

    /** The cluster changed between box and full screen (hold O), or guidance began or ended. */
    fun onFull() {
        val a = area(MapSpikeService.full(), MapSpikeService.nav())
        if (view == null || a == placed) return
        placed = a
        cover?.visibility = View.VISIBLE
        main.removeCallbacks(resize); main.removeCallbacks(uncover)
        main.postDelayed(resize, COVER_MS)
    }

    private fun look(c: Context, r: Int): Unit = tasks(c) { app, dump ->
        if (r != run) return@tasks
        val there = screen?.let { taskOn(dump, it.display.displayId, ACTIVITY) } != null
        val step = next("Display #" in dump, there, taskOn(dump, DISPLAY, ACTIVITY) != null, MapSpikeService.googleShown, tries)
        when (step) {
            Step.OPEN -> {
                MapSpikeService.showGoogle(false)
                tries++
                val freeform = Freeform.enable(app)
                val error = if (freeform.startsWith("blocked")) freeform else open(app, taskOn(dump, 0))
                log(app, "open", "try=$tries ${error ?: "ok"} freeform=$freeform")
                if (error != null) return@tasks
            }
            Step.MOVE -> { MapSpikeService.showGoogle(false); tries++; log(app, "move", "try=$tries ${move(app, dump)}") }
            Step.SHOW -> { log(app, "show", "full=${MapSpikeService.full()} nav=${MapSpikeService.nav()}"); MapSpikeService.showGoogle(true) }
            Step.KEEP -> tries = 0
            Step.GIVE_UP -> { MapSpikeService.showGoogle(false); log(app, "give up", "our map stays, tries=$tries dump=${dump.length} B: ${dump.take(120)}"); return@tasks }
        }
        main.postDelayed({ if (r == run) look(app, r) }, when { step == Step.MOVE -> MOVED_MS; MapSpikeService.googleShown -> WATCH_MS; else -> CHECK_MS })
    }

    /** Pure. [readable]: the task list could be read; [there]: Google's map is on our virtual display; [waiting]: still on the driver display; [shown]: our map is out of its way. */
    internal fun next(readable: Boolean, there: Boolean, waiting: Boolean, shown: Boolean, tries: Int): Step = when {
        !readable -> if (shown) Step.KEEP else Step.GIVE_UP // one failed read must not take a working map away
        there -> if (shown) Step.KEEP else Step.SHOW
        tries >= MAX_TRIES -> Step.GIVE_UP
        waiting -> Step.MOVE
        else -> Step.OPEN
    }

    private fun tasks(c: Context, then: (Context, String) -> Unit) {
        Thread { val dump = AppCloser.dumpsys(c, 1024 * 1024, "activity", "activities"); main.post { then(c, dump) } }.start()
    }

    /** null = started, else why not. The start gives display 2 the key focus, and a Back press then hung Maps (ANR): hand it back to the [centre] task. */
    private fun open(c: Context, centre: Int?): String? = try {
        c.startActivity(Intent().setComponent(ComponentName(BatteryProvider.MAPS_AUTO, ACTIVITY)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            wholeOf(DISPLAY))
        centre?.let { c.getSystemService(ActivityManager::class.java).moveTaskToFront(it, 0) }
        null
    } catch (t: Throwable) { "failed: $t" }

    /** The whole of [display]. Android moves a running task to another display only when bounds are set (empty = all of it), and one that floated before keeps its caption bar unless told (seen on the car, 2026-12-30). */
    private fun wholeOf(display: Int): Bundle = ActivityOptions.makeBasic().setLaunchDisplayId(display).setLaunchBounds(Rect()).toBundle()
        .apply { putInt("android.activity.windowingMode", 1) } // WINDOWING_MODE_FULLSCREEN

    /** From the driver display to our virtual one. */
    private fun move(c: Context, dump: String): String = try {
        val a = area(MapSpikeService.full(), MapSpikeService.nav())
        val to = screen ?: c.getSystemService(DisplayManager::class.java).run {
            createVirtualDisplay("c5-cluster", a[2], a[3], getDisplay(DISPLAY).let { d -> android.util.DisplayMetrics().also(d::getRealMetrics).densityDpi },
                view?.holder?.surface?.takeIf { it.isValid }, DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or DESTROY_CONTENT_ON_REMOVAL)
        }.also { screen = it }
        val am = c.getSystemService(ActivityManager::class.java)
        am.moveTaskToFront(taskOn(dump, DISPLAY, ACTIVITY)!!, 0, wholeOf(to.display.displayId))
        taskOn(dump, 0)?.let { am.moveTaskToFront(it, 0) }
        "ok display=${to.display.displayId}"
    } catch (t: Throwable) { "failed: $t" }

    /** Where Google's map lies on the driver display: x, y, width, height. Pure. */
    internal fun area(full: Boolean, nav: Boolean): List<Int> = when {
        full -> listOf(0, 0, 1920, if (nav) FULL_END else 720)
        nav -> listOf(Prefs.GAUGE_X, BOX_NAV_TOP, Prefs.GAUGE_W, BOX_BOTTOM - BOX_NAV_TOP)
        else -> listOf(Prefs.GAUGE_X, BOX_TOP, Prefs.GAUGE_W, BOX_END - BOX_TOP)
    }

    /** Id of the topmost task with an activity on [display] (naming [activity]) in `dumpsys activity activities`. Pure. */
    internal fun taskOn(dump: String, display: Int, activity: String = ""): Int? =
        dump.split(Regex("(?m)^Display #")).drop(1).firstOrNull { it.takeWhile(Char::isDigit) == "$display" }?.lineSequence()
            ?.firstOrNull { it.trimStart().startsWith("* Hist ") && activity in it }
            ?.let { Regex(""" t(\d+)\b""").find(it)?.groupValues?.get(1)?.toInt() }

    private fun log(c: Context, what: String, result: String) {
        last = "$what: $result"
        ProbeLog.post(c, "map", linkedMapOf("msg" to "google cluster $what", "result" to result, "box" to GaugeBox.sent207))
    }
}
