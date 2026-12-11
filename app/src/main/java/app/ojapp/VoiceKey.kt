package app.ojapp

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper

/**
 * #67: steering wheel voice button (VDB key 6) starts / stops OJApp's Gemini session instead of the car's assistant.
 * Same IVDBus sms key event as [FavKey] (65537 Bundle{type, action}); vds.sms only fans key 6 out, it has no switch for it.
 * The car's path is vrservice → iFlytek `startvr` ~300 ms after a short release, and iFlytek ignores it while it is in
 * its `stopvr` state (SpeechClientService "is stop ,return", Fable decompile 2026-11-26, as JaecooApp's steering-key
 * driver does). So while the switch is on OJApp holds the car assistant stopped ([holdCar]: VR_STATUS_CONTROL 4, so
 * vrservice does not resume it by itself after camera / power / calls, plus `stopvr`), again on every key press in case
 * something resumed it. Cost: the car assistant's wake word and mic button are dead while the switch is on. Long press
 * stays the car's (CarPlay / Android Auto). Switch off = `resumevr` + 3; a head-unit restart also clears it.
 */
object VoiceKey {
    const val KEY_VR = 6
    const val PRESS = 0 // VDKeyAction: key down
    const val RELEASE = 3 // VDKeyAction: release after a short press
    private const val EVENT = 65537 // VDEventSms.ID_SMS_KEY_EVENT
    private var watch: CarInfoBus.Watch? = null
    private val main = Handler(Looper.getMainLooper())

    /** Only a short release of the voice key toggles. Pure. */
    fun toggles(type: Int, action: Int) = type == KEY_VR && action == RELEASE

    fun setEnabled(ctx: Context, on: Boolean) {
        Prefs.setVoiceKey(ctx, on)
        if (on) start(ctx) else { stop(); if (!VoiceAssistant.isRunning()) releaseCar(ctx.applicationContext) } // a running session gives it back at its end
    }

    fun start(ctx: Context) {
        stop()
        if (Edition.PUBLIC || !Prefs.voiceKey(ctx)) return
        val c = ctx.applicationContext
        watch = CarInfoBus.Watch(c, Intent("action.desaysv.ivi.vds.sms.SERVICE").setPackage("com.desaysv.ivi.vds.sms"), EVENT,
            Bundle().apply { putIntArray("type", intArrayOf(KEY_VR)) }, "keys/[$KEY_VR]",
            { b -> main.post { onKey(c, b.getInt("type", -1), b.getInt("action", -1)) } }, { log(c, it) }).also { it.start() }
        holdCar(c, "start")
    }

    fun stop() { watch?.stop(); watch = null }

    private fun onKey(c: Context, type: Int, action: Int) {
        if (type == KEY_VR && action == PRESS) holdCar(c, "press")
        if (!toggles(type, action)) return
        val starting = !VoiceAssistant.isRunning()
        log(c, if (starting) "key -> start" else "key -> stop")
        if (starting) VoiceAssistant.start(c) else VoiceAssistant.stop("key")
    }

    private fun holdCar(c: Context, why: String) {
        val r = CarInfoBus.iflytek(c, "stopvr")
        CarInfoBus.vrControl(c, CarInfoBus.VR_OFF) { log(c, "hold car vr ($why): iflytek $r, vr $it") }
    }

    private fun releaseCar(c: Context) {
        val r = CarInfoBus.iflytek(c, "resumevr")
        CarInfoBus.vrControl(c, CarInfoBus.VR_ON) { log(c, "car vr back: iflytek $r, vr $it") }
    }

    private fun log(c: Context, m: String) = ProbeLog.post(c, "voicekey", mapOf("msg" to m))
}
