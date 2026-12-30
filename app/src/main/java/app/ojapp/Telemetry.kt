package app.ojapp

import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.os.SystemClock
import android.provider.Settings
import android.webkit.WebView
import androidx.core.app.NotificationManagerCompat
import java.io.File

/** Rows that make an uploaded log self-explaining (schema: plans/013). Never throws into callers. */
object Telemetry {
    const val HB_MS = 5 * 60_000L
    const val A11Y = "app.ojapp/app.ojapp.LauncherTapService"
    @Volatile var power: Int? = null; private set
    @Volatile private var net = "none"
    // 12 V battery from the intelligent battery sensor (vendor ReadOnlyID, module 327684). SOC raw (0 seen with the car off)
    private const val READONLY = 327684
    private const val IBS_VOLTAGE = 110
    private const val IBS_SOC = 85
    private const val TIRE_WARN = 95 // bitmask: bit0 front-left … bit3 rear-right
    @Volatile var tireMask: Int? = null; private set
    @Volatile var v12: Double? = null; private set
    // HVAC module 327690: outside (19) and cabin (27) temperature, one byte each; scale from one dash comparison (plan 088)
    const val HVAC = 327690
    const val OUT_T = 19
    private const val CABIN_T = 27
    @Volatile var outC: Double? = null; private set
    @Volatile var cabinC: Double? = null; private set
    /** °C = raw / 2 - 56; raw 0 and 255 mean no value. Pure. */
    fun tempC(v: IntArray?): Double? = v?.firstOrNull()?.takeIf { it in 1..254 }?.let { it / 2.0 - 56.0 }
    private fun temp(cmd: Int, v: IntArray?) { if (cmd == OUT_T) outC = tempC(v) else if (cmd == CABIN_T) cabinC = tempC(v) }
    private fun fmt(d: Double) = if (d % 1.0 == 0.0) d.toInt().toString() else d.toString()
    fun outText(): String? = outC?.let { "ข้างนอก ${fmt(it)} องศา" }
    fun cabinText(): String? = cabinC?.let { "ในรถ ${fmt(it)} องศา (ประมาณ)" }
    /** รถ tab value: `ข้างนอก 31°C · ในรถ 27°C`, null when neither is known. */
    fun tempLine(): String? = listOfNotNull(outC?.let { tr("Outside ${fmt(it)}°C", "ข้างนอก ${fmt(it)}°C") }, cabinC?.let { tr("Inside ${fmt(it)}°C", "ในรถ ${fmt(it)}°C") }).joinToString(" · ").ifEmpty { null }
    /** IBS voltage [hi, lo] in volts, as engmode BatteryInfoActivityModel decodes it: (hi<<8 + lo) / 1024 + 3. Pure. */
    fun ibsVolts(v: IntArray): Double? = if (v.size < 2) null else Math.round((((v[0] shl 8) + v[1]) / 1024.0 + 3.0) * 100) / 100.0
    /** 12 V below 11.8 at READY means trouble: the DC-DC holds ~14 V while driving. With the car off readings sag, so no warning. Pure. */
    fun lowV12(v: Double?, power: Int?): Boolean = v != null && v < 11.8 && power == 2
    /** Lithium 12 V at rest (car off a few minutes, DC-DC stopped) sits near 13 V; below 12.8 it is running down. Pure. */
    fun restLowV12(v: Double?): Boolean = v != null && v < 12.8
    private var lowWarned = false
    private var readyAt = 0L
    private val main = Handler(Looper.getMainLooper())
    private var readyTask: Runnable? = null
    @Volatile var ibsSoc: Int? = null; private set
    private var batt: CarInfoBus.Watch? = null
    private var started = false

    /** enabled_accessibility_services value with our service added; null when it is already there. Pure. */
    fun withService(current: String?, svc: String = A11Y): String? = when {
        current != null && current.split(':').any { it.startsWith("app.ojapp/") } -> null
        current.isNullOrEmpty() || current == "null" -> svc
        else -> "$current:$svc"
    }

    private fun granted(c: Context, p: String) = c.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun write(c: Context, event: String, fields: Map<String, Any?>) =
        ProbeLog.post(c, event, fields)

