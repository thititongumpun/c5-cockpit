package app.ojapp

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * #17: Safe HVAC control over CarInfoService module 327690 (MODULE_HVAC).
 * Rules from decompiled JaecooApp (CarCommandRunner, SteppedCarSetting, SettleMemory, MenuHostHelper.ensureAcOn):
 * read-first via CarInfoBus.get, 1.5 s settle memory per setting, serial queue, READY-only (power mode 2),
 * defrost guard (cmd 24 == 1 blocks recirc->inside and AC off), and one `event:"hvac"` log row per action.
 */
object HvacControl {
    const val MODULE = 327690
    const val CMD_AUTO = 4
    const val CMD_RECIRC = 8
    // Right-hand drive (Thailand): the car's "driver" ids 10/76 are the LEFT seat, so the right-seat driver is 13/78
    // (owner 2026-11-25: คนขับ changed the passenger side)
    const val CMD_TEMP_DRV_READ = 13
    const val CMD_FAN_READ = 12
    const val CMD_TEMP_PASS_READ = 10
    const val CMD_AC = 18
    const val CMD_DEFROST = 24
    const val CMD_TEMP_DRV_WRITE = 78
    const val CMD_FAN_WRITE = 77
    const val CMD_TEMP_PASS_WRITE = 76
    const val CMD_SYNC = 3 // #79: JaecooApp writes [2] on / [1] off; reads 0 = off (car 2026-11-27); on value not yet seen

    const val SETTLE_MS = 1_500L
    const val AUTO_AC_DELAY_MS = 150L
    const val READBACK_DELAY_MS = 300L

    data class Settle(val from: Int, val target: Int, val atMs: Long)

    /** Temp raw 0..16 corresponds to 15..31 °C. Null/out-of-range or at limit returns null (write nothing). */
    fun nextTemp(rawRead: Int?, up: Boolean): Int? {
        if (rawRead == null || rawRead !in 0..16) return null
        val next = if (up) rawRead + 1 else rawRead - 1
        return if (next in 0..16) next else null
    }

    /** Fan raw 0..10 (0 = off). Up from 0 -> 1; down at 0 or 1 -> null (never write 0). */
    fun nextFan(rawRead: Int?, up: Boolean): Int? {
        if (rawRead == null || rawRead !in 0..10) return null
        val next = if (up) rawRead + 1 else rawRead - 1
        return if (next in 1..10) next else null
    }

    /** Voice "24 องศา" / "ลมระดับ 6": write [to] in one go instead of +1 steps. Null = outside the action's range or already there. */
    fun directTarget(action: GestureActions.Action, settled: Int?, to: Int): Int? {
        val range = when (action) {
            GestureActions.Action.FAN_UP, GestureActions.Action.FAN_DOWN -> 1..10
            GestureActions.Action.TEMP_DRV_UP, GestureActions.Action.TEMP_DRV_DOWN, GestureActions.Action.TEMP_PASS_UP, GestureActions.Action.TEMP_PASS_DOWN -> 0..16
            else -> return null
        }
        return if (settled == null || settled !in range || to !in range || to == settled) null else to
    }

    /** #79: the passenger side follows a driver change only while SYNC is on (cmd 3 read OK and != 0). */
    fun passengerFollow(sync: Int?, target: Int): Int? =
        if (sync != null && sync != 0 && target in 0..16) target else null

    /** Recirc read 0 = inside -> write [2] (outside); read 1 or 2 = outside -> write [1] (inside). */
    fun recircTarget(rawRead: Int?): Int? = when (rawRead) {
        0 -> 2
        1, 2 -> 1
        else -> null
    }

    /** AC read 18: 1 -> write [2] (off), else -> [1] (on); null -> nothing. */
    fun acTarget(rawRead: Int?): Int? = when (rawRead) {
        null -> null
        1 -> 2
        else -> 1
    }

    /** Auto read 4: 1 -> write [2] (off), else -> [1] (on); null -> nothing. */
    fun autoTarget(rawRead: Int?): Int? = when (rawRead) {
        null -> null
        1 -> 2
        else -> 1
    }

    /** For 1.5 s after a write, a read lying between [from, target] counts as target (cache lag). */
    fun settle(rawRead: Int?, mem: Settle?, nowMs: Long, windowMs: Long = SETTLE_MS): Int? {
        if (rawRead == null || mem == null) return rawRead
        if (nowMs < mem.atMs || nowMs - mem.atMs >= windowMs) return rawRead
        val lo = minOf(mem.from, mem.target)
        val hi = maxOf(mem.from, mem.target)
        return if (rawRead in lo..hi) mem.target else rawRead
    }

