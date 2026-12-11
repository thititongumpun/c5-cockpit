package app.ojapp

import android.content.Context
import android.content.Intent
import android.os.SystemClock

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
    // elapsedRealtime stamps
    private class Sent(val code: Int, val at: Long, val logged: Boolean)
    private val recent = ArrayList<Sent>() // our non-201 sends, one entry excuses one received echo
    @Synchronized fun noteSent(code: Int, at: Long, logged: Boolean) { recent.removeAll { !isOwnEcho(at, it.at) }; recent.add(Sent(code, at, logged)) }
    /** Removes the oldest of our sends with this code still inside the echo window; its logged flag, or null when the frame is not ours. */
    @Synchronized fun takeOwn(code: Int, now: Long): Boolean? {
        val s = recent.firstOrNull { it.code == code && isOwnEcho(now, it.at) } ?: return null
        recent.remove(s); return s.logged
    }
    /** A received 202/203 within 2 s of our own send (stamped before sendBroadcast) is our echo, not TurboDog's. */
    fun isOwnEcho(recvAt: Long, sentAt: Long) = recvAt - sentAt in 0..2000
    fun isForeign(currentRoad: String?) = currentRoad != MARK && currentRoad != MARK_TEST

    fun send(ctx: Context, m: Map<String, Any>, log: Boolean = true) {
        val i = Intent(ACTION)
        m.forEach { (k, v) -> when (v) { is Int -> i.putExtra(k, v); is Long -> i.putExtra(k, v); else -> i.putExtra(k, v as String) } }
        (m["CODE"] as? Int)?.let { if (it != 201) noteSent(it, SystemClock.elapsedRealtime(), log) } // before send: the echo can arrive first
        ctx.sendBroadcast(i)
        if (log) try { ProbeLog.append(ctx, ProbeJson.sent(System.currentTimeMillis(), ExtrasJson.extras(m))) } catch (_: Throwable) {}
    }
}
