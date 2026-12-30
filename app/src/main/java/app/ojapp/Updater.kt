package app.ojapp

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

class VersionInfo(val code: Int, val name: String, val apk: String, val sha256: String, val notes: List<String> = emptyList(), val notesEn: List<String> = emptyList()) {
    /** What the "new version" box lists: Thai when the system is Thai, else English; Thai too when the file has no English list. */
    val shownNotes get() = if (java.util.Locale.getDefault().language == "th" || notesEn.isEmpty()) notes else notesEn
}
/** A parsed version.json and where it came from: download the APK from the same base, with the bearer when auth. */
class Found(val info: VersionInfo, val base: String, val auth: Boolean)

object Updater {
    internal class ApkHttpError(val code: Int) : IllegalStateException("apk HTTP $code")

    /** Public bucket: map files only; app updates come from the Worker /ota (plan 114). */
    const val BASE = "https://pub-2c9360bf17894030ad9f67e7ad9c312a.r2.dev"
    private val APK_RE = Regex("^[A-Za-z0-9._-]+\\.apk$")
    @Volatile var status = "idle"

    fun validApk(n: String) = APK_RE.matches(n)

    private val STALE_RE = Regex("^ojapp-probe-(\\d+)\\.apk$")
    /** Cached release APKs whose version is already installed (or older). */
    fun staleApks(names: List<String>, installed: Int) =
        names.filter { n -> STALE_RE.matchEntire(n)?.groupValues?.get(1)?.toIntOrNull()?.let { it <= installed } == true }

    // shortcut: regex parse assumes flat version.json with no escaped quotes, fine for our own file.
    fun parse(json: String): VersionInfo? {
        fun s(k: String) = Regex("\"$k\"\\s*:\\s*\"([^\"]*)\"").find(json)?.groupValues?.get(1)
        // optional "notes" (Thai) and "notesEn":["..",".."] written by .github/release-notes.py (no quote or bracket inside a note)
        fun list(k: String) = Regex("\"$k\"\\s*:\\s*\\[([^\\]]*)]").find(json)?.groupValues?.get(1)
            ?.let { Regex("\"([^\"]*)\"").findAll(it).map { m -> m.groupValues[1] }.toList() } ?: emptyList()
        val code = Regex("\"versionCode\"\\s*:\\s*(\\d+)").find(json)?.groupValues?.get(1)?.toIntOrNull()
        return VersionInfo(code ?: return null, s("versionName") ?: return null, s("apk") ?: return null, s("sha256") ?: return null, list("notes"), list("notesEn"))
    }

    /** Body of the "new version" box: version and size, then what is new (at most 6 lines, so the box fits the screen). */
    fun noticeBody(name: String, size: String, notes: List<String>) =
        "$name · $size" + if (notes.isEmpty()) "" else notes.take(6).joinToString("\n", "\n\n") { "• $it" }

    fun shaMatches(actualHex: String, expected: String) = actualHex.equals(expected.trim(), ignoreCase = true)

    /** A bearer (owner token or store key) only goes to the Worker's /store/ and /ota/ (plan 114); never to public downloads. Pure. */
    fun bearerAllowed(url: String, storeBase: String): Boolean =
        storeBase.startsWith("https://") && (url.startsWith("$storeBase/store/") || url.startsWith("$storeBase/ota/"))

    /** bearer = Authorization for the Worker (store, OTA); public files need none. A bearer request follows no redirect, so a 3xx cannot carry it to another host. */
    internal fun open(url: String, bearer: String? = null, storeBase: String = BuildConfig.STORE_BASE): HttpURLConnection {
        require(url.startsWith("https://")) { "https only" }
        if (bearer != null && !bearerAllowed(url, storeBase)) throw IllegalArgumentException("bearer to a foreign host")
        return (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000; readTimeout = 30000
            if (bearer != null) { instanceFollowRedirects = false; setRequestProperty("Authorization", "Bearer $bearer") }
        }
    }
    private fun ownerBearer(auth: Boolean) = if (auth) BuildConfig.UPLOAD_TOKEN else null

    /** The newest version found by the automatic check (#26) and its APK size in bytes (null = unknown). */
    @Volatile var available: Pair<VersionInfo, Long?>? = null
    @Volatile var lastAutoCheck = 0L

    const val LATER_MS = 24 * 3600_000L

    /** Notice on Wi-Fi for a newer version; a postponed version (laterCode) again after 24 h. */
    fun shouldPrompt(latest: Int, installed: Int, laterCode: Int, laterAt: Long, now: Long, wifi: Boolean) =
        wifi && latest > installed && (latest > laterCode || now - laterAt >= LATER_MS)

    fun mb(bytes: Long) = "%.1f MB".format(java.util.Locale.US, bytes / 1e6)

    /** Worker OTA base (plan 114), null when the Worker URL or token is not compiled in (same derivation as AppStore.url). */
    fun otaBase(uploadUrl: String, token: String): String? =
        if (uploadUrl.startsWith("https://") && token.isNotEmpty()) uploadUrl.removeSuffix("/upload") + "/ota" else null