    /** CarInfoBus.get reports a good read as "get <id>/<cmd> = ..."; anything else is an error text. */
    fun readOk(msg: String) = msg.startsWith("get ")

    /** Settle entry after a write: inside the window keep the original from/atMs and only move the target (JaecooApp SettleMemory.wrote). */
    fun nextSettle(old: Settle?, settledBefore: Int, target: Int, nowMs: Long, windowMs: Long = SETTLE_MS): Settle =
        if (old != null && nowMs >= old.atMs && nowMs - old.atMs < windowMs) old.copy(target = target)
        else Settle(settledBefore, target, nowMs)

    /** Defrost cmd 24 == 1 blocks switching recirc to inside ([1]) and turning AC off ([2]). */
    fun isDefrostBlocking(action: GestureActions.Action, target: Int, defrostRead: Int?): Boolean {
        if (defrostRead != 1) return false
        return (action == GestureActions.Action.RECIRC_TOGGLE && target == 1) ||
            (action == GestureActions.Action.AC_TOGGLE && target == 2)
    }

    /** What the gesture HUD shows after an action: a text and, for fan / temperature, the level on a bar (JaecooApp GestureHud). */
    data class Hud(val text: String, val level: Int? = null, val max: Int? = null)

    /** [value] = the raw level now in force: the written target, or at a limit the value read. Fan 1..10, temp raw 0..16 = 15..31 °C. */
    fun hud(action: GestureActions.Action, value: Int, atLimit: Boolean): Hud {
        val up = action in setOf(GestureActions.Action.FAN_UP, GestureActions.Action.TEMP_DRV_UP, GestureActions.Action.TEMP_PASS_UP)
        val limit = if (!atLimit) "" else if (up) tr(" · max", " · สูงสุด") else tr(" · min", " · ต่ำสุด")
        return when (action) {
            GestureActions.Action.FAN_UP, GestureActions.Action.FAN_DOWN ->
                if (value !in 0..10) Hud(tr("Fan: value $value", "พัดลม: ค่า $value")) else Hud(if (value == 0) tr("Fan off", "พัดลม ปิด") else tr("Fan $value / 10$limit", "พัดลม $value / 10$limit"), value, 10)
            GestureActions.Action.TEMP_DRV_UP, GestureActions.Action.TEMP_DRV_DOWN, GestureActions.Action.TEMP_PASS_UP, GestureActions.Action.TEMP_PASS_DOWN -> {
                val who = if (action == GestureActions.Action.TEMP_DRV_UP || action == GestureActions.Action.TEMP_DRV_DOWN) tr("Driver", "คนขับ") else tr("Passenger", "ผู้โดยสาร")
                if (value !in 0..16) Hud(tr("$who: value $value", "$who: ค่า $value")) else Hud("$who ${value + 15}°C$limit", value, 16)
            }
            else -> Hud(formatDone(action, value))
        }
    }

    /** HUD text for an action that changed nothing (the `onDone` status texts). */
    fun hudStatus(msg: String): String = when {
        "busy" in msg -> tr("Climate: please wait", "แอร์: รอสักครู่")
        "not READY" in msg -> tr("Climate: car is not READY", "แอร์: รถยังไม่ READY")
        "defrost" in msg -> tr("Climate: defroster is on, no change", "แอร์: ไล่ฝ้าเปิดอยู่ ไม่เปลี่ยน")
        else -> tr("Climate: failed", "แอร์: ไม่สำเร็จ")
    }

    private data class Spec(
        val readCmd: Int,
        val writeCmd: Int,
        val compute: (Int?) -> Int?,
        val settleTarget: (Int) -> Int = { it },
    )

