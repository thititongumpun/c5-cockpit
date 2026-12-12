package app.ojapp

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Uploads the probe log without the driver: every PERIOD_MS while the process is alive, plus kicks (car off, nav end, network back, start). */
object AutoUpload {
    const val PERIOD_MS = 10 * 60_000L
    const val MIN_GAP_MS = 60_000L   // kicks closer than this to the last attempt are deferred, not dropped
    const val MIN_BYTES = 4096L      // a periodic run skips a nearly empty live file (its own "upload" row must not cause the next upload)

    /** 1, 2, 4, 8, 16, then 30 min. */
    fun backoffMs(failures: Int): Long = if (failures >= 6) 30 * 60_000L else 60_000L shl (failures - 1).coerceAtLeast(0)

    /** forced = car off / nav end / start: upload anything; otherwise only whole segments or >= MIN_BYTES of live rows. */
    fun worth(forced: Boolean, liveBytes: Long, hasSegments: Boolean): Boolean =
        hasSegments || if (forced) liveBytes > 0 else liveBytes >= MIN_BYTES

    fun ok(result: String) = result.startsWith("Uploaded") && !result.contains(", then:") || result == "Nothing to upload"

    @Volatile var status = "idle"; private set

    private var h: Handler? = null
    private lateinit var app: Context
    private var failures = 0
    private var lastAttempt = 0L // elapsedRealtime of the last upload attempt; 0 = none yet
    private var pending: Runnable? = null
    private var pendingForced = false

    // shortcut: in-process timer, runs only while NotifProbeService keeps the process alive; move to JobScheduler if uploads stop when OJApp is not opened
    @Synchronized fun start(ctx: Context) {
        if (h != null || Edition.PUBLIC) return // public: no handler, so kick() is a no-op too
        app = ctx.applicationContext
        h = Handler(HandlerThread("AutoUpload").also { it.start() }.looper)
        try {
            app.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    val caps = app.getSystemService(ConnectivityManager::class.java).getNetworkCapabilities(network)
                    Telemetry.onNet(app, true, when {
                        caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> "wifi"
                        caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "cell"
                        else -> "other"
                    })
                    h?.post { failures = 0 }; kick("network", forced = false)
                }
                override fun onLost(network: Network) = Telemetry.onNet(app, false, "none")
            })
        } catch (e: Throwable) { status = "network watch failed: ${e.message}" }
        var wasActive = NavState.current.active
        NavState.listeners.add { val a = NavState.current.active; if (wasActive && !a) kick("nav end"); wasActive = a }
        kick("start")
    }

    fun kick(reason: String, forced: Boolean = true) { h?.post { attempt(reason, forced) } }

    /** Keeps exactly one pending run. */
    private fun schedule(delay: Long, reason: String = "timer", forced: Boolean = false) {
        val hh = h ?: return
        pending?.let { hh.removeCallbacks(it) }
        val f = forced || pendingForced // a deferred car-off/nav-end kick must survive a later non-forced one
        pendingForced = f
        pending = Runnable { pendingForced = false; attempt(reason, f) }.also { hh.postDelayed(it, delay) }
    }

    private fun attempt(reason: String, forced: Boolean) {
        try { attemptInner(reason, forced) } catch (t: Throwable) { status = "error: $t"; schedule(PERIOD_MS) } // nothing may kill the HandlerThread
    }

    private fun attemptInner(reason: String, forced: Boolean) {
        if (!Prefs.autoUpload(app)) { status = "off"; schedule(PERIOD_MS); return }
        val now = SystemClock.elapsedRealtime()
        if (lastAttempt != 0L && now - lastAttempt < MIN_GAP_MS) { schedule(lastAttempt + MIN_GAP_MS - now, reason, forced); return }
        val dir = File(app.getExternalFilesDir(null), "probe")
        val hasSegs = dir.listFiles { f -> LogUploader.isLogFile(f.name) }.orEmpty().isNotEmpty()
        if (!worth(forced, File(dir, "notif.jsonl").length(), hasSegs)) { schedule(PERIOD_MS); return }
        if (app.getSystemService(ConnectivityManager::class.java).activeNetwork == null) { status = "waiting for network"; schedule(PERIOD_MS); return }
        lastAttempt = now
        val r = try { LogUploader.run(app) } catch (e: Exception) { "Upload error: ${e.message}" }
        try { Tg.postStatus(app) } catch (_: Throwable) {} // #87: /status stays as fresh as the last upload
        try { Tg.flush(app) } catch (_: Throwable) {}
        if (ok(r)) { failures = 0; schedule(PERIOD_MS) } else { failures++; schedule(backoffMs(failures)) }
        status = "${SimpleDateFormat("HH:mm", Locale.US).format(Date())} $reason: $r"
        if (r != "Nothing to upload")
            ProbeLog.append(app, """{"time":${System.currentTimeMillis()},"event":"upload","msg":${ExtrasJson.quote("$reason: $r")}}""")
    }
}
