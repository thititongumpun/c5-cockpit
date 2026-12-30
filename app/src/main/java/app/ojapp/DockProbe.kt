package app.ojapp

import android.content.Context

/**
 * #52 safety net: the probe buttons are gone, but a dock hidden by a dead process's probe C (SystemUI theme broadcast, state 1)
 * is still shown again here (state 2). The real toggle is [Dock]. Logs `event:"dock"` rows.
 */
object DockProbe {
    // C outlives the process (a removed window), so a pending undo is kept to redo after a crash
    private fun sp(c: Context) = c.getSharedPreferences("dockprobe", Context.MODE_PRIVATE)

    private fun log(c: Context, what: String, step: String, result: String, error: String? = null) {
        ProbeLog.post(c, "dock", mapOf("what" to what, "step" to step, "result" to result, "error" to error))
    }

    /** Undo whatever is active (or left pending by a dead process). Safe to call any time; also from the app / service stop. */
    fun restore(ctx: Context, why: String) {
        val c = ctx.applicationContext
        val what = sp(c).getString("pending", null) ?: return
        val err = try {
            c.sendBroadcast(Dock.theme(2))
            null
        } catch (t: Throwable) { t.toString() }
        if (err == null) sp(c).edit().clear().apply() // on failure the pending undo stays for recover()
        log(c, what, "restore:$why", if (err == null) "ok" else "failed", err)
        StatusPills.say(if (err == null) tr("Dock is back", "แถบล่างกลับมาแล้ว") else tr("Restoring the dock failed: $err", "คืนแถบล่างไม่สำเร็จ: $err"), if (err == null) "✓" else "!",
            if (err == null) 0xFF3DDC84.toInt() else 0xFFFF5252.toInt(), if (err == null) 4000 else 10000)
    }

    /** Service start: undo a probe a dead process left behind. */
    fun recover(ctx: Context) = restore(ctx, "recover")
}
