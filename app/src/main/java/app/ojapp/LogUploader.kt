package app.ojapp

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object LogUploader {
    private val LOG_RE = Regex("^notif-[A-Za-z0-9._-]+\\.jsonl$")

    /** Shared with NotifProbeService.append so a rotate never races a write. */
    val fileLock = Any()

    /** Rotated notif-*.jsonl only (incl. leftovers from a failed upload); never the live notif.jsonl. */
    fun isLogFile(name: String) = LOG_RE.matches(name)

    private val SEG_RE = Regex("^notif-(\\d{13})-([0-9a-f]{8})\\.jsonl$")

    /** "<ms>-<hex>" from a segment file name (the server key suffix); null for legacy names from pre-segment builds. */
    fun segId(name: String): String? = SEG_RE.matchEntire(name)?.let { "${it.groupValues[1]}-${it.groupValues[2]}" }

    /** Blocking; call off the main thread. Uploads one segment per request, oldest first; returns the final status text. */
    @Synchronized fun run(ctx: Context): String {
        val token = BuildConfig.UPLOAD_TOKEN
        val url = BuildConfig.UPLOAD_URL
        if (Edition.PUBLIC || token.isEmpty() || url.isEmpty()) return "upload not configured"
        if (!url.startsWith("https://")) return "Upload URL must be https"
        val dir = File(ctx.getExternalFilesDir(null), "probe")
        synchronized(fileLock) { ProbeLog.rotate(dir) }
        val segs = dir.listFiles { f -> isLogFile(f.name) }.orEmpty().sortedBy { it.name }
        if (segs.isEmpty()) return "Nothing to upload"
        var n = 0
        for (seg in segs) {
            val err = uploadOne(ctx, url, token, dir, seg)
            if (err != null) return if (n == 0) err else "Uploaded $n/${segs.size}, then: $err"
            n++
        }
        return "Uploaded $n segment(s)"
    }

    /** Null on HTTP 201 (segment and its images deleted), else the error text. */
    private fun uploadOne(ctx: Context, url: String, token: String, dir: File, seg: File): String? {
        val imgs = File(dir, "img").listFiles().orEmpty().toList()
        val snaps = dir.listFiles { f -> Capture.isSnap(f.name) }.orEmpty().toList()
        val r = post(ctx, url, token, seg, imgs, snaps)
        if (r != 413) return if (r == 201) null else "Upload failed: HTTP $r"
        // too big with attachments: send the bare segment once, keep img/snap for later
        return post(ctx, url, token, seg, emptyList(), emptyList()).let { if (it == 201) null else "Upload failed: HTTP $it" }
    }

    /** HTTP status; on 201 deletes the segment and the attached files. */
    private fun post(ctx: Context, url: String, token: String, seg: File, imgs: List<File>, snaps: List<File>): Int {
        val zip = File(ctx.cacheDir, "probe-upload.zip")
        ZipOutputStream(zip.outputStream().buffered()).use { z ->
            add(z, seg.name, seg)
            imgs.forEach { add(z, "img/${it.name}", it) }
            snaps.forEach { add(z, "snap/${it.name}", it) }
        }
        try {
            val code = send(URL(url + (segId(seg.name)?.let { "?seg=$it" } ?: "")), token, zip)
            if (code != 201) return code
            seg.delete()
            snaps.forEach { it.delete() }
            imgs.forEach { it.delete() } // already uploaded; otherwise every zip regrows toward the 20 MB cap
            return 201
        } finally { zip.delete() }
    }

    private fun send(u: URL, token: String, zip: File): Int {
        val c = u.openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.connectTimeout = 15000
            c.readTimeout = 60000
            c.setRequestProperty("Authorization", "Bearer $token")
            c.setRequestProperty("Content-Type", "application/zip")
            c.setFixedLengthStreamingMode(zip.length())
            zip.inputStream().use { i -> c.outputStream.use { i.copyTo(it) } }
            return c.responseCode
        } finally { c.disconnect() }
    }

    private fun add(z: ZipOutputStream, name: String, f: File) {
        z.putNextEntry(ZipEntry(name))
        f.inputStream().use { it.copyTo(z) }
        z.closeEntry()
    }
}