    private fun specFor(action: GestureActions.Action): Spec? = when (action) {
        GestureActions.Action.TEMP_DRV_UP -> Spec(CMD_TEMP_DRV_READ, CMD_TEMP_DRV_WRITE, { nextTemp(it, true) })
        GestureActions.Action.TEMP_DRV_DOWN -> Spec(CMD_TEMP_DRV_READ, CMD_TEMP_DRV_WRITE, { nextTemp(it, false) })
        GestureActions.Action.TEMP_PASS_UP -> Spec(CMD_TEMP_PASS_READ, CMD_TEMP_PASS_WRITE, { nextTemp(it, true) })
        GestureActions.Action.TEMP_PASS_DOWN -> Spec(CMD_TEMP_PASS_READ, CMD_TEMP_PASS_WRITE, { nextTemp(it, false) })
        GestureActions.Action.FAN_UP -> Spec(CMD_FAN_READ, CMD_FAN_WRITE, { nextFan(it, true) })
        GestureActions.Action.FAN_DOWN -> Spec(CMD_FAN_READ, CMD_FAN_WRITE, { nextFan(it, false) })
        GestureActions.Action.RECIRC_TOGGLE -> Spec(CMD_RECIRC, CMD_RECIRC, ::recircTarget) { if (it == 1) 0 else 2 }
        GestureActions.Action.AC_TOGGLE -> Spec(CMD_AC, CMD_AC, ::acTarget)
        GestureActions.Action.AUTO_TOGGLE -> Spec(CMD_AUTO, CMD_AUTO, ::autoTarget)
        GestureActions.Action.NONE, GestureActions.Action.CAMERA_360, GestureActions.Action.DOCK_TOGGLE,
        GestureActions.Action.HOME, GestureActions.Action.BACK, GestureActions.Action.OPEN_MAPS, GestureActions.Action.NAV_HOME,
        GestureActions.Action.VOICE, GestureActions.Action.GAUGE_MAP_TOGGLE, GestureActions.Action.EV_TOGGLE, GestureActions.Action.DMS_OFF,
        GestureActions.Action.MEDIA_PLAY_PAUSE, GestureActions.Action.MEDIA_NEXT -> null // #72: not HVAC, GestureCam.runAction handles them
    }

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val settleMap = HashMap<Int, Settle>()
    private var busy = false

    private var hudSink: ((Hud) -> Unit)? = null // the running action's HUD (one action at a time: `busy`)

    /** [onHud] gets exactly one Hud per call: the resulting level / state, or why nothing changed.
     *  [want] (toggles only, voice "เปิดแอร์"): the value that should be in force; when the car is already there nothing is written.
     *  [to] (fan / temp only, voice): the raw level to write directly (see [directTarget]). */
    fun run(ctx: Context, action: GestureActions.Action, want: Int? = null, to: Int? = null, onHud: ((Hud) -> Unit)? = null, onDone: ((String) -> Unit)? = null) {
        val spec = specFor(action) ?: return
        val app = ctx.applicationContext
        var shown = false
        val sink: ((Hud) -> Unit)? = onHud?.let { f -> { h -> shown = true; f(h) } }
        val done: (String) -> Unit = { msg -> onDone?.invoke(msg); if (!shown) onHud?.invoke(Hud(hudStatus(msg))) }
        main.post {
            enqueue(app, action, done) { hudSink = sink; execute(app, action, spec, want, to, done) }
        }
    }

    // A gesture arriving while an action is still running is dropped (a queued one would run seconds late and fight the driver).
    private fun enqueue(c: Context, action: GestureActions.Action, onDone: ((String) -> Unit)?, task: () -> Unit) {
        if (busy) {
            log(c, action, null, null, null, null, null, "skipped: busy")
            onDone?.invoke("แอร์: skipped: busy")
            return
        }
        busy = true
        task()
    }

    private fun finishQueue() { busy = false; hudSink = null }

