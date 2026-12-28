package app.ojapp

import android.app.Activity
import android.app.ActivityManager
import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Bundle

/** Car test (parked): Maps Automotive's own cluster map on display 2, as a floating window sized for the gauge box or the whole display. Main thread. */
object GoogleCluster {
    private const val DISPLAY = 2
    private const val ACTIVITY = "com.google.android.apps.gmm.car.embedded.auxiliarymap.EmbeddedClusterActivity"
    private const val CHECK_MS = 4000L

    fun open(a: MainActivity) {
        val d = a.getSystemService(DisplayManager::class.java).getDisplay(DISPLAY) ?: return say(a, "open", "ไม่พบจอคนขับ")
        val info = "flags=${d.flags} ${d.mode.physicalWidth}x${d.mode.physicalHeight} name=${d.name} freeform=${Freeform.enable(a)}"
        start(a, ComponentName(BatteryProvider.MAPS_AUTO, ACTIVITY), options(MapSpikeService.full()))?.let { return say(a, "open", it, info) }
        MapSpikeService.hideForGoogle(true)
        say(a, "open", "กำลังเปิดแผนที่ Google ที่จอคนขับ…" + if (MapSpikeService.running) "" else " · เปิดแผนที่บนหน้าปัดของ C5 App ก่อน (กล่องยังปิด)", info)
        // Android can refuse or the map can crash after startActivity returned: never leave the driver with neither map.
        // The fit is for a map already open from before: a second start keeps its old size.
        a.handler.postDelayed({
            fit(a) { there, r ->
                if (there == false) MapSpikeService.hideForGoogle(false)
                say(a, "check", when (there) {
                    true -> "แผนที่ Google อยู่ที่จอคนขับแล้ว · กดปุ่ม O ค้างเพื่อสลับเต็มจอ"
                    false -> "แผนที่ Google ไม่ขึ้นที่จอคนขับ กลับไปใช้แผนที่เดิมแล้ว"
                    null -> "สั่งเปิดแล้ว แต่รถไม่ให้ตรวจ ดูที่จอคนขับ"
                }, r)
            }
        }, CHECK_MS)
    }

    /** The cluster changed between box and full screen (hold O). */
    fun onFull(c: Context) = fit(c) { _, r -> ProbeLog.post(c, "map", mapOf("msg" to "google cluster fit", "result" to r)) }

    /** Sizes Google's window for the cluster's present mode. [done] on the main thread: is the map on the driver display (null = the dump was refused), what happened. */
    private fun fit(c: Context, done: (Boolean?, String) -> Unit) {
        val main = c.mainExecutor
        Thread {
            val dump = AppCloser.dumpsys(c, 1024 * 1024, "activity", "activities")
            val google = taskOn(dump, DISPLAY, ACTIVITY)
            val centre = taskOn(dump, 0)
            main.execute {
                if (!MapSpikeService.googleShown) return@execute // closed meanwhile
                val full = MapSpikeService.full()
                val r = if (google == null) "no task, dump ${dump.length} B: ${dump.take(120)}" else try {
                    val am = c.getSystemService(ActivityManager::class.java)
                    am.moveTaskToFront(google, 0, options(full))
                    // the move gives display 2 the key focus: a Back press then hung Maps (ANR). Hand it back to the centre screen.
                    centre?.let { am.moveTaskToFront(it, 0) }
                    "full=$full task=$google centre=$centre"
                } catch (t: Throwable) { "failed: $t" }
                done(if ("Display #" !in dump) null else google != null, r)
            }
        }.start()
    }

    /**
     * Another app's activity cannot be finished. [ClusterCover] over it stops its drawing. Moving it to the centre screen instead left that
     * screen black with nothing resumed until Home (emulator, Android 11).
     */
    fun close(a: MainActivity) {
        if (!MapSpikeService.googleShown) return say(a, "close", "ยังไม่ได้เปิดแผนที่ Google ที่จอคนขับ")
        MapSpikeService.hideForGoogle(false)
        say(a, "close", start(a, ComponentName(a, ClusterCover::class.java), ActivityOptions.makeBasic().setLaunchDisplayId(DISPLAY).toBundle()) ?: "ปิดแผนที่ Google ที่จอคนขับแล้ว")
    }

    /** null = started, else why not. */
    private fun start(a: MainActivity, activity: ComponentName, options: Bundle): String? = try {
        a.startActivity(Intent().setComponent(activity).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), options)
        a.getSystemService(ActivityManager::class.java).moveTaskToFront(a.taskId, 0) // key focus back, as in fit()
        null
    } catch (_: android.content.ActivityNotFoundException) { "ไม่พบ Maps Automotive หรือรุ่นนี้ไม่มีแผนที่จอคนขับ"
    } catch (t: Throwable) { "เปิดไม่ได้: $t" }

    /** Floating also when full: a task once floating stays floating on this ROM (#63). */
    private fun options(full: Boolean): Bundle {
        val r = if (full) Rect(0, 0, 1920, 720) else Rect(Prefs.GAUGE_X, Prefs.GAUGE_Y, Prefs.GAUGE_X + Prefs.GAUGE_W, Prefs.GAUGE_Y + Prefs.GAUGE_H)
        return ActivityOptions.makeBasic().setLaunchDisplayId(DISPLAY).setLaunchBounds(r).toBundle().apply { putInt("android.activity.windowingMode", 5) } // WINDOWING_MODE_FREEFORM
    }

    /** Id of the topmost task with an activity on [display] (naming [activity]) in `dumpsys activity activities`. Pure. */
    internal fun taskOn(dump: String, display: Int, activity: String = ""): Int? =
        dump.split(Regex("(?m)^Display #")).drop(1).firstOrNull { it.takeWhile(Char::isDigit) == "$display" }?.lineSequence()
            ?.firstOrNull { it.trimStart().startsWith("* Hist ") && activity in it }
            ?.let { Regex(""" t(\d+)\b""").find(it)?.groupValues?.get(1)?.toInt() }

    private fun say(a: MainActivity, what: String, result: String, info: String? = null) {
        ProbeLog.post(a, "map", linkedMapOf("msg" to "google cluster $what", "result" to result, "box" to GaugeBox.sent207, "own" to MapSpikeService.running, "info" to info))
        a.setStatus(result)
    }
}

/** Plain black page on the driver display, under our map: see [GoogleCluster.close]. */
class ClusterCover : Activity()
