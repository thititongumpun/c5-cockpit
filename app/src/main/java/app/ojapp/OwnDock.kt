package app.ojapp

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import app.ojapp.GestureActions.Action as A

/**
 * Plan 103: C5 App's own bottom dock (TYPE_APPLICATION_OVERLAY, DOCK_PX tall, themed like Home) that replaces the car's dock
 * (hidden with [Dock]) and an A/C sheet that slides up from it. Buttons open what the car dock opened (SystemUI
 * NavigationBarPresenter, decompiled); the A/C group writes only through [HvacControl.run] (no CarInfoBus.set here).
 * Safety: the car dock is hidden only after our window is attached, and comes back whenever our window goes away
 * ([Dock.Event.OWN_DOCK_GONE]). Main thread only. Logs `event:"dock"` rows `what:"own"` / `"tap"`.
 */
object OwnDock {
    enum class Item(val glyph: String, private val text: () -> String) {
        HOME("⌂", { tr("Home", "หน้าหลัก") }), APPS("▦", { tr("Apps", "แอป") }), CAR("⚙", { tr("Car settings", "ตั้งค่ารถ") }), CARPLAY("◎", { "CarPlay" }),
        NAVI("➤", { tr("Navigate", "นำทาง") }), QUICK("☰", { tr("Quick settings", "ตั้งค่าด่วน") }), MUSIC("♫", { tr("Music", "เพลง") }), PHONE("✆", { tr("Phone", "โทรศัพท์") });

        val label get() = text()
    }

    private const val LAUNCHER = "com.desaysv.launcher"
    private const val VEHICLE = "com.desaysv.vehiclesetting"
    private const val SETTINGS = "com.desaysv.setting"
    private const val BT_PHONE = "com.desaysv.bluetooth.phone"
    private val CARPLAY = listOf("com.desaysv.vehicle.carplayapp", "com.desaysv.svlinkset") // car dock: connected CarPlay is a binder call (not copied), else the device list
    private const val SHEET_H = 430
    private const val IDLE_MS = 15_000L
    private const val READ_EVERY_MS = 15_000L

    /** The package an [item] opens, null when it is not installed (button disabled). HOME always works. Pure. */
    fun target(item: Item, installed: Set<String>, music: String? = null, mapsAuto: Boolean = false): String? = when (item) {
        Item.HOME -> "home"
        Item.APPS -> LAUNCHER
        Item.CAR -> VEHICLE
        Item.CARPLAY -> CARPLAY.firstOrNull { it in installed }
        Item.NAVI -> LauncherTap.mapsOrder(mapsAuto).firstOrNull { it in installed }
        Item.QUICK -> SETTINGS
        Item.MUSIC -> music
        Item.PHONE -> BT_PHONE
    }.takeIf { it == "home" || it != null && it in installed }

    /** Raw 0..16 = 15°..31°; `—` when unknown or out of range. Pure. */
    fun tempText(raw: Int?): String = raw?.takeIf { it in 0..16 }?.plus(15)?.let { "$it°" } ?: "—"

    private val main = Handler(Looper.getMainLooper())
    private var wm: WindowManager? = null
    private var dock: View? = null
    private var sheet: View? = null
    private var ctx: Context? = null
    private var theme = HomeTheme.NIGHT

    // last values read from the car (raw), null = not read yet
    private var drv: Int? = null; private var pas: Int? = null; private var fan: Int? = null
    private var ac: Int? = null; private var auto: Int? = null; private var recirc: Int? = null
    private var lastRead = 0L; private var wasReady = false
    private val refreshers = mutableListOf<() -> Unit>() // dock views redraw from the values above
    private val sheetRef = mutableListOf<() -> Unit>() // same for the sheet
    private var dockHud: TextView? = null
    private var sheetHud: TextView? = null
    private val hideHud = Runnable { dockHud?.text = ""; sheetHud?.text = "" }
    private val idleClose = Runnable { closeSheet() }
    private val tick = object : Runnable {
        override fun run() {
            val c = ctx ?: return
            if (dock == null) return
            val ready = Telemetry.power == 2
            if (ready && (!wasReady || SystemClock.elapsedRealtime() - lastRead >= READ_EVERY_MS)) readAll(c)
            wasReady = ready
            refresh()
            main.postDelayed(this, 3000)
        }
    }

