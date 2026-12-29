package app.ojapp

import android.text.TextUtils
import android.view.View
import android.provider.Settings
import android.widget.LinearLayout

internal fun MainActivity.mainView() = screen {
    fun row(name: String, hint: () -> String, state: () -> Boolean?, set: (Boolean) -> Unit) = col {
        addView(View(context).apply { setBackgroundColor(p.line) }, lp(-1, 2))
        addView(line {
            val h = Ui.text(context, "", 22f, p.muted).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
            refresh += { h.text = hint() }
            val n = Ui.text(context, name, 30f, p.ink, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
            addView(col { addView(n); addView(h, lp(-1, -2, top = 2)) }, lp(0, -2, 1f))
            addView(switch(name, false, state, set), LinearLayout.LayoutParams(dp(290), -1).apply { leftMargin = dp(20); topMargin = dp(5); bottomMargin = dp(5) })
        }, lp(-1, 0, 1f))
    }
    addView(line {
        addView(col {
            addView(head("หน้าปัด", 32))
                addView(row("การ์ดเลี้ยว", { "Cluster card" }, { Prefs.tbt(context) }) { on -> Prefs.setTbt(context, on); NavBridge.poke() }, lp(-1, 0, 1f))
                addView(row("แผนที่หน้าปัด", { "Gauge map" }, { Prefs.gaugeMap(context) }) { on ->
                    Prefs.setGaugeMap(context, on)
                    if (on) { askedFine = false; askedBg = false; ensureGaugeLocation() }
                    NavBridge.poke()
                }, lp(-1, 0, 1f))
                addView(row("แผนที่หน้าปัดตลอด", { "Always on, no nav" }, { Prefs.gaugeMapAlways(context) }) { on ->
                    Prefs.setGaugeMapAlways(context, on)
                    if (on) { askedFine = false; askedBg = false; ensureGaugeLocation() }
                    NavBridge.poke()
                }, lp(-1, 0, 1f))
        }, lp(0, -1, 1f))
        addView(col {
            // INVISIBLE until the car has shown DMS, so the voice row below keeps its size and place
            fun dmsOnly(v: View) = v.also { refresh += { it.visibility = if (Prefs.dmsSeen(context)) View.VISIBLE else View.INVISIBLE } }
            addView(dmsOnly(head("DMS กล้องจับตาคนขับ", 32)))
                // real state from CarInfoService get/feed and MCU frames; car off or unknown lights neither half, a tap still sends
                addView(dmsOnly(row("DMS ตอนนี้", { "รถบอกว่า: ${DmsAuto.status}" }, { Ui.dmsSide(DmsAuto.status) }) { on -> dms(if (on) CarInfoBus.DMS_ON else CarInfoBus.DMS_OFF) }), lp(-1, 0, 1f))
                addView(dmsOnly(row("DMS ปิดเอง", { "DMS auto-off ทุกครั้งที่สตาร์ท" }, { Prefs.dmsAuto(context) }) { on -> DmsAuto.cancelPending(context); Prefs.setDmsAuto(context, on) }), lp(-1, 0, 1f))
            owner(OwnerRow.VOICE) { row("ผู้ช่วยเสียง", { VoiceAssistant.buttonSub() }, { VoiceAssistant.isRunning() }) { on -> if (on != VoiceAssistant.isRunning()) toggleVoice() } }?.let { addView(it, lp(-1, 0, 1f)) }
        }, lp(0, -1, 1f, left = 44))
    }, lp(0, -1, 1f))
    addView(col {
        addView(button(true, { "เลือก Wi-Fi" }, { "Wi-Fi: choose network (${WifiWatch.saved(context).size} saved)" }) { wifi.pickWifi() }, lp(-1, 0, 1f)) // the car's own Settings has no Wi-Fi picker
        addView(button(true, { newer()?.let { "ติดตั้ง ${it.first.name}" } ?: "เช็คอัปเดต" }, { newer()?.let { sizeText(it.second) } ?: "Check update" }) { updateFlow.checkUpdate() }, lp(-1, 0, 1f, top = 12))
    }, lp(400, -1, left = 40))
}
