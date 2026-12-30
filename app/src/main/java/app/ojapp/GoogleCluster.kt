package app.ojapp

import android.app.Activity
import android.app.ActivityManager
import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper

/**
 * Maps Automotive's own cluster map on the driver display instead of the map we draw, as a floating window sized for the gauge box or the
 * whole display. [MapSpikeService] runs it: its page lies above and shows only the turn sign while Google's map is really there, and our own
 * map whenever it is not (Maps missing, refused, crashed). Main thread.
 */
object GoogleCluster {
    private const val DISPLAY = 2
    private const val ACTIVITY = "com.google.android.apps.gmm.car.embedded.auxiliarymap.EmbeddedClusterActivity"
    private const val CHECK_MS = 4000L
    private const val WATCH_MS = 8_000L
    private const val MAX_STARTS = 3
    private const val FULL_H = 656 // of 720: the car draws its assist icons over the lowest 64 px, right on Google's arrival bar (owner photo 2026-12-28); map.html fills them
    // The box is a round window on the real display (owner photo 2026-12-28): only y 120-570 shows, and the car's own hint and music card cover y 445 and below.
    // So Google's caption bar (42 px) ends at 120 and, while Maps guides, its arrival bar ends at 445; map.html fills the rest.
    private const val BOX_TOP = 78
    private const val BOX_BOTTOM = 445
    private const val BOX_END = 570 // without a route there is no arrival bar: the map fills the round window (owner photo 2026-12-30)

    internal enum class Step { OPEN, SHOW, KEEP, GIVE_UP }

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private var run = 0 // a newer start or stop ends the older loop
    /** The last thing that happened, for a problem report. */
    @Volatile internal var last: String? = null; private set
    private var starts = 0 // since Google's map last stayed for a whole WATCH_MS

    /** Maps Automotive is there; one too old or not from our store refuses the start, and our map stays. */
    fun available(c: Context) = MicrogCheck.isInstalled(c, BatteryProvider.MAPS_AUTO)
    fun wanted(c: Context) = available(c) && Prefs.googleMap(c)

    fun start(c: Context) { starts = 0; look(c.applicationContext, ++run) }

    /** Another app's activity cannot be finished: [ClusterCover] over it stops its drawing. Moving it to the centre screen instead left that screen black until Home (emulator, Android 11). */
    fun stop(c: Context) {
        val r = ++run
        MapSpikeService.showGoogle(false)
        tasks(c.applicationContext) { app, dump ->
            if (r != run || !onTop(dump) || CardTest.foreignActive()) return@tasks
            log(app, "close", launch(app, ComponentName(app, ClusterCover::class.java), ActivityOptions.makeBasic().setLaunchDisplayId(DISPLAY).toBundle(), taskOn(dump, 0)) ?: "ok")
        }
    }

    /** The cluster changed between box and full screen (hold O), or guidance began or ended. */
    fun onFull(c: Context) {
        val r = run
        tasks(c.applicationContext) { app, dump -> if (r == run && onTop(dump)) log(app, "fit", place(app, dump)) }
    }

    private fun look(c: Context, r: Int): Unit = tasks(c) { app, dump ->
        if (r != run) return@tasks
        val step = next("Display #" in dump, onTop(dump), MapSpikeService.googleShown, starts)
        when (step) {
            Step.OPEN -> {
                MapSpikeService.showGoogle(false)
                starts++
                val freeform = Freeform.enable(app)
                val error = if (freeform.startsWith("blocked")) freeform else launch(app, ComponentName(BatteryProvider.MAPS_AUTO, ACTIVITY), options(), taskOn(dump, 0))
                log(app, "open", "try=$starts ${error ?: "ok"} freeform=$freeform")
                if (error != null) return@tasks
            }
            Step.SHOW -> { log(app, "show", place(app, dump)); MapSpikeService.showGoogle(true) }
            Step.KEEP -> starts = 0
            Step.GIVE_UP -> { MapSpikeService.showGoogle(false); log(app, "give up", "our map stays, starts=$starts dump=${dump.length} B: ${dump.take(120)}"); return@tasks }
        }
        main.postDelayed({ if (r == run) look(app, r) }, if (MapSpikeService.googleShown) WATCH_MS else CHECK_MS)
    }

    /** Pure. [readable]: the task list could be read; [top]: Google's map is the topmost activity on the driver display; [shown]: our map is out of its way. */
    internal fun next(readable: Boolean, top: Boolean, shown: Boolean, starts: Int): Step = when {
        !readable -> if (shown) Step.KEEP else Step.GIVE_UP // one failed read must not take a working map away
        top -> if (shown) Step.KEEP else Step.SHOW
        starts < MAX_STARTS -> Step.OPEN
        else -> Step.GIVE_UP
    }

    private fun tasks(c: Context, then: (Context, String) -> Unit) {
        Thread { val dump = AppCloser.dumpsys(c, 1024 * 1024, "activity", "activities"); main.post { then(c, dump) } }.start()
    }

    private fun onTop(dump: String) = taskOn(dump, DISPLAY, ACTIVITY).let { it != null && it == taskOn(dump, DISPLAY) }

    /** null = started, else why not. The start gives display 2 the key focus, and a Back press then hung Maps (ANR): hand it back to the [centre] task. */
    private fun launch(c: Context, activity: ComponentName, options: Bundle, centre: Int?): String? = try {
        c.startActivity(Intent().setComponent(activity).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), options)
        centre?.let { c.getSystemService(ActivityManager::class.java).moveTaskToFront(it, 0) }
        null
    } catch (t: Throwable) { "failed: $t" }

    /** Sizes Google's window for the cluster's present mode: a second start keeps the old size. */
    private fun place(c: Context, dump: String): String = try {
        val am = c.getSystemService(ActivityManager::class.java)
        val centre = taskOn(dump, 0)
        am.moveTaskToFront(taskOn(dump, DISPLAY, ACTIVITY)!!, 0, options())
        centre?.let { am.moveTaskToFront(it, 0) }
        "full=${MapSpikeService.full()} nav=${MapSpikeService.nav()} centre=$centre"
    } catch (t: Throwable) { "failed: $t" }

    /** Lower edge of Google's window in the box. Pure. */
    internal fun boxBottom(nav: Boolean) = if (nav) BOX_BOTTOM else BOX_END

    /** Floating also when full: a task once floating stays floating on this ROM (#63). Android then draws a caption bar with buttons on it and keeps it on the display: map.html covers it. */
    private fun options(): Bundle {
        val r = if (MapSpikeService.full()) Rect(0, 0, 1920, FULL_H) else Rect(Prefs.GAUGE_X, BOX_TOP, Prefs.GAUGE_X + Prefs.GAUGE_W, boxBottom(MapSpikeService.nav()))
        return ActivityOptions.makeBasic().setLaunchDisplayId(DISPLAY).setLaunchBounds(r).toBundle().apply { putInt("android.activity.windowingMode", 5) } // WINDOWING_MODE_FREEFORM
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

/** Plain black page on the driver display, under our map: see [GoogleCluster.stop]. */
class ClusterCover : Activity()
