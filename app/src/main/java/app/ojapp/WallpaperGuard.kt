package app.ojapp

import android.content.Context
import android.os.SystemClock
import app.ojapp.GestureActions.Action as A

/**
 * Owner 2026-11-25: a 2-finger long press on the home screen opens the launcher's card / wallpaper editor. The launcher does
 * it itself (first finger's long-press timer, no setting or broadcast turns it off), so like FavKey's picker we close it with
 * BACK: for 2 s after the car's 2-finger-hold broadcast (204), only while that editor is the window on screen. A 1-finger
 * long press sends no 204 and still opens the editor. Nothing in the car is changed.
 */
object WallpaperGuard {
    const val WINDOW_MS = 2_000L
    private const val STEP_MS = 250L
    private val h = android.os.Handler(android.os.Looper.getMainLooper())
    private var until = 0L

    fun onHold(c: Context) {
        val now = SystemClock.elapsedRealtime()
        val polling = now < until
        until = now + WINDOW_MS // the car repeats 204 once a second while the fingers stay down: keep watching
        if (!polling) poll(c, 0)
    }

    private fun poll(c: Context, backs: Int) {
        val a11y = LauncherTapService.running
        var n = backs
        if (a11y != null && a11y.deskEditorOpen()) { n++; log(c, "wallpaper back $n: ${a11y.closeDeskEditor()}") }
        if (a11y != null && n < 2 && SystemClock.elapsedRealtime() < until) h.postDelayed({ poll(c, n) }, STEP_MS)
        else { until = 0; if (n == 0) log(c, "wallpaper not seen (top=${a11y?.activePkg()}, a11y=${a11y != null})") }
    }

    private fun log(c: Context, m: String) = GestureCam.log(c, linkedMapOf("code" to GestureActions.HOLD_2, "msg" to m))
}
