package app.ojapp

import android.app.AlertDialog
import android.view.Gravity
import android.view.View
import android.widget.TextView

/** ระบบ → แจ้งปัญหา: topic, an optional line of text, what will be sent, then the code to quote. */
internal fun MainActivity.reportText() = ReportText.of(Lang.code(resources.configuration.locales[0].language))

internal fun MainActivity.reportProblem() {
    val t = reportText()
    Thread {
        val data = Report.data(applicationContext)
        handler.post { if (!isFinishing && !isDestroyed) reportDialog(t, data) }
    }.start()
}

private fun MainActivity.reportDialog(t: ReportText, data: Map<String, Any?>) {
    val d = AlertDialog.Builder(this).create()
    var topic: Report.Topic? = null
    var sending = false
    val text = android.widget.EditText(this).apply {
        hint = t.hint; textSize = 24f; setTextColor(p.ink); setHintTextColor(p.muted); isSingleLine = true
        filters = arrayOf(android.text.InputFilter.LengthFilter(Report.MAX_TEXT))
        background = Ui.box(p.track, dp(20)); setPadding(dp(24), 0, dp(24), 0)
    }
    val send = Ui.text(this, t.send, 34f, p.onInk, bold = true).apply { gravity = Gravity.CENTER }
    val chips = mutableListOf<TextView>()
    fun draw() {
        chips.forEachIndexed { i, v -> val on = topic?.ordinal == i; v.background = Ui.box(if (on) p.on else p.tonal, dp(18)); v.setTextColor(if (on) p.onInk else p.ink); v.isSelected = on }
        val ready = topic != null && !sending
        send.isEnabled = ready; send.background = Ui.box(if (ready) p.on else p.off, dp(24)); send.alpha = if (ready) 1f else 0.4f
    }
    Report.Topic.entries.forEachIndexed { i, topicOf ->
        chips += Ui.text(this, t.topics[i], 23f, p.ink, bold = true).apply { gravity = Gravity.CENTER; maxLines = 1; setOnClickListener { topic = topicOf; draw() } }
    }
    val status = Ui.text(this, t.privacy, 18f, p.muted).apply { maxLines = 2 }
    send.setOnClickListener {
        val body = Report.body(topic ?: return@setOnClickListener, text.text.toString(), data)
        sending = true; draw(); status.text = t.sending; status.setTextColor(p.muted)
        Thread {
            val id = Report.send(body)
            handler.post {
                sending = false
                val gone = isFinishing || isDestroyed // day/night flip: the code still has to reach the driver
                if (id == null) { status.text = t.failed; status.setTextColor(p.warnInk); draw() }
                else { Report.clearCrash(applicationContext); if (gone) StatusPills.say("${t.sent}: $id", "✓", 0xFF3DDC84.toInt(), 15_000) else { d.dismiss(); reportSent(t, id) } }
            }
        }.start()
    }
    val form = col {
        for (r in 0..1) addView(line { for (i in 0..2) addView(chips[r * 3 + i], lp(0, -1, 1f, left = if (i == 0) 0 else 12)) }, lp(-1, 62, top = if (r == 0) 0 else 10))
        addView(text, lp(-1, 66, top = 12))
    }
    val sent = android.widget.ScrollView(this).apply { visibility = View.GONE; addView(Ui.text(context, JsonText.of(data), 18f, p.ink)) }
    val peek = smallButton(t.show, false) {}
    peek.setOnClickListener {
        val open = sent.visibility != View.VISIBLE
        sent.visibility = if (open) View.VISIBLE else View.GONE; form.visibility = if (open) View.GONE else View.VISIBLE
        peek.text = if (open) t.back else t.show
    }
    d.setView(dialogPanel(top = 24, bottom = 22) {
        addView(dialogHeader(t.title, t.sub, p.muted, peek))
        addView(android.widget.FrameLayout(context).apply { addView(form); addView(sent) }, lp(-1, 212, top = 12))
        addView(status, lp(-1, 48, top = 10))
        addView(line {
            addView(dialogButton(d, t.cancel, false) {}, lp(0, -1, 1f))
            addView(send, lp(0, -1, 2f, left = 16))
        }, lp(-1, 80, top = 8))
    })
    draw()
    showTop(d)
}

private fun MainActivity.reportSent(t: ReportText, id: String) {
    val d = AlertDialog.Builder(this).create()
    d.setView(dialogPanel(top = 34, bottom = 30) {
        addView(Ui.text(context, t.sent, 40f, p.ink, bold = true))
        addView(Ui.text(context, id, 72f, p.on, bold = true).apply { gravity = Gravity.CENTER; typeface = android.graphics.Typeface.MONOSPACE }, lp(-1, -2, top = 14))
        if (BuildConfig.PUBLIC_REPO.isNotEmpty()) addView(Ui.text(context, "${t.follow} github.com/${BuildConfig.PUBLIC_REPO}/issues", 22f, p.muted), lp(-1, -2, top = 14))
        addView(dialogButton(d, t.close, true) {}, lp(-1, 90, top = 22))
    })
    showTop(d)
}

/** The report as readable lines: what the driver sees is the same map that is sent. Pure. */
internal object JsonText {
    fun of(v: Map<*, *>, indent: String = ""): String = v.entries.joinToString("\n") { (k, x) ->
        if (x is Map<*, *>) "$indent$k\n" + of(x, "$indent    ") else "$indent$k: ${if (x is Iterable<*>) x.joinToString(" · ") else x ?: "-"}"
    }
}
