package app.ojapp

import android.content.Context
import java.io.File
import java.io.RandomAccessFile

/** Single writer for probe/notif.jsonl; shares LogUploader.fileLock so a rotating upload never garbles a line. */
object ProbeLog {
    const val SEG_CAP = 1L * 1024 * 1024      // rotate the live file at 1 MB
    const val TOTAL_CAP = 16L * 1024 * 1024   // unsent segments kept while offline; the oldest are dropped beyond this
    private var tailChecked = false

    /** "notif-1795414450960-3c77c21d.jsonl": 13-digit ms sorts by time; LogUploader.segId turns it into the server key. */
    fun segName(ms: Long, rand: String) = "notif-$ms-$rand.jsonl"

    /** Names to delete, oldest first, so that the rest fit in [cap]. The newest is never deleted. Pure. */
    fun prune(segs: List<Pair<String, Long>>, cap: Long): List<String> {
        var total = 0L
        val drop = mutableListOf<String>()
        segs.sortedByDescending { it.first }.forEachIndexed { i, (name, size) ->
            total += size
            if (i > 0 && total > cap) drop += name
        }
        return drop.sorted()
    }

    /** Caller holds LogUploader.fileLock. Renames a non-empty live file to a new segment; returns it, or null. */
    fun rotate(dir: File): File? {
        val f = File(dir, "notif.jsonl")
        if (!f.exists() || f.length() == 0L) return null
        val seg = File(dir, segName(System.currentTimeMillis(), java.util.UUID.randomUUID().toString().take(8)))
        return if (f.renameTo(seg)) seg else null
    }

    private val writer = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "ojapp-log").apply { isDaemon = true } }

    /** One row `{"time","event",<fields>}`, written on a single thread so rows land in call order. Never throws. */
    fun post(c: Context, event: String, fields: Map<String, Any?> = emptyMap()) {
        if (Edition.PUBLIC) return // public build records no logs
        try {
            val app = c.applicationContext
            val row = ProbeJson.row(System.currentTimeMillis(), event, fields)
            writer.execute { try { append(app, row) } catch (_: Throwable) {} }
        } catch (_: Throwable) {}
    }

    fun day(ms: Long): String = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date(ms))

    fun append(ctx: Context, line: String) {
        if (Edition.PUBLIC) return
        synchronized(LogUploader.fileLock) { appendLocked(ctx, line) }
    }

    private fun appendLocked(ctx: Context, line: String) {
        val dir = File(ctx.getExternalFilesDir(null), "probe").also { it.mkdirs() }
        val f = File(dir, "notif.jsonl")
        if (!tailChecked) { // a process killed mid-write must not glue two rows together
            tailChecked = true
            if (f.length() > 0 && RandomAccessFile(f, "r").use { it.seek(it.length() - 1); it.read() } != '\n'.code) f.appendText("\n")
        }
        if (f.length() > SEG_CAP) {
            rotate(dir)
            val segs = dir.listFiles { x -> LogUploader.isLogFile(x.name) }.orEmpty()
            val drop = prune(segs.map { it.name to it.length() }, TOTAL_CAP)
            val bytes = segs.filter { it.name in drop }.sumOf { it.length() }
            drop.forEach { File(dir, it).delete() }
            if (drop.isNotEmpty())
                f.appendText("""{"time":${System.currentTimeMillis()},"event":"log","msg":"dropped ${drop.size} segment(s), $bytes B: offline too long"}""" + "\n")
        }
        f.appendText(line + "\n")
    }
}
