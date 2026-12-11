package app.ojapp

import android.os.SystemClock

/** Foreign-nav (TurboDog) latch: tells NavBridge / GaugeBox when another sender owns the cluster card. */
object CardTest {
    /** elapsedRealtime of the last foreign 201 / of any foreign frame. */
    @Volatile var foreignAt = TbtProto.NEVER
    @Volatile var foreignLastAt = TbtProto.NEVER

    /** Set by NavBridge while it owns the card. */
    @Volatile var bridgeOpen = false
    /** True from a foreign 201/202 until a foreign 203: TurboDog can be silent 17-112 s inside a live session. */
    @Volatile var foreignOpen = false
    /** An open latch expires after 300 s without any foreign frame, so a lost 203 can't silence our card forever. */
    fun latchActive(open: Boolean, lastAt: Long, foreignAt: Long, now: Long) = (open && now - lastAt < 300_000) || now - foreignAt < 10_000
    fun foreignActive(): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (foreignOpen && now - foreignLastAt >= 300_000) foreignOpen = false
        return latchActive(foreignOpen, foreignLastAt, foreignAt, now)
    }

    /** Time the receiver was registered (0 = not listening). */
    @Volatile var listenSince = 0L // elapsedRealtime

    /** Set by NotifProbeService while its receiver is registered: without it foreign-nav detection is blind. */
    @Volatile var listening = false
}
