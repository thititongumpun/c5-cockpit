package app.ojapp

import android.app.AlertDialog
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

internal fun MainActivity.gestureSummary(): String {
    val n = Prefs.gestureMap(this).count { it.value != GestureActions.Action.NONE }
    return if (n == 0) tr("Not set", "ไม่ได้ตั้ง") else tr("Gestures set: $n", "ตั้งไว้ $n ท่า")
}

/** #47: 12 gestures as a grid (columns 2 / 3 / 4 fingers, rows ← → ↓ ↑), house dialog style; a tile picks its action. */
internal fun MainActivity.pickGestures() {
    val d = AlertDialog.Builder(this).create()
    val refreshers = mutableListOf<() -> Unit>()
    fun tile(code: Int): View {
        val arrow = Ui.text(this, GestureActions.gestureLabel(code).substringAfterLast(' '), 36f, p.ink, bold = true).apply { gravity = Gravity.CENTER }
        val act = Ui.text(this, "", 26f, p.ink, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        val warn = GestureActions.warning(code)
        val t = line {
            setPadding(dp(14), 0, dp(14), 0)
            addView(arrow, lp(44, -2))
            addView(col {
                addView(act)
                if (warn != null) addView(Ui.text(context, warn, 16f, p.warnInk).apply { maxLines = 1 })
            }, lp(0, -2, 1f, left = 10))
            setOnClickListener { pickGestureAction(code) { refreshers.forEach { it() } } }
        }
        refreshers += {
            val a = GestureActions.actionFor(Prefs.gestureMap(this), code)
            val set = a != GestureActions.Action.NONE
            act.text = GestureActions.shortLabel(a)
            act.setTextColor(if (set) p.ink else p.muted)
            arrow.setTextColor(if (set) p.on else p.muted)
            t.background = if (set) Ui.box(p.tonal, dp(18), dp(2), p.on) else Ui.box(p.track, dp(18))
        }
        return t
    }
    val grid = line {
        gravity = Gravity.TOP
        for (f in 2..4) addView(col {
            addView(Ui.text(context, tr("$f fingers", "$f นิ้ว"), 24f, p.muted, bold = true).apply { gravity = Gravity.CENTER }, lp(-1, 34))
            for (dir in 0..3) addView(tile(f * 100 + dir), lp(-1, 72, top = 8))
        }, lp(0, -2, 1f, left = if (f == 2) 0 else 14))
    }
    d.setView(dialogPanel(side = 36, top = 26) {
        addView(dialogHeader(tr("Swipe gestures", "ท่าปัด"), tr("Tap a box to pick an action", "แตะช่องเพื่อเลือกคำสั่ง"), p.muted,
            smallButton(tr("Clear all", "ล้างทั้งหมด"), false) {
                Prefs.setGestureMap(this@pickGestures, GestureActions.parse(null)); refreshers.forEach { it() }; update()
                setStatus(tr("Swipe gestures: all cleared", "ท่าปัด: ล้างทั้งหมดแล้ว"))
            },
            smallButton(tr("Done", "เสร็จ"), true) { d.dismiss() }))
        addView(android.widget.ScrollView(context).apply { addView(grid) }, lp(-1, -2, top = 10))
    })
    refreshers.forEach { it() }
    showTop(d, 1320)
}

internal fun MainActivity.pickGestureAction(code: Int, onPicked: () -> Unit) {
    val d = AlertDialog.Builder(this).create()
    val cur = GestureActions.actionFor(Prefs.gestureMap(this), code)
    val actions = GestureActions.pickable(Edition.actions(), Prefs.dmsSeen(this))
    val grid = col {
        for (row in actions.chunked(4)) addView(line {
            for ((k, a) in row.withIndex()) addView(Ui.text(context, GestureActions.shortLabel(a).let { if (a == GestureActions.Action.NONE) tr("Do nothing", "ไม่ทำอะไร") else it }, 26f,
                if (a == cur) p.onInk else p.ink, bold = true).apply {
                gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                background = if (a == cur) Ui.box(p.on, dp(18)) else Ui.box(p.track, dp(18))
                setOnClickListener {
                    val map = Prefs.gestureMap(this@pickGestureAction).toMutableMap(); map[code] = a
                    Prefs.setGestureMap(this@pickGestureAction, map)
                    d.dismiss(); onPicked(); update()
                    setStatus("${GestureActions.gestureLabel(code)}: ${a.label}")
                }
            }, lp(0, 68, 1f, left = if (k == 0) 0 else 12))
            repeat(4 - row.size) { addView(View(context), lp(0, 68, 1f, left = 12)) }
        }, lp(-1, -2, top = 10))
    }
    val warn = GestureActions.warning(code)
    d.setView(dialogPanel(side = 36, top = 26) {
        addView(dialogHeader(GestureActions.gestureLabel(code), warn ?: tr("Pick an action for this gesture", "เลือกคำสั่งของท่านี้"), if (warn != null) p.warnInk else p.muted,
            smallButton(tr("Cancel", "ยกเลิก"), false) { d.dismiss() }))
        addView(android.widget.ScrollView(context).apply { addView(grid) }, lp(-1, 360, top = 6))
    })
    showTop(d, 1320)
}

/**
 * #31 size editor (like JaecooApp's preview): the screen drawn small, the floating window as a blue box.
 * Drag the box to move it, drag the corner dot to resize; บันทึก keeps it for every floating launch.
 */
internal fun MainActivity.editFreeformSize() {
    val s = windowManager.maximumWindowMetrics.bounds
    val sw = s.width(); val sh = s.height() - Freeform.DOCK_PX
    var r = Freeform.rect(this)
    val scale = dp(860).toFloat() / sw
    val label = TextView(this).apply { textSize = 22f; gravity = Gravity.CENTER }
    val win = android.widget.FrameLayout(this).apply { background = Ui.box(0x553B82F6, dp(10), dp(3), 0xFF3B82F6.toInt()) }
    // owner 2026-11-25: resize from any of the 4 corners
    val corners = listOf(false to false, true to false, false to true, true to true).map { (right, bottom) ->
        Triple(View(this).apply { background = Ui.box(0xFF3B82F6.toInt(), dp(22)) }, !right, !bottom).also { (dot, _, _) ->
            win.addView(dot, android.widget.FrameLayout.LayoutParams(dp(44), dp(44),
                (if (right) Gravity.END else Gravity.START) or (if (bottom) Gravity.BOTTOM else Gravity.TOP)))
        }
    }
    val area = android.widget.FrameLayout(this).apply { background = Ui.box(0xFFD5DCE4.toInt(), dp(12)); addView(win) }
    fun place() {
        win.layoutParams = android.widget.FrameLayout.LayoutParams(((r[2] - r[0]) * scale).toInt(), ((r[3] - r[1]) * scale).toInt())
            .apply { leftMargin = (r[0] * scale).toInt(); topMargin = (r[1] * scale).toInt() }
        label.text = tr("${r[2] - r[0]} × ${r[3] - r[1]}  ·  Drag the box to move it, drag any corner dot to resize", "${r[2] - r[0]} × ${r[3] - r[1]}  ·  ลากกล่องเพื่อย้าย ลากจุดที่มุมไหนก็ได้เพื่อปรับขนาด")
    }
    // one drag helper: move = true moves the box, false resizes it from the corner given by left/top
    fun drag(v: View, move: Boolean, left: Boolean = false, top: Boolean = false) {
        var x0 = 0f; var y0 = 0f; var start = r
        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> { x0 = e.rawX; y0 = e.rawY; start = r }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dx = ((e.rawX - x0) / scale).toInt(); val dy = ((e.rawY - y0) / scale).toInt()
                    val w = start[2] - start[0]; val h = start[3] - start[1]
                    r = if (move) Freeform.fit(start[0] + dx, start[1] + dy, w, h, sw, sh)
                        else Freeform.resize(start, dx, dy, left, top, sw, sh)
                    place()
                }
            }
            true
        }
    }
    drag(win, true); corners.forEach { (dot, left, top) -> drag(dot, false, left, top) }; place()
    val body = col { setPadding(dp(24), dp(12), dp(24), 0); addView(area, lp(860, (sh * scale / resources.displayMetrics.density).toInt())); addView(label, lp(-1, -2, top = 10)) }
    val dlg = AlertDialog.Builder(this, LIGHT_DIALOG).setTitle(tr("Floating window size", "ขนาดหน้าต่างลอย")).setView(body)
        .setPositiveButton(tr("Save", "บันทึก")) { _, _ -> Prefs.setFreeformRect(this, r); setStatus(tr("Floating window: ${r[2] - r[0]}×${r[3] - r[1]}", "หน้าต่างลอย: ${r[2] - r[0]}×${r[3] - r[1]}")) }
        .setNeutralButton(tr("Reset", "รีเซ็ต")) { _, _ -> Prefs.setFreeformRect(this, null); setStatus(tr("Floating window: default size", "หน้าต่างลอย: ขนาดเริ่มต้น")) }
        .setNegativeButton(tr("Cancel", "ยกเลิก"), null).create()
    dlg.show()
    dlg.window?.setLayout(dp(960), -2)
}

