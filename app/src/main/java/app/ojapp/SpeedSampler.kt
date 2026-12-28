package app.ojapp

import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/** One main-thread tick a second per active trip: VHAL speed when Android already granted it, else the CAN dashboard speed. */
internal class SpeedSampler(private val context: Context, private val onSecond: (now: Long, speedKmh: Double?, flow: Int?) -> Unit) : Runnable {
    private val handler = Handler(Looper.getMainLooper())
    private var live = true
    private var stopVhal: (() -> Unit)? = null
    @Volatile private var vhal: Double? = null
    @Volatile private var vhalAt = 0L
    @Volatile private var can: Double? = null // CAN may send changes only, so a held value still counts
    private var flow: Int? = null

    fun start() {
        if (context.checkSelfPermission("android.car.permission.CAR_SPEED") == PackageManager.PERMISSION_GRANTED) {
            stopVhal = runCatching { VhalSpeed.start(context) { speed, at -> vhal = speed; vhalAt = at } }.getOrNull()
        }
        handler.postDelayed(this, 1000)
    }

    fun canSpeed(v: IntArray) { can = TripStore.speed(v)?.toDouble() }
    fun energyFlow(v: IntArray) { flow = v.firstOrNull() }

    /** For Maps' speed pill, any thread: the dashboard's own figure first. */
    fun shown(): Double? = can ?: vhal?.takeIf { SystemClock.elapsedRealtime() - vhalAt in 0..1500 }

    override fun run() {
        if (!live) return
        val now = SystemClock.elapsedRealtime()
        onSecond(now, vhal?.takeIf { now - vhalAt in 0..1500 } ?: can, flow)
        handler.postDelayed(this, 1000)
    }

    fun stop() {
        live = false
        handler.removeCallbacks(this)
        runCatching { stopVhal?.invoke() }
    }
}
