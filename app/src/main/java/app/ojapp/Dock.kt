package app.ojapp

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings

/**
 * #52: hide / show the car's bottom dock (A/C, temp, phone, home) system-wide with SystemUI's theme broadcast
 * (`state` 1 removes the dock window, 2 adds it back; car test 2026-11-25, probe C). While it is hidden the bottom-edge
 * swipe no longer opens the A/C panel, so hiding needs the floating bubble (its `แถบล่าง` tile is the way back), and the
 * dock comes back at car off and whenever the bubble goes away. Main thread only. Logs `event:"dock"` `what:"toggle"` rows.
 */
object Dock {
    private const val SYSTEMUI = "com.android.systemui"

    enum class Event { USER_ON, USER_OFF, CAR_OFF, BUBBLE_GONE, START, OWN_DOCK_GONE }
    enum class Act { HIDE, SHOW, REFUSE, NOTHING }

    fun theme(state: Int): Intent = Intent("com.android.theme.change.ACTION")
        .setData(Uri.parse("package:$SYSTEMUI")).setPackage(SYSTEMUI).putExtra("state", state)

    /**
     * What to do for [event] given whether we hid the dock and whether a way back is on screen: the bubble ([bubbleUp]) or
     * C5 App's own dock ([ownDockUp], plan 103). With our own dock up the car dock stays hidden at car off. Pure.
     */
    fun decide(event: Event, hidden: Boolean, bubbleUp: Boolean, ownDockUp: Boolean = false): Act = when (event) {
        Event.USER_ON -> if (bubbleUp || ownDockUp) Act.HIDE else Act.REFUSE
        Event.USER_OFF -> Act.SHOW // always allowed, also re-sends 2 if the flag was already off
        Event.CAR_OFF -> if (hidden && !ownDockUp) Act.SHOW else Act.NOTHING
        // the bubble going away leaves our own dock as the way back, so nothing to show then
        Event.BUBBLE_GONE -> if (hidden && !ownDockUp) Act.SHOW else Act.NOTHING
        Event.OWN_DOCK_GONE -> if (hidden) Act.SHOW else Act.NOTHING
        Event.START -> if (!hidden) Act.NOTHING else if (bubbleUp || ownDockUp) Act.HIDE else Act.SHOW
    }

    private fun bubbleUp(c: Context) = Prefs.bubble(c) && Settings.canDrawOverlays(c) && Bubble.isAttached()
    private fun ownDockUp(c: Context) = Prefs.ownDock(c) && Settings.canDrawOverlays(c) && OwnDock.isAttached()

    /** Applies [event]; returns the status text. [say] shows it in the car's status bar too. */
    fun on(ctx: Context, event: Event, why: String, say: Boolean = true): String {
        val c = ctx.applicationContext
        val act = decide(event, Prefs.dockHidden(c), bubbleUp(c), ownDockUp(c))
        val text = when (act) {
            Act.NOTHING -> return ""
            Act.REFUSE -> tr("Cannot hide the dock: turn on the shortcut bubble first (it brings the dock back)", "ซ่อนแถบล่างไม่ได้: เปิด วงทางลัด ก่อน (ใช้เรียกแถบกลับ)")
            Act.HIDE -> send(c, 1, why)?.let { tr("Could not hide the dock: $it", "ซ่อนแถบล่างไม่สำเร็จ: $it") } ?: run { Prefs.setDockHidden(c, true); tr("Dock hidden · to get it back: shortcut bubble → Dock", "ซ่อนแถบล่างแล้ว · เรียกกลับ: วงทางลัด → แถบล่าง") }
            Act.SHOW -> send(c, 2, why)?.let { tr("Could not show the dock: $it", "แสดงแถบล่างไม่สำเร็จ: $it") } ?: run { Prefs.setDockHidden(c, false); tr("Dock shown", "แสดงแถบล่างแล้ว") } // flag kept on failure so START retries
        }
        log(c, act, event, why)
        if (say) StatusPills.say(text, if (act == Act.REFUSE || Ui.result(text) == Ui.Result.ERROR) "!" else "✓",
            if (act == Act.REFUSE) 0xFFFF5252.toInt() else 0xFF3DDC84.toInt(), 4000)
        return text
    }

    fun toggle(c: Context, why: String) = on(c, if (Prefs.dockHidden(c)) Event.USER_OFF else Event.USER_ON, why)

    /** App or service start: a hidden dock stays hidden only while the bubble is up. */
    fun onStart(c: Context) { on(c, Event.START, "start", say = false) }

    // flag is written before a hide is sent (commit), so a crash right after still knows to show it again
    private fun send(c: Context, state: Int, why: String): String? = try {
        if (state == 1) Prefs.setDockHidden(c, true)
        c.sendBroadcast(theme(state)); null
    } catch (t: Throwable) { if (state == 1) Prefs.setDockHidden(c, false); t.toString() }

    private fun log(c: Context, act: Act, event: Event, why: String) {
        ProbeLog.post(c, "dock", linkedMapOf("what" to "toggle", "act" to act.name, "event" to event.name, "why" to why))
    }

    /** Boot / app update: OJApp's bubble is not up yet, so a dock we hid is shown again (state 2 is harmless if it is already there). */
    class BootReceiver : android.content.BroadcastReceiver() {
        override fun onReceive(ctx: Context, i: Intent) { if (Prefs.dockHidden(ctx)) on(ctx, Event.BUBBLE_GONE, i.action ?: "boot", say = false) }
    }
}
