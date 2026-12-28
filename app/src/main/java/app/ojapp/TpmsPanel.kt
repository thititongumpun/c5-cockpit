package app.ojapp

import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.widget.ScrollView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Owner-only tyre panel: Carlinko pressures (via HA → Worker) around a top-down car, with the car's own 327684/95 warning
 * always on screen. The warning comes only from [StatusPills.lastTire]; cloud pressures never colour a wheel.
 */
object TpmsPanel {
    val WHEELS = listOf("หน้าซ้าย", "หน้าขวา", "หลังซ้าย", "หลังขวา") // same order as kpa and the mask bits (FL FR RL RR)

    enum class Oem { NONE, OK, WARN }
    fun oem(mask: Int?) = when { mask == null -> Oem.NONE; mask and 0xF == 0 -> Oem.OK; else -> Oem.WARN }
    fun warned(mask: Int?, i: Int) = mask != null && (mask shr i) and 1 == 1
    fun oemText(mask: Int?) = when (oem(mask)) {
        Oem.NONE -> "ยังไม่มีสัญญาณจากรถ"
        Oem.OK -> "ปกติทั้ง 4 ล้อ"
        Oem.WARN -> if (mask != null && mask and 0xF == 0xF) "เตือนทั้ง 4 ล้อ" else "เตือน " + WHEELS.filterIndexed { i, _ -> warned(mask, i) }.joinToString(" · ")
    }

    /** What to draw: this view's fetch wins, else the cached snapshot. */
    fun shown(cached: OwnerTpms.Snap?, last: OwnerTpms.Res?) = (last as? OwnerTpms.Res.Ok)?.s ?: cached

    /** One line about the fetch; [has] = a snapshot is on screen. */
    fun status(has: Boolean, last: OwnerTpms.Res?) = when (last) {
        null -> if (has) "กำลังดึงข้อมูลใหม่… แสดงค่าที่เก็บไว้" else "กำลังดึงข้อมูล…"
        OwnerTpms.Res.None -> if (has) "เซิร์ฟเวอร์ไม่มีข้อมูลแล้ว แสดงค่าที่เก็บไว้" else "ยังไม่มีข้อมูลลมยางจาก Carlinko"
        is OwnerTpms.Res.Err -> if (has) "ดึงใหม่ไม่ได้ (${last.why}) แสดงค่าที่เก็บไว้" else "ดึงข้อมูลไม่ได้: ${last.why}"
        is OwnerTpms.Res.Ok -> "ดึงจากเซิร์ฟเวอร์แล้ว"
    }

    /** Big number + unit for one wheel. */
    fun value(kpa: Double?, u: OwnerTpms.Unit): Pair<String, String> =
        if (kpa == null) "—" to "ไม่มีข้อมูล" else OwnerTpms.fmt(kpa, u).substringBefore(' ') to u.label

    fun age(ms: Long) = when {
        ms < 60_000 -> "เมื่อครู่"
        ms < 3_600_000 -> "${ms / 60_000} นาทีที่แล้ว"
        ms < 86_400_000 -> "${ms / 3_600_000} ชม.ที่แล้ว"
        else -> "${ms / 86_400_000} วันที่แล้ว"
    }

    /** [at] is HA's oldest wheel last_changed, not a measurement time, so the label says HA state time. */
    fun haTime(at: Long, now: Long, clock: (Long) -> String = ::clock) =
        if (at > now + 60_000) "${clock(at)} · ล้ำหน้านาฬิการถ" else "${clock(at)} · ${age(now - at)}"

    fun link(online: Boolean?) = when (online) {
        true -> "ตอนส่ง: ออนไลน์"; false -> "ตอนส่ง: ออฟไลน์"; null -> "ตอนส่ง: ไม่ทราบสถานะ"
    }

    fun stale(s: OwnerTpms.Snap, now: Long) = now - s.at > OwnerTpms.STALE_MS

    private fun clock(ms: Long): String = SimpleDateFormat("d MMM HH:mm", Locale("th")).format(Date(ms))
}

