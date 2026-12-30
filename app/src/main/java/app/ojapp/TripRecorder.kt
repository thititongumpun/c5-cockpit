package app.ojapp

import android.content.Context
import android.os.SystemClock

/**
 * #33: records trips from the car's own counters (CarInfo 327684: distance 49 since start / 40 since clear, speed 119,
 * average kWh/100 km 82 since READY / 81 since clear; 327682 cmd 44 battery %),
 * stored like JaecooApp does, in a "trip_store" SharedPreferences file ("history" JSON array, "active" JSON), but with a clear-all.
 * Auto: starts at READY and ends at car off (DmsAuto.onPowerMode), or by the manual button. Main thread only.
 */
object TripRecorder {
    private const val MODULE = 327684
    private const val KM_START = 49
    private const val KM_CLEAR = 40
    private const val NEW_ENERGY = 327682
    private const val SOC = 44 // ID_DISPLAY_SOC x0.01 %; energy fallback = % used x pack
    private const val AVG_RUN = 82 // kWh/100 km since READY (JaecooApp's source; cmd 52 reads 0 on this car)
    private const val AVG_CLEAR = 81 // since clear: logged only, to see on the car whether 82 really restarts at READY
    private const val SPEED = 119
    private const val FLOW = 65 // energy flow (NEW_ENERGY), 2 = charging
    private const val SAVE_MS = 30_000L
    private const val STALE_MS = 12 * 3_600_000L // a trip still "active" after this long lost its car-off
    private var active: ActiveTrip? = null
    private var watch: CarInfoBus.Watch? = null
    private var socWatch: CarInfoBus.Watch? = null
    @Volatile private var sampler: SpeedSampler? = null
    /** Speed now (km/h) while a trip runs, else null. */
    fun speedNow(): Double? = sampler?.shown()
    private var savedAt = 0L
    /** Latest battery % and cmd 82 average (kWh/100 km), kept with no active trip too, for the arrival estimate (#73). */
    @Volatile var socNow: Double? = null
    @Volatile var avgNow: Double? = null
    @Volatile private var learned: Pair<Double, Double>? = null // plan 109: cached, never parsed per nav frame
    /** Plan 109: kWh/100 km for the arrival %: learned from past trips, blended with [avgNow]. */
    val planAvg: Double? get() = TripStore.planAvg(learned, avgNow, liveKm())
    val learnedAvg: Pair<Double, Double>? get() = learned
    private var storedRead = false
    private var stored: Pair<Double, Double>? = null
    /** [learnedAvg], or the same from the stored trips (read once) before a trip ran in this process. Any thread. Kept apart
     *  from [learned], so asking does not change [planAvg]. */
    @Synchronized fun learnedAvg(c: Context): Pair<Double, Double>? {
        if (!storedRead) { stored = TripStore.learnedAvg(trips(c)); storedRead = true }
        return learned ?: stored
    }
    /** This car's real ÷ modelled energy, cached like [learned]. */
    @Volatile var energyFactor: TripEnergy.Factor? = null
        private set

    private fun store(c: Context) = c.applicationContext.getSharedPreferences("trip_store", Context.MODE_PRIVATE)
    fun trips(c: Context) = TripStore.parse(store(c).getString("history", null))
    private fun setTrips(c: Context, t: List<Trip>) { store(c).edit().putString("history", TripStore.encode(t)).apply(); learn(t) }
    @Synchronized private fun learn(t: List<Trip>) { learned = TripStore.learnedAvg(t); energyFactor = TripEnergy.learn(t); stored = null; storedRead = true }
    private fun saveActive(c: Context) {
        savedAt = SystemClock.elapsedRealtime()
        store(c).edit().apply { active?.let { putString("active", TripStore.encodeActive(it)) } ?: remove("active") }.apply()
    }

    fun isActive() = active != null
    /** Live km of the running trip, 0 when none. */
    fun liveKm() = active?.km() ?: 0.0

    /** Starts recording. [auto] = begun by READY, not by the button. */
    fun start(ctx: Context, auto: Boolean, why: String): String {
        val c = ctx.applicationContext
        if (active != null) return tr("Trip: already in progress", "ทริป: กำลังบันทึกอยู่แล้ว")
        active = ActiveTrip(System.currentTimeMillis(), auto)
        saveActive(c)
        log(c, linkedMapOf("what" to "start", "auto" to auto, "why" to why))
        listen(c)
        return tr("Trip: started", "ทริป: เริ่มบันทึก")
    }

    /** Reads the current counters once (so the first delta is right), then follows the change feed. */
    private fun listen(c: Context) {
        learn(trips(c))
        ParkedCar.watch(c)
        val session = SpeedSampler(c) { now, speed, flow -> active?.let { it.flow.add(speed, flow); it.energy.add(now, speed, flow) } }
        sampler = session
        session.start()
        val energyCommands = intArrayOf(SOC, FLOW)
        fun energy(cmd: Int, v: IntArray) {
            if (cmd == FLOW) session.energyFlow(v) else feedSoc(c, v)
        }
        for (cmd in energyCommands) CarInfoBus.get(c, NEW_ENERGY, cmd) { v, msg ->
            if (cmd == SOC) log(c, linkedMapOf("what" to "read", "msg" to msg))
            if (sampler === session && v != null) energy(cmd, v)
        }
        socWatch?.stop()
        socWatch = CarInfoBus.Watch(c, NEW_ENERGY, energyCommands, ::energy, { log(c, linkedMapOf("what" to "bus", "msg" to it)) }).also { it.start() }
        for (cmd in intArrayOf(KM_START, KM_CLEAR, SPEED, AVG_RUN, AVG_CLEAR)) CarInfoBus.get(c, MODULE, cmd) { v, msg ->
            log(c, linkedMapOf("what" to "read", "msg" to msg))
            if (sampler === session && v != null) feed(c, cmd, v)
        }
        watch?.stop()
        watch = CarInfoBus.Watch(c, MODULE, intArrayOf(KM_START, KM_CLEAR, SPEED, AVG_RUN, AVG_CLEAR), { cmd, v -> feed(c, cmd, v) }, { log(c, linkedMapOf("what" to "bus", "msg" to it)) }).also { it.start() }
    }

