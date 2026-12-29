package app.ojapp

import android.content.Context
import android.content.pm.PackageManager

/** Maps' input timer is independent of C5's GPS fixes. Keep the source time even on listener reconnect. */
internal object MapsGpsLog {
    private const val RHYTHM = "MorpheTunnelRhythm"
    private const val KEEPER = "MorpheLocationKeeper"
    private val epoch = Regex("""^\s*(\d{10})\.(\d{3})\s+(\d+)\s+(\d+)\s+\d+\s+([IWEF])\s+($RHYTHM|$KEEPER|am_crash)\s*:\s*(.*)$""")
    private val duration = Regex("""^(no GPS for|location input again after) (\d+) s:""")
    private var watch: LogWatch? = null

    @Synchronized fun start(ctx: Context) {
        if (Edition.PUBLIC || watch != null) return
        val app = ctx.applicationContext
        if (app.checkSelfPermission(android.Manifest.permission.READ_LOGS) != PackageManager.PERMISSION_GRANTED) {
            ProbeLog.post(app, "mapsGps", mapOf("what" to "noReadLogs"))
            return
        }
        // Maps can start before the notification listener. Replay only the last two minutes at startup.
        fun args(from: String) = listOf("-b", "main", "-b", "events", "-v", "epoch,uid", "-T", from,
            "-s", "$RHYTHM:I", "$KEEPER:I", "am_crash:I")
        val since = (System.currentTimeMillis() / 1000 - 120).toString() + ".000"
        var last: Map<String, Any>? = null
        watch = LogWatch(args(since), args("1"), { ProbeLog.post(app, "mapsGps", mapOf("what" to it)) }) { line ->
            val event = parse(line) {
                runCatching { app.packageManager.getPackageUid(BatteryProvider.MAPS_AUTO, 0) }.getOrDefault(-1)
            } ?: return@LogWatch
            if (event != last) ProbeLog.post(app, "mapsGps", event)
            last = event
        }.also { it.start() }
    }

    /** Allowlist event names and numbers only. Never forward log text, stack traces or coordinates. */
    fun parse(line: String, mapsUid: () -> Int): Map<String, Any>? {
        val (sec, ms, uid, pid, level, tag, msg) = epoch.matchEntire(line)?.destructured ?: return null
        val at = sec.toLong() * 1000 + ms.toLong()
        if (tag == "am_crash") {
            // Android 11 ActivityManager event [pid,user,process,flags,exception,...].
            if (uid != "1000" || !msg.startsWith("[")) return null
            val parts = msg.drop(1).split(',', limit = 6)
            if (parts.size < 5 || parts[2] != MicrogCheck.PKG) return null
            val what = if (parts[4] == "java.lang.StackOverflowError") "microgStackOverflow" else "microgCrash"
            return mapOf("at" to at, "pid" to (parts[0].toIntOrNull() ?: return null), "what" to what)
        }
        if (uid.toIntOrNull() != mapsUid()) return null
        val fields = mutableMapOf<String, Any>("at" to at, "pid" to (pid.toIntOrNull() ?: return null))
        fields["what"] = if (tag == RHYTHM) {
            when (msg) {
                "switch -> on" -> "rhythmOn"
                "switch -> off" -> "rhythmOff"
                else -> {
                    val (kind, seconds) = duration.find(msg)?.destructured ?: return null
                    fields["seconds"] = seconds.toLongOrNull() ?: return null
                    if (kind == "no GPS for") "gap" else "resumed"
                }
            }
        } else when {
            msg.startsWith("not on Android 10 (API ") -> "keeperUnsupported"
            msg.startsWith("watching Maps' activities") -> "keeperWatching"
            msg == "switch -> on" -> "keeperOn"
            msg == "switch -> off" || msg == "switched off in the report screen" -> "keeperOff"
            msg.startsWith("no Maps screen visible (") -> "keeperStart"
            msg.startsWith("background service stopped (") || msg.startsWith("Maps screen visible again") -> "keeperStop"
            level != "I" -> "keeperError"
            else -> return null
        }
        return fields
    }
}
