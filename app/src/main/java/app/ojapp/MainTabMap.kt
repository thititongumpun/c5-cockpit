package app.ojapp

import android.view.View
private val RANGE_LABELS = listOf("ใกล้", "ปกติ", "กว้าง")

internal fun MainActivity.mapView() = screen {
        column("แผนที่บนหน้าปัด", 0,
            switchRow("เต็มจอเมื่อขึ้นรถ", { Prefs.gaugeMapFullOnStart(context) }) {
                val on = !Prefs.gaugeMapFullOnStart(context)
                Prefs.setGaugeMapFullOnStart(context, on)
                if (on) {
                    askedFine = false
                    askedBg = false
                    ensureGaugeLocation()
                }
                NavBridge.poke()
                setStatus(if (on) "เปิดแผนที่หน้าปัดเต็มจอเมื่อขึ้นรถ" else "ปิดการเปิดเต็มจออัตโนมัติ")
            },
            switchRow("แผนที่ออฟไลน์", { Prefs.offlineMap(context) }) { updateFlow.toggleOfflineMap() },
            button(false, { "อัปเดตแผนที่" }, { OfflineMap.thaiDate(OfflineMap.current(context)?.name) ?: "ยังไม่มีแผนที่" }) { updateFlow.checkMapUpdate(true) }, // #66: tap = check now
            button(false, { "Home = ตรงนี้" }, { if (Prefs.home(context) == null) "not set" else "set" }) { setHomeHere() },
            button(false, { "ไอคอนรถบนแผนที่" }, { CarIcon.NAMES[Prefs.carIcon(context)] ?: "ลูกศร" }) { carIcon.show() },
            button(false, { "ระยะมองแผนที่" }, { RANGE_LABELS[Prefs.mapRange(context)] }) {
                val v = (Prefs.mapRange(context) + 1) % RANGE_LABELS.size; Prefs.setMapRange(context, v); MapSpikeService.rangeChanged(); setStatus("ระยะมองแผนที่: ${RANGE_LABELS[v]}")
            },
            // plan 107: background of the junction picture; the page reads it on the next GPS fix
            owner(OwnerRow.JUNCTION_BG) { button(false, { "ภาพทางแยก" }, { junctionBgLabel(Prefs.junctionBg(context)) }) {
                val v = when (Prefs.junctionBg(context)) { "tiles" -> "google"; "google" -> "off"; else -> "tiles" }
                Prefs.setJunctionBg(context, v); setStatus("ภาพทางแยก: ${junctionBgLabel(v)}")
            } },
        )
        column("แอปนำทาง", 40,
            // owner 2026-12-13: which Maps the map buttons open (launcher card, dock, ⌂, voice, EV, gesture); the other one is used when this one is not installed
            button(false, { "ปุ่มแผนที่เปิด" }, { if (Prefs.mapsAuto(context)) "Maps Automotive" else "Google Maps" }) {
                val on = !Prefs.mapsAuto(context); Prefs.setMapsAuto(context, on)
                setStatus("ปุ่มแผนที่เปิด " + if (on) "Maps Automotive" else "Google Maps")
            },
        )
    addView(View(context), lp(0, -1, 1f, left = 40))
}

private fun junctionBgLabel(v: String) = when (v) { "google" -> "Google"; "off" -> "ปิด"; else -> "แผนที่เรา" }
