package app.ojapp

import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

/** The two lists of the ทริป tab. They never share the list area, and each clears only its own store. */
internal enum class TripsPage(private val text: () -> String) {
    TRIPS({ tr("Trips", "ทริป") }), CHARGES({ tr("Charging", "ชาร์จ") });
    val label get() = text()
    fun tabText(n: Int) = "$label  $n"
}

internal class ClearAsk(val title: String, val body: String, val ok: String)

/** Confirm text for the list on screen; null when that list is empty, so the other one is never offered for deletion. */
internal fun tripsClearAsk(page: TripsPage, trips: Int, charges: Int): ClearAsk? = when (page) {
    TripsPage.TRIPS -> if (trips == 0) null else ClearAsk(tr("Clear all trips?", "ล้างทริปทั้งหมด?"), tr("Delete $trips trips (charging history stays). You cannot undo this.", "ลบ $trips ทริป (ประวัติชาร์จยังอยู่) ลบแล้วกู้คืนไม่ได้"), tr("Clear trips", "ล้างทริป"))
    TripsPage.CHARGES -> if (charges == 0) null else ClearAsk(tr("Clear charging history?", "ล้างประวัติชาร์จ?"), tr("Delete $charges charging sessions (trips stay). You cannot undo this.", "ลบ $charges ครั้ง (ทริปยังอยู่) ลบแล้วกู้คืนไม่ได้"), tr("Clear charging", "ล้างชาร์จ"))
}

internal fun chargeTotalText(label: String, charges: List<Charge>, sinceMs: Long): String {
    val c = charges.filter { it.startMs >= sinceMs }
    return tr("$label  ${c.size} charges  ~${"%.1f".format(java.util.Locale.US, c.sumOf { it.kwh })} kWh", "$label  ${c.size} ครั้ง  ~${"%.1f".format(java.util.Locale.US, c.sumOf { it.kwh })} kWh")
}

/**
 * #33 trips and plan 086 charges, one list at a time. Left pane: [ทริป | ชาร์จ], its totals and the list, which gets all the
 * height left (the car window is 540 high; under the owner rows the old shared column left the list ~70 px, owner 2026-12-17).
 * Right pane: trip controls and the owner rows, scrolling on their own.
 */
