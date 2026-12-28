package app.ojapp

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout

/** #34/#42: EV charging stations list (up to 30 nearest, AC/DC filter) + detail panel + Google Maps navigation. */
internal fun MainActivity.evView() = screen {
    val dcBg = 0xFFFFC94A.toInt()
    val dcInk = 0xFF2A1E00.toInt()
    val acBg = 0xFF7FD99A.toInt()
    val acInk = 0xFF06260F.toInt()

    val filterOpts = listOf(EvFilter.ALL, EvFilter.AC, EvFilter.DC)
    val filterParts = filterOpts.map { opt ->
        val label = Ui.text(context, opt.label, 24f, p.muted, bold = true).apply { gravity = Gravity.CENTER }
        val fill = FrameLayout(context).apply { addView(label, FrameLayout.LayoutParams(-1, -1)) }
        val cell = FrameLayout(context).apply {
            setOnClickListener {
                if (Prefs.evFilter(context) != opt) {
                    Prefs.setEvFilter(context, opt)
                    EvStations.onFilterChanged(context, opt)
                    update()
                }
            }
        }
        Triple(opt, cell, fill to label)
    }
    val filterBar = LinearLayout(context).apply {
        background = Ui.box(p.track, dp(20))
        val pad = dp(6)
        filterParts.forEachIndexed { idx, (_, cell, fl) ->
            cell.addView(fl.first, FrameLayout.LayoutParams(-1, -1).apply {
                setMargins(if (idx == 0) pad else pad / 2, pad, if (idx == 2) pad else pad / 2, pad)
            })
            addView(cell, LinearLayout.LayoutParams(0, -1, 1f))
        }
    }
    val showFilter = { current: EvFilter ->
        filterParts.forEach { (opt, _, fl) ->
            val active = opt == current
            fl.first.background = if (active) Ui.box(p.on, dp(14)) else null
            fl.second.setTextColor(if (active) p.onInk else p.muted)
        }
    }

    val statusBar = Ui.text(context, "", 24f, p.ink, bold = true).apply {
        maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(18), dp(8), dp(18), dp(8))
    }
    val rows = col {}
    val rankTv = Ui.text(context, "", 24f, p.muted)
    val nameTv = Ui.text(context, "", 28f, p.ink, bold = true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
    val addrTv = Ui.text(context, "", 24f, p.muted).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
    val chipsBox = col {}
    val availTv = Ui.text(context, "", 24f, p.ink, bold = true)
    val metaTv = Ui.text(context, "", 24f, p.muted).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    val navBtn = Ui.text(context, "นำทางด้วย Google Maps", 28f, p.onInk, bold = true).apply {
        gravity = Gravity.CENTER
        background = Ui.box(p.on, dp(18))
    }

    var evSig = ""
    refresh += {
        if (tab == MainActivity.Tab.EV) {
            val on = Prefs.evStations(context)
            val filter = Prefs.evFilter(context)
            showFilter(filter)
            val snap = EvStations.snapshot
            val now = System.currentTimeMillis()
            val lat = EvStations.liveLat; val lon = EvStations.liveLon
            val filtered = if (on) EvStations.filterStations(snap.stations, filter) else emptyList()
            val shown = EvStations.nearest(filtered, lat, lon, EvStations.LIST_LIMIT)
            val sel = shown.firstOrNull { it.id == selectedEvId } ?: shown.firstOrNull()
            selectedEvId = sel?.id

            val stText = EvStations.statusText(snap, on, lat != null, now)
            val emptyFilterMsg = if (on && snap.stations.isNotEmpty() && shown.isEmpty()) EvStations.emptyFilterText(filter) else null
            if (!on) {
                statusBar.text = "เปิดสวิตช์ด้านบนเพื่อค้นหาสถานีชาร์จใกล้รถ"
                statusBar.setTextColor(p.muted); statusBar.background = Ui.box(p.track, dp(14))
                statusBar.visibility = View.VISIBLE
            } else if (snap.state != EvStations.State.OK && stText != null) {
                val warn = snap.state == EvStations.State.NO_NET || snap.state == EvStations.State.ERROR || snap.state == EvStations.State.EMPTY
                statusBar.text = stText
                statusBar.setTextColor(if (warn) p.warnInk else p.ink)
                statusBar.background = Ui.box(if (warn) p.warnBg else p.track, dp(14))
                statusBar.visibility = View.VISIBLE
            } else if (emptyFilterMsg != null) {
                statusBar.text = emptyFilterMsg
                statusBar.setTextColor(p.warnInk); statusBar.background = Ui.box(p.warnBg, dp(14))
                statusBar.visibility = View.VISIBLE
            } else {
                statusBar.visibility = View.GONE
            }

            val sig = "$on:${filter.name}:${snap.version}:${sel?.id}:${lat?.let { "%.3f".format(java.util.Locale.US, it) }}:${lon?.let { "%.3f".format(java.util.Locale.US, it) }}"
            if (sig != evSig) {
                evSig = sig
                rows.removeAllViews()
                shown.forEachIndexed { idx, s ->
                    rows.addView(line {
                        background = if (s.id == sel?.id) Ui.box(p.track, dp(18), dp(3), p.on) else Ui.box(p.track, dp(18))
                        setPadding(dp(18), dp(4), dp(20), dp(4))
                        val kind = Ui.text(context, if (s.dc) "DC" else "AC", 24f, if (s.dc) dcInk else acInk, bold = true).apply {
                            gravity = Gravity.CENTER; background = Ui.box(if (s.dc) dcBg else acBg, dp(12))
                        }
                        addView(kind, lp(78, 40))
                        // one line (name, then brand/address muted): two lines were clipped in the car's 540 px window
                        val name = s.name.ifBlank { s.brand }
                        addView(Ui.text(context, name, 26f, p.ink, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, lp(0, -2, 1f, left = 18))
                        val sub = s.brand.ifBlank { s.address }
                        if (sub.isNotBlank() && sub != name) addView(Ui.text(context, sub, 22f, p.muted).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; maxWidth = dp(260) }, lp(-2, -2, left = 14))
                        addView(Ui.text(context, EvStations.formatDist(s.distKm), 28f, p.ink, bold = true).apply { gravity = Gravity.END }, lp(130, -2, left = 12))
                        addView(Ui.text(context, EvStations.formatKw(s.maxKw), 24f, p.muted).apply { gravity = Gravity.END }, lp(150, -2, left = 10))
                        setOnClickListener { selectedEvId = s.id; update() }
                    }, lp(-1, 64, top = if (idx == 0) 0 else 6))
                }

                chipsBox.removeAllViews()
                if (sel != null) {
                    val idx = shown.indexOfFirst { it.id == sel.id }.coerceAtLeast(0)
                    rankTv.text = if (idx == 0) "ใกล้ที่สุด" else "อันดับที่ ${idx + 1}"
                    nameTv.text = if (sel.brand.isNotBlank() && !sel.name.contains(sel.brand, ignoreCase = true)) "${sel.brand} · ${sel.name}" else sel.name.ifBlank { sel.brand }
                    addrTv.text = sel.address.ifBlank { "${"%.5f".format(java.util.Locale.US, sel.lat)}, ${"%.5f".format(java.util.Locale.US, sel.lon)}" }
                    val chips = EvStations.connectorChips(sel.connectors)
                    chipsBox.visibility = if (chips.isEmpty()) View.GONE else View.VISIBLE
                    chips.chunked(2).forEachIndexed { rowIdx, pair ->
                        chipsBox.addView(line {
                            pair.forEachIndexed { ci, (_, label) ->
                                addView(Ui.text(context, label, 24f, p.ink).apply {
                                    background = Ui.box(p.tonal, dp(10))
                                    setPadding(dp(12), dp(6), dp(12), dp(6))
                                    maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                                }, lp(-2, -2, left = if (ci == 0) 0 else 8))
                            }
                        }, lp(-1, -2, top = if (rowIdx == 0) 0 else 8))
                    }
                    availTv.visibility = View.VISIBLE
                    navBtn.visibility = View.VISIBLE
                    navBtn.setOnClickListener { startEvNav(sel) }
                } else {
                    rankTv.text = "สถานีชาร์จ"
                    nameTv.text = when {
                        !on -> "ยังไม่ได้เปิดใช้งาน"
                        emptyFilterMsg != null -> emptyFilterMsg
                        else -> stText ?: "กำลังรอข้อมูล"
                    }
                    addrTv.text = when {
                        !on -> "เปิดสวิตช์ด้านบนเพื่อค้นหาสถานีและปักหมุดบนหน้าปัด"
                        emptyFilterMsg != null -> "ลองเปลี่ยนตัวกรองเป็น ทั้งหมด หรือชนิดอื่น"
                        else -> "เมื่อพบสถานีจะแสดงรายละเอียดและปุ่มนำทางที่นี่"
                    }
                    chipsBox.visibility = View.GONE
                    availTv.visibility = View.GONE
                    navBtn.visibility = View.GONE
                }
            }
            // outside the sig gate: the fetch result must show while parked, and availFor refetches when stale
            if (sel != null) availTv.text = EvStations.availFor(context, sel.avail)
            metaTv.text = if (sel != null) (stText ?: "") else ""
        }
    }

    addView(col {
        addView(line {
            addView(Ui.text(context, "ค้นหาสถานีชาร์จใกล้รถ", 27f, p.ink, bold = true), lp(0, -2, 1f))
            addView(switch("สถานีชาร์จ", true, { Prefs.evStations(context) }) { on ->
                Prefs.setEvStations(context, on)
                EvStations.onSwitchChanged(context, on)
                if (on) { askedFine = false; askedBg = false; ensureGaugeLocation() }
                NavBridge.poke()
            }, lp(232, 66))
        }, lp(-1, 66))
        addView(line {
            addView(Ui.text(context, "ป้ายสถานีชาร์จบน Google Maps", 22f, p.ink), lp(0, -2, 1f))
            addView(switch("ป้ายบนแผนที่", true, { Prefs.evMapsBadges(context) }) { on -> Prefs.setEvMapsBadges(context, on); EvStations.onSwitchChanged(context, Prefs.evStations(context)) }, lp(232, 66))
        }, lp(-1, 66))
        addView(filterBar, lp(-1, 64, top = 8))
        addView(statusBar, lp(-1, -2, top = 8))
        addView(android.widget.ScrollView(context).apply { addView(rows) }, lp(-1, 0, 1f, top = 8)) // up to 30 rows scroll cleanly
    }, lp(0, -1, 1f))

    addView(col {
        addView(col {
            background = Ui.box(p.track, dp(22)); setPadding(dp(20), dp(12), dp(20), dp(12))
            // details scroll; the nav button stays pinned below them so it is always visible
            addView(android.widget.ScrollView(context).apply {
                addView(col {
                    addView(rankTv, lp(-1, -2))
                    addView(nameTv, lp(-1, -2, top = 4))
                    addView(addrTv, lp(-1, -2, top = 4))
                    addView(chipsBox, lp(-1, -2, top = 8))
                    addView(availTv, lp(-1, -2, top = 8))
                    addView(metaTv, lp(-1, -2, top = 8))
                })
            }, lp(-1, 0, 1f))
            addView(navBtn, lp(-1, 64, top = 8))
        }, lp(-1, -1))
    }, lp(520, -1, left = 24))
}

