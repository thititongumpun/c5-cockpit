package app.ojapp

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

class Palette(
    val bg: Int, val ink: Int, val muted: Int, val line: Int, val track: Int, val tonal: Int, val dialog: Int,
    val on: Int, val onInk: Int, val off: Int, val offInk: Int, val warnBg: Int, val warnInk: Int, val rail: Int,
)

/** Plan 017 look: colours, the two-part switch and its pure state mapping (unit-tested). */
object Ui {
    private fun c(v: Long) = v.toInt()
    // blue accent on purpose: green, amber and red stay reserved for the status pills
    val DAY = Palette(c(0xFFF3F4F1), c(0xFF14181A), c(0xFF475056), c(0xFFC9CDC8), c(0xFFDFE2DE), c(0xFFE2E6E3), c(0xFFFFFFFF),
        c(0xFF0A5FA8), c(0xFFFFFFFF), c(0xFF2B3237), c(0xFFFFFFFF), c(0xFFFFE2B0), c(0xFF4A2A00), c(0xFFE8EBE7))
    val NIGHT = Palette(c(0xFF0E1113), c(0xFFE2E5E3), c(0xFFA2AAB0), c(0xFF333B41), c(0xFF1B2024), c(0xFF1F262B), c(0xFF1B2024),
        c(0xFF74B4EA), c(0xFF05203A), c(0xFF566068), c(0xFFF1F3F2), c(0xFF4A3206), c(0xFFFFD591), c(0xFF151A1D))

    /** DmsAuto.status ("on (bus 12:00:00)", "off …", "car off …", "? …") → switch state; null = neither half lit. */
    fun dmsSide(status: String): Boolean? = when { status.startsWith("on") -> true; status.startsWith("off") -> false; else -> null }

    /** Android order (owner 2026-11-24): the left half is off (ปิด), the right half is on (เปิด). */
    fun halfValue(left: Boolean) = !left
    fun halfLit(state: Boolean?, left: Boolean) = state != null && state == halfValue(left)

    enum class Result { OK, BUSY, ERROR }
    private val ERR = Regex("error|skipped|timeout|refused|fail|mismatch|blocked|rejected|bad |not allowed|nothing saved|no gps|no settings|no app info|no consent|no networks|http \\d|ไม่สำเร็จ|ไม่มีสิทธิ์|หมดเวลา|ไม่พบข้อมูล|ไม่ได้", RegexOption.IGNORE_CASE)
    // only when English is shown: a Thai car keeps the colours it had, also for untranslated English statuses
    private val ERR_EN = Regex("could not|not found|no permission|timed out|cannot|denied", RegexOption.IGNORE_CASE)
    /** What a status text means, for the banner's mark and colour. shortcut: keyword guess over our own English status texts; give the actions a real result type if it mislabels. */
    fun result(msg: String) = when {
        ERR.containsMatchIn(msg) || (java.util.Locale.getDefault().language != "th" && ERR_EN.containsMatchIn(msg)) -> Result.ERROR
        msg.trimEnd().let { it.endsWith("...") || it.endsWith("\u2026") } || msg.contains("recording") -> Result.BUSY
        else -> Result.OK
    }
    /** How long the banner stays. Busy texts wait for the result that replaces them; errors stay longer than plain feedback. */
    fun bannerMs(r: Result) = when (r) { Result.OK -> 4000L; Result.ERROR -> 6000L; Result.BUSY -> 10000L }

    fun dp(c: Context, v: Int) = (v * c.resources.displayMetrics.density).toInt()

    fun box(color: Int, radiusPx: Int, strokePx: Int = 0, strokeColor: Int = 0) = GradientDrawable().apply {
        setColor(color); cornerRadius = radiusPx.toFloat(); if (strokePx > 0) setStroke(strokePx, strokeColor)
    }

    fun text(c: Context, s: String, sp: Float, color: Int, bold: Boolean = false) = TextView(c).apply {
        text = s; setTextSize(TypedValue.COMPLEX_UNIT_SP, sp); setTextColor(color); includeFontPadding = false
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    /**
     * Two-part switch [ Off | On ] ([ ปิด | เปิด ]). Each half is as tall as the track, so the touch target is the whole half.
     * Returns the view and a function that shows a state. The lit half is filled; ring = off, bar = on, so colour is not the only cue.
     */
    fun segmented(c: Context, p: Palette, small: Boolean, onTap: (Boolean) -> Unit): Pair<View, (Boolean?) -> Unit> {
        val pad = dp(c, if (small) 6 else 5) // big: the car window is only 540 high, rows are ~70 dp
        val icon = dp(c, if (small) 22 else 26)
        val parts = listOf(true, false).map { left ->
            val mark = View(c)
            val word = text(c, if (left) tr("Off", "ปิด") else tr("On", "เปิด"), if (small) 26f else 30f, p.muted, bold = true)
            val fill = LinearLayout(c).apply {
                gravity = Gravity.CENTER
                addView(mark, LinearLayout.LayoutParams(if (left) icon else dp(c, 6), icon).apply { marginEnd = dp(c, 10) })
                addView(word)
            }
            val half = FrameLayout(c).apply {
                addView(fill, FrameLayout.LayoutParams(-1, -1).apply { setMargins(if (left) pad else pad / 2, pad, if (left) pad / 2 else pad, pad) })
                setOnClickListener { onTap(halfValue(left)) }
            }
            Triple(half, fill, mark to word)
        }
        val track = LinearLayout(c).apply {
            background = box(p.track, dp(c, if (small) 20 else 28))
            parts.forEach { addView(it.first, LinearLayout.LayoutParams(0, -1, 1f)) }
        }
        val show = { state: Boolean? ->
            parts.forEachIndexed { i, (_, fill, mw) ->
                val left = i == 0
                val lit = halfLit(state, left)
                val ink = if (!lit) p.muted else if (left) p.offInk else p.onInk
                fill.background = if (lit) box(if (left) p.off else p.on, dp(c, if (small) 14 else 20)) else null
                mw.second.setTextColor(ink)
                mw.first.background = if (left) GradientDrawable().apply { shape = GradientDrawable.OVAL; setStroke(dp(c, 4), ink) } else box(ink, dp(c, 3))
            }
        }
        return track to show
    }
}
