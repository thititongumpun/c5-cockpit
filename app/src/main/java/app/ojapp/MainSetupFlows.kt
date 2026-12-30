package app.ojapp

import android.Manifest
import android.app.AlertDialog
import android.net.ConnectivityManager
import android.widget.LinearLayout

/** #59: an install that never backed up offers the cloud backup (uploads only if the server has none); otherwise a stale backup is refreshed. Once per process, off the main thread. */
internal fun MainActivity.backupOnStart() {
    if (Edition.PUBLIC || Backup.restoreChecked) return
    Backup.restoreChecked = true
    val cm = getSystemService(ConnectivityManager::class.java)
    if (cm.activeNetwork == null) return
    Thread {
        try {
            val now = System.currentTimeMillis()
            val at0 = Prefs.backupAt(this)
            // never backed up from this install: look at the server first, an upload would overwrite the backup we may restore
            val (code, d) = if (at0 == 0L) Backup.download(this) else null to null
            when (Backup.startAction(at0, now, code, d != null)) {
                Backup.Action.UPLOAD -> Backup.upload(this)
                Backup.Action.ASK_RESTORE -> {
                    val n = (d!!.trips["history"] as? String)?.let { TripStore.parse(it).size } ?: 0
                    val at = java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale("th")).format(d.at)
                    handler.post {
                        if (!isFinishing) ask("กู้ค่าเดิม?", "พบ backup วันที่ $at: ที่บ้าน, สถานที่, ท่าปัด, แอปในวง, ทริป $n", "กู้คืน") {
                            Backup.apply(this, d); setStatus("กู้ค่าแล้ว"); recreate()
                        }
                    }
                }
                Backup.Action.NONE -> {}
            }
        } catch (_: Throwable) {}
    }.start()
}

/** #59: confirm, undo every OJApp change to the car, then show the result with the steps OJApp cannot do itself. */
internal fun MainActivity.askServiceEnter() = ask(tr("Restore before service?", "คืนค่าก่อนเข้าศูนย์?"),
    tr("C5 App will turn off all its switches, show the car dock, restore the Favorite button and floating windows, and turn off its Accessibility (tap Resume to turn it back on)", "C5 App จะปิดสวิตช์ทั้งหมด แสดงแถบล่าง คืนค่าปุ่ม Favorite และหน้าต่างลอย และปิด Accessibility ของ C5 App (กด กลับมาใช้ เพื่อเปิดคืน)"), tr("Restore", "คืนค่า")) {
    val r = ServiceMode.enter(this)
    ask(tr("Restored", "คืนค่าแล้ว"), r + tr("\n\nDo these yourself: turn off Notification access for C5 App · car ADB switch → Close · if you removed TurboDog: adb shell cmd package install-existing com.astrob.turbodog · if C5 App is Device Owner: remove it in System > Map hiding before uninstalling", "\n\nที่ต้องทำเอง: ปิด Notification access ของ C5 App · สวิตช์ ADB ของรถ → Close · ถ้าเคยลบ TurboDog: adb shell cmd package install-existing com.astrob.turbodog · ถ้า C5 App เป็น Device Owner: ปลดจากแท็บระบบก่อนถอนแอป"), tr("OK", "รับทราบ")) {}
}

/** Electricity price in THB per kWh, entered once; trips store the price they ended with. */
internal fun MainActivity.askElecPrice() {
    val price = android.widget.EditText(this).apply {
        hint = "THB / kWh"; inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
        Prefs.elecPrice(context).takeIf { it > 0 }?.let { setText(it.toString()) }
    }
    AlertDialog.Builder(this).setTitle(tr("Electricity price (THB/kWh)", "ค่าไฟ (บาท/kWh)")).setView(LinearLayout(this).apply { setPadding(40, 20, 40, 0); addView(price) })
        .setPositiveButton(tr("Save", "บันทึก")) { _, _ ->
            val v = price.text.toString().trim().toDoubleOrNull()
            if (v == null || v <= 0 || v > 50) setStatus(tr("Trips: invalid price, nothing saved", "ทริป: ราคาไม่ถูกต้อง ไม่ได้บันทึก"))
            else { Prefs.setElecPrice(this, v); setStatus(tr("Trips: electricity ${"%.2f".format(v)} ฿/kWh", "ทริป: ค่าไฟ ${"%.2f".format(v)} ฿/kWh")); logRow("trip", linkedMapOf("what" to "price", "thb_kwh" to v)) }
        }.setNegativeButton(tr("Cancel", "ยกเลิก"), null).show()
}

/** Saves the car's last GPS fix as home for the launcher's ⌂ button. Press it while parked at home. */
internal fun MainActivity.setHomeHere() {
    if (!hasPerm(Manifest.permission.ACCESS_FINE_LOCATION)) { requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION), 1); return }
    val lm = getSystemService(android.location.LocationManager::class.java)
    val loc = listOf(android.location.LocationManager.GPS_PROVIDER, android.location.LocationManager.NETWORK_PROVIDER)
        .mapNotNull { try { lm.getLastKnownLocation(it) } catch (_: SecurityException) { null } }.maxByOrNull { it.time }
        ?: return setStatus("Home: no GPS fix yet, open Maps until it shows your position, then press again")
    val v = "%.6f,%.6f".format(java.util.Locale.US, loc.latitude, loc.longitude)
    Prefs.setHome(this, v)
    try { TbtProto.answerHome(this, "set") } catch (_: Throwable) {}
    setStatus("Home saved: $v (fix ${(System.currentTimeMillis() - loc.time) / 1000} s old)")
}

internal fun MainActivity.toggleVoice() {
    if (VoiceAssistant.isRunning()) {
        VoiceAssistant.stop("user")
        return
    }
    if (!hasPerm(Manifest.permission.RECORD_AUDIO)) {
        tap("ขอสิทธิ์ไมโครโฟน…")
        try { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), MainActivity.REQ_RECORD_AUDIO) } catch (_: Throwable) {
            setStatus("ผู้ช่วยเสียง: ไม่มีสิทธิ์ไมค์")
        }
        return
    }
    VoiceAssistant.start(this)
}

internal fun MainActivity.ensureGaugeLocation() {
    if (!Prefs.gaugeMap(this) && !Prefs.evStations(this)) return
    if (!hasPerm(Manifest.permission.ACCESS_FINE_LOCATION)) {
        if (!askedFine) {
            askedFine = true
            try { requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION), 1) } catch (_: Throwable) {}
        }
        return
    }
    if (!hasPerm(Manifest.permission.ACCESS_BACKGROUND_LOCATION) && !askedBg) {
        askedBg = true
        try { requestPermissions(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), 2) } catch (_: Throwable) {}
    }
}