    private val REPO_RE = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")
    /** Public build: latest GitHub release of the open-source repo, null when the repo is unset or malformed. */
    fun publicBase(repo: String): String? = if (REPO_RE.matches(repo)) "https://github.com/$repo/releases/latest/download" else null

    /** The first base whose version.json parses; a base that throws, gives null or does not parse is skipped. */
    fun latestFrom(bases: List<Pair<String, Boolean>>, fetch: (url: String, auth: Boolean) -> String?): Found? {
        for ((base, auth) in bases) {
            val v = try { fetch("$base/version.json", auth)?.let(::parse) } catch (_: Exception) { null } ?: continue
            return Found(v, base, auth)
        }
        return null
    }

    private fun fetchText(url: String, auth: Boolean): String {
        val c = open(url, ownerBearer(auth))
        try { check(c.responseCode == 200) { "version.json HTTP ${c.responseCode}" }; return c.inputStream.bufferedReader().readText() } finally { c.disconnect() }
    }

    /** Blocking. version.json from the Worker /ota (owner) or the GitHub release (public); null when it does not parse. */
    fun latest(): Found? {
        val bases = if (Edition.PUBLIC) listOfNotNull(publicBase(BuildConfig.PUBLIC_REPO)?.let { it to false })
            else listOfNotNull(otaBase(BuildConfig.UPLOAD_URL, BuildConfig.UPLOAD_TOKEN)?.let { it to true })
        return latestFrom(bases, ::fetchText)
    }

    /** Blocking. APK size from a HEAD request, so version.json and release.sh stay unchanged; null when the server gives none. */
    fun apkSize(f: Found): Long? {
        if (!validApk(f.info.apk)) return null
        val c = open("${f.base}/${f.info.apk}", ownerBearer(f.auth))
        return try {
            c.requestMethod = "HEAD"
            c.setRequestProperty("Accept-Encoding", "identity") // with gzip Android drops Content-Length
            c.contentLengthLong.takeIf { c.responseCode == 200 && it > 0 }
        } catch (_: Exception) { null } finally { c.disconnect() }
    }

    /** Blocking; call off the main thread. Returns the final status text. */
    fun run(ctx: Context, installed: Int, progress: (String) -> Unit): String {
        val found = latest() ?: return "Update error: no version.json"
        if (found.info.code <= installed) return "Up to date (${BuildConfig.VERSION_NAME})"
        if (!validApk(found.info.apk)) return "Rejected apk name: ${found.info.apk}"
        ctx.cacheDir.listFiles { f -> f.name.endsWith(".apk") }?.forEach { it.delete() } // leftovers of cancelled installs
        progress("Downloading ${found.info.name}...")
        if (!download("${found.base}/${found.info.apk}", File(ctx.cacheDir, found.info.apk), found.info.sha256, ownerBearer(found.auth)))
            return "SHA-256 mismatch, update discarded"
        val v = found.info
        progress("Installing ${v.name}...")
        install(ctx, listOf(File(ctx.cacheDir, v.apk)))
        return "Install requested for ${v.name}"
    }

    /** Blocking. Downloads url to f; false (file deleted) when the SHA-256 differs, throws on HTTP / IO errors. */
    internal fun download(url: String, f: File, sha256: String, bearer: String? = null, onBytes: (Long) -> Unit = {}): Boolean {
        val md = MessageDigest.getInstance("SHA-256")
        var done = 0L
        var tries = 0
        f.delete()
        // car 2026-11-29: the 286 MB Maps APK stalled > 15 s twice and restarted from 0 each time; resume with Range instead
        while (true) {
            val c = open(url, bearer)
            try {
                if (done > 0) c.setRequestProperty("Range", "bytes=$done-")
                val code = c.responseCode
                if (code == 200 && done > 0) { done = 0; md.reset() } // server ignored the range: start over
                else if (code != 200 && code != 206) throw ApkHttpError(code)
                c.inputStream.use { i -> java.io.FileOutputStream(f, done > 0).use { o ->
                    val buf = ByteArray(65536)
                    while (true) { val n = i.read(buf); if (n < 0) break; md.update(buf, 0, n); o.write(buf, 0, n); done += n; onBytes(done) }
                } }
                break
            } catch (e: java.io.IOException) {
                if (++tries >= RETRIES) { f.delete(); throw e }
                Thread.sleep(3000L * tries)
            } catch (e: Exception) { f.delete(); throw e } finally { c.disconnect() }
        }
        if (!shaMatches(md.digest().joinToString("") { "%02x".format(it) }, sha256)) { f.delete(); return false }
        return true
    }
    private const val RETRIES = 8

    fun install(ctx: Context, files: List<File>) {
        val pi = ctx.packageManager.packageInstaller
        val id = pi.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply { setSize(files.sumOf { it.length() }) })
        pi.openSession(id).use { s ->
            files.forEachIndexed { i, f -> s.openWrite("apk_$i.apk", 0, f.length()).use { o -> f.inputStream().use { it.copyTo(o) }; s.fsync(o) } }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            s.commit(PendingIntent.getBroadcast(ctx, id, Intent(ctx, InstallReceiver::class.java), flags).intentSender)
        }
    }
}
