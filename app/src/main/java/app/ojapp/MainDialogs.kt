package app.ojapp

import android.app.AlertDialog
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** Big yes/no box (delete a trip, clear all). Cancel is the left half, the action the right. */
internal fun MainActivity.ask(title: String, body: String, yes: String, cancel: String = tr("Cancel", "ยกเลิก"), onCancel: () -> Unit = {}, onYes: () -> Unit) {
    val d = AlertDialog.Builder(this).create()
    d.setView(dialogPanel(top = 34, bottom = 30) {
        addView(Ui.text(context, title, 40f, p.ink, bold = true))
        addView(Ui.text(context, body, 28f, p.ink), lp(-1, -2, top = 14))
        addView(line {
            addView(dialogButton(d, cancel, false, onCancel), lp(0, -1, 1f))
            addView(dialogButton(d, yes, true, onYes), lp(0, -1, 2f, left = 16))
        }, lp(-1, 112, top = 24))
    })
    d.setOnCancelListener { onCancel() }
    showTop(d)
}

/** House-style rounded dialog panel (paddings in dp). */
internal fun MainActivity.dialogPanel(side: Int = 40, top: Int = 30, bottom: Int = 26, body: LinearLayout.() -> Unit): LinearLayout =
    col { background = Ui.box(p.dialog, dp(32)); setPadding(dp(side), dp(top), dp(side), dp(bottom)); body() }

internal fun MainActivity.showTop(d: AlertDialog, width: Int = 940) {
    d.show()
    d.window?.apply { // top of the window: the dock covers the bottom ~110 px, so a centred box would sit too low
        setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0)); setGravity(Gravity.TOP)
        attributes = attributes.apply { y = dp(38) }; setLayout(dp(width), -2)
    }
}

internal fun MainActivity.dialogButton(d: AlertDialog, label: String, fill: Boolean, a: () -> Unit) = Ui.text(this, label, 38f, if (fill) p.onInk else p.ink, bold = true).apply {
    gravity = Gravity.CENTER
    background = if (fill) Ui.box(p.on, dp(24)) else Ui.box(0, dp(24), dp(2), p.line)
    setOnClickListener { d.dismiss(); a() }
}

internal fun MainActivity.smallButton(label: String, fill: Boolean, a: () -> Unit) = Ui.text(this, label, 26f, if (fill) p.onInk else p.ink, bold = true).apply {
    gravity = Gravity.CENTER; setPadding(dp(28), 0, dp(28), 0)
    background = if (fill) Ui.box(p.on, dp(20)) else Ui.box(0, dp(20), dp(2), p.line)
    setOnClickListener { a() }
}

/** House dialog header: title + one-line sub on the left, [buttons] on the right (12 dp apart). */
internal fun MainActivity.dialogHeader(title: String, sub: String, subColor: Int, vararg buttons: View) = line {
    addView(col {
        addView(Ui.text(context, title, 40f, p.ink, bold = true))
        addView(Ui.text(context, sub, 20f, subColor))
    }, lp(0, -2, 1f))
    buttons.forEachIndexed { i, b -> addView(b, lp(-2, 60, left = if (i == 0) 0 else 12)) }
}

internal fun MainActivity.pickAutoLaunchApps() = pickApps(tr("Open apps at start (pick order = open order)", "เปิดแอปตอนสตาร์ท (ลำดับที่เลือก = ลำดับเปิด)"), "Auto-launch", Prefs.autoLaunchApps(this), Int.MAX_VALUE) { Prefs.setAutoLaunchApps(this, it) }

internal fun MainActivity.pickBubbleApps() = pickApps(tr("Shortcut bubble apps (max ${Bubble.MAX_APPS})", "แอปในวงทางลัด (ไม่เกิน ${Bubble.MAX_APPS})"), "Bubble", Prefs.bubbleApps(this), Bubble.MAX_APPS, includeSelf = true, extra = listOfNotNull((Bubble.MIC to "ไมค์ ผู้ช่วยเสียง (แตะเพื่อพูด / หยุด)").takeIf { Edition.shows(OwnerRow.VOICE) }) + GestureActions.pickable(Bubble.pickableActions(), Prefs.dmsSeen(this)).map { Bubble.actionKey(it) to tr("Action: ${it.label}", "คำสั่ง: ${it.label}") }) { Prefs.setBubbleApps(this, it) }

