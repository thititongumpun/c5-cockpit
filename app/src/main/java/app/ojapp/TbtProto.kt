package app.ojapp

import android.content.Context
import android.content.Intent

/** Frame builders for the cluster turn card + the only place that sends broadcasts. */
object TbtProto {
    const val ACTION = "turbodog.navigation.system.message"
    /** The launcher's questions to the nav app (CODE 119 = "is home set?"). */
    const val ASK_ACTION = "turbodog.system.navigation.message"
    const val MARK = "OJApp"
    const val MARK_TEST = "OJApp test"
    private const val DRIVE_WAY = """{"drive_way_enabled":false,"drive_way_size":0}"""

    fun frame201(type: Int, dist: Int, timeSec: Int, remainDist: Int, remainSec: Int, totalDist: Int, arriveSec: Long, current: String, next: String): Map<String, Any> = linkedMapOf(
        "CODE" to 201, "TURN_TYPE" to type, "TURN_DIST" to dist, "TURN_TIME" to timeSec,
        "REMAINING_DIST" to remainDist, "REMAINING_TIME" to remainSec, "TOTAL_DIST" to totalDist,
        "ARRIVE_TIME" to arriveSec, "CURRENT_ROAD" to current, "NEXT_ROAD" to next)
    fun start(): List<Map<String, Any>> = listOf(mapOf("CODE" to 208, "DATA" to DRIVE_WAY), mapOf("CODE" to 202, "DATA" to 1), mapOf("CODE" to 209, "DATA" to 0))
    fun teardown(): List<Map<String, Any>> = listOf(mapOf("CODE" to 208, "DATA" to DRIVE_WAY), mapOf("CODE" to 203), mapOf("CODE" to 209, "DATA" to 0))
    /** Reply to the launcher's CODE 119: DATA 19 = home set. Null when the owner never set Home, so the launcher's toast stays truthful. */
    fun homeAnswer(home: String?): Map<String, Any>? = if (home != null) mapOf("CODE" to 119, "DATA" to 19) else null
    /** Answers the launcher's CODE 119 (and once at service start) so its ⌂ does not toast "Home not set". Logs one `nav` row. */
    fun answerHome(ctx: Context, why: String) {
        val a = homeAnswer(Prefs.home(ctx))
        try { ProbeLog.append(ctx, ProbeJson.row(System.currentTimeMillis(), "nav", mapOf("msg" to "home119 $why: " + if (a != null) "answered DATA 19" else "no home set, not answered"))) } catch (_: Throwable) {}
        if (a != null) send(ctx, a, log = false)
    }
    /** "Never happened" for elapsedRealtime stamps (0 would look recent just after boot). */
    const val NEVER = Long.MIN_VALUE / 2
    /** On every frame of ours except the 201, which carries [MARK]: a late echo (car 2026-12-28: 2.3 s) must never pass for TurboDog's. Value = write the echo to the log. */
    const val OWN = "OJAPP_LOG"
    fun marked(m: Map<String, Any>, log: Boolean): Map<String, Any> = if (m["CODE"] == 201) m else m + (OWN to log)
    fun isForeign(currentRoad: String?) = currentRoad != MARK && currentRoad != MARK_TEST

    fun send(ctx: Context, m: Map<String, Any>, log: Boolean = true) {
        val i = Intent(ACTION)
        marked(m, log).forEach { (k, v) -> when (v) { is Int -> i.putExtra(k, v); is Long -> i.putExtra(k, v); is Boolean -> i.putExtra(k, v); else -> i.putExtra(k, v as String) } }
        ctx.sendBroadcast(i)
        if (log) try { ProbeLog.append(ctx, ProbeJson.sent(System.currentTimeMillis(), ExtrasJson.extras(m))) } catch (_: Throwable) {}
    }
}
