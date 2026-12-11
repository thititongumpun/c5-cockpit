package app.ojapp

import android.content.Context
import android.os.Handler
import android.os.Looper

/** Plan 084: read-only probe of car values we never read, started by `adb shell am broadcast -a app.ojapp.CAR_PROBE`. One `carprobe` log row per (module, cmd). */
object CarValueProbe {
    private const val TIMEOUT_MS = 2000L

    /** (module, cmd). Names come from decompile notes and are guesses until a value shows up. 327682/44 and 327684/110 are known-good controls. */
    val IDS: List<Pair<Int, Int>> =
        listOf(19, 27, 43, 50, 51, 53, 54, 56, 57, 72).map { 327690 to it } +
        listOf(25, 26, 83, 103, 104, 44).map { 327682 to it } +
        listOf(25, 32, 33, 34, 35, 84, 100, 109, 110, 111).map { 327684 to it } +
        listOf(110, 129).map { 327681 to it }

    private val main = Handler(Looper.getMainLooper())
    private var running = false

    /** Main thread. A second call while one runs does nothing. */
    fun run(c: Context) {
        if (running) return
        running = true
        val app = c.applicationContext
        var ok = 0
        fun step(i: Int) {
            if (i == IDS.size) {
                running = false
                ProbeLog.post(app, "carprobe", linkedMapOf("what" to "done", "n" to IDS.size, "ok" to ok))
                return
            }
            val (m, cmd) = IDS[i]
            var answered = false
            fun finish(v: IntArray?, msg: String) {
                if (answered) return
                answered = true
                if (v != null) ok++
                ProbeLog.post(app, "carprobe", linkedMapOf("m" to m, "cmd" to cmd, "v" to v?.toList(), "msg" to msg))
                step(i + 1)
            }
            val timeout = Runnable { finish(null, "timeout") }
            main.postDelayed(timeout, TIMEOUT_MS)
            CarInfoBus.get(app, m, cmd) { v, msg -> main.removeCallbacks(timeout); finish(v, msg) }
        }
        step(0)
    }
}