    fun isAttached() = dock != null

    /** Makes the dock match Prefs.ownDock and the overlay permission; true when it is on screen (or off on purpose). */
    fun sync(c: Context): Boolean {
        val app = c.applicationContext
        if (Prefs.ownDock(app) && Settings.canDrawOverlays(app)) {
            if (dock == null) attach(app)
            if (dock == null) { log("attach failed", "sync"); Dock.on(app, Dock.Event.OWN_DOCK_GONE, "own dock attach failed", say = false) }
            else Dock.on(app, Dock.Event.USER_ON, "own-dock", say = false) // after ours is visible
            return dock != null
        }
        detach("off")
        return !Prefs.ownDock(app)
    }

    private fun px(c: Context, v: Int) = (v * c.resources.displayMetrics.density).toInt()

    private fun lp(h: Int, y: Int, outside: Boolean) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            if (outside) (WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH) else 0,
        PixelFormat.TRANSLUCENT
    ).apply { gravity = Gravity.BOTTOM or Gravity.START; this.y = y }

    /** The dock view in the current [theme]; its detach listener brings the car dock back when the system removes our window. */
    private fun makeDock(c: Context): View = buildDock(c).also { v ->
        v.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(x: View) {}
            // the system removed our window (overlay permission revoked, …): the car dock must come back
            override fun onViewDetachedFromWindow(x: View) {
                if (dock === x) { dock = null; closeSheet(); main.removeCallbacks(tick); unwatchTheme(c); log("lost", "system"); Dock.on(c, Dock.Event.OWN_DOCK_GONE, "own dock lost", say = false) }
            }
        })
    }

    // plan 104: the dock follows the car's night mode; a config change re-reads the theme and swaps the window's view
    private val cfgRx = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { restyle() } }
    private var cfgOn = false
    private fun watchTheme(c: Context) { if (!cfgOn) { c.registerReceiver(cfgRx, IntentFilter(Intent.ACTION_CONFIGURATION_CHANGED)); cfgOn = true } }
    private fun unwatchTheme(c: Context) { if (cfgOn) { try { c.unregisterReceiver(cfgRx) } catch (_: Throwable) {}; cfgOn = false } }

    internal fun restyle() {
        val c = ctx ?: return; val old = dock ?: return
        val th = HomeTheme.current(c)
        if (th.id == theme.id) return
        theme = th; closeSheet(); refreshers.clear()
        val v = makeDock(c)
        try { wm?.addView(v, lp(Freeform.DOCK_PX, 0, false)) } catch (t: Throwable) { log("restyle failed: $t", "theme"); return }
        dock = v // before the old view goes: its detach listener must not read as "lost"
        try { wm?.removeView(old) } catch (_: Throwable) {}
        refresh(); log("theme ${th.id}", "theme")
    }

    fun isUp() = dock != null

    private fun attach(c: Context) {
        ctx = c
        theme = HomeTheme.current(c)
        val m = c.getSystemService(WindowManager::class.java)
        refreshers.clear()
        val v = makeDock(c)
        try { m.addView(v, lp(Freeform.DOCK_PX, 0, false)) } catch (t: Throwable) { log("attach failed: $t", "attach"); refreshers.clear(); return }
        wm = m; dock = v; wasReady = false; lastRead = 0L
        watchTheme(c)
        main.removeCallbacks(tick); main.post(tick)
        log("show", "attach")
        LauncherTapService.running?.applyBounds()
    }

    fun detach(why: String = "detach") {
        val c = ctx
        closeSheet()
        main.removeCallbacks(tick); main.removeCallbacks(hideHud)
        val v = dock; dock = null // cleared first: our own removal is not a "lost" dock
        c?.let { unwatchTheme(it) }
        if (v == null) return
        try { wm?.removeView(v) } catch (_: Throwable) {}
        refreshers.clear(); dockHud = null
        LauncherTapService.running?.applyBounds()
        log("hide", why)
        if (c != null) Dock.on(c, Dock.Event.OWN_DOCK_GONE, "own dock $why", say = false)
    }

    // ---- dock ----

    private fun installed(c: Context, pkgs: Collection<String>) = pkgs.filter {
        try { c.packageManager.getPackageInfo(it, 0); true } catch (_: Throwable) { false }
    }.toSet()

    /** Dock item: glyph 28 + label 15 text2, no box; the button colour shows only while pressed. */
    private fun itemButton(c: Context, glyph: String, label: String, w: Int, on: () -> Unit) = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), Ui.box(theme.button, 14)); addState(intArrayOf(), ColorDrawable(Color.TRANSPARENT))
        }
        // a TextView in a vertical LinearLayout is full width by default: centre the text or the glyph sits on the box's left edge (car IMG_1589)
        addView(Ui.text(c, glyph, 28f, theme.text, true).apply { gravity = Gravity.CENTER })
        addView(Ui.text(c, label, 15f, theme.text2).apply { gravity = Gravity.CENTER })
        layoutParams = LinearLayout.LayoutParams(w, 86).apply { marginStart = 4; marginEnd = 4 }
        setOnClickListener { on() }
    }

    /** `−` / `+` / sheet step: button-colour box, centred glyph. */
    private fun stepButton(c: Context, glyph: String, w: Int, h: Int, sp: Float, on: () -> Unit) = Ui.text(c, glyph, sp, theme.text, true).apply {
        gravity = Gravity.CENTER; background = Ui.box(theme.button, 14)
        layoutParams = LinearLayout.LayoutParams(w, h).apply { marginStart = 4; marginEnd = 4 }
        setOnClickListener { on() }
    }

    /** Also the only players [MapsMusic] shows and controls. */
    internal val MUSIC = listOf("com.spotify.music", "app.morphe.android.apps.youtube.music", "com.google.android.apps.youtube.music")

    private fun buildDock(c: Context): View {
        val music = MUSIC.firstOrNull { c.packageManager.getLaunchIntentForPackage(it) != null }
        val have = installed(c, listOf(LAUNCHER, VEHICLE, SETTINGS, BT_PHONE) + CARPLAY + LauncherTap.MAPS_ALL + listOfNotNull(music))
        val root = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(theme.dock); setPadding(24, 0, 24, 0)
        }
        fun items(l: List<Item>) = l.forEach { item ->
            val pkg = target(item, have, music, Prefs.mapsAuto(c))
            if (pkg == null) log("target missing ${item.name}", "attach")
            root.addView(itemButton(c, item.glyph, item.label, 92) { tap(c, item, pkg) }.apply { if (pkg == null) alpha = 0.45f })
        }
        val all = Item.values().toList()
        items(all.take(4))
        dockHud = Ui.text(c, "", 20f, theme.accent, true).apply { gravity = Gravity.CENTER; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        root.addView(dockHud, LinearLayout.LayoutParams(0, -2, 2f)) // twice the right spacer: refusal messages stay whole
        root.addView(tempGroup(c, tr("Passenger", "ผู้โดยสาร"), A.TEMP_PASS_DOWN, A.TEMP_PASS_UP) { pas }, LinearLayout.LayoutParams(-2, -2))
        // fan / A/C: climate-blue fill while A/C is on, opens the sheet
        val fanVal = Ui.text(c, "—", 30f, theme.text, true).apply { gravity = Gravity.CENTER }
        val fanLab = Ui.text(c, tr("Fan · A/C", "พัดลม · A/C"), 14f, theme.text2).apply { gravity = Gravity.CENTER }
        val fanBtn = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; addView(fanVal); addView(fanLab)
            layoutParams = LinearLayout.LayoutParams(150, 72).apply { marginStart = 16; marginEnd = 16 }
            setOnClickListener { toggleSheet(c) }
        }
        refreshers += {
            val on = ac == 1
            fanBtn.background = Ui.box(if (on) theme.climate else theme.button, 14)
            fanVal.setTextColor(if (on) Color.WHITE else theme.text); fanLab.setTextColor(if (on) Color.WHITE else theme.text2)
            fanVal.text = fan?.takeIf { it > 0 }?.toString() ?: "—"; fanBtn.alpha = if (Telemetry.power == 2) 1f else 0.45f
        }
        root.addView(fanBtn)
        root.addView(tempGroup(c, tr("Driver", "คนขับ"), A.TEMP_DRV_DOWN, A.TEMP_DRV_UP) { drv }, LinearLayout.LayoutParams(-2, -2))
        root.addView(View(c), LinearLayout.LayoutParams(0, 1, 1f))
        items(all.drop(4))
        return root
    }

    /** `− 23° +` with the seat word under the value: the − / + run [HvacControl]; the value is redrawn from [value]. */
    private fun tempGroup(c: Context, label: String, down: A, up: A, value: () -> Int?): View {
        val v = Ui.text(c, "—", 44f, theme.text, true).apply { gravity = Gravity.CENTER }
        val lab = Ui.text(c, label, 15f, theme.text2).apply { gravity = Gravity.CENTER }
        val mid = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; addView(v); addView(lab) }
        val g = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(stepButton(c, "−", 72, 72, 32f) { hvac(c, down) })
            addView(mid, LinearLayout.LayoutParams(118, -2))
            addView(stepButton(c, "+", 72, 72, 32f) { hvac(c, up) })
        }
        refreshers += { v.text = tempText(value()); g.alpha = if (Telemetry.power == 2) 1f else 0.45f }
        return g
    }

    private fun tap(c: Context, item: Item, pkg: String?) {
        if (pkg == null) { log("tap ${item.name} missing", "tap"); return }
        val r = try {
            when (item) {
                Item.HOME -> { Bubble.goHome(c); "ok" }
                Item.APPS -> start(c, Intent().setComponent(ComponentName(LAUNCHER, "com.desaysv.appmenu.activity.AppMenuActivity")).putExtra("fragment_type", -1))
                Item.CAR -> start(c, Intent("com.desaysv.vehiclesetting.ACTION_BASIC_SETTING").setPackage(VEHICLE))
                Item.PHONE -> start(c, Intent().setComponent(ComponentName(BT_PHONE, "com.desaysv.bluetooth.phone.activity.HorizontalActivity")).putExtra("TAB_LAYOUT_STATE", 3))
                Item.NAVI, Item.MUSIC -> Freeform.full(c, pkg)
                Item.CARPLAY, Item.QUICK -> start(c, c.packageManager.getLaunchIntentForPackage(pkg) ?: return log("tap ${item.name} no launch intent", "tap"))
            }
        } catch (t: Throwable) { "failed: $t" }
        ProbeLog.post(c, "dock", linkedMapOf("what" to "tap", "item" to item.name, "pkg" to pkg, "result" to r))
    }

    private fun start(c: Context, i: Intent): String { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return "ok" }

    // ---- A/C ----

    /** One A/C action through [HvacControl]; the result text shows in the dock and the sheet, the value comes from the HUD level. */
    private fun hvac(c: Context, a: A) {
        val before = CarPanelGuard.captureBefore(c)
        HvacControl.run(c, a, onDone = { CarPanelGuard.afterWrite(c, a.name, before) }, onHud = { h ->
            when (a) {
                A.FAN_UP, A.FAN_DOWN -> h.level?.let { fan = it }
                A.TEMP_DRV_UP, A.TEMP_DRV_DOWN -> h.level?.let { drv = it }
                A.TEMP_PASS_UP, A.TEMP_PASS_DOWN -> h.level?.let { pas = it }
                else -> {}
            }
            showHud(h.text); refresh()
            main.postDelayed({ if (dock != null) readAll(c) }, HvacControl.SETTLE_MS + 100) // a toggle / SYNC may have changed more than the HUD says
        })
        if (sheet != null) { main.removeCallbacks(idleClose); main.postDelayed(idleClose, IDLE_MS) }
    }

    private fun showHud(t: String) {
        dockHud?.text = t; sheetHud?.text = t
        main.removeCallbacks(hideHud); main.postDelayed(hideHud, 3000)
    }

    /** Read-only CarInfo cache reads (the same ones the Home A/C card does). */
    private fun readAll(c: Context) {
        lastRead = SystemClock.elapsedRealtime()
        fun rd(cmd: Int, set: (Int?) -> Unit) = CarInfoBus.get(c, HvacControl.MODULE, cmd) { v, msg -> if (HvacControl.readOk(msg)) { set(v?.firstOrNull()); refresh() } }
        rd(HvacControl.CMD_TEMP_DRV_READ) { drv = it }
        rd(HvacControl.CMD_TEMP_PASS_READ) { pas = it }
        rd(HvacControl.CMD_FAN_READ) { fan = it }
        rd(HvacControl.CMD_AC) { ac = it }
        rd(HvacControl.CMD_AUTO) { auto = it }
        rd(HvacControl.CMD_RECIRC) { recirc = it }
    }

    private fun refresh() { (refreshers + sheetRef).forEach { try { it() } catch (_: Throwable) {} } }

    // ---- sheet ----

    /** Public: plan 102's A/C card on Home opens the same sheet. Needs the dock's overlay permission; no-op without it. */
    fun openSheet(c: Context) {
        val app = c.applicationContext
        if (sheet != null) return
        if (!Settings.canDrawOverlays(app)) return
        val m = app.getSystemService(WindowManager::class.java)
        ctx = app; theme = HomeTheme.current(app); wm = m
        val v = buildSheet(app)
        v.setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) closeSheet() else resetIdle(); false }
        try { m.addView(v, lp(SHEET_H, Freeform.DOCK_PX, true)) } catch (t: Throwable) { log("sheet failed: $t", "sheet"); return }
        sheet = v
        v.translationY = SHEET_H.toFloat(); v.animate().translationY(0f).setDuration(180).start()
        resetIdle(); readAll(app); refresh()
        log("sheet open", "sheet")
    }

    private fun resetIdle() { main.removeCallbacks(idleClose); main.postDelayed(idleClose, IDLE_MS) }

    fun toggleSheet(c: Context) { if (sheet != null) closeSheet() else openSheet(c) }

    fun closeSheet() {
        main.removeCallbacks(idleClose)
        val v = sheet ?: return
        sheet = null; sheetHud = null; sheetRef.clear()
        try { wm?.removeView(v) } catch (_: Throwable) {}
        log("sheet close", "sheet")
    }

    private fun buildSheet(c: Context): View {
        fun bigStep(glyph: String, on: () -> Unit) = stepButton(c, glyph, 110, 100, 40f, on).apply { layoutParams = LinearLayout.LayoutParams(110, 100).apply { marginStart = 6; marginEnd = 6 } }
        fun temp(label: String, down: A, up: A, value: () -> Int?): View {
            val v = Ui.text(c, "—", 56f, theme.text, true).apply { gravity = Gravity.CENTER }
            val col = LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                addView(Ui.text(c, label, 18f, theme.text2).apply { gravity = Gravity.CENTER })
                addView(LinearLayout(c).apply {
                    gravity = Gravity.CENTER
                    addView(bigStep("−") { hvac(c, down) }); addView(v, LinearLayout.LayoutParams(150, -2)); addView(bigStep("+") { hvac(c, up) })
                })
            }
            sheetRef += { v.text = tempText(value()) }
            return col
        }
        sheetRef.clear()
        val fanVal = Ui.text(c, "—", 56f, theme.text, true).apply { gravity = Gravity.CENTER }
        val bar = LinearLayout(c).apply { gravity = Gravity.CENTER }
        val segs = (1..10).map { View(c).also { s -> bar.addView(s, LinearLayout.LayoutParams(18, 14).apply { marginStart = 2; marginEnd = 2 }) } }
        val fanCol = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            addView(Ui.text(c, tr("Fan", "พัดลม"), 18f, theme.text2).apply { gravity = Gravity.CENTER })
            addView(LinearLayout(c).apply {
                gravity = Gravity.CENTER
                addView(bigStep("−") { hvac(c, A.FAN_DOWN) }); addView(fanVal, LinearLayout.LayoutParams(110, -2)); addView(bigStep("+") { hvac(c, A.FAN_UP) })
            })
            addView(bar)
        }
        sheetRef += {
            fanVal.text = fan?.takeIf { it > 0 }?.toString() ?: "—"
            segs.forEachIndexed { i, s -> s.background = Ui.box(if (i < (fan ?: 0)) theme.climate else theme.button, 4) }
        }
        fun toggle(label: String, action: A, lit: () -> Boolean): View {
            val t = Ui.text(c, label, 24f, theme.text, true).apply {
                gravity = Gravity.CENTER; setOnClickListener { hvac(c, action) }
            }
            sheetRef += {
                val on = lit()
                t.background = Ui.box(if (on) theme.climate else theme.button, 16)
                t.setTextColor(if (on) Color.WHITE else theme.text)
            }
            return t
        }
        val top = LinearLayout(c).apply {
            gravity = Gravity.CENTER
            addView(temp(tr("Passenger", "ผู้โดยสาร"), A.TEMP_PASS_DOWN, A.TEMP_PASS_UP) { pas }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(fanCol, LinearLayout.LayoutParams(0, -2, 1f))
            addView(temp(tr("Driver", "คนขับ"), A.TEMP_DRV_DOWN, A.TEMP_DRV_UP) { drv }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        val toggles = LinearLayout(c).apply {
            gravity = Gravity.CENTER
            val cell = { LinearLayout.LayoutParams(220, 84).apply { marginStart = 12; marginEnd = 12 } }
            addView(toggle("A/C", A.AC_TOGGLE) { ac == 1 }, cell())
            addView(toggle("Auto", A.AUTO_TOGGLE) { auto == 1 }, cell())
            addView(toggle(tr("Recirculate", "หมุนเวียน"), A.RECIRC_TOGGLE) { recirc == 0 }, cell()) // read 0 = recirculating inside, 1 / 2 = outside air
        }
        sheetHud = Ui.text(c, "", 22f, theme.accent, true).apply { gravity = Gravity.CENTER; maxLines = 1 }
        val close = Ui.text(c, "⌄", 34f, theme.text2, true).apply { gravity = Gravity.CENTER; background = Ui.box(theme.button, 14); setOnClickListener { closeSheet() } }
        val header = LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(HomeTheme.chip(c, "A1", theme.climate), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = 12 })
            addView(Ui.text(c, tr("Climate", "แอร์"), 24f, theme.text, true), LinearLayout.LayoutParams(0, -2, 1f))
            addView(close, LinearLayout.LayoutParams(96, 52))
        }
        return LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            background = HomeTheme.panel(c, theme, theme.climate, 0)
            setPadding(24, 9, 24, 8)
            addView(header, LinearLayout.LayoutParams(-1, 56))
            addView(top, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 6 })
            addView(toggles, LinearLayout.LayoutParams(-1, 96).apply { topMargin = 14 })
            addView(sheetHud, LinearLayout.LayoutParams(-1, 40))
        }
    }

    private fun log(what: String, why: String) {
        val c = ctx ?: return
        ProbeLog.post(c, "dock", linkedMapOf("what" to "own", "state" to what, "why" to why))
    }
}
