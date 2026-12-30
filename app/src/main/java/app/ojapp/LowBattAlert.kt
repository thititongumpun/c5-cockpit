package app.ojapp

import android.content.Context
import android.os.Handler
import android.os.Looper

/**
 * Plan 077: during a Maps navigation, when the battery at arrival is low, Gemini starts a session by itself, says so, suggests a DC
 * stop on the route and waits for "แวะ" (trip_go). Called from RouteLine's arrival check on the main thread.
 */
object LowBattAlert {
    const val PCT_BELOW = 15
    const val MIN_REMAIN_M = 20_000 // a short last leg is not worth a stop
    const val DAILY_MAX = 3

    fun shouldFire(pct: Int?, remainM: Int?, firedForDest: Boolean, voiceRunning: Boolean): Boolean =
        pct != null && pct < PCT_BELOW && remainM != null && remainM > MIN_REMAIN_M && !firedForDest && !voiceRunning

    internal fun opening(line: String) =
        "ระบบรถแจ้งเตือน (ไม่ใช่ผู้ใช้พูด): $line. พูดเตือนผู้ขับสั้นๆ แล้วถามว่าจะแวะชาร์จไหม ถ้าตอบแวะ เรียก trip_go stop=true"

    private val main = Handler(Looper.getMainLooper())
    private var firedFor: String? = null // main thread: the destination this navigation already warned about ("-" = none known)

    fun reset() { firedFor = null }

    /** Main thread. A new destination warns again; the daily cap keeps a restless trip from chattering. */
    fun check(c: Context, pct: Int?, remainM: Int?, lat: Double?, lon: Double?, label: String?) {
        val key = if (lat != null && lon != null) "%.4f,%.4f".format(java.util.Locale.US, lat, lon) else "-"
        if (!shouldFire(pct, remainM, firedFor == key, VoiceAssistant.isRunning())) return
        firedFor = key
        val day = java.time.LocalDate.now().toString()
        val voice = !Edition.PUBLIC && Prefs.lowBattVoice(c) && Prefs.lowBattToday(c, day) < DAILY_MAX // public: no assistant, local warning only
        ProbeLog.post(c, "route", linkedMapOf("what" to "lowbatt", "pct" to pct, "remain" to remainM, "dest" to label, "voice" to voice))
        if (!voice) {
            StatusPills.say(if (pct != null && pct < 0) tr("Battery will not reach the destination", "แบตไม่พอถึงปลายทาง") else tr("Battery at destination ~$pct%", "แบตถึงปลายทาง ~$pct%"), "!", 0xFFFFC400.toInt(), 10_000L)
            return
        }
        Prefs.bumpLowBatt(c, day)
        Thread {
            val line = if (lat != null && lon != null) VoiceTools.tripPlanTo(c, label ?: "ปลายทาง", lat, lon, true, false, null)
                else if (pct != null && pct < 0) "แบตไม่พอถึงปลายทาง ควรหาที่ชาร์จ" else "แบตถึงปลายทางราว $pct% ควรหาที่ชาร์จ"
            main.post { VoiceAssistant.start(c, opening(line)) }
        }.apply { isDaemon = true; name = "ojapp-lowbatt" }.start()
    }
}
