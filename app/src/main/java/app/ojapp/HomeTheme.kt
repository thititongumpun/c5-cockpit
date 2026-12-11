package app.ojapp

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.widget.TextView

/**
 * Plan 104: the C5 Home "Skytrain lines" world. Two looks that follow the car's night mode; the three line colours do jobs
 * (nav = Maps / navigation / trip, media = YouTube / music, climate = A/C). Plan 103's dock and sheet read the same theme.
 */
data class HomeTheme(
    val id: String, val label: String, val canvas: Int, val surface: Int, val button: Int, val text: Int, val text2: Int, val accent: Int,
    val nav: Int, val media: Int, val mediaInk: Int, val climate: Int, val dock: Int, val warn: Int, val bad: Int,
) {
    companion object {
        private fun c(v: Long) = v.toInt() // 0xAARRGGBB literal, no Color.parseColor so unit tests can build it
        val NIGHT = HomeTheme("night", "กลางคืน", c(0xFF0B0F14), c(0xFF161C24), c(0xFF202833), c(0xFFEEF2F6), c(0xFF93A0B0), c(0xFF76B82A),
            c(0xFF76B82A), c(0xFFF5A800), c(0xFF1B1300), c(0xFF1E5AA8), c(0xFF06090C), c(0xFFFFB74D), c(0xFFFF6B6B))
        val DAY = HomeTheme("day", "กลางวัน", c(0xFFE9EEF3), c(0xFFFFFFFF), c(0xFFDDE4EC), c(0xFF101820), c(0xFF4A5665), c(0xFF4E8A12),
            c(0xFF4E8A12), c(0xFFB67800), c(0xFFFFFFFF), c(0xFF1E5AA8), c(0xFFD4DCE5), c(0xFFB35C00), c(0xFFC62828))

        /** The picker's choices: `auto` follows the car, the others force a look (for testing). */
        val OPTIONS = listOf("auto" to "อัตโนมัติ", "night" to "กลางคืน", "day" to "กลางวัน")

        /** Same test as MapSpikeService `theme dark=`: anything but a clear "day" bit is night. */
        fun isNight(uiMode: Int) = uiMode and Configuration.UI_MODE_NIGHT_MASK != Configuration.UI_MODE_NIGHT_NO

        /** Forced `night` / `day` win; empty, `auto` or any old theme id follows [night]. Pure. */
        fun resolve(pref: String?, night: Boolean): HomeTheme = when (pref) { "night" -> NIGHT; "day" -> DAY; else -> if (night) NIGHT else DAY }

        fun current(c: Context): HomeTheme = resolve(Prefs.homeTheme(c), isNight(c.resources.configuration.uiMode))

        /** Panel: surface colour, rounded, with a 5 px [line] bar on its top edge (no borders anywhere). */
        fun panel(c: Context, t: HomeTheme, line: Int, radiusDp: Int = 16): Drawable = LinePanel(t.surface, line, Ui.dp(c, radiusDp).toFloat(), Ui.dp(c, 5).toFloat())

        /** Station-code chip: pill, 30 high, min 44 wide, 17 sp bold. */
        fun chip(c: Context, code: String, color: Int, ink: Int = Color.WHITE): TextView = Ui.text(c, code, 17f, ink, true).apply {
            gravity = Gravity.CENTER; minWidth = Ui.dp(c, 44); height = Ui.dp(c, 30); setPadding(Ui.dp(c, 8), 0, Ui.dp(c, 8), 0)
            background = Ui.box(color, Ui.dp(c, 15))
        }
    }
}

/** A rounded surface whose top [bar] px are the line colour, clipped to the same rounded shape. */
private class LinePanel(private val surface: Int, private val line: Int, private val radius: Float, private val bar: Float) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    override fun draw(c: Canvas) {
        val r = RectF(bounds)
        p.color = surface; c.drawRoundRect(r, radius, radius, p)
        path.reset(); path.addRoundRect(r, radius, radius, Path.Direction.CW)
        c.save(); c.clipPath(path); p.color = line; c.drawRect(r.left, r.top, r.right, r.top + bar, p); c.restore()
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Suppress("OVERRIDE_DEPRECATION") override fun getOpacity() = PixelFormat.TRANSLUCENT
}