/**
 * แบ่งจอ: two apps as floating windows side by side (Freeform.launchSplit). Pick left and right, ⇄ swaps them, drag on the
 * small screen to move the seam; บันทึก keeps pair and seam (the bubble's ◫ uses the seam), เปิดแบ่งจอ also opens them.
 */
internal fun MainActivity.editSplit() {
    val s = windowManager.maximumWindowMetrics.bounds
    val sw = s.width(); val sh = s.height() - Freeform.DOCK_PX
    var x = Freeform.split(sw, sh, Freeform.splitX(this)).first[2]
    val apps = arrayOf(Prefs.splitApps(this).getOrNull(0), Prefs.splitApps(this).getOrNull(1))
    val scale = dp(860).toFloat() / sw
    fun pane(color: Int) = TextView(this).apply { textSize = 22f; gravity = Gravity.CENTER; setTextColor(0xFF10202E.toInt()); background = Ui.box(color, dp(10), dp(3), 0xFF3B82F6.toInt()) }
    val left = pane(0x553B82F6); val right = pane(0x5533D17A)
    val area = LinearLayout(this).apply { background = Ui.box(0xFFD5DCE4.toInt(), dp(12)); addView(left); addView(right) }
    fun chip(v: TextView, onClick: () -> Unit) = v.apply {
        textSize = 24f; gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setTextColor(0xFF10202E.toInt())
        background = Ui.box(0xFFE3E8EE.toInt(), dp(16)); setOnClickListener { onClick() }
    }
    val pickL = TextView(this); val pickR = TextView(this)
    fun place() {
        left.layoutParams = LinearLayout.LayoutParams((x * scale).toInt(), -1); right.layoutParams = LinearLayout.LayoutParams(0, -1, 1f)
        left.text = "$x px"; right.text = "${sw - x} px"
        pickL.text = tr("Left: ${apps[0]?.let(::appLabel) ?: "pick an app"}", "ซ้าย: ${apps[0]?.let(::appLabel) ?: "เลือกแอป"}")
        pickR.text = tr("Right: ${apps[1]?.let(::appLabel) ?: "pick an app"}", "ขวา: ${apps[1]?.let(::appLabel) ?: "เลือกแอป"}")
    }
    area.setOnTouchListener { _, e ->
        val raw = (e.x / scale).toInt()
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_MOVE -> { x = Freeform.split(sw, sh, raw).first[2]; place() }
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> { x = Freeform.split(sw, sh, Freeform.snapSeam(raw, sw, (dp(40) / scale).toInt())).first[2]; place() } // snap on release only; reach = 40 dp of finger on this miniature
        }
        true
    }
    chip(pickL) { pickApp(tr("Split screen: left app", "แบ่งจอ: แอปด้านซ้าย")) { apps[0] = it; place() } }
    chip(pickR) { pickApp(tr("Split screen: right app", "แบ่งจอ: แอปด้านขวา")) { apps[1] = it; place() } }
    val swap = chip(TextView(this).apply { text = tr("⇄ Swap", "⇄ สลับ") }) { val t = apps[0]; apps[0] = apps[1]; apps[1] = t; place() }
    val half = chip(TextView(this).apply { text = tr("50 / 50", "ครึ่ง-ครึ่ง") }) { x = sw / 2; place() }
    place()
    val body = col {
        setPadding(dp(24), dp(12), dp(24), 0)
        addView(line { addView(pickL, lp(0, 64, 1f)); addView(swap, lp(150, 64, left = 8)); addView(half, lp(190, 64, left = 8)); addView(pickR, lp(0, 64, 1f, left = 8)) }, lp(-1, -2))
        addView(area, lp(860, (sh * scale / resources.displayMetrics.density).toInt(), top = 10))
        addView(TextView(this@editSplit).apply { textSize = 22f; gravity = Gravity.CENTER; text = tr("Drag on the picture to move the divider", "ลากบนภาพจอเพื่อเลื่อนเส้นแบ่ง") }, lp(-1, -2, top = 8))
    }
    fun save(): List<String>? {
        Prefs.setSplitX(this, x)
        val pair = listOfNotNull(apps[0], apps[1])
        return if (pair.size == 2 && pair[0] != pair[1]) pair.also { Prefs.setSplitApps(this, it) } else null
    }
    val dlg = AlertDialog.Builder(this, LIGHT_DIALOG).setTitle(tr("Split screen", "แบ่งจอ")).setView(body)
        .setPositiveButton(tr("Open split", "เปิดแบ่งจอ")) { _, _ -> setStatus(save()?.let { Freeform.launchSplit(this, it[0], it[1]) } ?: tr("Split screen: pick 2 different apps first", "แบ่งจอ: เลือก 2 แอปที่ต่างกันก่อน")) }
        .setNeutralButton(tr("Save", "บันทึก")) { _, _ -> setStatus(if (save() != null) tr("Split screen: saved", "แบ่งจอ: บันทึกแล้ว") else tr("Split screen: divider saved (both apps not picked yet)", "แบ่งจอ: บันทึกเส้นแบ่งแล้ว (ยังเลือกแอปไม่ครบ)")) }
        .setNegativeButton(tr("Cancel", "ยกเลิก"), null).create()
    dlg.show()
    dlg.window?.setLayout(dp(960), -2)
}

