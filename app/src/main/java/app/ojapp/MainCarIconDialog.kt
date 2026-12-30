package app.ojapp

import android.app.AlertDialog
import android.view.Gravity
import android.view.View

/** #40/#058: house-style picker for the gauge-map car icon (8 name tiles) and body colour (8 dots); a tap saves at once, the current choice is highlighted. */
internal class MainCarIconDialog(private val a: MainActivity) {
    fun show() {
        with(a) {
            val d = AlertDialog.Builder(this).create()
            val body = dialogPanel {}
            fun save(msg: String) { update(); setStatus(tr("Car icon on map: $msg", "ไอคอนรถบนแผนที่: $msg")) }
            fun render() {
                body.removeAllViews()
                val icon = Prefs.carIcon(this); val color = Prefs.carColor(this)
                body.addView(line {
                    addView(Ui.text(context, tr("Car icon on map", "ไอคอนรถบนแผนที่"), 40f, p.ink, bold = true), lp(0, -2, 1f))
                    addView(Ui.text(context, "${CarIcon.NAMES[icon]} · ${CarIcon.COLOR_NAMES[color]}", 26f, p.muted))
                })
                CarIcon.IDS.chunked(4).forEachIndexed { r, ids ->
                    body.addView(line {
                        for (id in ids) {
                            val sel = id == icon
                            addView(Ui.text(context, CarIcon.NAMES.getValue(id), 26f, if (sel) p.onInk else p.ink, bold = true).apply {
                                gravity = Gravity.CENTER; maxLines = 1
                                background = if (sel) Ui.box(p.on, dp(20)) else Ui.box(0, dp(20), dp(2), p.line)
                                setOnClickListener { Prefs.setCarIcon(context, id); save(CarIcon.NAMES.getValue(id)); render() }
                            }, lp(0, 76, 1f, left = if (id == ids[0]) 0 else 8))
                        }
                    }, lp(-1, 76, top = if (r == 0) 16 else 8))
                }
                body.addView(line {
                    for ((id, hex) in CarIcon.COLORS) {
                        val sel = id == color
                        addView(View(context).apply {
                            background = Ui.box(android.graphics.Color.parseColor(hex), dp(30), dp(if (sel) 6 else 2), if (sel) p.ink else p.line)
                            contentDescription = CarIcon.COLOR_NAMES[id]
                            setOnClickListener { Prefs.setCarColor(context, id); save(CarIcon.COLOR_NAMES.getValue(id)); render() }
                        }, lp(60, 60, left = if (id == "blue") 0 else 20))
                    }
                }, lp(-1, 60, top = 14))
                body.addView(line {
                    addView(Ui.text(context, CarIcon.COLORS.keys.joinToString("  ") { CarIcon.COLOR_NAMES.getValue(it) }, 22f, p.muted), lp(0, -2, 1f))
                    addView(dialogButton(d, tr("Done", "เสร็จ"), true) {}, lp(220, 84))
                }, lp(-1, 84, top = 16))
            }
            render()
            d.setView(body)
            showTop(d, 1200)
        }
    }
}
