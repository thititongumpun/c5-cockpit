package app.ojapp

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.Window
import java.io.File
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationManagerCompat

class MainActivity : Activity() {
    internal lateinit var p: Palette
    internal enum class Tab(private val text: () -> String, val icon: Int) {
        HOME({ tr("Home", "หน้าหลัก") }, R.drawable.ic_rail_house), MAP({ tr("Map", "แผนที่") }, R.drawable.ic_rail_map),
        EV({ "สถานีชาร์จ" }, R.drawable.ic_rail_plug_zap),
        TRIPS({ tr("Trips", "ทริป") }, R.drawable.ic_rail_route), WINDOWS({ tr("Windows", "หน้าต่าง") }, R.drawable.ic_rail_app_window),
        CAR({ tr("Car", "รถ") }, R.drawable.ic_rail_car_front), SYSTEM({ tr("System", "ระบบ") }, R.drawable.ic_rail_settings);
        val label get() = text() // read on every call: follows the system language
    }
    internal var tab = Tab.HOME
    internal val tabViews = mutableMapOf<Tab, View>()
    internal val tabInfo = mutableMapOf<Tab, () -> String>() // header status line per tab
    internal lateinit var tabTitle: TextView
    internal lateinit var tabStatus: TextView
    internal var selectedEvId: String? = null
    internal val evListener: () -> Unit = { handler.post { if (!isFinishing) update() } }
    internal val voiceListener: (String?) -> Unit = { msg ->
        handler.post {
            if (!isFinishing && !isDestroyed) {
                if (msg != null) setStatus(msg) else update()
            }
        }
    }
    // every control registers how to re-read its state; update() runs them all
    internal val refresh = mutableListOf<() -> Unit>()
    /** The parking list the P buttons were last drawn from (Task 1 of parking-select); a tap is valid only while it is still Parking.visible. */
    internal var parkShown: List<Parking.Lot> = emptyList()
    internal val handler = Handler(Looper.getMainLooper())
    internal val updateFlow = MainUpdateFlow(this)
    internal val store = MainStoreDialog(this)
    internal val storage = MainStorageDialog(this)
    internal val wifi = MainWifiDialog(this)
    internal val carIcon = MainCarIconDialog(this)
    internal var marks = 0
    internal var askedFine = false
    internal var askedBg = false
    internal var resumed = false
    // DMS, map and 12 V state change without a tap: re-read while the screen is open
    internal val tick = object : Runnable { override fun run() { update(); handler.postDelayed(this, 2000) } }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Lang.load(this) // a restored backup may have changed it
        requestWindowFeature(Window.FEATURE_NO_TITLE) // the title bar would cost a row of the no-scroll layout
        Updater.staleApks(cacheDir.list()?.toList() ?: emptyList(), BuildConfig.VERSION_CODE).forEach { File(cacheDir, it).delete() }
        Telemetry.start(this, "activity")
        DockProbe.recover(this) // #52: undo a dock probe a dead process left, even with notification access off
        Dock.onStart(this) // #52: a hidden dock stays hidden only while the bubble is up
        AutoUpload.start(this)
        backupOnStart()
        // the car flips uiMode day/night (same test as MapSpikeService, I5); Android recreates the activity on a flip
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        p = if (night) Ui.NIGHT else Ui.DAY
        tabInfo[Tab.HOME] = { (if (Prefs.serviceMode(this)) tr("Service mode  ·  ", "โหมดก่อนเข้าศูนย์  ·  ") else "") +
            (if (microgMissing()) tr("${MicrogCheck.WARN_TEXT} (tap to fix in System)  ·  ", "${MicrogCheck.WARN_TEXT} (แตะเพื่อแก้ที่ ระบบ)  ·  ") else "") +
            (if (permsMissing()) tr("Permissions missing, tap to open System  ·  ", "ขาดสิทธิ์ แตะเพื่อไปที่ ระบบ  ·  ") else "") +
            tr("C5 App ${BuildConfig.VERSION_NAME}  ·  ${Updater.status}  ·  12V battery ${Telemetry.v12?.let { "$it V" } ?: "?"}", "C5 App ${BuildConfig.VERSION_NAME}  ·  ${Updater.status}  ·  แบต 12V ${Telemetry.v12?.let { "$it V" } ?: "?"}") }
        tabInfo[Tab.MAP] = {
            val locHint = if (Prefs.gaugeMap(this) && (!hasPerm(Manifest.permission.ACCESS_FINE_LOCATION) || !hasPerm(Manifest.permission.ACCESS_BACKGROUND_LOCATION)))
                "Location: allow all the time for Gauge map (or adb pm grant)" else null
            listOfNotNull(MapSpikeService.status, locHint).joinToString("  ·  ")
        }
        tabInfo[Tab.EV] = { evHint() }
        tabInfo[Tab.SYSTEM] = { "${Updater.status}  ·  12V ${Telemetry.v12?.let { "$it V" } ?: "?"} / IBS SOC ${Telemetry.ibsSoc ?: "?"}" + (if (Edition.shows(OwnerRow.AUTO_UPLOAD)) "  ·  Auto upload: ${AutoUpload.status}" else "") }
        listOf(Tab.TRIPS, Tab.WINDOWS, Tab.CAR).forEach { tabInfo[it] = { Updater.status } }
        val bodies = FrameLayout(this)
        Edition.tabs().forEach { t ->
            val v = when (t) { Tab.HOME -> mainView(); Tab.MAP -> mapView(); Tab.EV -> evView(); Tab.TRIPS -> tripView(); Tab.WINDOWS -> windowsView(); Tab.CAR -> carView(); Tab.SYSTEM -> systemView() }
            v.visibility = View.GONE; tabViews[t] = v; bodies.addView(v, FrameLayout.LayoutParams(-1, -1))
        }
        EvStations.listeners.add(evListener)
        VoiceAssistant.listeners.add(voiceListener)
        // one window: rail + the selected tab, plus the feedback banner on top (owner 2026-11-25: top centre covered the header)
        setContentView(FrameLayout(this).apply {
            addView(LinearLayout(context).apply {
                setBackgroundColor(p.bg)
                addView(col {
                    setPadding(dp(32), dp(16), dp(32), dp(18))
                    addView(header(), lp(-1, 48))
                    addView(bodies, lp(-1, 0, 1f, top = 8))
                }, lp(0, -1, 1f))
                addView(rail(), lp(236, -1)) // right side (owner 2026-11-26): closer to the driver in a right-hand-drive car
            }, FrameLayout.LayoutParams(-1, -1))
            addView(banner(), FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(14) }) // fallback when StatusPills is not attached
        })
        showTab(Tab.HOME)
        // plan 017 step 1: the car's status bar height is not written down anywhere; the first car log settles the real area
        val content = findViewById<View>(android.R.id.content)
        content.post {
            val at = IntArray(2).also { content.getLocationOnScreen(it) }
            val dm = resources.displayMetrics
            logRow("ui", linkedMapOf("w" to content.width, "h" to content.height, "x" to at[0], "y" to at[1],
                "insetTop" to content.rootWindowInsets?.systemWindowInsetTop, "insetBottom" to content.rootWindowInsets?.systemWindowInsetBottom,
                "screen" to "${dm.widthPixels}x${dm.heightPixels}", "density" to dm.density, "fontScale" to resources.configuration.fontScale, "night" to night))
        }
    }

    internal fun dp(v: Int) = Ui.dp(this, v)
    internal fun lp(w: Int, h: Int, weight: Float = 0f, left: Int = 0, top: Int = 0) =
        LinearLayout.LayoutParams(if (w > 0) dp(w) else w, if (h > 0) dp(h) else h, weight).apply { leftMargin = dp(left); topMargin = dp(top) }
    internal fun col(build: LinearLayout.() -> Unit) = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; build() }
    internal fun line(build: LinearLayout.() -> Unit) = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; build() }
    internal fun head(s: String, h: Int) = Ui.text(this, s, 24f, p.muted, bold = true).apply { gravity = Gravity.CENTER_VERTICAL; minHeight = dp(h) }
    internal fun screen(build: LinearLayout.() -> Unit) = LinearLayout(this).apply { build() } // padding and background come from the content area
    internal fun logRow(event: String, fields: Map<String, Any?>) =
        ProbeLog.post(this, event, fields)

    /** Every control: do it, re-read all labels, big toast, re-read again (services flip running async). */
    internal fun act(toast: String, a: () -> Unit) { tap(toast); a(); update(); handler.postDelayed(::update, 500) } // a status the action reports replaces the label

    // Feedback banner (#22, redesigned in plan 017): our own view, because a system Toast caps at 3.5 s and queues.
    // A new message replaces the current one; the view is not clickable, so touches go through to the controls under it.
    internal lateinit var bannerBox: LinearLayout
    internal lateinit var bannerMark: TextView
    internal lateinit var bannerText: TextView
    internal val hideBanner = Runnable { bannerBox.visibility = View.GONE }
    internal fun banner(): View {
        bannerMark = Ui.text(this, "", 30f, 0xFFFFFFFF.toInt(), bold = true).apply { gravity = Gravity.CENTER }
        bannerText = Ui.text(this, "", 34f, p.bg, bold = true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END; maxWidth = dp(900) }
        bannerBox = line {
            visibility = View.GONE
            background = Ui.box(p.ink, dp(28)); setPadding(dp(18), dp(16), dp(34), dp(16)) // screen colours inverted: strongest contrast day and night
            addView(bannerMark, lp(52, 52)); addView(bannerText, lp(-2, -2, left = 18))
        }
        return bannerBox
    }
    internal fun tap(msg: String) {
        val r = Ui.result(msg)
        val mark = when (r) { Ui.Result.OK -> "\u2713"; Ui.Result.BUSY -> "\u2026"; Ui.Result.ERROR -> "!" }
        val color = when (r) { Ui.Result.OK -> 0xFF1E8E3E; Ui.Result.BUSY -> 0xFFB85F00; Ui.Result.ERROR -> 0xFFC62828 }.toInt()
        // owner 2026-11-25: in the status bar next to the Wi-Fi / DMS icons; the in-app banner only without the overlay
        if (StatusPills.say(msg, mark, if (r == Ui.Result.OK) 0xFF3DDC84.toInt() else if (r == Ui.Result.BUSY) 0xFFFFC400.toInt() else 0xFFFF5252.toInt(), Ui.bannerMs(r))) {
            bannerBox.visibility = View.GONE; return
        }
        bannerMark.text = mark
        bannerMark.background = Ui.box(color, dp(26))
        bannerText.text = msg
        bannerBox.visibility = View.VISIBLE
        handler.removeCallbacks(hideBanner); handler.postDelayed(hideBanner, Ui.bannerMs(r))
    }

    internal fun switch(name: String, small: Boolean, state: () -> Boolean?, set: (Boolean) -> Unit): View {
        val (v, show) = Ui.segmented(this, p, small) { on -> act("$name: ${if (on) tr("On", "เปิด") else tr("Off", "ปิด")}") { set(on) } }
        refresh += { show(state()) }
        return v
    }
    /** For the actions that only know how to flip: tapping the half that is already lit does nothing. */
    internal fun flip(state: () -> Boolean, toggle: () -> Unit): (Boolean) -> Unit = { want -> if (want != state()) toggle() }

    /** Big = main screen button (label over a small second line). Small = 76 dp row (label left, note right). */
    internal fun button(big: Boolean, label: () -> String, sub: (() -> String)? = null, onClick: () -> Unit): View {
        val l = Ui.text(this, "", if (big) 32f else 27f, p.ink, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        val s = sub?.let { Ui.text(this, "", 21f, p.muted).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END } }
        refresh += { l.text = label(); s?.text = sub?.invoke() }
        return LinearLayout(this).apply {
            orientation = if (big) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.box(p.tonal, dp(if (big) 24 else 20)); setPadding(dp(if (big) 26 else 22), 0, dp(if (big) 26 else 22), 0)
            addView(l, if (big) lp(-1, -2) else lp(0, -2, 1f))
            s?.let { addView(it, if (big) lp(-1, -2, top = 4) else lp(-2, -2, left = 12)) }
            setOnClickListener { act(label()) { onClick() } }
        }
    }

    internal fun notifOk() = packageName in NotificationManagerCompat.getEnabledListenerPackages(this)
    internal fun overlayOk() = Settings.canDrawOverlays(this)
    internal fun openSettings(i: Intent) = try { startActivity(i) } catch (_: ActivityNotFoundException) { setStatus("No settings screen on this car: grant via adb (tools/install.sh)") }

    // parked test passed: CarInfoService accepts the quick panel's DMS command from a non-system app
    internal fun dms(v: Int) {
        if (v == CarInfoBus.DMS_ON) DmsAuto.setDriverOn(this, "app switch") // driver override, also without the Write frame
        CarInfoBus.set(this, CarInfoBus.DMS_MODULE, CarInfoBus.DMS_CMD, intArrayOf(v)) { r ->
            DmsAuto.log(this, r)
            handler.post { setStatus("DMS: $r") }
        }
    }

    internal fun permsMissing() = !notifOk() || !overlayOk()
    internal fun microgMissing() = MicrogCheck.last?.missing == true

    internal fun header(): View = line {
        tabTitle = Ui.text(context, "", 34f, p.ink, bold = true).apply { maxLines = 1 }
        tabStatus = Ui.text(context, "", 21f, p.muted).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), 0, dp(14), 0) }
        tabStatus.setOnClickListener { if (tab == Tab.HOME && (permsMissing() || microgMissing())) showTab(Tab.SYSTEM) }
        refresh += {
            val warn = tab == Tab.HOME && (permsMissing() || microgMissing() || Prefs.serviceMode(context))
            tabTitle.text = tab.label
            tabStatus.text = tabInfo[tab]?.invoke() ?: ""
            tabStatus.setTextColor(if (warn) p.warnInk else p.muted)
            tabStatus.background = if (warn) Ui.box(p.warnBg, dp(14)) else null
        }
        addView(tabTitle, lp(-2, -2))
        addView(tabStatus, lp(0, -1, 1f, left = 24))
    }

    /** Rail on the right (plan: docs/mock/rail.html, moved right 2026-11-26): one cell per Edition.tabs(), an amber dot on ระบบ, and the three test buttons at the bottom. */
    internal fun rail(): View = col {
        setBackgroundColor(p.rail); setPadding(dp(16), dp(16), dp(16), dp(14))
        addView(line {
            addView(Ui.text(context, "C5 App", 22f, p.ink, bold = true))
            addView(Ui.text(context, BuildConfig.VERSION_NAME, 16f, p.muted).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, lp(0, -2, 1f, left = 10))
        }, lp(-1, 32))
        Edition.tabs().forEach { t ->
            val icon = android.widget.ImageView(context).apply { setImageResource(t.icon) }
            val label = Ui.text(context, t.label, 24f, p.muted, bold = true).apply { maxLines = 1 }
            val dot = View(context).apply { background = Ui.box(0xFFE8A100.toInt(), dp(6)); visibility = View.GONE }
            val cell = FrameLayout(context).apply {
                addView(line {
                    setPadding(dp(14), 0, dp(8), 0)
                    addView(icon, lp(28, 28)); addView(label, lp(-2, -2, left = 12))
                }, FrameLayout.LayoutParams(-1, -1))
                addView(dot, FrameLayout.LayoutParams(dp(12), dp(12), Gravity.END or Gravity.CENTER_VERTICAL).apply { rightMargin = dp(12) })
                setOnClickListener { showTab(t) }
            }
            addView(cell, lp(-1, 52, top = 4))
            refresh += {
                val sel = t == tab
                cell.background = if (sel) Ui.box(p.on, dp(16)) else null
                val ink = if (sel) p.onInk else p.muted
                label.setTextColor(ink); icon.setColorFilter(ink)
                if (t == Tab.SYSTEM) dot.visibility = if (permsMissing() || microgMissing() || newer() != null) View.VISIBLE else View.GONE
            }
        }
        addView(View(context), lp(0, 0, 1f))
        val buttons = listOfNotNull(
            owner(OwnerRow.MARK) { railButton(R.drawable.ic_rail_flag, { if (marks > 0) "Mark $marks" else "Mark" }, "Mark") { mark() } },
            owner(OwnerRow.UPLOAD) { railButton(R.drawable.ic_rail_upload, { "Upload" }, "Upload logs") { uploadLogs() } },
            owner(OwnerRow.CAPTURE) { railButton(R.drawable.ic_rail_circle_dot, { "${Capture.SECONDS} วิ" }, "Capture ${Capture.SECONDS}s") {
                setStatus("Capture: recording ${Capture.SECONDS} s, do the action now"); Capture.start(this@MainActivity) { r -> handler.post { setStatus("Capture: $r") } }
            } },
        )
        if (buttons.isNotEmpty()) addView(line { buttons.forEachIndexed { i, b -> addView(b, lp(0, -1, 1f, left = if (i == 0) 0 else 6)) } }, lp(-1, 56))
    }

    internal fun railButton(icon: Int, label: () -> String, toast: String, onClick: () -> Unit): View {
        val t = Ui.text(this, "", 15f, p.ink, bold = true).apply { maxLines = 1; gravity = Gravity.CENTER }
        refresh += { t.text = label() }
        return col {
            gravity = Gravity.CENTER
            background = Ui.box(0, dp(14), dp(2), p.line)
            addView(android.widget.ImageView(context).apply { setImageResource(icon); setColorFilter(p.ink) }, lp(22, 22))
            addView(t, lp(-1, -2, top = 2))
            setOnClickListener { act(toast) { onClick() } }
        }
    }

    internal fun switchRow(name: String, state: () -> Boolean, toggle: () -> Unit) = line {
        setPadding(dp(22), 0, 0, 0)
        addView(Ui.text(context, name, 27f, p.ink, bold = true), lp(0, -2, 1f))
        addView(switch(name, true, state, flip(state, toggle)), lp(232, -1))
    }
    // scrolls: above the car's dock only ~3.5 rows fit, the rest was cut off (owner photo 2026-11-24)
    /** Owner-only row (plan 114): null in the public build; column() skips nulls. */
    internal fun owner(row: OwnerRow, v: () -> View): View? = if (Edition.shows(row)) v() else null
    internal fun LinearLayout.column(title: String, left: Int, vararg rows: View?) = addView(col {
        addView(head(title, 32))
        addView(android.widget.ScrollView(context).apply {
            isVerticalScrollBarEnabled = true
            addView(col { rows.filterNotNull().forEach { addView(it, lp(-1, 66, top = 6)) } })
        }, lp(-1, 0, 1f))
    }, lp(0, -1, 1f, left = left))

    // the rows use fixed dark text; the default dialog theme is dark on this car (owner: "พื้นหลังมันดำ มองไม่ออก")
    // DeviceDefault_Light still came out dark on the car (owner photo IMG_1491, 2026-11-25): the vendor maps DeviceDefault
    internal val LIGHT_DIALOG = android.R.style.Theme_Material_Light_Dialog_Alert

    internal fun showTab(t: Tab) {
        tab = t
        tabViews.forEach { (k, v) -> v.visibility = if (k == t) View.VISIBLE else View.GONE }
        if (t == Tab.EV) EvStations.retryIfNeeded(this)
        update()
    }
    @Suppress("OVERRIDE_DEPRECATION")
    override fun onBackPressed() { if (tab != Tab.HOME) showTab(Tab.HOME) else super.onBackPressed() } // the car may have no visible Back key: the rail's หน้าหลัก does the same

    // ---- #26: automatic update check, only while this screen is open and only on Wi-Fi ----

    internal fun newer() = Updater.available?.takeIf { it.first.code > BuildConfig.VERSION_CODE }
    internal fun sizeText(bytes: Long?) = bytes?.let { Updater.mb(it) } ?: tr("Size unknown", "ไม่ทราบขนาด")
    override fun onDestroy() {
        EvStations.listeners.remove(evListener)
        VoiceAssistant.listeners.remove(voiceListener)
        // no stop on finish: VoiceService owns the session (a bubble session must survive BACK)
        super.onDestroy()
    }


    internal fun hasPerm(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        if (code == REQ_RECORD_AUDIO) {
            if (res.firstOrNull() == PackageManager.PERMISSION_GRANTED) VoiceAssistant.start(this)
            else setStatus("ผู้ช่วยเสียง: ไม่มีสิทธิ์ไมค์")
            update()
            return
        }
        if (res.firstOrNull() == PackageManager.PERMISSION_GRANTED) NavBridge.poke()
        update()
    }

    companion object {
        internal const val REQ_RECORD_AUDIO = 3
    }


    override fun onResume() {
        super.onResume(); resumed = true; InstallReceiver.onStatus = ::setStatus; ensureGaugeLocation(); store.storeRefresh?.invoke()
        val mg = MicrogCheck.check(this, "resume")
        if (mg.missing && !StatusPills.attached) tap(MicrogCheck.WARN_TEXT)
        DmsAuto.refresh(this) // ask the car again: the DMS switch shows the real state
        handler.removeCallbacks(tick); tick.run(); updateFlow.maybeAutoCheck()
        OfflineMap.start(this, auto = true) // plan 009: no map file yet and on Wi-Fi: download it (progress in the status bar)
        updateFlow.checkMapUpdate(false) // #66: a newer map, at most once a day
    }

    override fun onPause() { super.onPause(); resumed = false; handler.removeCallbacks(tick); InstallReceiver.onStatus = null }

    internal fun setStatus(s: String) { Updater.status = s; update(); tap(s); store.storeRefresh?.invoke() }

    internal fun installedInfo(pkg: String): android.content.pm.PackageInfo? = try { packageManager.getPackageInfo(pkg, 0) } catch (_: Exception) { null }

    internal fun mark() {
        val n = ++marks
        ProbeLog.post(this, "mark", mapOf("n" to n))
    }
    internal fun uploadLogs() {
        setStatus("Uploading...")
        Thread {
            val r = try { LogUploader.run(this) } catch (e: Exception) { "Upload error: ${e.message}" }
            handler.post { setStatus(r) }
        }.start()
    }

    internal fun update() = refresh.forEach { it() }
}
