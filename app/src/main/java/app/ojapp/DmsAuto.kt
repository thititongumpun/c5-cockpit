package app.ojapp

import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper

/**
 * Opt-in "DMS auto-off": the car turns DMS back on at every READY (brake press). SceneEngineManager logs
 * "power mode change :2" at READY (from CarInfo 327684/14; 1 = car off), so we tail logcat for it (needs READ_LOGS, see
 * tools/install.sh) and send the quick panel's own DMS-off command a few times while the car settles.
 * Runs inside NotifProbeService, which stays bound while the head unit sleeps.
 */
object DmsAuto {
    private val READY = Regex("power mode change :(\\d+)")
    private const val DELAY = 5_000L // after READY and after any later "on": the delay proven since 0.1.29923434
    // DMS state on the MCU link (signal 0A C3): Read = state reported by the car (change-only), Write = a command (ours or the
    // quick panel's); last byte 00 car off / 01 on / 02 off. Found 2026-11-23 in adb/dms.txt; unverified while driving (I11).
    private const val FRAME_TAG = "VehiclePlatform|RemoteHAL|Spi2Ethenet:I"
    private val FRAME = Regex("(Read|Write): .*\\b0A C3 01 (0[0-2])\\b")
    fun frame(line: String): Pair<String, String>? = FRAME.find(line)?.let { m -> m.groupValues[1] to stateName(m.groupValues[2].toInt(16)) }
    /** Same values on the MCU frame and in CarInfo 327681/195 (vendor CarSettingID ID_CAR_OPPOSITION_SWITCH: 1 on, 2 off). */
    fun stateName(v: Int) = when (v) { 1 -> "on"; 2 -> "off"; 0 -> "car off"; else -> "unknown $v" }
    /** Only a real on / off shows the car has DMS; car off, errors and unknown values do not. */
    fun provesDms(v: Int?) = v == 1 || v == 2
    private fun seen(c: Context, v: Int?) { if (provesDms(v)) Prefs.setDmsSeen(c) }
    @Volatile var status = "? (no signal yet)"; private set
    private val main = Handler(Looper.getMainLooper())
    private fun setStatus(s: String) { status = s; main.post { StatusPills.update(s) } } // any thread
    private val SENDS = Any() // handler token for the queued DMS-off sends only
    private var watch: LogWatch? = null
    private var frames: LogWatch? = null // separate process: a bad filter here must never stop READY detection
    private var bus: CarInfoBus.Watch? = null // CarInfoService change feed for 327681/195 (#8), no READ_LOGS needed
    private var lastBus: Int? = null
    private var pending = 0
    private const val SENDS_MAX = 4 // per READY (the READY send + 3 re-offs), so a car that keeps re-enabling cannot make us loop
    private var sends = 0

