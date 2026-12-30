package app.ojapp

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import app.ojapp.GestureActions.Action as A

/**
 * #47 / #17: Multi-finger swipe gesture dispatcher. The car itself broadcasts every multi-finger swipe as
 * `android.intent.action.car_system_gesture_mode` with int extra `gesture` = fingers*100 + direction (0 left, 1 right,
 * 2 down, 3 up). Every gesture is NONE until assigned.
 * If JaecooApp is installed, set any gesture OJApp handles to "do nothing" there, or both apps act.
 */
object GestureCam {
    const val ACTION = "android.intent.action.car_system_gesture_mode"
    private var receiver: BroadcastReceiver? = null
    private var last = 0L
    const val HVAC_DEBOUNCE_MS = 600L
    private val lastHvac = HashMap<Int, Long>()
    /** Actions with no result text of their own; the card shows their name. */
    internal val LABEL_ONLY = setOf(A.CAMERA_360, A.DOCK_TOGGLE, A.HOME, A.BACK, A.OPEN_MAPS)

    /** A duplicated broadcast of the same gesture within the window must not step HVAC twice. */
    fun isRepeat(lastMs: Long?, nowMs: Long) = lastMs != null && nowMs - lastMs < HVAC_DEBOUNCE_MS

    fun start(ctx: Context) {
        stop(ctx)
        val c = ctx.applicationContext
        val r = object : BroadcastReceiver() {
            override fun onReceive(x: Context, i: Intent) {
                val code = i.getIntExtra("gesture", -1)
                val action = GestureActions.actionFor(Prefs.gestureMap(c), code)
                // codes outside the 12 swipes (holds, unknown): also log the name we give it and every extra the car sent
                log(c, linkedMapOf("code" to code, "action" to action.name) + if (GestureActions.decode(code) != null) emptyMap() else
                    mapOf("what" to GestureActions.gestureLabel(code), "extras" to try { i.extras?.keySet()?.joinToString(",") } catch (_: Throwable) { null }))
                if ((code == GestureActions.HOLD_2 || code == GestureActions.HOLD_2_EDIT) && Prefs.noHoldWallpaper(c)) WallpaperGuard.onHold(c)
                // owner 2026-11-25: say on screen what the gesture did
                if (action in LABEL_ONLY) GestureHud.show(c, action.label)
                runAction(c, action, code)
            }
        }
        c.registerReceiver(r, IntentFilter(ACTION))
        receiver = r
    }

    /** Runs one assigned action; [key] = the gesture code, used for the repeat guard (plan 030's bubble passes -1). */
    fun runAction(c: Context, action: GestureActions.Action, key: Int) {
        if (action !in Edition.actions()) return // plan 114: a stored VOICE / EV_TOGGLE from before the public build does nothing
        val now = SystemClock.elapsedRealtime()
        // one repeat guard for everything except NONE and the camera (own 2 s debounce)
        fun guarded(block: () -> Unit) {
            if (isRepeat(lastHvac[key], now)) log(c, linkedMapOf("code" to key, "action" to action.name, "msg" to "suppressed repeat"))
            else { lastHvac[key] = now; block() }
        }
        fun voice(cmd: VoiceTools.Cmd) = guarded {
            VoiceTools.run(c, cmd) { GestureHud.show(c, it); log(c, linkedMapOf("code" to key, "action" to action.name, "msg" to it)) }
        }
        when (action) {
            A.NONE -> Unit
            A.CAMERA_360 -> if (now - last > 2_000) {
                last = now
                CarInfoBus.avmPress(c) { res -> log(c, linkedMapOf("code" to key, "action" to action.name, "msg" to "360: $res")) }
            }
            A.DOCK_TOGGLE -> if (!isRepeat(lastHvac[key], now)) { lastHvac[key] = now; Dock.toggle(c, "gesture") }
            A.HOME -> guarded { Bubble.goHome(c) }
            A.BACK -> guarded {
                val ok = LauncherTapService.running?.back() == true
                if (!ok) GestureHud.show(c, tr("Cannot go back: turn on the Accessibility permission first", "ย้อนกลับไม่ได้: เปิดสิทธิ์ช่วยเหลือการเข้าถึงก่อน"))
                log(c, linkedMapOf("code" to key, "action" to action.name, "msg" to "back $ok"))
            }
            A.OPEN_MAPS -> guarded {
                val pkg = LauncherTap.pickMaps(c)
                if (pkg != null) log(c, linkedMapOf("code" to key, "action" to action.name, "msg" to Freeform.full(c, pkg)))
                else GestureHud.show(c, tr("Google Maps is not installed", "ไม่พบ Google Maps"))
            }
            A.NAV_HOME -> voice(VoiceTools.Cmd.Navigate(null))
            A.VOICE -> guarded { if (VoiceAssistant.isRunning()) VoiceAssistant.stop("user") else VoiceAssistant.start(c) }
            A.GAUGE_MAP_TOGGLE -> voice(VoiceTools.Cmd.GaugeMap(!Prefs.gaugeMapAlways(c)))
            A.EV_TOGGLE -> voice(VoiceTools.Cmd.EvOnGauge(!Prefs.evStations(c)))
            A.DMS_OFF -> voice(VoiceTools.Cmd.DmsOff)
            A.MEDIA_PLAY_PAUSE -> voice(VoiceTools.Cmd.Media(if (mediaPlaying(c)) "pause" else "play"))
            A.MEDIA_NEXT -> voice(VoiceTools.Cmd.Media("next"))
            else -> if (GestureActions.isHvac(action)) guarded { HvacControl.run(c, action, onHud = { GestureHud.show(c, it.text, it.level, it.max) }) }
        }
    }

    private fun mediaPlaying(c: Context): Boolean = try {
        c.getSystemService(android.media.session.MediaSessionManager::class.java)
            .getActiveSessions(android.content.ComponentName(c, NotifProbeService::class.java))
            .firstOrNull()?.playbackState?.state == android.media.session.PlaybackState.STATE_PLAYING
    } catch (_: Throwable) { false }

    fun stop(ctx: Context) {
        receiver?.let { try { ctx.applicationContext.unregisterReceiver(it) } catch (_: Throwable) {} }
        receiver = null
    }

    fun log(c: Context, fields: Map<String, Any?>) =
        ProbeLog.post(c, "gesture", fields)
}
