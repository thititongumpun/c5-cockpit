package app.ojapp

/** Tails `logcat <args>` on a daemon thread; when the stream ends it logs and restarts with [restartArgs] after 5 s, doubling to 60 s, until [stop]. */
class LogWatch(private val args: List<String>, private val restartArgs: List<String>, private val log: (String) -> Unit, private val onLine: (String) -> Unit) {
    @Volatile private var stopped = false
    @Volatile private var proc: Process? = null
    private var thread: Thread? = null

    fun start() {
        thread = Thread {
            var a = args
            var delay = 5_000L; var runs = 0
            while (!stopped) {
                val t0 = android.os.SystemClock.elapsedRealtime() // wall clock jumps on time sync
                var p: Process? = null
                try {
                    p = Runtime.getRuntime().exec((listOf("logcat") + a).toTypedArray())
                    proc = p
                    if (stopped) break // stop() raced the spawn
                    if (runs < 3) log("watching") // a logcat that exits at once must not spam the log
                    p.inputStream.bufferedReader().forEachLine { l -> if (!stopped) onLine(l) }
                } catch (_: InterruptedException) { break } catch (_: Throwable) {
                } finally { p?.destroy() }
                if (stopped) break
                if (runs++ < 3) log("watch ended")
                a = restartArgs
                // back off 5 s doubling to 60 s; a run that lasted over a minute resets it
                if (android.os.SystemClock.elapsedRealtime() - t0 > 60_000) { delay = 5_000; runs = 0 }
                try { Thread.sleep(delay) } catch (_: InterruptedException) { break }
                delay = minOf(delay * 2, 60_000)
            }
        }.apply { isDaemon = true; start() }
    }

    fun stop() { stopped = true; proc?.destroy(); thread?.interrupt() }
}