/** Top-down car, nose up, so each reading sits beside its own wheel. Wheels the car warns about turn red. */
private class TpmsCarView(c: Context, private val p: Palette) : View(c) {
    var mask: Int? = null; set(v) { if (field != v) { field = v; invalidate() } }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; isFakeBoldText = true }
    private val r = RectF()

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val bw = w * 0.5f; val bl = (w - bw) / 2; val top = h * 0.03f; val bot = h * 0.97f
        val ww = w * 0.13f; val wh = h * 0.2f
        listOf(0.24f, 0.76f).forEachIndexed { row, cy -> // wheel rows line up with the tile rows beside the car
            for (side in 0..1) {
                val i = row * 2 + side
                fill.color = if (TpmsPanel.warned(mask, i)) 0xFFFF5252.toInt() else p.off
                val x = if (side == 0) bl - ww * 0.55f else bl + bw - ww * 0.45f
                r.set(x, h * cy - wh / 2, x + ww, h * cy + wh / 2); cv.drawRoundRect(r, ww * 0.35f, ww * 0.35f, fill)
            }
        }
        fill.color = p.track; r.set(bl, top, bl + bw, bot); cv.drawRoundRect(r, bw * 0.42f, bw * 0.3f, fill)
        fill.style = Paint.Style.STROKE; fill.strokeWidth = Ui.dp(context, 3).toFloat(); fill.color = p.line
        cv.drawRoundRect(r, bw * 0.42f, bw * 0.3f, fill); fill.style = Paint.Style.FILL
        fill.color = p.line // windscreen (front) is larger than the rear window, a second orientation cue
        cv.drawPath(Path().apply {
            moveTo(bl + bw * 0.14f, h * 0.30f); lineTo(bl + bw * 0.86f, h * 0.30f)
            lineTo(bl + bw * 0.78f, h * 0.42f); lineTo(bl + bw * 0.22f, h * 0.42f); close()
        }, fill)
        cv.drawPath(Path().apply {
            moveTo(bl + bw * 0.24f, h * 0.78f); lineTo(bl + bw * 0.76f, h * 0.78f)
            lineTo(bl + bw * 0.84f, h * 0.86f); lineTo(bl + bw * 0.16f, h * 0.86f); close()
        }, fill)
        label.color = p.muted; label.textSize = 22f * resources.displayMetrics.scaledDensity
        cv.drawText("หน้ารถ", w / 2, h * 0.19f, label)
    }
}

