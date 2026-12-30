package app.ojapp

import android.content.Context
import android.graphics.PixelFormat
import android.content.res.ColorStateList
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout

/**
 * Two small coloured icons in the car's status bar, above every app, so the driver sees state without opening OJApp. Touches pass through.
 * Eye = DMS (debug for #8, remove when it closes); Wi-Fi symbol = whether the car's Wi-Fi is connected. Main thread only.
 */
object StatusPills {
    // bright tones: small icons on the car's black status bar (owner 2026-11-24: green off, yellow on)
    private const val AMBER = 0xFFFFC400.toInt()
    private const val GREEN = 0xFF3DDC84.toInt()
    private const val WHITE = 0xFFFFFFFF.toInt()
    private const val RED = 0xFFFF5252.toInt()
    private const val GRAY = 0xFF80868B.toInt()
    private var root: LinearLayout? = null
    private var dms: ImageView? = null
    private var wifi: ImageView? = null
    private var wifiName: android.widget.TextView? = null
    private var tire: ImageView? = null
    private var tireNo: android.widget.TextView? = null
    @Volatile var lastTire: Int? = null; private set // read by the owner tyre dialog, so both show the same warning
    private var wm: WindowManager? = null
    private var msg: android.widget.TextView? = null
    private var arrive: android.widget.TextView? = null
    private var clock: android.widget.TextView? = null
    private var tick: android.content.BroadcastReceiver? = null
    private var tickCtx: Context? = null
    private val h = android.os.Handler(android.os.Looper.getMainLooper())
    private val hideMsg = Runnable { msg?.visibility = android.view.View.GONE }

    val attached: Boolean get() = root != null

    /** OJApp's feedback line in the status bar, left of the icons (owner 2026-11-25). False when the overlay is not attached. */
    fun say(text: String, mark: String, color: Int, ms: Long, textColor: Int = 0xFFFFFFFF.toInt()): Boolean {
        val t = msg ?: return false
        t.text = android.text.SpannableStringBuilder()
            .append(mark, android.text.style.ForegroundColorSpan(color), 0)
            .append("  ")
            .append(text, android.text.style.ForegroundColorSpan(textColor), 0)
        t.visibility = android.view.View.VISIBLE
        h.removeCallbacks(hideMsg); h.postDelayed(hideMsg, ms)
        return true
    }

    /** Remaining trip distance left of the feedback line, straight from the active Maps notification (Automotive or phone),
     *  so it stays right with another app in front and needs no GPS fix. Posted: [NavState.set] runs on the listener thread. */
    private val render = Runnable {
        val t = arrive ?: return@Runnable
        val d = distanceText(NavState.current)
        t.text = d.orEmpty()
        t.visibility = if (d == null) android.view.View.GONE else android.view.View.VISIBLE
    }
    private val navListener: () -> Unit = { h.post(render) }

    /** "36 นาที · 14 กม. · จะมาถึง 17:01 น." -> "14 กม." (Maps' own units); null without a trip, while rerouting or on unparsable text.
     *  Never the title: that is the distance to the next turn. */
    fun distanceText(s: NavState.Snap): String? =
        if (!s.active || s.rerouting) null else TurnText.tripLine(s.sub)?.substringBefore(" · ")

