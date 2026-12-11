package app.ojapp

import android.content.Context
import android.os.Handler
import android.os.Looper

/** Single owner of the cluster gauge-view map box (CODE 205/207 on turbodog.navigation.system.message). */
object GaugeBox {
    const val OPEN_DELAY_MS = 300L
    private val main by lazy { Handler(Looper.getMainLooper()) }
    @Volatile var sent207 = false
        private set
    private var pending = false
    private var pendingCtx: Context? = null
    private val send207 = Runnable { fire207() }

    fun shouldOpen(sent207: Boolean, pending: Boolean, foreign: Boolean) = !sent207 && !pending && !foreign
    fun shouldClose(sent207: Boolean, foreign: Boolean) = sent207 && !foreign

    /** Sends 205 to reset navi's counter, then 207 after 300 ms. Returns true if opening started; no-op if already open/opening or TurboDog is guiding. */
    @Synchronized fun open(c: Context): Boolean {
        if (!shouldOpen(sent207, pending, CardTest.foreignActive())) return false
        val app = c.applicationContext
        pending = true
        pendingCtx = app
        try { TbtProto.send(app, mapOf("CODE" to 205)) } catch (_: Throwable) {}
        main.removeCallbacks(send207)
        main.postDelayed(send207, OPEN_DELAY_MS)
        return true
    }

    @Synchronized private fun fire207() {
        if (!pending) return
        val c = pendingCtx
        pending = false
        pendingCtx = null
        if (c != null && !CardTest.foreignActive()) {
            try { TbtProto.send(c, mapOf("CODE" to 207)); sent207 = true } catch (_: Throwable) {}
        }
    }

    /** Cancels any pending 207 and sends 205 only if 207 was sent and TurboDog is not guiding. */
    @Synchronized fun close(c: Context, foreign: Boolean = CardTest.foreignActive()) {
        main.removeCallbacks(send207)
        pending = false
        pendingCtx = null
        val wasSent = sent207
        sent207 = false
        if (shouldClose(wasSent, foreign)) {
            try { TbtProto.send(c.applicationContext, mapOf("CODE" to 205)) } catch (_: Throwable) {}
        }
    }

    /** Closes a box that may have been left open by a killed process (ignores in-memory sent207; never sends 205 when foreign). */
    @Synchronized fun closeStale(c: Context, foreign: Boolean = CardTest.foreignActive()) {
        main.removeCallbacks(send207)
        pending = false
        pendingCtx = null
        sent207 = false
        if (!foreign) {
            try { TbtProto.send(c.applicationContext, mapOf("CODE" to 205)) } catch (_: Throwable) {}
        }
    }
}