/** #29/#32: lets the user pick launchable apps (at most [max]); check order is the saved order. */
internal fun MainActivity.pickApps(title: String, tag: String, current: List<String>, max: Int, includeSelf: Boolean = false, extra: List<Pair<String, String>> = emptyList(), save: (List<String>) -> Unit) {
    val apps = extra + AutoLaunch.queryLaunchableApps(this, includeSelf)
    if (apps.isEmpty()) { setStatus("$tag: no launchable apps found"); return }
    val picked = current.toMutableList()
    val scroll = android.widget.ScrollView(this)
    val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(12), dp(24), dp(12)) }
    val orderLabels = mutableMapOf<String, TextView>()
    fun refreshOrder() {
        orderLabels.forEach { (pkg, tv) ->
            val idx = picked.indexOf(pkg)
            tv.text = if (idx >= 0) "#${idx + 1}" else ""
        }
    }
    for ((pkg, label) in apps) {
        val cb = android.widget.CheckBox(this).apply {
            text = AutoLaunch.appRowLabel(label, pkg)
            minHeight = dp(64)
            textSize = 24f
            isChecked = pkg in picked
        }
        val badge = Ui.text(this, "", 22f, p.on, bold = true).apply { gravity = Gravity.END }
        orderLabels[pkg] = badge
        cb.setOnCheckedChangeListener { _, checked ->
            if (checked && pkg !in picked && picked.size >= max) { cb.isChecked = false; setStatus("$tag: at most $max apps"); return@setOnCheckedChangeListener }
            if (checked) { if (pkg !in picked) picked.add(pkg) } else picked.remove(pkg)
            refreshOrder()
        }
        list.addView(line {
            addView(appIconView(pkg).apply { setOnClickListener { cb.toggle() } }, lp(48, 48))
            addView(cb, lp(0, -2, 1f, left = 8))
            addView(badge, lp(-2, -2, left = 12))
        }, lp(-1, -2, top = 4))
    }
    refreshOrder()
    scroll.addView(list)
    AlertDialog.Builder(this)
        .setTitle(title)
        .setView(scroll)
        .setPositiveButton(tr("Save", "บันทึก")) { _, _ ->
            save(picked.toList())
            update()
            setStatus(if (picked.isEmpty()) "$tag: cleared" else "$tag: saved ${picked.size} app(s)")
        }
        .setNeutralButton(tr("Clear", "ล้าง")) { _, _ ->
            save(emptyList())
            update()
            setStatus("$tag: cleared")
        }
        .setNegativeButton(tr("Cancel", "ยกเลิก"), null)
        .show()
}

/** Pick one launchable app from a list with icons (split panes). */
internal fun MainActivity.pickApp(title: String, onPick: (String) -> Unit) {
    val apps = AutoLaunch.queryLaunchableApps(this)
    if (apps.isEmpty()) { setStatus(tr("Floating window: no launchable apps found", "หน้าต่างลอย: no launchable apps found")); return }
    val list = col { setPadding(dp(24), dp(12), dp(24), dp(12)) }
    val dlg = AlertDialog.Builder(this).setTitle(title)
        .setView(android.widget.ScrollView(this).apply { addView(list) })
        .setNegativeButton(tr("Cancel", "ยกเลิก"), null).create()
    for ((pkg, label) in apps) {
        list.addView(line {
            minimumHeight = dp(64)
            isClickable = true
            setBackgroundResource(android.util.TypedValue().also { theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true) }.resourceId)
            setOnClickListener { dlg.dismiss(); onPick(pkg) }
            addView(appIconView(pkg), lp(48, 48))
            // theme text colour: the dialog is light day and night (p.ink is near-white at night)
            addView(TextView(this@pickApp).apply { text = label; textSize = 24f }, lp(0, -2, 1f, left = 16))
        }, lp(-1, -2, top = 4))
    }
    dlg.show()
}

/** #44: app icon, never throws; falls back to the default icon. */
internal fun MainActivity.appIconView(pkg: String) = android.widget.ImageView(this).apply {
    if (pkg == Bubble.MIC) setImageResource(android.R.drawable.ic_btn_speak_now)
    else if (Bubble.actionOf(pkg) != null) setImageResource(android.R.drawable.ic_menu_manage)
    else setImageDrawable(try { packageManager.getApplicationIcon(pkg) } catch (_: Throwable) { packageManager.defaultActivityIcon })
}

internal fun MainActivity.appLabel(pkg: String): String = try {
    packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString().trim().ifEmpty { pkg }
} catch (_: Throwable) {
    pkg
}
