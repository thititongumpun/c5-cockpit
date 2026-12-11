package app.ojapp

import android.content.Context

/**
 * Owner 2026-11-25: a Toast from the background never showed. Like JaecooApp's GestureHud (decompiled GestureControlService):
 * an overlay card top centre (TYPE_APPLICATION_OVERLAY, not focusable/touchable), hidden after 1.6 s. Main thread.
 */
object GestureHud {
    private var view: android.widget.LinearLayout? = null
    private var label: android.widget.TextView? = null
    private var bar: android.widget.ProgressBar? = null
    private val h = android.os.Handler(android.os.Looper.getMainLooper())
    private val hide = Runnable { remove() }

    /** [level] of [max] draws a bar under the text (the resulting fan / temperature level, as JaecooApp does). Any thread. */
    fun show(c: Context, text: String, level: Int? = null, max: Int? = null) { h.post { draw(c, text, level, max, 1600) } }

    /** #24 voice card: the same card, kept on screen while the session runs: its state and what was heard (or a tool's result). Any thread. */
    fun voice(c: Context, state: String, heard: String) { h.post { draw(c, "ผู้ช่วยเสียง · $state" + if (heard.isBlank()) "" else "\n$heard", null, null, 0) } }
    /** The session ended: say why, then hide. */
    fun voiceEnd(c: Context, text: String) { h.post { draw(c, text, null, null, 2500) } }

    /** [holdMs] 0 = stays until the next draw. */
    private fun draw(c: Context, text: String, level: Int?, max: Int?, holdMs: Long) {
        if (!android.provider.Settings.canDrawOverlays(c)) return
        if (view == null) {
            val d = Ui.dp(c, 1)
            val tv = android.widget.TextView(c).apply {
                textSize = 30f; setTextColor(0xFFFFFFFF.toInt()); typeface = android.graphics.Typeface.DEFAULT_BOLD; gravity = android.view.Gravity.CENTER
                maxWidth = 1400 * d; maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END // heard text can be long
            }
            val pb = android.widget.ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal).apply {
                progressTintList = android.content.res.ColorStateList.valueOf(0xFF3B82F6.toInt())
                progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0xFF5B6675.toInt())
            }
            val box = android.widget.LinearLayout(c).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                setPadding(40 * d, 18 * d, 40 * d, 18 * d)
                background = Ui.box(0xE6182230.toInt(), 40 * d, 2 * d, 0xFF3B82F6.toInt())
                addView(tv, android.widget.LinearLayout.LayoutParams(-2, -2).apply { gravity = android.view.Gravity.CENTER_HORIZONTAL })
                addView(pb, android.widget.LinearLayout.LayoutParams(320 * d, 10 * d).apply { topMargin = 10 * d; gravity = android.view.Gravity.CENTER_HORIZONTAL })
            }
            val lp = android.view.WindowManager.LayoutParams(-2, -2, android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                android.graphics.PixelFormat.TRANSLUCENT).apply { gravity = android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL; y = Ui.dp(c, 60) }
            try { c.getSystemService(android.view.WindowManager::class.java).addView(box, lp) } catch (_: Throwable) { return }
            view = box; label = tv; bar = pb
        }
        label?.text = text
        bar?.apply {
            visibility = if (level != null && max != null) android.view.View.VISIBLE else android.view.View.GONE
            if (level != null && max != null) { this.max = max; progress = level }
        }
        h.removeCallbacks(hide); if (holdMs > 0) h.postDelayed(hide, holdMs)
    }

    private fun remove() {
        val v = view ?: return
        view = null; label = null; bar = null
        try { v.context.getSystemService(android.view.WindowManager::class.java).removeView(v) } catch (_: Throwable) {}
    }
}