    private fun feed(c: Context, cmd: Int, v: IntArray) {
        if (cmd == SPEED) sampler?.canSpeed(v)
        if (cmd == AVG_RUN) avgNow = TripStore.avg(v)
        val a = active ?: return
        when (cmd) {
            KM_START -> a.km49.add(TripStore.tenths(v))
            KM_CLEAR -> a.km40.add(TripStore.tenths(v))
            SPEED -> TripStore.speed(v)?.let { if (it > a.maxKmh) a.maxKmh = it }
            AVG_RUN -> TripStore.avg(v)?.let { a.avg82 = it }
            AVG_CLEAR -> TripStore.avg(v)?.let { a.avg81 = it }
        }
        if (SystemClock.elapsedRealtime() - savedAt >= SAVE_MS) saveActive(c)
    }

    private fun feedSoc(c: Context, v: IntArray) {
        socNow = TripStore.socPct(v)
        val a = active ?: return
        TripStore.socPct(v)?.let { a.addSoc(it) }
        if (SystemClock.elapsedRealtime() - savedAt >= SAVE_MS) saveActive(c)
    }

    /** Stops recording and keeps the trip unless it is shorter than the car's 0.1 km resolution. */
    fun end(ctx: Context, why: String): String {
        val c = ctx.applicationContext
        val a = active ?: return tr("Trip: cannot end, none in progress", "ทริป: ไม่ได้บันทึกอยู่")
        sampler?.stop(); sampler = null
        watch?.stop(); watch = null; socWatch?.stop(); socWatch = null; active = null
        saveActive(c)
        val t = a.finish(System.currentTimeMillis(), Prefs.elecPrice(c))
        val keep = t.km >= TripStore.MIN_KM
        if (keep) setTrips(c, TripStore.add(trips(c), t))
        val parked = if (ParkedCar.shouldCapture(keep, why)) ParkedCar.capture(c) else null // this car off's own result, never an older point
        ParkedCar.unwatch(c) // every end: manual, short, stale
        if (keep && why == "car off") Tg.tripSaved(c, t, parked)
        val fs = a.flowSecs(t.endMs)
        log(c, linkedMapOf("what" to "flow_summary", "drive_s" to fs[FlowTimeline.DRIVE], "coast_s" to fs[FlowTimeline.COAST],
            "regen_s" to fs[FlowTimeline.REGEN], "stop_s" to fs[FlowTimeline.STOP], "unknown_s" to fs[FlowTimeline.UNKNOWN], "trip_s" to (t.endMs - t.id) / 1000))
        log(c, linkedMapOf("what" to "end", "why" to why, "km" to t.km, "kwh" to t.kwh, "soc0" to a.socFirst, "soc1" to a.socLast, "socKwh" to a.socKwh(), "avg82" to a.avg82, "avg81" to a.avg81, "cost" to t.cost, "max" to t.maxKmh, "min" to (t.endMs - t.id) / 60_000, "saved" to keep,
            "model_kwh" to a.energy.wh / 1000, "model_km" to a.energy.km, "model_ok" to (t.modelWh != null), "factor" to energyFactor?.value))
        return if (keep) tr("Trip: ended, ${"%.1f".format(t.km)} km", "ทริป: จบ ${"%.1f".format(t.km)} กม.") else tr("Trip: not kept (shorter than 0.1 km)", "ทริป: ไม่บันทึก (สั้นกว่า 0.1 กม.)")
    }

    /** Picks up a trip that was running when the process restarted; one older than 12 h is closed. */
    fun resume(ctx: Context) {
        val c = ctx.applicationContext
        if (active != null) return
        active = TripStore.parseActive(store(c).getString("active", null)) ?: return
        if (System.currentTimeMillis() - active!!.startMs > STALE_MS) { end(c, "stale"); return }
        log(c, linkedMapOf("what" to "resume", "km" to active!!.km()))
        listen(c)
    }

    /** Called with every "power mode change :N" (2 = READY, 1 = car off). */
    fun onPower(ctx: Context, mode: Int) {
        if (mode == 2 && Prefs.tripAuto(ctx) && active == null) start(ctx, true, "ready")
        else if (mode == 1 && active != null) end(ctx, "car off")
    }

    fun delete(ctx: Context, id: Long) { setTrips(ctx, TripStore.remove(trips(ctx), id)); log(ctx, linkedMapOf("what" to "delete", "id" to id)) }
    fun clearAll(ctx: Context) { val n = trips(ctx).size; setTrips(ctx, emptyList()); log(ctx, linkedMapOf("what" to "clear", "count" to n)); TripResume.clear(ctx, "user_clear") }

    private fun log(ctx: Context, fields: Map<String, Any?>) {
        val c = ctx.applicationContext
        ProbeLog.post(c, "trip", fields)
    }
}