    private fun execute(c: Context, action: GestureActions.Action, spec: Spec, want: Int?, to: Int?, onDone: ((String) -> Unit)?) {
        if (Telemetry.power != 2) {
            log(c, action, null, null, null, null, null, "skipped: not READY")
            onDone?.invoke("แอร์: skipped: not READY")
            finishQueue()
            return
        }
        CarInfoBus.get(c, MODULE, spec.readCmd) { rawArr, readMsg ->
            if (!readOk(readMsg)) {
                log(c, action, null, null, null, null, null, "error: $readMsg")
                onDone?.invoke("แอร์: $readMsg")
                finishQueue()
                return@get
            }
            val rawBefore = rawArr?.firstOrNull()
            val settled = settle(rawBefore, settleMap[spec.readCmd], SystemClock.elapsedRealtime())
            val target = if (to != null) directTarget(action, settled, to) else spec.compute(settled)
            if (target == null && to != null && settled == to) {
                log(c, action, rawBefore, settled, null, null, null, "skipped: already")
                hudSink?.invoke(hud(action, settled, false))
                onDone?.invoke(formatDone(action, settled))
                finishQueue()
                return@get
            }
            if (target == null) {
                val status = if (settled == null) "skipped: null read" else "skipped: limit"
                log(c, action, rawBefore, settled, null, null, null, status)
                if (settled != null) hudSink?.invoke(hud(action, settled, true))
                onDone?.invoke("แอร์: $status")
                finishQueue()
                return@get
            }
            if (want != null && target != want) { // the toggle would leave the wanted state: it is already in force
                log(c, action, rawBefore, settled, null, null, null, "skipped: already")
                hudSink?.invoke(hud(action, want, false))
                onDone?.invoke(formatDone(action, want))
                finishQueue()
                return@get
            }
            val needsDefrostCheck = (action == GestureActions.Action.RECIRC_TOGGLE && target == 1) ||
                (action == GestureActions.Action.AC_TOGGLE && target == 2)
            val afterDefrost: () -> Unit = {
                if (action == GestureActions.Action.AUTO_TOGGLE && target == 1) {
                    ensureAcThenWriteAuto(c, action, spec, rawBefore, settled!!, target, onDone)
                } else {
                    writeTarget(c, action, spec, rawBefore, settled!!, target, null, onDone)
                }
            }
            if (!needsDefrostCheck) {
                afterDefrost()
            } else {
                CarInfoBus.get(c, MODULE, CMD_DEFROST) { defArr, defMsg ->
                    // fail closed: an unreadable defrost state blocks the action
                    val def = defArr?.firstOrNull()
                    if (!readOk(defMsg) || def == null || isDefrostBlocking(action, target, def)) {
                        val st = if (!readOk(defMsg) || def == null) "skipped: defrost unknown ($defMsg)" else "skipped: defrost"
                        log(c, action, rawBefore, settled, null, null, null, st)
                        onDone?.invoke("แอร์: $st")
                        finishQueue()
                    } else {
                        afterDefrost()
                    }
                }
            }
        }
    }

    private fun ensureAcThenWriteAuto(
        c: Context, action: GestureActions.Action, spec: Spec,
        rawBefore: Int?, settledBefore: Int, target: Int, onDone: ((String) -> Unit)?,
    ) {
        CarInfoBus.get(c, MODULE, CMD_AC) { acArr, acMsg ->
            if (!readOk(acMsg)) {
                log(c, action, rawBefore, settledBefore, null, null, null, "error: $acMsg")
                onDone?.invoke("แอร์: $acMsg")
                finishQueue()
                return@get
            }
            val acRaw = acArr?.firstOrNull()
            val acSettled = settle(acRaw, settleMap[CMD_AC], SystemClock.elapsedRealtime())
            if (acSettled == null) {
                log(c, action, rawBefore, settledBefore, null, null, null, "skipped: null read (A/C)")
                onDone?.invoke("แอร์: skipped: null read")
                finishQueue()
            } else if (acSettled == 1) {
                writeTarget(c, action, spec, rawBefore, settledBefore, target, null, onDone)
            } else {
                CarInfoBus.set(c, MODULE, CMD_AC, intArrayOf(1)) { acWriteMsg ->
                    if (!acWriteMsg.startsWith("sent ")) {
                        log(c, action, rawBefore, settledBefore, null, null, null, "error: $acWriteMsg")
                        onDone?.invoke("แอร์: $acWriteMsg")
                        finishQueue()
                        return@set
                    }
                    settleMap[CMD_AC] = nextSettle(settleMap[CMD_AC], acSettled, 1, SystemClock.elapsedRealtime())
                    main.postDelayed({
                        writeTarget(c, action, spec, rawBefore, settledBefore, target, 1, onDone)
                    }, AUTO_AC_DELAY_MS)
                }
            }
        }
    }

    private class PassFollow(val sync: Int?, val passBefore: Int?, val follow: Int?)

    private fun writeTarget(
        c: Context, action: GestureActions.Action, spec: Spec,
        rawBefore: Int?, settledBefore: Int, target: Int, acWritten: Int?, onDone: ((String) -> Unit)?,
    ) {
        if (action != GestureActions.Action.TEMP_DRV_UP && action != GestureActions.Action.TEMP_DRV_DOWN) {
            writeDriver(c, action, spec, rawBefore, settledBefore, target, acWritten, null, onDone)
            return
        }
        // #79: read the passenger side and SYNC before the driver write; a failed read = null (= no follow)
        CarInfoBus.get(c, MODULE, CMD_TEMP_PASS_READ) { pArr, pMsg ->
            val passRaw = if (readOk(pMsg)) pArr?.firstOrNull() else null
            CarInfoBus.get(c, MODULE, CMD_SYNC) { sArr, sMsg ->
                val sync = if (readOk(sMsg)) sArr?.firstOrNull() else null
                val passBefore = settle(passRaw, settleMap[CMD_TEMP_PASS_READ], SystemClock.elapsedRealtime())
                val pf = PassFollow(sync, passBefore, passengerFollow(sync, target))
                writeDriver(c, action, spec, rawBefore, settledBefore, target, acWritten, pf, onDone)
            }
        }
    }