    /** #105: 24 h time for the status row. Locale.US on purpose: a Thai locale may give Thai digits on some ROMs. */
    fun clockText(ms: Long, tz: java.util.TimeZone = java.util.TimeZone.getDefault()): String =
        java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).apply { timeZone = tz }.format(java.util.Date(ms))

    /** Colour for a DmsAuto.status first word: on = amber (DMS will nag), off = green, anything else gray. */
    fun colorFor(state: String) = when (state) { "on" -> AMBER; "off" -> GREEN; else -> GRAY }

    /** Wi-Fi description and colour: connected = green with the network name, radio on but not connected = red, radio off = gray. */
    fun wifiLook(enabled: Boolean, ssid: String?): Pair<String, Int> = when {
        ssid != null -> "Wi-Fi ${ssid.ifEmpty { tr("connected", "ต่ออยู่") }}" to GREEN
        enabled -> tr("Wi-Fi not connected", "Wi-Fi ไม่ต่อ") to RED
        else -> tr("Wi-Fi off", "Wi-Fi ปิด") to GRAY
    }

    /** Tire warning look from CarInfo 327684/95 (bit 0 = front-left, 1 = front-right, 2 = rear-left, 3 = rear-right): description, colour, wheel numbers 1..4. */
    fun tireLook(mask: Int?): Triple<String, Int, String> {
        if (mask == null) return Triple(tr("Tire pressure: no data", "ลมยาง ไม่มีข้อมูล"), GRAY, "")
        val n = (0..3).filter { mask shr it and 1 == 1 }.joinToString(" ") { "${it + 1}" }
        return if (n.isEmpty()) Triple(tr("Tires OK", "ลมยางปกติ"), GREEN, "") else Triple(tr("Tire warning: wheel $n", "ลมยางเตือน ล้อ $n"), RED, n)
    }

    /** Tire icon + wheel numbers right of the Wi-Fi icon; null = no data. Any thread. */
    fun tires(mask: Int?) = h.post { lastTire = mask; applyTire() }
    private fun applyTire() {
        val (t, c, n) = tireLook(lastTire)
        paint(tire, t, c)
        tireNo?.apply { text = n; visibility = if (n.isEmpty()) android.view.View.GONE else android.view.View.VISIBLE }
    }

    /** Owner only: cloud pressures, front row above rear, never coloured by value (the OEM tyre icon is the warning).
     *  owner 2026-12-17: GREEN only when latest (fetched OK this attach, <= STALE_MS, not future); white otherwise, no "old" word on screen. */
    data class Pressure(val grid: String, val note: String, val color: Int, val desc: String)
    fun pressureLook(s: OwnerTpms.Snap?, u: OwnerTpms.Unit, now: Long, failed: Boolean, verified: Boolean): Pressure {
        if (s == null) return Pressure("— —\n— —", "ลมยาง ${if (failed) "ดึงไม่ได้" else "ไม่มีข้อมูล"}", WHITE, "ลมยาง ไม่มีข้อมูล")
        val v = s.kpa.map { TpmsPanel.value(it, u).first }
        val old = TpmsPanel.stale(s, now)
        val future = s.at > now + 60_000
        val flag = when { future -> "เช็กเวลา"; failed -> "ดึงไม่ได้"; else -> null } // age shows as colour; desc keeps it spoken
        val desc = "ลมยาง หน้า ${v[0]} ${v[1]} หลัง ${v[2]} ${v[3]} ${u.label}" +
            (if (future) " เช็กเวลา" else if (old) " ข้อมูลเก่า" else "") + (if (failed) " ดึงไม่ได้" else "")
        return Pressure("${v[0]} ${v[1]}\n${v[2]} ${v[3]}", u.label + (flag?.let { " $it" } ?: ""), if (old || future || failed || !verified) WHITE else GREEN, desc)
    }

    internal fun fetchFailed(result: OwnerTpms.Res, hasCache: Boolean) =
        result is OwnerTpms.Res.Err || (result == OwnerTpms.Res.None && hasCache)

    private var psi: android.widget.TextView? = null
    private var psiNote: android.widget.TextView? = null
    private var psiFailed = false
    private var psiVerified = false // a fetch succeeded since attach; the cache alone is not proof it is latest
    private var psiBusy = false
    private var psiPrefs: android.content.SharedPreferences.OnSharedPreferenceChangeListener? = null
    private const val POLL_MS = 5 * 60_000L

    private fun applyPressure() {
        val g = psi ?: return
        val p = pressureLook(OwnerTpms.cached(g.context), OwnerTpms.unit(g.context), System.currentTimeMillis(), psiFailed, psiVerified)
        g.text = p.grid; g.setTextColor(p.color); g.contentDescription = p.desc
        psiNote?.apply { text = p.note; setTextColor(p.color) }
    }

    /** Fetch on attach, then every 5 min while attached; one fetch at a time, off the main thread; a result after detach is dropped. */
    private val poll = object : Runnable {
        override fun run() {
            val app = psi?.context ?: return
            h.removeCallbacks(this); h.postDelayed(this, POLL_MS)
            if (psiBusy) return
            psiBusy = true
            Thread({
                val r = OwnerTpms.fetch(app)
                h.post { psiBusy = false; if (psi != null) { psiFailed = fetchFailed(r, OwnerTpms.cached(app) != null); psiVerified = !psiFailed && r !is OwnerTpms.Res.None; applyPressure() } }
            }, "tpms-poll").start()
        }
    }

    private fun icon(c: Context, res: Int) = ImageView(c).apply { setImageResource(res) }
    private fun paint(v: ImageView?, text: String, color: Int) {
        v ?: return
        v.contentDescription = text
        v.imageTintList = ColorStateList.valueOf(color)
    }

    fun attach(c: Context) {
        if (root != null || !Settings.canDrawOverlays(c)) return
        val app = c.applicationContext
        val d = icon(app, R.drawable.ic_eye); val w = icon(app, R.drawable.ic_wifi); val ti = icon(app, R.drawable.ic_tire)
        val tn = android.widget.TextView(app).apply {
            visibility = android.view.View.GONE; textSize = 22f; setTextColor(RED); typeface = android.graphics.Typeface.DEFAULT_BOLD; maxLines = 1
        }
        // owner 2026-12-03: which Wi-Fi the car is on, right of the Wi-Fi icon
        val wn = android.widget.TextView(app).apply {
            visibility = android.view.View.GONE; textSize = 20f; setTextColor(GREEN); typeface = android.graphics.Typeface.DEFAULT_BOLD
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; maxWidth = 240
        }
        val t = android.widget.TextView(app).apply {
            visibility = android.view.View.GONE; textSize = 22f; setTextColor(0xFFFFFFFF.toInt()); typeface = android.graphics.Typeface.DEFAULT_BOLD
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; maxWidth = 1100
        }
        val ar = android.widget.TextView(app).apply {
            visibility = android.view.View.GONE; textSize = 22f; setTextColor(GREEN); typeface = android.graphics.Typeface.DEFAULT_BOLD; maxLines = 1
        }
        val ck = android.widget.TextView(app).apply {
            textSize = 22f; setTextColor(GREEN); typeface = android.graphics.Typeface.DEFAULT_BOLD; maxLines = 1
            text = clockText(System.currentTimeMillis()); contentDescription = tr("Time $text", "เวลา $text")
        }
        val r = LinearLayout(app).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            addView(ar, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = 26 })
            addView(t, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = 26 })
            addView(d, LinearLayout.LayoutParams(40, 40))
            addView(w, LinearLayout.LayoutParams(40, 40).apply { leftMargin = 22 })
            addView(wn, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = 6 })
            addView(ti, LinearLayout.LayoutParams(40, 40).apply { leftMargin = 22 })
            addView(tn, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = 6 })
            if (!Edition.PUBLIC) {
                // owner 2026-12-17: 2x2 pressures in two tight 21 px lines (~44 px, PRODUCT.md text >= 21 sp); the long message gives up width
                // so the clock stays inside the 1720 px visible row (worst case: distance, SSID 240, wheels 1 2 3 4, note 200)
                t.maxWidth = 700
                val g = android.widget.TextView(app).apply {
                    textSize = 21f; typeface = android.graphics.Typeface.DEFAULT_BOLD; includeFontPadding = false // digits only
                    maxLines = 2; gravity = Gravity.CENTER; setLineSpacing(0f, 0.9f); fontFeatureSettings = "tnum"
                }
                val n = android.widget.TextView(app).apply {
                    textSize = 21f; typeface = android.graphics.Typeface.DEFAULT_BOLD; maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END; maxWidth = 200
                }
                // Keep both lines legible over light apps as well as the dark OEM bar.
                addView(LinearLayout(app).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    background = Ui.box(0xD015191E.toInt(), 10)
                    setPadding(10, 0, 10, 0)
                    addView(g, LinearLayout.LayoutParams(-2, -2))
                    addView(n, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = 10 })
                }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = 14 })
                psi = g; psiNote = n
            }
            addView(ck, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = 22 })
        }
        // full width, content right-aligned: a WRAP_CONTENT overlay is capped at config_prefDialogWidth (580 px on the car),
        // which cut the clock off once Maps' trip text appeared (car 2026-12-04, frame 1140..1720)
        val lp = WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT).apply {
            // in the car's 70 px status bar, left of its Bluetooth icon (~x 1740) and clock (owner ask 2026-11-24); was a column at y 96 over the apps
            gravity = Gravity.TOP or Gravity.END; x = 200; y = 15
        }
        val m = app.getSystemService(WindowManager::class.java)
        try { m.addView(r, lp) } catch (_: Throwable) { psi = null; psiNote = null; return }
        root = r; dms = d; wifi = w; wifiName = wn; tire = ti; tireNo = tn; wm = m; msg = t; arrive = ar; clock = ck
        val rc = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: Context, i: android.content.Intent) {
                clock?.apply { text = clockText(System.currentTimeMillis()); contentDescription = tr("Time $text", "เวลา $text") }
                applyPressure() // the cache turns old with time, no fetch needed
            }
        }
        app.registerReceiver(rc, android.content.IntentFilter().apply {
            addAction(android.content.Intent.ACTION_TIME_TICK); addAction(android.content.Intent.ACTION_TIME_CHANGED); addAction(android.content.Intent.ACTION_TIMEZONE_CHANGED)
        })
        tick = rc; tickCtx = app
        NavState.listeners.addIfAbsent(navListener); render.run()
        update(DmsAuto.status)
        WifiWatch.last?.let { (on, ssid) -> wifi(on, ssid) } ?: paint(w, "Wi-Fi …", GRAY)
        applyTire()
        if (psi != null) {
            // unit picked in the tyre dialog, or a snapshot it fetched: redraw at once (main thread, apply() notifies there)
            val l = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, k -> if (k == "snap") { psiFailed = false; psiVerified = true }; applyPressure() }
            OwnerTpms.p(app).registerOnSharedPreferenceChangeListener(l); psiPrefs = l // strong ref: prefs keep listeners weakly
            psiFailed = false; psiVerified = false; applyPressure(); poll.run()
        }
        MicrogCheck.warningText(MicrogCheck.last)?.let { say(it, "!", RED, 12_000L, textColor = RED) }
    }

    fun update(status: String) {
        val s = status.substringBefore(' ')
        paint(dms, "DMS ${if (s == "car") "car off" else s}", colorFor(s))
        dms?.apply { visibility = if (Prefs.dmsSeen(context)) android.view.View.VISIBLE else android.view.View.GONE }
    }

    fun wifi(enabled: Boolean, ssid: String?) {
        val (t, c) = wifiLook(enabled, ssid); paint(wifi, t, c)
        wifiName?.apply { text = ssid.orEmpty(); visibility = if (ssid.isNullOrEmpty()) android.view.View.GONE else android.view.View.VISIBLE }
    }

    fun detach() {
        NavState.listeners.remove(navListener); h.removeCallbacks(render)
        h.removeCallbacks(poll)
        psiPrefs?.let { l -> tickCtx?.let { OwnerTpms.p(it).unregisterOnSharedPreferenceChangeListener(l) } }
        psiPrefs = null; psi = null; psiNote = null
        root?.let { v -> try { wm?.removeView(v) } catch (_: Throwable) {} }
        tick?.let { r -> try { tickCtx?.unregisterReceiver(r) } catch (_: Throwable) {} }
        tick = null; tickCtx = null; clock = null
        root = null; dms = null; wifi = null; wifiName = null; tire = null; tireNo = null; wm = null; msg = null; arrive = null
    }
}