    @Synchronized fun start(ctx: Context, reason: String) {
        if (started) return
        started = true
        try {
            val c = ctx.applicationContext
            val prev = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { t, e ->
                // synchronous: the process dies right after this returns
                try { ProbeLog.append(c, ProbeJson.row(System.currentTimeMillis(), "crash", linkedMapOf("thread" to t.name, "error" to android.util.Log.getStackTraceString(e).take(4000)))) } catch (_: Throwable) {}
                prev?.uncaughtException(t, e)
            }
            var healed = false
            // not granted (no adb grant yet) -> skip silently; the boot row's perms.secure shows it
            if (!Prefs.serviceMode(c) && granted(c, "android.permission.WRITE_SECURE_SETTINGS")) try {
                val cur = Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                withService(cur)?.let {
                    Settings.Secure.putString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, it)
                    Settings.Secure.putInt(c.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
                    healed = true
                }
            } catch (_: Throwable) {}
            Thread {
                try {
                    val mg = MicrogCheck.check(c, "boot:$reason")
                    val a11y = Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)?.contains("app.ojapp/") == true
                    val f = linkedMapOf<String, Any?>(
                        "ver" to BuildConfig.VERSION_NAME, "code" to BuildConfig.VERSION_CODE, "reason" to reason,
                        "up" to SystemClock.elapsedRealtime(),
                        "webview" to try { WebView.getCurrentWebViewPackage()?.versionName } catch (_: Throwable) { null },
                        "free_mb" to (StatFs(c.filesDir.path).availableBytes shr 20),
                        "perms" to linkedMapOf(
                            "logs" to granted(c, "android.permission.READ_LOGS"),
                            "loc" to granted(c, "android.permission.ACCESS_FINE_LOCATION"),
                            "bgloc" to granted(c, "android.permission.ACCESS_BACKGROUND_LOCATION"),
                            "overlay" to Settings.canDrawOverlays(c),
                            "notif" to NotificationManagerCompat.getEnabledListenerPackages(c).contains(c.packageName),
                            "a11y" to a11y,
                            "dump" to granted(c, "android.permission.DUMP"),
                            "secure" to granted(c, "android.permission.WRITE_SECURE_SETTINGS"),
                            "microgLoc" to mg.granted),
                        "prefs" to linkedMapOf("tbt" to Prefs.tbt(c), "gaugeMap" to Prefs.gaugeMap(c), "dmsAuto" to Prefs.dmsAuto(c), "autoUpload" to Prefs.autoUpload(c),
                            "clusterMusic" to Prefs.clusterMusic(c), "autoLaunch" to Prefs.autoLaunch(c), "autoLaunchApps" to Prefs.autoLaunchApps(c)))
                    if (healed) f["healed"] = true
                    ProbeLog.append(c, ProbeJson.row(System.currentTimeMillis(), "boot", f))
                } catch (_: Throwable) {}
            }.start()
            // handler time stops while the head unit sleeps, which is wanted
            main.post(object : Runnable {
                override fun run() { heartbeat(c); main.postDelayed(this, HB_MS) }
            })
            main.post { startBattery(c) }
        } catch (_: Throwable) {}
    }

    /** Reads the 12 V values once, then keeps them current from the CarInfo change feed; the heartbeat logs them. Main thread. */
    private fun startBattery(c: Context) {
        // power mode (14) at start, so HVAC works after a mid-drive restart; sets only [power], no DmsAuto side effects
        CarInfoBus.get(c, READONLY, 14) { v, msg ->
            if (power == null) v?.firstOrNull()?.let { power = it }
            write(c, "power", linkedMapOf("get" to msg))
            CarPanelGuard.healIfNeeded(c, power)
        }
        for (cmd in intArrayOf(IBS_VOLTAGE, IBS_SOC)) CarInfoBus.get(c, READONLY, cmd) { v, msg ->
            if (v != null) { if (cmd == IBS_VOLTAGE) setV12(c, ibsVolts(v)) else ibsSoc = v.firstOrNull() }
            write(c, "batt", linkedMapOf("msg" to msg))
        }
        CarInfoBus.get(c, READONLY, TIRE_WARN) { v, _ -> tire(c, v) }
        for (cmd in intArrayOf(OUT_T, CABIN_T)) CarInfoBus.get(c, HVAC, cmd) { v, msg ->
            temp(cmd, v); write(c, "temp", linkedMapOf("cmd" to cmd, "msg" to msg, "c" to if (cmd == OUT_T) outC else cabinC, "est" to (cmd == CABIN_T)))
        }
        CarInfoBus.Watch(c, HVAC, intArrayOf(OUT_T, CABIN_T), { cmd, v -> temp(cmd, v) }, { write(c, "temp", linkedMapOf("msg" to it)) }).also { it.start() }
        batt = CarInfoBus.Watch(c, READONLY, intArrayOf(IBS_VOLTAGE, IBS_SOC, TIRE_WARN), { cmd, v ->
            if (cmd == TIRE_WARN) tire(c, v) else if (cmd == IBS_VOLTAGE) setV12(c, ibsVolts(v)) else if (cmd == IBS_SOC) ibsSoc = v.firstOrNull()
        }, { write(c, "batt", linkedMapOf("msg" to it)) }).also { it.start() }
    }

    private fun setV12(c: Context, v: Double?) { v12 = v; checkLow(c) }

    /** Warns once per READY when the 12 V is low. Main thread. */
    private fun checkLow(c: Context) {
        // the first minute after READY still shows the car-off sag, before the DC-DC charges
        if (lowWarned || SystemClock.elapsedRealtime() - readyAt < 60_000L || !lowV12(v12, power)) return
        lowWarned = true
        write(c, "batt", linkedMapOf("what" to "low", "v" to v12))
        StatusPills.say(tr("12 V battery low: $v12 V", "แบต 12V ต่ำ $v12 V"), "!", 0xFFFF5252.toInt(), 10_000L)
    }

    private fun tire(c: Context, v: IntArray?) {
        val m = v?.firstOrNull()
        StatusPills.tires(m)
        if (m != null && m != tireMask) { tireMask = m; write(c, "tpms", linkedMapOf("mask" to m)) }
    }

    private fun heartbeat(c: Context) {
        checkLow(c) // a steady low value sends no Watch update
        try {
            val f = linkedMapOf<String, Any?>(
                "up" to SystemClock.elapsedRealtime(), "nav" to NavState.current.active, "map" to MapSpikeService.running,
                "box" to GaugeBox.sent207, "net" to net, "power" to power, "dms" to DmsAuto.status, "v12" to v12, "ibs_soc" to ibsSoc, "out" to outC, "cabin" to cabinC, "cabin_est" to true)
            Thread {
                try {
                    f["log_kb"] = File(c.getExternalFilesDir(null), "probe/notif.jsonl").length() / 1024
                    ProbeLog.append(c, ProbeJson.row(System.currentTimeMillis(), "hb", f))
                } catch (_: Throwable) {}
            }.start()
        } catch (_: Throwable) {}
    }

    fun onPower(ctx: Context, mode: Int) {
        val c = ctx.applicationContext
        power = mode
        write(c, "power", linkedMapOf("mode" to mode, "up" to SystemClock.elapsedRealtime()))
        readyTask?.let { main.removeCallbacks(it) }; readyTask = null
        if (mode != 2) lowWarned = false
        when (mode) {
            1 -> { // car off: remember the battery % for the charge log
                val soc = TripRecorder.socNow
                if (soc != null) ChargeLog.saveOff(c, soc)
                else CarInfoBus.get(c, 327682, 44) { v, _ -> v?.let(TripStore::socPct)?.let { ChargeLog.saveOff(c, it) } }
            }
            2 -> {
                readyAt = SystemClock.elapsedRealtime()
                CarPanelGuard.healIfNeeded(c, 2)
                // read fresh: TripRecorder.socNow still holds the car-off value right after READY
                readyTask = Runnable {
                    readyTask = null
                    CarInfoBus.get(c, 327682, 44) { v, _ -> ChargeLog.onReady(c, v?.let(TripStore::socPct) ?: TripRecorder.socNow)?.let { TripResume.onCharge(c, it) } }
                }.also { main.postDelayed(it, 5_000L) }
            }
        }
    }

    fun onNet(ctx: Context, on: Boolean, type: String) {
        net = type
        write(ctx.applicationContext, "net", linkedMapOf("on" to on, "type" to type))
    }
}