private fun MainActivity.mapsNavIntent(lat: Double, lon: Double): Intent {
    val pkg = LauncherTap.pickMaps(this) ?: BatteryProvider.MAPS_AUTO // may be the only Maps; if missing too, fail as "not found", never open the https link in a browser
    return Intent(Intent.ACTION_VIEW, Uri.parse(EvStations.navUri(lat, lon))).apply {
        setPackage(pkg)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

/**
 * A confirmed P button (parking-select): the same Maps launch as an EV station. The navigation is marked and the route destination set only
 * after Maps started; a missing or forbidden Maps says so and leaves the current route alone. [RouteLine] never searches parking around it.
 */
internal fun MainActivity.startParkingNav(lot: Parking.Lot): Boolean =
    Parking.handOff(lot, { startActivity(mapsNavIntent(it.lat, it.lon)); true }) {
        LauncherTap.markNav() // #83
        RouteLine.setDest(this, it.lat, it.lon, "parking")
    }.also { if (!it) setStatus("ไม่พบ Google Maps") }

internal fun MainActivity.startEvNav(s: EvStation) {
    EvStations.log(this, linkedMapOf("nav" to s.name, "lat" to s.lat, "lon" to s.lon))
    val i = mapsNavIntent(s.lat, s.lon)
    try {
        startActivity(i)
        LauncherTap.markNav() // #83
        RouteLine.setDest(this, s.lat, s.lon, "ev") // #25
    } catch (_: ActivityNotFoundException) {
        setStatus("ไม่พบ Google Maps")
    }
}

internal fun MainActivity.evHint(): String {
    val on = Prefs.evStations(this)
    val filter = Prefs.evFilter(this)
    val all = EvStations.snapshot.stations
    val n = EvStations.filterStations(all, filter).size
    return when {
        !on -> "ปิดอยู่ · เปิดสวิตช์เพื่อหาสถานี"
        all.isNotEmpty() -> if (filter == EvFilter.ALL) "เปิด · $n สถานี" else "เปิด · $n สถานี (${filter.label})"
        else -> EvStations.statusText(EvStations.snapshot, true, EvStations.liveLat != null, System.currentTimeMillis()) ?: "เปิด"
    }
}