    private fun writeDriver(
        c: Context, action: GestureActions.Action, spec: Spec,
        rawBefore: Int?, settledBefore: Int, target: Int, acWritten: Int?, pf: PassFollow?, onDone: ((String) -> Unit)?,
    ) {
        CarInfoBus.set(c, MODULE, spec.writeCmd, intArrayOf(target)) { writeMsg ->
            if (!writeMsg.startsWith("sent ")) {
                log(c, action, rawBefore, settledBefore, null, null, acWritten, "error: $writeMsg", pf)
                onDone?.invoke("แอร์: $writeMsg")
                finishQueue()
                return@set
            }
            settleMap[spec.readCmd] = nextSettle(settleMap[spec.readCmd], settledBefore, spec.settleTarget(target), SystemClock.elapsedRealtime())
            hudSink?.invoke(hud(action, target, false))
            onDone?.invoke(formatDone(action, target))
            val readback: (Int?) -> Unit = { passWritten ->
                main.postDelayed({
                    CarInfoBus.get(c, MODULE, spec.readCmd) { rbArr, rbMsg ->
                        val rb = if (readOk(rbMsg)) rbArr?.firstOrNull() else null
                        val st = if (readOk(rbMsg)) "ok" else "ok (readback: $rbMsg)"
                        log(c, action, rawBefore, settledBefore, target, rb, acWritten, st, pf, passWritten)
                        finishQueue()
                    }
                }, READBACK_DELAY_MS)
            }
            val follow = pf?.follow
            if (follow == null || pf.passBefore == null) {
                readback(null)
            } else {
                CarInfoBus.set(c, MODULE, CMD_TEMP_PASS_WRITE, intArrayOf(follow)) { passMsg ->
                    val ok = passMsg.startsWith("sent ")
                    if (ok) settleMap[CMD_TEMP_PASS_READ] = nextSettle(settleMap[CMD_TEMP_PASS_READ], pf.passBefore, follow, SystemClock.elapsedRealtime())
                    readback(if (ok) follow else null)
                }
            }
        }
    }

    private fun formatDone(action: GestureActions.Action, target: Int): String = when (action) {
        GestureActions.Action.TEMP_DRV_UP, GestureActions.Action.TEMP_DRV_DOWN,
        GestureActions.Action.TEMP_PASS_UP, GestureActions.Action.TEMP_PASS_DOWN -> "${action.label} → ${target + 15}°C"
        GestureActions.Action.FAN_UP, GestureActions.Action.FAN_DOWN -> "${action.label} → $target"
        GestureActions.Action.RECIRC_TOGGLE -> if (target == 1) tr("Climate: inside air", "แอร์: อากาศภายใน") else tr("Climate: outside air", "แอร์: อากาศภายนอก")
        GestureActions.Action.AC_TOGGLE -> if (target == 1) tr("Climate: A/C on", "แอร์: A/C เปิด") else tr("Climate: A/C off", "แอร์: A/C ปิด")
        GestureActions.Action.AUTO_TOGGLE -> if (target == 1) tr("Climate: Auto on", "แอร์: Auto เปิด") else tr("Climate: Auto off", "แอร์: Auto ปิด")
        else -> action.label
    }

    private fun log(
        c: Context, action: GestureActions.Action,
        before: Int?, settled: Int?, written: Int?, readBack: Int?, acWritten: Int?, status: String,
        pf: PassFollow? = null, passWritten: Int? = null,
    ) {
        val f = linkedMapOf<String, Any?>(
            "action" to action.name,
            "before" to before,
            "written" to written,
            "readBack" to readBack,
            "status" to status,
        )
        if (settled != null && settled != before) f["settled"] = settled
        if (acWritten != null) f["acWritten"] = acWritten
        if (pf != null) { f["sync"] = pf.sync; f["passBefore"] = pf.passBefore; f["passWritten"] = passWritten } // #79: driver-temp rows only
        ProbeLog.post(c, "hvac", f)
    }
}
