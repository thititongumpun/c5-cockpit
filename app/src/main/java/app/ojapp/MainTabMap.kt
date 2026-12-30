package app.ojapp

import android.view.View
private val RANGE_LABELS get() = listOf(tr("Near", "ใกล้"), tr("Normal", "ปกติ"), tr("Wide", "กว้าง"))

internal fun MainActivity.mapView() = screen {
        column(tr("Cluster map", "แผนที่บนหน้าปัด"), 0,
            switchRow(tr("Full screen at start", "เต็มจอเมื่อขึ้นรถ"), { Prefs.gaugeMapFullOnStart(context) }) {
                val on = !Prefs.gaugeMapFullOnStart(context)
                Prefs.setGaugeMapFullOnStart(context, on)
                if (on) {
                    askedFine = false
                    askedBg = false
                    ensureGaugeLocation()
                }
                NavBridge.poke()
                setStatus(if (on) tr("Cluster map will open full screen when you get in", "เปิดแผนที่หน้าปัดเต็มจอเมื่อขึ้นรถ") else tr("Automatic full screen off", "ปิดการเปิดเต็มจออัตโนมัติ"))
            },
            // Google's cluster map with our turn sign over it; off = the map we draw
            showWhen({ GoogleCluster.available(this@mapView) }, switchRow(tr("Google map", "แผนที่ Google"), { Prefs.googleMap(context) }) {
                val on = !Prefs.googleMap(context)
                Prefs.setGoogleMap(context, on); MapSpikeService.googleChanged()
                setStatus(if (on) tr("Cluster uses Google map", "หน้าปัดใช้แผนที่ Google") else tr("Cluster uses the C5 App map", "หน้าปัดใช้แผนที่ของ C5 App"))
            }),
            // owner 2026-12-28: rows that only change the map we draw show only while that map is the one in use
            ownMapOnly(switchRow(tr("Offline map", "แผนที่ออฟไลน์"), { Prefs.offlineMap(context) }) { updateFlow.toggleOfflineMap() }),
            ownMapOnly(button(false, { tr("Update map", "อัปเดตแผนที่") }, { OfflineMap.thaiDate(OfflineMap.current(context)?.name) ?: tr("No map yet", "ยังไม่มีแผนที่") }) { updateFlow.checkMapUpdate(true) }), // #66: tap = check now
            button(false, { tr("Set Home here", "Home = ตรงนี้") }, { if (Prefs.home(context) == null) "not set" else "set" }) { setHomeHere() },
            ownMapOnly(button(false, { tr("Car icon on map", "ไอคอนรถบนแผนที่") }, { CarIcon.NAMES[Prefs.carIcon(context)] ?: tr("Arrow", "ลูกศร") }) { carIcon.show() }),
            ownMapOnly(button(false, { tr("Map view range", "ระยะมองแผนที่") }, { RANGE_LABELS[Prefs.mapRange(context)] }) {
                val v = (Prefs.mapRange(context) + 1) % RANGE_LABELS.size; Prefs.setMapRange(context, v); MapSpikeService.rangeChanged(); setStatus(tr("Map view range: ${RANGE_LABELS[v]}", "ระยะมองแผนที่: ${RANGE_LABELS[v]}"))
            }),
            // parking-osm: licence and source of the offline lots shown when TomTom has none (the map credits OpenStreetMap while they are drawn)
            owner(OwnerRow.PARKING_OSM) { button(false, { "ที่จอดรถ OpenStreetMap" }, { "สัญญาอนุญาต" }) { ask("ข้อมูลที่จอดรถ OpenStreetMap", osmNotice(), "ปิด") {} } },
            // plan 107: background of the junction picture; the page reads it on the next GPS fix
            owner(OwnerRow.JUNCTION_BG) { ownMapOnly(button(false, { "ภาพทางแยก" }, { junctionBgLabel(Prefs.junctionBg(context)) }) {
                val v = when (Prefs.junctionBg(context)) { "tiles" -> "google"; "google" -> "off"; else -> "tiles" }
                Prefs.setJunctionBg(context, v); setStatus("ภาพทางแยก: ${junctionBgLabel(v)}")
            }) },
        )
        column(tr("Navigation app", "แอปนำทาง"), 40,
            // parking-select: the driver map's P1..P5 for the confirmed destination, same order and numbers; shown only while it has lots
            *(if (Edition.shows(OwnerRow.PARKING_PICK)) parkingButtons() else emptyList()).toTypedArray(),
            // owner 2026-12-13: which Maps the map buttons open (launcher card, dock, ⌂, voice, EV, gesture); the other one is used when this one is not installed
            showWhen({ twoMaps() }, button(false, { tr("Map buttons open", "ปุ่มแผนที่เปิด") }, { if (Prefs.mapsAuto(context)) "Maps Automotive" else "Google Maps" }) {
                val on = !Prefs.mapsAuto(context); Prefs.setMapsAuto(context, on)
                val app = if (on) "Maps Automotive" else "Google Maps"
                setStatus(tr("Map buttons open $app", "ปุ่มแผนที่เปิด $app"))
            }),
        )
        val nav = getChildAt(childCount - 1) // title without rows: hidden, its place kept
        refresh += { nav.visibility = if (parkShown.isNotEmpty() || twoMaps()) View.VISIBLE else View.INVISIBLE }
    addView(View(context), lp(0, -1, 1f, left = 40))
}

