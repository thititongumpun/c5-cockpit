package app.ojapp

import android.app.AlertDialog
import android.text.TextUtils
import android.view.Gravity
import android.view.View

internal class MainWifiDialog(private val a: MainActivity) {
    /** Phone-style Wi-Fi list (owner 2026-11-28: "ให้เหมือนทั่วๆไป"): the connected network on top, then saved ones, then the rest;
     *  a tap on a saved / connected network opens its details (เชื่อมต่อ, แก้รหัส, ลืม), a tap on a new one asks its password. */
    fun pickWifi() {
        with(a) {
            setStatus("Wi-Fi: scanning…")
            WifiWatch.scan(this) { nets ->
                if (isFinishing) return@scan
                setStatus(if (nets.isEmpty()) "Wi-Fi: no networks found (location on?)" else "Wi-Fi: ${nets.size} networks")
                val man = WifiManual.list(this).toSet()
                val saved = WifiWatch.saved(this).toSet() + man
                val now = WifiWatch.last?.second
                val d = AlertDialog.Builder(this).create()
                fun row(n: WifiWatch.Net?, name: String, sub: String, mark: Boolean, onTap: () -> Unit) = line {
                    background = Ui.box(if (mark) p.tonal else 0, dp(20))
                    setPadding(dp(20), 0, dp(20), 0)
                    // 4 drawn bars, the missing ones in the line colour (the ▂▄▆█ glyphs rendered as odd blocks on the car, IMG_1488)
                    addView(if (n == null) Ui.text(context, "＋", 30f, p.ink, bold = true) else line {
                        gravity = Gravity.BOTTOM
                        val bars = WifiWatch.bars(n.level)
                        for (k in 0 until 4) addView(View(context).apply { background = Ui.box(if (k < bars) (if (mark) p.on else p.ink) else p.line, dp(2)) },
                            lp(dp(7), dp(9 + 7 * k), left = if (k == 0) 0 else dp(4)))
                    }, lp(dp(80), dp(36)))
                    addView(col {
                        addView(Ui.text(context, name, 30f, p.ink, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                        if (sub.isNotEmpty()) addView(Ui.text(context, sub, 22f, if (mark) p.on else p.muted, bold = mark))
                    }, lp(0, -2, 1f))
                    if (n?.secured == true) addView(Ui.text(context, "🔒", 24f, p.muted))
                    addView(Ui.text(context, if (n != null && (mark || n.ssid in saved)) "  ⓘ" else "", 30f, p.muted))
                    setOnClickListener { d.dismiss(); onTap() }
                }
                fun section(t: String) = Ui.text(this, t, 22f, p.muted, bold = true)
                val cur = nets.firstOrNull { it.ssid == now }
                val known = nets.filter { it.ssid != now && it.ssid in saved }
                val others = nets.filter { it.ssid != now && it.ssid !in saved }
                val list = col {
                    if (cur != null) {
                        addView(section(tr("Connected now", "เชื่อมต่ออยู่")), lp(-2, -2, left = dp(8)))
                        addView(row(cur, cur.ssid, tr("Connected", "เชื่อมต่อแล้ว"), true) { details(cur, true, cur.ssid in saved, cur.ssid in man) }, lp(-1, dp(84), top = 6))
                    }
                    if (known.isNotEmpty()) {
                        addView(section(tr("Saved", "บันทึกไว้")), lp(-2, -2, left = dp(8), top = if (cur != null) 16 else 0))
                        for (n in known) addView(row(n, n.ssid, if (n.ssid in man) tr("Joins only when tapped · tap to connect", "ต่อเองเมื่อกด · แตะเพื่อเชื่อมต่อ") else tr("Saved · tap to connect", "บันทึกแล้ว · แตะเพื่อเชื่อมต่อ"), false) { details(n, false, true, n.ssid in man) }, lp(-1, dp(84), top = 6))
                    }
                    addView(section(tr("Other networks", "เครือข่ายอื่น")), lp(-2, -2, left = dp(8), top = if (cur != null || known.isNotEmpty()) 16 else 0))
                    for (n in others) addView(row(n, n.ssid, "", false) { addWifi(n.ssid, n.secured) }, lp(-1, dp(84), top = 6))
                    addView(row(null, tr("Add network", "เพิ่มเครือข่าย"), tr("Hidden network: type its name", "ชื่อที่ซ่อนอยู่ พิมพ์ชื่อเอง"), false) { addWifi("", true) }, lp(-1, dp(84), top = 6))
                }
                d.setView(dialogPanel {
                    addView(line {
                        addView(Ui.text(context, "Wi-Fi", 40f, p.ink, bold = true), lp(0, -2, 1f))
                        addView(Ui.text(context, if (nets.isEmpty()) tr("Nothing found (is location on?)", "ไม่เจอเครือข่าย (เปิด location?)") else tr("Networks: ${nets.size}", "เจอ ${nets.size} เครือข่าย"), 24f, p.muted))
                    })
                    // the window is 540 px tall on the car: keep the list scrollable under the title and buttons
                    addView(android.widget.ScrollView(context).apply { addView(list) }, lp(-1, dp(270), top = 12))
                    addView(line {
                        addView(dialogButton(d, tr("Close", "ปิด"), false) {}, lp(0, -1, 1f))
                        addView(dialogButton(d, tr("Scan again", "สแกนใหม่"), true) { pickWifi() }, lp(0, -1, 1f, left = 16))
                    }, lp(-1, dp(84), top = 16))
                })
                showTop(d)
            }
        }
    }

    /** Network details like a phone's Wi-Fi page: name + status, ✕, then one big icon tile per action (เชื่อมต่อ / แก้รหัส / ลืมเครือข่าย).
     *  Owner 2026-11-28: the three text buttons in one 84 dp row were small and hard to hit while seated. */
    private fun details(n: WifiWatch.Net, connected: Boolean, mine: Boolean, manual: Boolean) {
        with(a) {
            val d = AlertDialog.Builder(this).create()
            val bars = arrayOf(tr("weak", "อ่อน"), tr("fair", "พอใช้"), tr("good", "ดี"), tr("very good", "ดีมาก"))[WifiWatch.bars(n.level) - 1]
            fun icon(res: Int, ink: Int) = android.widget.ImageView(this).apply { setImageResource(res); setColorFilter(ink) }
            fun tile(res: Int, label: String, bg: Int, ink: Int, act: () -> Unit) = col {
                gravity = Gravity.CENTER
                background = Ui.box(bg, dp(28))
                addView(icon(res, ink), lp(dp(56), dp(56)))
                addView(Ui.text(context, label, 30f, ink, bold = true).apply { gravity = Gravity.CENTER; maxLines = 1 }, lp(-2, -2, top = 10))
                setOnClickListener { d.dismiss(); act() }
            }
            val tiles = buildList {
                if (!connected) add(tile(R.drawable.ic_wifi, tr("Connect", "เชื่อมต่อ"), p.on, p.onInk) { setStatus(if (manual) WifiWatch.joinManual(this@with, n.ssid) else WifiWatch.connectTo(this@with, n.ssid)); update() })
                if (mine) add(tile(R.drawable.ic_wifi, if (manual) tr("Auto: off", "ออโต้: ปิด") else tr("Auto: on", "ออโต้: เปิด"), p.tonal, p.ink) {
                    if (manual) { setStatus(WifiWatch.makeAuto(this@with, n.ssid)); update() }
                    else ask(tr("Turn off auto-join?", "ต่ออัตโนมัติ: ปิด?"), if (connected) tr("The car will leave ${n.ssid} and not join it again by itself. Tap Connect to join (no need to type the password again).", "รถจะหลุดจาก ${n.ssid} และจะไม่ต่อเองอีก ต้องกด เชื่อมต่อ เอง (ไม่ต้องใส่รหัสใหม่)") else tr("The car will not join ${n.ssid} by itself again. Tap Connect to join (no need to type the password again).", "รถจะไม่ต่อ ${n.ssid} เองอีก ต้องกด เชื่อมต่อ เอง (ไม่ต้องใส่รหัสใหม่)"), tr("Turn off", "ปิด")) { setStatus(WifiWatch.makeManual(this@with, n.ssid, n.secured)); update() }
                })
                if (n.secured && mine) add(tile(R.drawable.ic_key, tr("Change password", "แก้รหัส"), p.tonal, p.ink) { addWifi(n.ssid, true) })
                if (mine) add(tile(R.drawable.ic_trash, tr("Forget network", "ลืมเครือข่าย"), p.warnBg, p.warnInk) {
                    ask(tr("Forget ${n.ssid}?", "ลืม ${n.ssid}?"), if (connected) tr("The car will disconnect and not join again until you enter the password.", "รถจะตัดการเชื่อมต่อ และไม่ต่อเองอีกจนกว่าจะใส่รหัสใหม่") else tr("The car will not join this network by itself again.", "รถจะไม่ต่อเครือข่ายนี้เองอีก"), tr("Forget", "ลืม")) { setStatus(if (manual) WifiWatch.forgetManual(this@with, n.ssid) else WifiWatch.forget(this@with, n.ssid)); update() }
                })
            }
            d.setView(dialogPanel(top = 30, bottom = 30) {
                addView(line {
                    addView(col {
                        addView(Ui.text(context, n.ssid, 40f, p.ink, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                        addView(Ui.text(context, (if (connected) tr("Connected", "เชื่อมต่อแล้ว") else tr("Saved, not connected", "บันทึกไว้ ไม่ได้เชื่อมต่อ")) + tr(" · signal $bars", " · สัญญาณ$bars") +
                            (if (n.secured) tr(" · password", " · มีรหัส") else tr(" · no password", " · ไม่มีรหัส")) + (if (mine) "" else tr(" · saved by another app", " · บันทึกโดยแอปอื่น")), 24f, if (connected) p.on else p.muted), lp(-1, -2, top = 8))
                    }, lp(0, -2, 1f))
                    addView(icon(R.drawable.ic_close, p.ink).apply {
                        setPadding(dp(22), dp(22), dp(22), dp(22)); background = Ui.box(0, dp(42), dp(2), p.line)
                        contentDescription = tr("Close", "ปิด"); setOnClickListener { d.dismiss() }
                    }, lp(dp(84), dp(84), left = 16))
                })
                if (tiles.isNotEmpty()) addView(line {
                    tiles.forEachIndexed { i, t -> addView(t, lp(0, -1, 1f, left = if (i == 0) 0 else 16)) }
                }, lp(-1, dp(150), top = 24))
            })
            showTop(d)
        }
    }

    /** Asks for a network name + password and hands it to Android as a suggestion, so the car joins and rejoins it by itself (WifiWatch). */
    fun addWifi(name: String, secured: Boolean) {
        with(a) {
            if (name.isNotEmpty() && !secured) { setStatus(WifiWatch.suggest(this, name, "")); update(); return }
            fun field(h: String) = android.widget.EditText(this).apply {
                hint = h; textSize = 28f; setTextColor(p.ink); setHintTextColor(p.muted); isSingleLine = true
                background = Ui.box(p.track, dp(20)); setPadding(dp(24), 0, dp(24), 0)
            }
            val ssid = field(tr("Wi-Fi name (SSID)", "ชื่อ Wi-Fi (SSID)")).apply { setText(name) }
            val manual = name.isNotEmpty() && name in WifiManual.list(this) // a tap-to-join network keeps its password in WifiManual, not in a suggestion
            val old = if (manual) WifiManual.password(this, name) else if (name.isNotEmpty()) WifiWatch.savedPassphrase(this, name) else null
            val hidden = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            val pass = field(if (name.isEmpty()) tr("Password (empty = none)", "รหัสผ่าน (เว้นว่าง = ไม่มีรหัส)") else tr("Wi-Fi password", "รหัสผ่าน Wi-Fi")).apply {
                inputType = hidden; setText(old ?: "")
            }
            val show = Ui.text(this, tr("Show password", "แสดงรหัส"), 22f, p.muted).apply {
                setOnClickListener {
                    val on = pass.inputType == hidden
                    pass.inputType = android.text.InputType.TYPE_CLASS_TEXT or (if (on) android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD else android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD)
                    pass.setSelection(pass.text.length)
                    text = if (on) tr("Hide password", "ซ่อนรหัส") else tr("Show password", "แสดงรหัส")
                }
            }
            val d = AlertDialog.Builder(this).create()
            d.setView(dialogPanel {
                addView(Ui.text(context, name.ifEmpty { tr("Hidden Wi-Fi", "Wi-Fi ซ่อนชื่อ") }, 40f, p.ink, bold = true))
                if (name.isEmpty()) addView(ssid, lp(-1, dp(80), top = 14))
                if (old != null) addView(Ui.text(context, tr("Already saved · edit, then tap Save", "บันทึกไว้แล้ว · แก้แล้วกด บันทึก"), 22f, p.muted), lp(-2, -2, top = 10))
                addView(pass, lp(-1, dp(80), top = 14))
                addView(show, lp(-2, -2, top = 8))
                addView(line {
                    addView(dialogButton(d, tr("Cancel", "ยกเลิก"), false) {}, lp(0, -1, 1f))
                    addView(dialogButton(d, tr("Save", "บันทึก"), true) {
                        val n = ssid.text.toString().trim()
                        when {
                            n.isEmpty() -> setStatus("Wi-Fi: name is empty, nothing saved")
                            pass.text.isNotEmpty() && pass.text.length < 8 -> setStatus("Wi-Fi: a WPA password has at least 8 characters, nothing saved")
                            name.isNotEmpty() -> WifiWatch.saveAction(true, pass.text.toString(), old).let {
                                setStatus(when (it) {
                                    null -> tr("Wi-Fi: enter the password first, nothing saved", "Wi-Fi: ใส่รหัสก่อน, ไม่ได้บันทึก")
                                    old -> tr("Wi-Fi: same password, no change", "Wi-Fi: รหัสเดิม ไม่ได้เปลี่ยน") // removing the live suggestion can drop the connection
                                    else -> if (manual) { WifiManual.put(a, n, it); tr("Wi-Fi: password of $n changed", "Wi-Fi: แก้รหัส $n แล้ว") } else WifiWatch.suggest(a, n, it)
                                })
                            }
                            else -> setStatus(WifiWatch.suggest(a, n, pass.text.toString()))
                        }
                        update()
                    }, lp(0, -1, 2f, left = 16))
                }, lp(-1, dp(84), top = 18))
            })
            showTop(d)
            d.window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
            d.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
            (if (name.isEmpty()) ssid else pass).requestFocus()
        }
    }
}
