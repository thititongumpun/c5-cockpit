package app.ojapp

import android.app.Activity
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.Window
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** Plan 041 card "ปลายทางจากมือถือ: <name> · <addr> [นำทาง] [ไม่]"; closes itself after 2 min. */
class PhoneShareActivity : Activity() {
    private val h = Handler(Looper.getMainLooper())
    private var share: PhoneShare.Share? = null
    private var answered = false
    private val timeout = Runnable { answer("timeout") }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        setFinishOnTouchOutside(false) // only the two buttons (or the timeout) answer
        render(intent)
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        setIntent(i)
        if (!answered) share?.let { PhoneShare.log(this, "replaced", it) }
        render(i)
    }

    private fun render(i: Intent?) {
        val s = from(i) ?: return finish()
        share = s; answered = false
        val pad = Ui.dp(this, 32)
        fun text(t: String, sp: Float, bold: Boolean = false) = TextView(this).apply {
            text = t; textSize = sp; if (bold) setTypeface(typeface, Typeface.BOLD); setPadding(0, 0, 0, Ui.dp(this@PhoneShareActivity, 12))
        }
        fun button(t: String, onTap: () -> Unit) = Button(this).apply {
            text = t; textSize = 30f; minHeight = Ui.dp(this@PhoneShareActivity, 96); setOnClickListener { onTap() }
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad)
            minimumWidth = Ui.dp(this@PhoneShareActivity, 900)
            addView(text("ปลายทางจากมือถือ", 26f))
            addView(text(s.name, 34f, bold = true))
            if (s.addr.isNotEmpty()) addView(text(s.addr, 24f))
            addView(LinearLayout(this@PhoneShareActivity).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
                val lp = { LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(Ui.dp(this@PhoneShareActivity, 8), Ui.dp(this@PhoneShareActivity, 16), Ui.dp(this@PhoneShareActivity, 8), 0) } }
                addView(button("นำทาง") { go() }, lp())
                addView(button("ไม่") { answer("no") }, lp())
            })
        }
        setContentView(root)
        PhoneShare.log(this, "shown", s, "ageS" to (System.currentTimeMillis() - s.ts) / 1000)
        h.removeCallbacks(timeout); h.postDelayed(timeout, TIMEOUT_MS)
    }

    private fun go() {
        val s = share ?: return
        val r = VoiceTools.maps(this, PhoneShare.navUri(s), "ok") { RouteLine.setDest(this, s.lat, s.lon, "phone") }
        answer("go", "result" to r)
    }

    private fun answer(what: String, vararg extra: Pair<String, Any?>) {
        if (answered) return
        answered = true
        PhoneShare.log(this, what, share, *extra)
        finish()
    }

    override fun onBackPressed() = answer("no", "why" to "back")

    override fun onDestroy() {
        h.removeCallbacks(timeout)
        super.onDestroy()
    }

    companion object {
        const val TIMEOUT_MS = 2 * 60_000L

        /** Started from MapSpikeService's poll thread: allowed in the background because OJApp holds SYSTEM_ALERT_WINDOW. */
        fun show(c: Context, s: PhoneShare.Share) {
            val i = Intent(c, PhoneShareActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("id", s.id).putExtra("ts", s.ts).putExtra("name", s.name).putExtra("addr", s.addr)
                .putExtra("lat", s.lat).putExtra("lon", s.lon).putExtra("placeId", s.placeId)
            c.startActivity(i, ActivityOptions.makeBasic().setLaunchDisplayId(0).toBundle()) // centre screen, never the cluster
        }

        private fun from(i: Intent?): PhoneShare.Share? {
            val id = i?.getStringExtra("id") ?: return null
            return PhoneShare.Share(id, i.getLongExtra("ts", 0L), i.getStringExtra("name").orEmpty(), i.getStringExtra("addr").orEmpty(),
                i.getDoubleExtra("lat", Double.NaN), i.getDoubleExtra("lon", Double.NaN), i.getStringExtra("placeId"))
                .takeIf { !it.lat.isNaN() && !it.lon.isNaN() }
        }
    }
}