internal fun MainActivity.tripView() = screen {
    var page = TripsPage.TRIPS
    val dateFmt = java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale(tr("en", "th")))
    val today = Ui.text(context, "", 24f, p.ink, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    val month = Ui.text(context, "", 24f, p.ink, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    val rows = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    val list = ScrollView(context).apply { addView(rows) }
    var sig = ""
    fun totalText(label: String, t: TripStore.Totals) = tr("$label  ${t.count} trips  ${f1(t.km)} km  ${f1(t.kwh)} kWh  ${money(t.cost)}", "$label  ${t.count} ทริป  ${f1(t.km)} กม.  ${f1(t.kwh)} kWh  ${money(t.cost)}")

    // same two-part bar as the EV filter: each half is a full-height touch target, the lit half is filled
    val segs = TripsPage.values().map { pg ->
        val label = Ui.text(context, "", 26f, p.muted, bold = true).apply { gravity = Gravity.CENTER }
        val fill = FrameLayout(context).apply { addView(label, FrameLayout.LayoutParams(-1, -1)) }
        val cell = FrameLayout(context).apply { setOnClickListener { if (page != pg) { page = pg; update() } } }
        Triple(pg, cell, fill to label)
    }
    val pageBar = LinearLayout(context).apply {
        background = Ui.box(p.track, dp(20))
        val pad = dp(6)
        segs.forEachIndexed { i, (_, cell, fl) ->
            cell.addView(fl.first, FrameLayout.LayoutParams(-1, -1).apply { setMargins(if (i == 0) pad else pad / 2, pad, if (i == segs.lastIndex) pad else pad / 2, pad) })
            addView(cell, LinearLayout.LayoutParams(0, -1, 1f))
        }
    }
    val clear = button(false, { if (page == TripsPage.TRIPS) tr("Clear trips", "ล้างทริป") else tr("Clear charging", "ล้างชาร์จ") }) {
        val pg = page
        val a = tripsClearAsk(pg, TripRecorder.trips(context).size, ChargeLog.charges(context).size)
        if (a == null) setStatus(tr("${pg.label}: nothing to clear", "${pg.label}: ไม่มีให้ล้าง"))
        else ask(a.title, a.body, a.ok) { if (pg == TripsPage.TRIPS) TripRecorder.clearAll(context) else ChargeLog.clear(context); setStatus(tr("${pg.label}: cleared", "${pg.label}: ล้างแล้ว")) }
    }

    refresh += {
        if (tab == MainActivity.Tab.TRIPS) { // re-read the store only while this screen is open
            val trips = TripRecorder.trips(context); val charges = ChargeLog.charges(context); val now = System.currentTimeMillis()
            val day = TripStore.startOfDay(now); val mon = TripStore.startOfMonth(now)
            segs.forEach { (pg, _, fl) ->
                val on = pg == page
                fl.first.background = if (on) Ui.box(p.on, dp(14)) else null
                fl.second.setTextColor(if (on) p.onInk else p.muted)
                fl.second.text = pg.tabText(if (pg == TripsPage.TRIPS) trips.size else charges.size)
            }
            if (page == TripsPage.TRIPS) {
                today.text = totalText(tr("Today", "วันนี้"), TripStore.totals(trips, day)); month.text = totalText(tr("This month", "เดือนนี้"), TripStore.totals(trips, mon))
            } else {
                today.text = chargeTotalText(tr("Today", "วันนี้"), charges, day); month.text = chargeTotalText(tr("This month", "เดือนนี้"), charges, mon)
            }
            val s = "$page:${trips.size}:${trips.firstOrNull()?.id}:${charges.size}:${charges.firstOrNull()?.startMs}"
            if (s != sig) { // rebuild only on a change, so the list keeps its scroll position
                val turned = !sig.startsWith("$page:"); sig = s; rows.removeAllViews()
                if (page == TripsPage.CHARGES) {
                    if (charges.isEmpty()) rows.addView(Ui.text(context, tr("No charging history yet", "ยังไม่มีประวัติชาร์จ"), 24f, p.muted).apply { setPadding(dp(22), dp(16), 0, 0) })
                    charges.forEach { ch -> rows.addView(line {
                        background = Ui.box(p.tonal, dp(20)); setPadding(dp(22), 0, dp(22), 0)
                        addView(Ui.text(context, "${dateFmt.format(java.util.Date(ch.startMs))} → ${dateFmt.format(java.util.Date(ch.endMs))}", 24f, p.muted), lp(0, -2, 1f))
                        addView(Ui.text(context, "${f1(ch.fromPct)}→${f1(ch.toPct)}%  ~${f1(ch.kwh)} kWh", 24f, p.ink, bold = true), lp(-2, -2))
                    }, lp(-1, 66, top = 6)) }
                } else {
                    if (trips.isEmpty()) rows.addView(Ui.text(context, tr("No trips yet", "ยังไม่มีทริป"), 24f, p.muted).apply { setPadding(dp(22), dp(16), 0, 0) })
                    trips.forEach { t -> rows.addView(col {
                        background = Ui.box(p.tonal, dp(20)); setPadding(dp(22), 0, dp(22), 0)
                        addView(line {
                            addView(Ui.text(context, dateFmt.format(java.util.Date(t.id)), 24f, p.muted), lp(190, -2))
                            addView(Ui.text(context, tr("${f1(t.km)} km", "${f1(t.km)} กม."), 27f, p.ink, bold = true), lp(0, -2, 1f))
                            addView(Ui.text(context, listOfNotNull(
                                if (t.soc0 != null && t.soc1 != null) "${"%.1f".format(t.soc0)}→${"%.1f".format(t.soc1)}%" else null,
                                t.kwh?.let { "${f1(it)} kWh" }, t.per100?.let { tr("${f1(it)}/100km", "${f1(it)}/100กม.") }, t.cost?.let { money(it) }).joinToString("  "), 24f, p.ink), lp(-2, -2))
                        }, lp(-1, 66))
                        if (t.flowSecs != null && t.flowLine != null) { // older trips have no timeline and keep the one-line row
                            addView(flowBar(t.flowLine), lp(-1, 10))
                            addView(Ui.text(context, FlowTimeline.summary(t.flowSecs), 22f, p.muted), lp(-1, -2, top = 4))
                            setPadding(dp(22), 0, dp(22), dp(12))
                        }
                        setOnClickListener {
                            ask(tr("Delete this trip?", "ลบทริปนี้?"), tr("${dateFmt.format(java.util.Date(t.id))}  ${f1(t.km)} km", "${dateFmt.format(java.util.Date(t.id))}  ${f1(t.km)} กม."), tr("Delete", "ลบ")) { TripRecorder.delete(context, t.id); setStatus(tr("Trips: deleted", "ทริป: ลบแล้ว")) }
                        }
                    }, lp(-1, -2, top = 6)) }
                }
                if (turned) list.scrollTo(0, 0)
            }
        }
    }

    addView(col { // left: which list, its totals, then the list with all the remaining height
        addView(line {
            addView(pageBar, lp(460, -1))
            addView(View(context), lp(0, 1, 1f))
            addView(clear, lp(220, -1, left = 8))
        }, lp(-1, 64))
        addView(col { addView(today, lp(-1, 36)); addView(month, lp(-1, 36)) }, lp(-1, -2, top = 6))
        addView(list, lp(-1, 0, 1f, top = 4))
    }, lp(0, -1, 1f))
    addView(ScrollView(context).apply { addView(col { // right: trip controls and owner rows
        addView(switchRow(tr("Automatic trips", "ทริปอัตโนมัติ"), { Prefs.tripAuto(context) }) { Prefs.setTripAuto(context, !Prefs.tripAuto(context)) }, lp(-1, 60))
        addView(line {
            addView(button(false, { if (TripRecorder.isActive()) tr("End trip", "จบทริป") else tr("Start trip", "เริ่มทริป") }, { if (TripRecorder.isActive()) tr("${f1(TripRecorder.liveKm())} km", "${f1(TripRecorder.liveKm())} กม.") else "" }) {
                setStatus(if (TripRecorder.isActive()) TripRecorder.end(context, "manual") else TripRecorder.start(context, false, "manual"))
            }, lp(0, -1, 1f))
            addView(button(false, { tr("Electricity", "ค่าไฟ") }, { Prefs.elecPrice(context).let { if (it > 0) "${"%.2f".format(it)} ฿/kWh" else tr("Not set", "ยังไม่ตั้ง") } }) { askElecPrice() }, lp(0, -1, 1f, left = 8))
        }, lp(-1, 76, top = 8))
        owner(OwnerRow.TELEGRAM) { switchRow("ส่งสรุปทริปเข้า Telegram", { Prefs.tgNotify(context) }) { Prefs.setTgNotify(context, !Prefs.tgNotify(context)) } }?.let { addView(it, lp(-1, 60, top = 8)) }
        owner(OwnerRow.PARKING_TG) { switchRow("ส่งที่จอดไป Telegram", { Prefs.tgParking(context) }) {
            val on = !Prefs.tgParking(context)
            Prefs.setTgParking(context, on)
            if (!on) {
                Tg.revokeParking(context)
                setStatus("ปิดแชร์ที่จอดแล้ว · เรียกคืนข้อความที่ส่งแล้วหรือกำลังส่งไม่ได้")
            }
        } }?.let { addView(it, lp(-1, 60, top = 8)) }
        if (!Edition.PUBLIC) addView(line { // owner: last parked point (own prefs file, never logged)
            addView(col {
                val txt = Ui.text(context, "", 24f, p.ink).apply { maxLines = 3; ellipsize = TextUtils.TruncateAt.END; setPadding(dp(22), 0, 0, 0) }
                refresh += { if (tab == MainActivity.Tab.TRIPS) txt.text = parkedText(ParkedCar.state(context)) }
                addView(txt, lp(-1, -2))
                addView(line {
                    addView(button(false, { "ลบจุดจอด" }) {
                        if (ParkedCar.state(context).point == null && ParkedCar.state(context).failedAtMs == null) setStatus("จุดจอด: ไม่มีให้ลบ")
                        else ask("ลบจุดจอดรถ?", "ลบในรถนี้ และลิงก์ที่ยังไม่ได้ส่ง (ข้อความที่ส่งไปแล้วยังอยู่)", "ลบ") { ParkedCar.clear(context); Tg.revokeParking(context); setStatus("จุดจอด: ลบแล้ว") }
                    }, lp(0, -1, 1f))
                    addView(button(false, { "เปิดใน Maps" }) { // view only: a geo: search, no route change
                        val pt = ParkedCar.state(context).point
                        setStatus(if (pt == null) "จุดจอด: ยังไม่มี" else VoiceTools.maps(context, "geo:${pt.lat},${pt.lon}?q=${pt.lat},${pt.lon}", "จุดจอด: เปิดใน Maps แล้ว") {})
                    }, lp(0, -1, 1f, left = 8))
                }, lp(-1, 76, top = 6))
            }, lp(0, -2, 1f))
        }, lp(-1, -2, top = 8))
    }) }, lp(680, -1, left = 24))
}

/** Trip timeline bar: one block per run of equal [FlowTimeline] letters; regen = accent (the point of the bar), drive = ink, coast = muted,
 *  stop/unknown = line; palette tones only, since green, amber and red are reserved for status (PRODUCT.md). */
private fun MainActivity.flowBar(letters: String) = line {
    background = Ui.box(p.line, dp(5)); clipToOutline = true
    Regex("(.)\\1*").findAll(letters).forEach { m ->
        val color = when (m.value[0]) { 'R' -> p.on; 'D' -> p.ink; 'C' -> p.muted; else -> p.line }
        addView(View(context).apply { setBackgroundColor(color) }, lp(0, -1, m.value.length.toFloat()))
    }
}

internal fun MainActivity.f1(x: Double) = "%.1f".format(java.util.Locale.US, x)

internal fun MainActivity.money(x: Double) = "฿" + "%.0f".format(java.util.Locale.US, x)

/** Pure text for the owner's parked-point row: a missing fix is said, and an older point is dated, never passed off as this stop. */
internal fun parkedText(s: ParkedCar.State, fmt: java.text.DateFormat = java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale("th"))): String {
    val p = s.point
    val at = p?.let { fmt.format(java.util.Date(it.atMs)) }
    return when {
        p == null && s.failedAtMs == null -> "จุดจอดที่บันทึกไว้: ยังไม่มี"
        p == null -> "จุดจอดที่บันทึกไว้: ไม่มีพิกัดตอนดับรถ ${fmt.format(java.util.Date(s.failedAtMs!!))}"
        s.failedAtMs != null -> "ไม่มีพิกัดของครั้งล่าสุด · จุดจอดที่บันทึกไว้ $at (ไม่ใช่ที่จอดครั้งนี้) ${"%.5f".format(java.util.Locale.US, p.lat)}, ${"%.5f".format(java.util.Locale.US, p.lon)}"
        else -> "จุดจอดที่บันทึกไว้ $at ${"%.5f".format(java.util.Locale.US, p.lat)}, ${"%.5f".format(java.util.Locale.US, p.lon)}"
    }
}