/** Owner only (OwnerRow.TPMS). Fetches on open and on รีเฟรช (ลองอีกครั้ง after a failure) only; the car warning re-reads every 2 s. */
internal fun MainActivity.showTpmsPanel() {
    if (!Edition.shows(OwnerRow.TPMS)) return
    val d = AlertDialog.Builder(this).create()
    var last: OwnerTpms.Res? = null
    var gen = 0 // only the newest refresh may draw
    val car = TpmsCarView(this, p)
    val red = 0xFFFF5252.toInt()

    class Tile(val i: Int) {
        val end = i % 2 == 0 // left-hand tiles hug the car from the left
        val name = Ui.text(this@showTpmsPanel, TpmsPanel.WHEELS[i], 24f, p.muted, bold = true)
        val flag = Ui.text(this@showTpmsPanel, "รถเตือน", 21f, 0xFFFFFFFF.toInt(), bold = true).apply {
            background = Ui.box(red, dp(12)); setPadding(dp(12), dp(4), dp(12), dp(4))
        }
        val num = Ui.text(this@showTpmsPanel, "—", 56f, p.ink, bold = true)
        val unit = Ui.text(this@showTpmsPanel, "", 24f, p.muted)
        val view = col {
            gravity = if (end) Gravity.END else Gravity.START
            setPadding(dp(22), dp(12), dp(22), dp(12))
            addView(line {
                gravity = Gravity.CENTER_VERTICAL or if (end) Gravity.END else Gravity.START
                if (end) { addView(flag, lp(-2, -2)); addView(name, lp(-2, -2, left = 12)) }
                else { addView(name, lp(-2, -2)); addView(flag, lp(-2, -2, left = 12)) }
            })
            addView(line {
                gravity = Gravity.BOTTOM or if (end) Gravity.END else Gravity.START
                addView(num); addView(unit, lp(-2, -2, left = 10).apply { bottomMargin = dp(8) })
            }, lp(-2, -2, top = 4))
        }
        fun draw(kpa: Double?, u: OwnerTpms.Unit, mask: Int?) {
            val (n, l) = TpmsPanel.value(kpa, u)
            num.text = n; num.setTextColor(if (kpa == null) p.muted else p.ink); unit.text = l
            val w = TpmsPanel.warned(mask, i)
            flag.visibility = if (w) View.VISIBLE else View.GONE
            view.background = if (w) Ui.box(p.tonal, dp(24), dp(3), red) else Ui.box(p.tonal, dp(24))
        }
    }
    val tiles = (0..3).map { Tile(it) }

    val oemValue = Ui.text(this, "", 32f, p.ink, bold = true)
    val oemBox = col {
        setPadding(dp(22), dp(14), dp(22), dp(16))
        addView(Ui.text(context, "ไฟเตือนลมยางจากรถ · ไม่ต้องใช้เน็ต", 21f, p.muted))
        addView(oemValue, lp(-1, -2, top = 6))
    }
    val haValue = Ui.text(this, "", 28f, p.ink, bold = true)
    val linkText = Ui.text(this, "", 21f, p.muted)
    val staleChip = Ui.text(this, "ค่าเดิมเกิน 1 ชม.", 21f, p.warnInk, bold = true).apply {
        background = Ui.box(p.warnBg, dp(12)); setPadding(dp(12), dp(4), dp(12), dp(4))
    }
    val statusText = Ui.text(this, "", 21f, p.muted)
    lateinit var load: () -> Unit
    lateinit var redraw: () -> Unit
    val refresh = smallButton("รีเฟรช", false) { load() } // becomes a filled ลองอีกครั้ง after a failed fetch

    val units = OwnerTpms.Unit.entries.map { u -> u to smallButton(u.label, false) { OwnerTpms.setUnit(this, u); redraw(); update() } }
    fun draw() {
        val now = System.currentTimeMillis()
        val mask = StatusPills.lastTire
        val u = OwnerTpms.unit(this)
        val s = TpmsPanel.shown(OwnerTpms.cached(this), last)
        car.mask = mask
        tiles.forEach { it.draw(s?.kpa?.get(it.i), u, mask) }
        oemValue.text = TpmsPanel.oemText(mask)
        oemValue.setTextColor(if (TpmsPanel.oem(mask) == TpmsPanel.Oem.NONE) p.muted else p.ink) // red text fails contrast by day; the red border and chips carry it
        oemBox.background = if (TpmsPanel.oem(mask) == TpmsPanel.Oem.WARN) Ui.box(p.tonal, dp(24), dp(3), red) else Ui.box(p.tonal, dp(24))
        haValue.text = s?.let { TpmsPanel.haTime(it.at, now) } ?: "—"
        linkText.text = s?.let { TpmsPanel.link(it.online) } ?: ""
        linkText.visibility = if (s == null) View.GONE else View.VISIBLE
        staleChip.visibility = if (s != null && TpmsPanel.stale(s, now)) View.VISIBLE else View.GONE
        statusText.text = TpmsPanel.status(s != null, last)
        refresh.isEnabled = last != null
        val failed = last is OwnerTpms.Res.Err
        statusText.setTextColor(if (failed || (s == null && last != null)) p.ink else p.muted)
        refresh.text = if (failed) "ลองอีกครั้ง" else "รีเฟรช"
        refresh.background = if (failed) Ui.box(p.on, dp(20)) else Ui.box(0, dp(20), dp(2), p.line)
        refresh.setTextColor(if (failed) p.onInk else p.ink)
        units.forEach { (k, b) ->
            val on = k == u
            b.background = if (on) Ui.box(p.on, dp(20)) else Ui.box(0, dp(20), dp(2), p.line)
            b.setTextColor(if (on) p.onInk else p.ink)
        }
    }
    redraw = ::draw
    load = {
        last = null; draw()
        val my = ++gen
        Thread {
            val r = OwnerTpms.fetch(applicationContext)
            handler.post { if (my == gen) { last = r; if (d.isShowing) draw() }; update() }
        }.start()
    }
    val tick = object : Runnable { override fun run() { if (d.isShowing) { draw(); handler.postDelayed(this, 2_000) } } }

    d.setView(dialogPanel(top = 26, bottom = 24) {
        addView(dialogHeader("ลมยาง 4 ล้อ", "Carlinko ผ่าน Home Assistant · ไม่ใช่ค่าเรียลไทม์จากเซ็นเซอร์", p.muted,
            *units.map { it.second }.toTypedArray(), refresh, smallButton("ปิด", false) { d.dismiss() }))
        addView(line {
            fun wheels(a: Tile, b: Tile) = col {
                addView(a.view, lp(-1, 0, 1f)); addView(b.view, lp(-1, 0, 1f, top = 12))
            }
            addView(wheels(tiles[0], tiles[2]), lp(300, -1))
            addView(car, lp(190, -1))
            addView(wheels(tiles[1], tiles[3]), lp(300, -1))
            addView(ScrollView(context).apply {
                addView(col {
                    addView(oemBox, lp(-1, -2))
                    addView(Ui.text(context, "เวลาสถานะใน HA (ล้อที่ไม่เปลี่ยนนานที่สุด)", 21f, p.muted), lp(-1, -2, top = 18))
                    addView(haValue, lp(-1, -2, top = 4))
                    addView(line { addView(linkText, lp(0, -2, 1f)); addView(staleChip, lp(-2, -2, left = 10)) }, lp(-1, -2, top = 8))
                    addView(statusText, lp(-1, -2, top = 8))
                })
            }, lp(0, -1, 1f, left = 32))
        }, lp(-1, 320, top = 20))
    })
    d.setOnDismissListener { gen++; handler.removeCallbacks(tick) }
    showTop(d, 1560)
    load()
    handler.postDelayed(tick, 2_000)
}
