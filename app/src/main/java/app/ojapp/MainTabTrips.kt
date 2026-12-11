package app.ojapp

import android.text.TextUtils
import android.widget.LinearLayout

/** #33 trips on the left, #31/#32 floating windows and the bubble on the right. */
internal fun MainActivity.tripView() = screen {
    orientation = LinearLayout.VERTICAL
    addView(line {
        val today = Ui.text(context, "", 26f, p.ink, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        val month = Ui.text(context, "", 26f, p.ink, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        val rows = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val dateFmt = java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale("th"))
        var sig = ""
        fun totalText(label: String, t: TripStore.Totals) = "$label  ${t.count} ทริป  ${f1(t.km)} กม.  ${f1(t.kwh)} kWh  ${money(t.cost)}"
        refresh += {
            if (tab == MainActivity.Tab.TRIPS) { // re-read the store only while this screen is open
                val trips = TripRecorder.trips(context); val now = System.currentTimeMillis()
                today.text = totalText("วันนี้", TripStore.totals(trips, TripStore.startOfDay(now)))
                month.text = totalText("เดือนนี้", TripStore.totals(trips, TripStore.startOfMonth(now)))
                val charges = ChargeLog.charges(context)
                val s = "${trips.size}:${trips.firstOrNull()?.id}:${charges.size}:${charges.firstOrNull()?.startMs}"
                if (s != sig) { // rebuild only on a change, so the list keeps its scroll position
                    sig = s; rows.removeAllViews()
                    if (trips.isEmpty() && charges.isEmpty()) rows.addView(Ui.text(context, "ยังไม่มีทริป", 24f, p.muted).apply { setPadding(dp(22), dp(16), 0, 0) })
                    if (charges.isNotEmpty()) rows.addView(Ui.text(context, "ชาร์จ", 26f, p.ink, bold = true).apply { setPadding(dp(22), dp(10), 0, 0) })
                    charges.forEach { ch -> rows.addView(line {
                        background = Ui.box(p.tonal, dp(20)); setPadding(dp(22), 0, dp(22), 0)
                        addView(Ui.text(context, "${dateFmt.format(java.util.Date(ch.startMs))} → ${dateFmt.format(java.util.Date(ch.endMs))}", 24f, p.muted), lp(0, -2, 1f))
                        addView(Ui.text(context, "${f1(ch.fromPct)}→${f1(ch.toPct)}%  ~${f1(ch.kwh)} kWh", 24f, p.ink, bold = true), lp(-2, -2))
                    }, lp(-1, 66, top = 6)) }
                    trips.forEach { t -> rows.addView(line {
                        background = Ui.box(p.tonal, dp(20)); setPadding(dp(22), 0, dp(22), 0)
                        addView(Ui.text(context, dateFmt.format(java.util.Date(t.id)), 24f, p.muted), lp(190, -2))
                        addView(Ui.text(context, "${f1(t.km)} กม.", 27f, p.ink, bold = true), lp(0, -2, 1f))
                        addView(Ui.text(context, listOfNotNull(
                            if (t.soc0 != null && t.soc1 != null) "${"%.1f".format(t.soc0)}→${"%.1f".format(t.soc1)}%" else null,
                            t.kwh?.let { "${f1(it)} kWh" }, t.per100?.let { "${f1(it)}/100กม." }, t.cost?.let { money(it) }).joinToString("  "), 24f, p.ink), lp(-2, -2))
                        setOnClickListener {
                            ask("ลบทริปนี้?", "${dateFmt.format(java.util.Date(t.id))}  ${f1(t.km)} กม.", "ลบ") { TripRecorder.delete(context, t.id); setStatus("ทริป: ลบแล้ว") }
                        }
                    }, lp(-1, 66, top = 6)) }
                }
            }
        }
        addView(col {
            addView(line { // auto switch beside the two totals lines
                addView(col { addView(today, lp(-1, 40)); addView(month, lp(-1, 40)) }, lp(0, -2, 1f))
                addView(line { addView(Ui.text(context, "อัตโนมัติ", 27f, p.ink, bold = true), lp(0, -2, 1f)); addView(switch("ทริปอัตโนมัติ", true, { Prefs.tripAuto(context) }) { on -> Prefs.setTripAuto(context, on) }, lp(232, -1)) }, lp(440, 60, left = 20))
            }, lp(-1, 80))
            addView(line {
                addView(button(false, { if (TripRecorder.isActive()) "จบทริป" else "เริ่มทริป" }, { if (TripRecorder.isActive()) "${f1(TripRecorder.liveKm())} กม." else "" }) {
                    setStatus(if (TripRecorder.isActive()) TripRecorder.end(context, "manual") else TripRecorder.start(context, false, "manual"))
                }, lp(0, -1, 1f))
                addView(button(false, { "ค่าไฟ" }, { Prefs.elecPrice(context).let { if (it > 0) "${"%.2f".format(it)} ฿/kWh" else "ยังไม่ตั้ง" } }) { askElecPrice() }, lp(0, -1, 1f, left = 8))
                addView(button(false, { "ล้างทั้งหมด" }) {
                    val n = TripRecorder.trips(context).size; val m = ChargeLog.charges(context).size
                    if (n + m == 0) setStatus("ทริป: ไม่มีให้ล้าง") else ask("ล้างทริปทั้งหมด?", "ลบ $n ทริป $m ชาร์จ ลบแล้วกู้คืนไม่ได้", "ล้างทั้งหมด") { TripRecorder.clearAll(context); ChargeLog.clear(context); setStatus("ทริป: ล้างแล้ว") }
                }, lp(0, -1, 1f, left = 8))
            }, lp(-1, 76, top = 6))
            owner(OwnerRow.TELEGRAM) { switchRow("ส่งสรุปทริปเข้า Telegram", { Prefs.tgNotify(context) }) { Prefs.setTgNotify(context, !Prefs.tgNotify(context)) } }?.let { addView(it, lp(-1, 60, top = 6)) }
            addView(android.widget.ScrollView(context).apply { addView(rows) }, lp(-1, 0, 1f, top = 4))
        }, lp(0, -1, 1f))
    }, LinearLayout.LayoutParams(-1, 0, 1f))
}

internal fun MainActivity.f1(x: Double) = "%.1f".format(java.util.Locale.US, x)

internal fun MainActivity.money(x: Double) = "฿" + "%.0f".format(java.util.Locale.US, x)
