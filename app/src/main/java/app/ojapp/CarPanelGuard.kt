package app.ojapp

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper

/**
 * Our own A/C writes make the car's panel (com.desaysv.svhvac) pop up; close it again unless the owner had it open.
 * Window list needs FLAG_RETRIEVE_INTERACTIVE_WINDOWS (LauncherTapService.applyBounds); cmd 9 ID_AC_DISPLAY_ACTIVE is read only.
 * Never send CLOSE_PANEL: HvacService.java sets static isHvacShow = false (blocking the stock dock until OPEN_PANEL or reboot)
 * and leaves cmd 9 = 1. CLOSE_HVAC_BT clears 327690/9=2 (same write as flinging the panel down) without touching isHvacShow.
 */
object CarPanelGuard {
    const val PKG = "com.desaysv.svhvac"
    const val TYPE_CLOSE = "$PKG.CLOSE_HVAC_BT"
    const val TYPE_OPEN = "$PKG.OPEN_PANEL"
    private const val CMD_DISPLAY_ACTIVE = 9
    private const val CHECK_DELAY_MS = 1000L
    private const val HEAL_OPEN_DELAY_MS = 1000L
    private const val HEAL_CLOSE_DELAY_MS = 1500L
    private const val HEAL_READ_DELAY_MS = 300L
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private var healing = false

    class Before(val showing: Boolean?, @Volatile var cmd9: Int? = null)

    private fun cmd9Active(v: Int?) = v != null && (v and 1) == 1

    /** Owner had it open -> leave it; otherwise close when either signal says it appeared (the window list may miss a system overlay). */
    fun shouldClose(before: Boolean?, after: Boolean?, c9Before: Int?, c9After: Int?): Boolean =
        before != true && (after == true || (!cmd9Active(c9Before) && cmd9Active(c9After)))

    /** Pure gate for the one-shot OTA heal that clears an old CLOSE_PANEL latch once the car is READY. */
    fun needsHeal(power: Int?, healed: Boolean, healing: Boolean): Boolean = power == 2 && !healed && !healing

    /** True / false = the car panel is / is not among the accessibility windows; null = unknown (no service or no window access). */
    fun showing(): Boolean? {
        val s = LauncherTapService.running ?: return null
        return try {
            s.windows.any { w -> w.title?.toString() == PKG || w.root?.packageName?.toString() == PKG }
        } catch (_: Throwable) { null }
    }

    /** Capture window + cmd 9 state BEFORE the HVAC write starts so cmd9Before does not race the write. */
    fun captureBefore(c: Context): Before {
        val b = Before(showing())
        CarInfoBus.get(c.applicationContext, HvacControl.MODULE, CMD_DISPLAY_ACTIVE) { v, m ->
            if (HvacControl.readOk(m)) b.cmd9 = v?.firstOrNull()
        }
        return b
    }

    /** Call [captureBefore] before the write and pass it here from the write's done callback. */
    fun afterWrite(c: Context, action: String, before: Before) {
        val app = c.applicationContext
        main.postDelayed({
            val after = showing()
            CarInfoBus.get(app, HvacControl.MODULE, CMD_DISPLAY_ACTIVE) { a, am ->
                val c9a = if (HvacControl.readOk(am)) a?.firstOrNull() else null
                val c9b = before.cmd9
                val close = shouldClose(before.showing, after, c9b, c9a)
                val result = if (close) send(app, TYPE_CLOSE) else "ok"
                ProbeLog.post(app, "hvac", linkedMapOf<String, Any?>(
                    "what" to "carPanel", "action" to action, "before" to before.showing, "after" to after,
                    "cmd9Before" to c9b, "cmd9After" to c9a, "closed" to (close && result == "ok"), "result" to result,
                ))
            }
        }, CHECK_DELAY_MS)
    }

    /**
     * One-shot recovery for cars latched by 0.2.29938539's CLOSE_PANEL: at the first READY, clear cmd 9 via CLOSE_HVAC_BT,
     * send OPEN_PANEL to restore isHvacShow = true (no display bits active -> nothing pops up), then CLOSE_HVAC_BT again
     * in case of slow MCU echo. Safe no-op once completed.
     */
    fun healIfNeeded(c: Context, power: Int? = Telemetry.power) {
        val app = c.applicationContext
        main.post {
            if (!needsHeal(power, Prefs.hvacPanelHeal(app), healing)) return@post
            healing = true
            CarInfoBus.get(app, HvacControl.MODULE, CMD_DISPLAY_ACTIVE) { b, bm ->
                val c9b = if (HvacControl.readOk(bm)) b?.firstOrNull() else null
                val close1 = send(app, TYPE_CLOSE)
                main.postDelayed({
                    val open = send(app, TYPE_OPEN)
                    main.postDelayed({
                        val close2 = send(app, TYPE_CLOSE)
                        main.postDelayed({
                            CarInfoBus.get(app, HvacControl.MODULE, CMD_DISPLAY_ACTIVE) { a, am ->
                                val c9a = if (HvacControl.readOk(am)) a?.firstOrNull() else null
                                if (open == "ok") Prefs.setHvacPanelHeal(app, true)
                                healing = false
                                ProbeLog.post(app, "hvac", linkedMapOf<String, Any?>(
                                    "what" to "panelHeal", "c9Before" to c9b, "c9After" to c9a,
                                    "close1" to close1, "open" to open, "close2" to close2,
                                ))
                            }
                        }, HEAL_READ_DELAY_MS)
                    }, HEAL_CLOSE_DELAY_MS)
                }, HEAL_OPEN_DELAY_MS)
            }
        }
    }

    private fun send(c: Context, type: String): String {
        val i = Intent().setClassName(PKG, "$PKG.service.HvacService").putExtra("type", type)
        return try {
            try { c.startService(i) } catch (_: IllegalStateException) { c.startForegroundService(i) }
            "ok"
        } catch (t: Throwable) { "error: $t" }
    }
}
