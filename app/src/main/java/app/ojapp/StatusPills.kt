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
    private const val RED = 0xFFFF5252.toInt()
    private const val GRAY = 0xFF80868B.toInt()
    private var root: LinearLayout? = null
    private var dms: ImageView? = null
    private var wifi: ImageView? = null
    private var wifiName: android.widget.TextView? = null
    private var tire: ImageView? = null
    private var tireNo: android.widget.TextView? = null
    private var lastTire: Int? = null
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

    /** Battery % at the destination (#73) left of the feedback line; null hides it. Any thread. */
    fun arrival(trip: String?, pct: Int?) = h.post {
        val t = arrive ?: return@post
        val text = arrivalText(trip, pct)
        if (text == null) { t.visibility = android.view.View.GONE; return@post }
        val sb = android.text.SpannableStringBuilder(text)
        if (pct != null) {
            sb.setSpan(android.text.style.ForegroundColorSpan(arrivalColor(pct)), text.length - arrivalPart(pct).length, text.length, 0)
        }
        t.setTextColor(GREEN)
        t.text = sb
        t.visibility = android.view.View.VISIBLE
    }

    /** `14 กม. · 17:01 · ~62%`; trip text missing keeps the old `ถึง ~62%`; both missing = null (hidden). The `~N%` part is always last. */
    fun arrivalText(trip: String?, pct: Int?): String? = when {
        trip != null && pct != null -> "$trip · ${arrivalPart(pct)}"
        trip != null -> trip
        pct != null -> if (pct < 0) arrivalPart(pct) else "ถึง ~$pct%"
        else -> null
    }

    private fun arrivalPart(pct: Int) = if (pct < 0) "ไปไม่ถึง" else "~$pct%"
    /** Plan 109: green >= 30, amber 15..29, red below (negative = cannot reach). */
    fun arrivalColor(pct: Int) = when { pct < 15 -> RED; pct < 30 -> AMBER; else -> GREEN }

    /** #105: 24 h time for the status row. Locale.US on purpose: a Thai locale may give Thai digits on some ROMs. */
    fun clockText(ms: Long, tz: java.util.TimeZone = java.util.TimeZone.getDefault()): String =
        java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).apply { timeZone = tz }.format(java.util.Date(ms))

    /** Colour for a DmsAuto.status first word: on = amber (DMS will nag), off = green, anything else gray. */
    fun colorFor(state: String) = when (state) { "on" -> AMBER; "off" -> GREEN; else -> GRAY }

    /** Wi-Fi description and colour: connected = green with the network name, radio on but not connected = red, radio off = gray. */
    fun wifiLook(enabled: Boolean, ssid: String?): Pair<String, Int> = when {
        ssid != null -> "Wi-Fi ${ssid.ifEmpty { "ต่ออยู่" }}" to GREEN
        enabled -> "Wi-Fi ไม่ต่อ" to RED
        else -> "Wi-Fi ปิด" to GRAY
    }

    /** Tire warning look from CarInfo 327684/95 (bit 0 = front-left, 1 = front-right, 2 = rear-left, 3 = rear-right): description, colour, wheel numbers 1..4. */
    fun tireLook(mask: Int?): Triple<String, Int, String> {
        if (mask == null) return Triple("ลมยาง ไม่มีข้อมูล", GRAY, "")
        val n = (0..3).filter { mask shr it and 1 == 1 }.joinToString(" ") { "${it + 1}" }
        return if (n.isEmpty()) Triple("ลมยางปกติ", GREEN, "") else Triple("ลมยางเตือน ล้อ $n", RED, n)
    }

    /** Tire icon + wheel numbers right of the Wi-Fi icon; null = no data. Any thread. */
    fun tires(mask: Int?) = h.post { lastTire = mask; applyTire() }
    private fun applyTire() {
        val (t, c, n) = tireLook(lastTire)
        paint(tire, t, c)
        tireNo?.apply { text = n; visibility = if (n.isEmpty()) android.view.View.GONE else android.view.View.VISIBLE }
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
            text = clockText(System.currentTimeMillis()); contentDescription = "เวลา $text"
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
        try { m.addView(r, lp) } catch (_: Throwable) { return }
        root = r; dms = d; wifi = w; wifiName = wn; tire = ti; tireNo = tn; wm = m; msg = t; arrive = ar; clock = ck
        val rc = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: Context, i: android.content.Intent) {
                clock?.apply { text = clockText(System.currentTimeMillis()); contentDescription = "เวลา $text" }
            }
        }
        app.registerReceiver(rc, android.content.IntentFilter().apply {
            addAction(android.content.Intent.ACTION_TIME_TICK); addAction(android.content.Intent.ACTION_TIME_CHANGED); addAction(android.content.Intent.ACTION_TIMEZONE_CHANGED)
        })
        tick = rc; tickCtx = app
        update(DmsAuto.status)
        WifiWatch.last?.let { (on, ssid) -> wifi(on, ssid) } ?: paint(w, "Wi-Fi …", GRAY)
        applyTire()
        MicrogCheck.warningText(MicrogCheck.last)?.let { say(it, "!", RED, 12_000L, textColor = RED) }
    }

    fun update(status: String) {
        val s = status.substringBefore(' ')
        paint(dms, "DMS ${if (s == "car") "car off" else s}", colorFor(s))
    }

    fun wifi(enabled: Boolean, ssid: String?) {
        val (t, c) = wifiLook(enabled, ssid); paint(wifi, t, c)
        wifiName?.apply { text = ssid.orEmpty(); visibility = if (ssid.isNullOrEmpty()) android.view.View.GONE else android.view.View.VISIBLE }
    }

    fun detach() {
        root?.let { v -> try { wm?.removeView(v) } catch (_: Throwable) {} }
        tick?.let { r -> try { tickCtx?.unregisterReceiver(r) } catch (_: Throwable) {} }
        tick = null; tickCtx = null; clock = null
        root = null; dms = null; wifi = null; wifiName = null; tire = null; tireNo = null; wm = null; msg = null; arrive = null
    }
}