/** #21: open apps (from `dumpsys activity recents`, else every launchable app); a tap soft-closes one and the banner says what happened. */
internal fun MainActivity.closeApps() {
    setStatus(tr("Close apps: reading the list…", "ปิดแอป: กำลังอ่านรายการ…"))
    Thread {
        val apps = AppCloser.list(this)
        handler.post {
            if (isFinishing || isDestroyed) return@post
            if (apps.isEmpty()) { setStatus(tr("Close apps: open apps not found", "ปิดแอป: ไม่พบข้อมูลแอปที่เปิดอยู่")); return@post }
            val list = col { setPadding(dp(24), dp(12), dp(24), dp(12)) }
            val dlg = AlertDialog.Builder(this).setTitle(tr("Close apps: tap one to close", "ปิดแอป: แตะแอปที่จะปิด"))
                .setView(android.widget.ScrollView(this).apply { addView(list) })
                .setNegativeButton(tr("Cancel", "ยกเลิก"), null).create()
            for ((pkg, label) in apps) {
                list.addView(line {
                    minimumHeight = dp(64)
                    isClickable = true
                    setBackgroundResource(android.util.TypedValue().also { theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true) }.resourceId)
                    setOnClickListener {
                        dlg.dismiss(); setStatus(tr("Closing ${appLabel(pkg)}…", "กำลังปิด ${appLabel(pkg)}…"))
                        AppCloser.close(this@closeApps, pkg, appLabel(pkg)) { if (!isFinishing && !isDestroyed) setStatus(it) }
                    }
                    addView(appIconView(pkg), lp(48, 48))
                    addView(TextView(this@closeApps).apply { text = label; textSize = 24f }, lp(0, -2, 1f, left = 16))
                }, lp(-1, -2, top = 4))
            }
            dlg.show()
            setStatus(tr("Close apps: ${apps.size} found", "ปิดแอป: ${apps.size} แอป"))
        }
    }.start()
}
