package app.ojapp

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * Steering wheel Favorite (custom) button opens the 360 camera. IVDBus sms key event (event 65537 Bundle{type, action}).
 * The MCU sends SPI key 32 for it, which vds.sms maps to VDB key 19; the energy-recycle key is VDB 38, and VDB 12 is
 * KEY_CAR_SETTING (SPI 84, sent when the car's Favorite menu is set to "car settings"). A 2026-11-24 capture saw 19/38
 * for one press, so we subscribe to 19, 38, and 12 and log every notify (`favkey` rows).
 * Opens the camera only on a LONG press: the button sends 19 AND the menu key (38/12) on every press (car log 2026-11-25),
 * so a short release of 19 also stepped regen. vds.sms runs the menu function only on a short release (action 3), so a
 * long press reaches only us (Fable + Argon, #11). 19 and 38 both send action 1 for one hold: [held] opens it once.
 */
object FavKey {
    val KEYS = intArrayOf(19, 38, 12) // all subscribed and logged
    const val LONG_PRESS = 1 // VDKeyAction: long press, while held
    const val RELEASE = 3 // VDKeyAction: release after a short press
    const val LONG_RELEASE = 4 // VDKeyAction: release after a long press
    const val DEBOUNCE_MS = 2_000L
    private const val EVENT = 65537 // VDEventSms.ID_SMS_KEY_EVENT
    private var watch: CarInfoBus.Watch? = null
    private var lastOpen = -DEBOUNCE_MS
    private var held = false // a long press already handled; repeats until the release are ignored

    /** [held]: this long press already opened the camera (the MCU may repeat action 1 while the button is held). */
    fun shouldOpen(type: Int, action: Int, lastOpenMs: Long, nowMs: Long, held: Boolean = false) =
        nowMs - lastOpenMs >= DEBOUNCE_MS &&
            type in KEYS && action == LONG_PRESS && !held

    /** The Watch on event 65537 runs only while the switch is on, so nothing listens to wheel keys when off. */
    fun setEnabled(ctx: Context, on: Boolean) {
        Prefs.setFavKeyCam(ctx, on)
        if (on) start(ctx) else { stop(); unwatchCustom(ctx); log(ctx, restore(ctx)) }
    }

    fun start(ctx: Context) {
        stop()
        if (!Prefs.favKeyCam(ctx)) return
        val c = ctx.applicationContext
        watch = CarInfoBus.Watch(c, Intent("action.desaysv.ivi.vds.sms.SERVICE").setPackage("com.desaysv.ivi.vds.sms"), EVENT,
            Bundle().apply { putIntArray("type", KEYS) }, "keys/${KEYS.toList()}",
            { b -> onKey(c, b.getInt("type", -1), b.getInt("action", -1)) }, { log(c, it) }).also { it.start() }
        holdNoPicker(c)
    }

    // While the switch is on, keep key_custom_button at 13 (no car picker on a long press; car test 2026-11-25: 6 long presses,
    // all `picker not seen`). Picking a function in the car menu writes its value back: take that as the new value to restore
    // and write 13 again.
    private var customObserver: android.database.ContentObserver? = null
    private fun holdNoPicker(c: Context) {
        if (customValue(c) != FUN_NO_PICKER) log(c, setNoPicker(c))
        if (customObserver != null) return
        customObserver = object : android.database.ContentObserver(main) {
            override fun onChange(selfChange: Boolean) {
                if (Prefs.favKeyCam(c) && customValue(c) != FUN_NO_PICKER) log(c, "car menu changed: " + setNoPicker(c))
            }
        }.also { c.contentResolver.registerContentObserver(android.provider.Settings.Global.getUriFor(CUSTOM_KEY), false, it) }
    }
    private fun unwatchCustom(ctx: Context) {
        customObserver?.let { ctx.applicationContext.contentResolver.unregisterContentObserver(it) }; customObserver = null
    }

    fun stop() { watch?.stop(); watch = null }

    private fun onKey(c: Context, type: Int, action: Int) {
        log(c, "key $type action $action")
        val now = SystemClock.elapsedRealtime()
        val open = Prefs.favKeyCam(c) && shouldOpen(type, action, lastOpen, now, held)
        if (action == LONG_PRESS) held = true else if (action == RELEASE || action == LONG_RELEASE) held = false
        if (open) {
            lastOpen = now
            closePickerThenOpen(c, 0)
        }
    }

    private const val VEHICLE_SETTING = "com.desaysv.vehiclesetting"
    private val main = Handler(Looper.getMainLooper())

    /** vds.sms opens the car's Favorite picker on every long press of key 19 (c.java ACTION_LONG_PRESS, no setting stops it),
     *  so it showed once the camera closed (owner video IMG_1477). Close it with BACK (dialog, then the settings page; 2 max, owner 2026-11-25), then open. */
    private fun closePickerThenOpen(c: Context, tries: Int) {
        main.postDelayed({
            val a11y = LauncherTapService.running
            val top = a11y?.activePkg()
            if (a11y != null && top == VEHICLE_SETTING && tries < 2) {
                log(c, "picker back ${tries + 1}: ${a11y.back()}")
                closePickerThenOpen(c, tries + 1)
            } else {
                if (tries == 0) log(c, "picker not seen (top=$top, a11y=${a11y != null})")
                CarInfoBus.avmPress(c) { log(c, "360: $it") }
            }
        }, if (tries > 0) 300L else if (customValue(c) == FUN_NO_PICKER) 0L else 700L) // 13: no picker comes, open at once
    }

    // #11 test: the sms service has a native 360 toggle when this is 9 (FUN_AVM; needs IGN on, < 30 km/h), but the car menu
    // offers no camera option. Writing it only helps while the MCU still sends key 19 (menu function unset); see research-11.
    private const val CUSTOM_KEY = "com.desaysv.vehiclesetting.key_custom_button"
    const val FUN_AVM = 9

    fun customValue(c: Context) = android.provider.Settings.Global.getInt(c.contentResolver, CUSTOM_KEY, -1)

    /** Fable 2026-11-25: vds.sms skips its long-press block (the car's Favorite picker) when the value is 13 (c.java
     *  `i2 == 1 && customerKeyValue != 13`), reads it fresh per key, and the write never reaches the MCU, so key 38 / regen stay. */
    const val FUN_NO_PICKER = 13

    fun setNoPicker(c: Context): String = try {
        val cur = customValue(c)
        if (cur != FUN_AVM && cur != FUN_NO_PICKER) Prefs.setFavOrig(c, cur)
        android.provider.Settings.Global.putInt(c.contentResolver, CUSTOM_KEY, FUN_NO_PICKER)
        log(c, "custom $cur -> $FUN_NO_PICKER")
        "Favorite: ไม่เปิดหน้าตั้งค่า ($cur → $FUN_NO_PICKER) · ลองกดค้าง"
    } catch (e: SecurityException) { "เขียนค่าไม่ได้: ${e.message}" }

    fun restore(c: Context): String = try {
        val orig = Prefs.favOrig(c)
        if (orig == Int.MIN_VALUE) "ไม่มีค่าเดิมที่บันทึกไว้ (ตอนนี้ ${customValue(c)})" else {
            val v = if (orig < 0) 0 else orig // key was absent: 0 is the car's "unset" value
            android.provider.Settings.Global.putInt(c.contentResolver, CUSTOM_KEY, v)
            log(c, "custom restore -> $v")
            "Favorite คืนค่าเดิม = $v"
        }
    } catch (e: SecurityException) { "เขียนค่าไม่ได้: ${e.message}" }

    private fun log(c: Context, m: String) =
        ProbeLog.post(c, "favkey", mapOf("msg" to m))
}