private fun MainActivity.showWhen(on: () -> Boolean, v: View): View { refresh += { v.visibility = if (on()) View.VISIBLE else View.GONE }; return v }
private fun MainActivity.ownMapOnly(v: View) = showWhen({ !GoogleCluster.wanted(this) }, v)
/** A choice only while phone Maps and Maps Automotive are both installed. */
private fun MainActivity.twoMaps() = LauncherTap.mapsOrder(true).filter { packageManager.getLaunchIntentForPackage(it) != null }.let { BatteryProvider.MAPS_AUTO in it && it.size > 1 }

private fun junctionBgLabel(v: String) = when (v) { "google" -> "Google"; "off" -> "ปิด"; else -> "แผนที่เรา" }

/** The extract's licence and source lines (no generator / column lines); the asset is owner-only. */
private fun MainActivity.osmNotice(): String = try {
    assets.open(OsmParking.ASSET).use(OsmParking::notice).lines().filterNot { it.startsWith("Generator") || it.startsWith("Columns") }.joinToString("\n").ifBlank { null }
} catch (_: Throwable) { null } ?: "ไม่พบไฟล์ข้อมูลที่จอดรถ"

/**
 * P1..P5 buttons bound to [Parking.visible] through [MainActivity.refresh]: each pass takes the published list, so a replacement list with the
 * same coordinates redraws too (identity, not equality). A tap captures the list it was drawn from and asks; "นำทาง" hands that same
 * list and index to [Parking.confirm], which re-checks it just before Maps starts.
 */
private fun MainActivity.parkingButtons(): List<View> {
    val rows = (0 until Parking.MAX_LOTS).map { i ->
        button(false, { parkShown.getOrNull(i)?.let { "P${i + 1}" } ?: "" }, { parkShown.getOrNull(i)?.name.orEmpty() }) {
            val snapshot = parkShown // the list this tap was drawn from: Parking.confirm re-checks exactly it, never a newer one
            val lot = Parking.choice(snapshot, i)
            if (lot == null) setStatus("รายการที่จอดเปลี่ยนแล้ว")
            else ask("เปลี่ยนปลายทางเป็น P${i + 1}?", lot.name, "นำทาง") { // cancel and Back do nothing
                var asked = false
                if (!Parking.confirm(snapshot, i) { asked = true; startParkingNav(it) } && !asked) setStatus("รายการที่จอดเปลี่ยนแล้ว")
            }
        }
    }
    refresh.add(0) { parkShown = Parking.visible } // before the buttons read it
    refresh += { rows.forEachIndexed { i, r -> r.visibility = if (i < parkShown.size) View.VISIBLE else View.GONE } }
    return rows
}
