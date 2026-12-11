package app.ojapp

import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.GZIPOutputStream

/** One tap records what an adb session used to: system logcat for SECONDS, three dumpsys sections, and (via LauncherTapService) every tapped view id. */
object Capture {
    const val SECONDS = 60
    const val MAX_BYTES = 6L * 1024 * 1024 // raw text; gzip makes it roughly a tenth
    private val SNAP_RE = Regex("^snap-\\d{13}\\.txt\\.gz$")
    fun isSnap(name: String) = SNAP_RE.matches(name)
    fun snapName(ms: Long) = "snap-$ms.txt.gz"
    @Volatile var until = 0L; private set
    fun active() = SystemClock.elapsedRealtime() < until

    private fun log(c: Context, msg: String) = ProbeLog.post(c, "capture", mapOf("msg" to msg))

    /** Copies at most [max] bytes; returns bytes copied. */
    internal fun copy(i: InputStream, o: OutputStream, max: Long): Long {
        val buf = ByteArray(8192); var n = 0L
        while (n < max) {
            // the timeout thread's destroy() closes the pipe: read then throws (InterruptedIOException on the car) instead of returning -1
            val r = try { i.read(buf, 0, minOf(buf.size.toLong(), max - n).toInt()) } catch (_: java.io.IOException) { -1 }
            if (r < 0) break
            o.write(buf, 0, r); n += r
        }
        return n
    }

    /** Returns at once; [done] gets the final status text on a background thread. */
    fun start(ctx: Context, done: (String) -> Unit) {
        if (Edition.PUBLIC) return done("not available") // public: done runs on the caller's thread
        val c = ctx.applicationContext
        if (active()) return done("already recording")
        // not granted -> say so and do nothing; every other feature is unaffected
        if (c.checkSelfPermission("android.permission.READ_LOGS") != PackageManager.PERMISSION_GRANTED) return done("needs READ_LOGS (tools/install.sh)")
        until = SystemClock.elapsedRealtime() + SECONDS * 1000L
        Thread {
            val ms = System.currentTimeMillis()
            val dir = File(c.getExternalFilesDir(null), "probe").also { it.mkdirs() }
            val part = File(dir, snapName(ms) + ".part")
            dir.listFiles { f -> f.name.startsWith("snap-") && f.name.endsWith(".txt.gz.part") }?.forEach { it.delete() } // leftovers of a killed capture
            try {
                log(c, "start")
                GZIPOutputStream(part.outputStream().buffered()).use { out ->
                    val p = Runtime.getRuntime().exec(arrayOf("logcat", "-v", "threadtime", "-T", "3000"))
                    Thread { try { Thread.sleep(SECONDS * 1000L) } catch (_: InterruptedException) {}; p.destroy() }.start()
                    try { copy(p.inputStream, out, MAX_BYTES) } finally { p.destroy() }
                    if (c.checkSelfPermission("android.permission.DUMP") == PackageManager.PERMISSION_GRANTED) {
                        for (name in listOf("accessibility", "window windows", "input", "netpolicy", "connectivity")) { // net*: is one app's network blocked (Maps "no internet" 2026-12-10)
                            out.write("\n==== dumpsys $name\n".toByteArray())
                            val d = Runtime.getRuntime().exec((listOf("dumpsys") + name.split(' ')).toTypedArray())
                            Thread { try { Thread.sleep(10_000) } catch (_: InterruptedException) {}; d.destroy() }.start()
                            try { copy(d.inputStream, out, 1L shl 20) } finally { d.destroy() }
                        }
                    } else out.write("\n==== dumpsys skipped: DUMP not granted (tools/install.sh)\n".toByteArray())
                }
                val fin = File(dir, snapName(ms))
                if (!part.renameTo(fin)) throw java.io.IOException("rename failed")
                until = 0
                AutoUpload.kick("capture")
                val kb = fin.length() / 1024
                log(c, "saved ${fin.name} $kb KB")
                done("saved ${fin.name} ($kb KB)")
            } catch (t: Throwable) {
                part.delete(); until = 0
                done("failed: $t")
            }
        }.start()
    }
}