    /** State-driven (Fable review 2026-11-28): whenever DMS is on (bus feed, or the get at start) one off is queued, and it is
     *  sent only if, at fire time, DMS is still on, the car is READY, auto-off is on and the driver has not switched DMS on.
     *  Car log 2026-11-28 17:14:16: the car re-enabled DMS 66 s after READY, after the old 5/20/45 s sends, and an app update
     *  had already dropped the queued ones. A driver's on (car quick panel `Q()` / settings / our switch all write 327681/195)
     *  shows as a `Write … on` frame and sets `Prefs.dmsDriverOn` until the next power-mode change, across restarts. */
    fun shouldSend(dms: Int?, power: Int?, auto: Boolean, driverOn: Boolean, sends: Int) =
        dms == CarInfoBus.DMS_ON && power == 2 && auto && !driverOn && sends < SENDS_MAX
    private fun now() = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())

    /** Asks CarInfoService for the current DMS state, so the button is right before the first change (#19). Main thread. */
    fun refresh(c: Context) = CarInfoBus.get(c, CarInfoBus.DMS_MODULE, CarInfoBus.DMS_CMD) { v, msg ->
        log(c, "state $msg")
        v?.firstOrNull()?.let {
            seen(c, it) // before setStatus: it redraws the eye
            setStatus("${stateName(it)} (get ${now()})")
            if (it == CarInfoBus.DMS_ON) onDmsOn(c) // restart mid-drive (OTA): the car may have turned it on while we were gone
        }
    }

    fun start(ctx: Context) {
        stop()
        val c = ctx.applicationContext
        StatusPills.attach(c)
        refresh(c)
        lastBus = null
        bus = CarInfoBus.Watch(c, CarInfoBus.DMS_MODULE, intArrayOf(CarInfoBus.DMS_CMD), { cmd, v ->
            val x = v.firstOrNull()
            // the feed may repeat an unchanged value with every CAN update: log only changes
            if (cmd == CarInfoBus.DMS_CMD && x != null && x != lastBus) {
                lastBus = x
                seen(c, x)
                setStatus("${stateName(x)} (bus ${now()})")
                log(c, "state bus: ${stateName(x)}")
                if (x == CarInfoBus.DMS_ON) onDmsOn(c)
            }
        }, { log(c, "bus: $it") }).also { it.start() }
        if (c.checkSelfPermission(android.Manifest.permission.READ_LOGS) != PackageManager.PERMISSION_GRANTED) { log(c, "off: READ_LOGS not granted"); return }
        // -T 1 (also on restart): only lines from now on, so a reconnect mid-drive never replays an old READY over a manual DMS-on
        val a = listOf("-v", "brief", "-T", "1", "-s", "SceneEngineManager:I")
        watch = LogWatch(a, a, { log(c, "logcat: $it") }) { l ->
            READY.find(l)?.groupValues?.get(1)?.toIntOrNull()?.let { m -> main.post { onPowerMode(c, m) } }
        }.also { it.start() }
        val f = listOf("-v", "brief", "-T", "1", "-s", FRAME_TAG)
        frames = LogWatch(f, f, { log(c, "state watch: $it") }) { l ->
            frame(l)?.let { (dir, st) ->
                // Read only: a Write is just a command, also sent on a car without DMS
                if (dir == "Read" && (st == "on" || st == "off")) Prefs.setDmsSeen(c)
                if (dir == "Read") setStatus("$st (car ${now()})")
                log(c, "state ${if (dir == "Read") "car" else "cmd"}: $st")
                if (dir == "Write" && st == "on") main.post { setDriverOn(c, "on command") }
            }
        }.also { it.start() }
    }

    /** Stops the watcher only: a listener reconnect mid-drive must not drop the queued sends (2026-11-23 11:55 lost one). */
    fun stop() { watch?.stop(); watch = null; frames?.stop(); frames = null; bus?.stop(); bus = null; StatusPills.detach() }

    /** Drops the queued DMS-off sends (driver overrode); the logcat watcher keeps running. Main thread. */
    fun cancelPending(c: Context) {
        main.removeCallbacksAndMessages(SENDS)
        if (pending > 0) { log(c, "auto-off cancelled: $pending send(s) dropped"); pending = 0 }
    }

    /** The driver switched DMS on (car panel / settings / our switch): leave it on until the next power-mode change. Main thread. */
    fun setDriverOn(c: Context, why: String) {
        cancelPending(c)
        if (!Prefs.dmsDriverOn(c)) { Prefs.setDmsDriverOn(c, true); log(c, "driver on ($why): no auto-off until the next READY") }
    }

    private fun onDmsOn(c: Context) {
        if (pending > 0) return
        pending = 1
        main.postDelayed({
            // read the car's value now, not the feed's last one: the READY send must not depend on the feed having delivered
            CarInfoBus.get(c, CarInfoBus.DMS_MODULE, CarInfoBus.DMS_CMD) { v, msg -> main.post {
                pending = 0
                log(c, "state $msg")
                if (!shouldSend(v?.firstOrNull(), Telemetry.power, Prefs.dmsAuto(c), Prefs.dmsDriverOn(c), sends)) return@post
                sends++
                log(c, "DMS on: off ($sends/$SENDS_MAX)")
                CarInfoBus.set(c, CarInfoBus.DMS_MODULE, CarInfoBus.DMS_CMD, intArrayOf(CarInfoBus.DMS_OFF)) { r -> log(c, r) }
            } }
        }, SENDS, DELAY)
    }

    private fun onPowerMode(c: Context, mode: Int) {
        Telemetry.onPower(c, mode)
        if (mode == 1) { AutoUpload.kick("car off"); Dock.on(c, Dock.Event.CAR_OFF, "car off") } // #52: never leave the dock hidden over a car-off
        AutoLaunch.onPowerMode(c, mode)
        TripRecorder.onPower(c, mode)
        Tg.onPower(c, mode) // #87: after the trip is saved
        if (mode == 2) NavBridge.poke() // #36: READY starts the always-on gauge map
        main.removeCallbacksAndMessages(SENDS); pending = 0; sends = 0
        Prefs.setDmsDriverOn(c, false)
        if (mode != 2 || !Prefs.dmsAuto(c)) return
        log(c, "READY: DMS off in ${DELAY / 1000} s")
        onDmsOn(c) // the car turns DMS on at READY; the bus "on" that follows finds this one queued
    }

    fun log(c: Context, msg: String) = ProbeLog.post(c, "dms", mapOf("msg" to msg))
}
