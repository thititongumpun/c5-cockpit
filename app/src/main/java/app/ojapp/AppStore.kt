package app.ojapp

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONObject
import java.io.File

class StoreFile(val file: String, val bytes: Long, val sha256: String)

/** [needs] = the microG packages this build works with, any one of them (written by store-push.sh, empty on older rows). file / bytes / sha256 are the base APK; [splits] are the config APKs of a bundle (plan 032), installed in the same session. */
class StoreApp(val pkg: String, val name: String, val versionCode: Long, val versionName: String, val file: String, val bytes: Long, val sha256: String,
               val splits: List<StoreFile> = emptyList(), val icon: String? = null, val updated: String? = null, val needs: List<String> = emptyList()) {
    val totalBytes get() = bytes + splits.sumOf { it.bytes }
}

/** The Worker refused the public store credential. The exception never includes the credential. */
class StoreKeyRefused : Exception("store access refused")

/** The C5 catalog and downloads, authenticated with the owner or installation credential. */
object AppStore {
    /** DOWNGRADE: the car has a newer versionCode; Android refuses that in place, so the old one must be removed first. */
    enum class State { INSTALL, UPDATE, OPEN, DOWNGRADE }

    private val PKG_RE = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")
    private val SHA_RE = Regex("^[0-9a-fA-F]{64}$")
    private val ICON_RE = Regex("^[A-Za-z0-9._-]+\\.(png|webp)$")
    private val DATE_RE = Regex("^\\d{4}-\\d{2}-\\d{2}$")

    /** "2026-11-27" -> "27 พ.ย. 2026", or "27 Nov 2026" when not Thai (same form as the map date); null for anything else. Pure. */
    fun thaiDate(iso: String?): String? = iso?.takeIf { DATE_RE.matches(it) }?.let { OfflineMap.thaiDate("thailand-${it.replace("-", "")}-z13.pmtiles") }

    /** Store row text while installing (#80): % + MB while downloading, กำลังติดตั้ง… once every byte is in. */
    fun progressText(done: Long, total: Long): String = when {
        total > 0 && done >= total -> tr("Installing…", "กำลังติดตั้ง…")
        total > 0 -> tr("Downloading ${done * 100 / total}% · ${Math.round(done / 1e6)}/${Math.round(total / 1e6)} MB", "กำลังโหลด ${done * 100 / total}% · ${Math.round(done / 1e6)}/${Math.round(total / 1e6)} MB")
        else -> tr("Downloading ${Updater.mb(done)}", "กำลังโหลด ${Updater.mb(done)}")
    }

    /** Entries with a missing / bad field are dropped (the file name goes into a URL, the sha gates the install). */
    fun parseCatalog(json: String): List<StoreApp> {
        val arr = JSONObject(json).getJSONArray("apps")
        return (0 until arr.length()).mapNotNull { i ->
            try {
                val o = arr.getJSONObject(i)
                val splits = o.optJSONArray("splits")?.let { a -> (0 until a.length()).map { j -> a.getJSONObject(j).let { StoreFile(it.getString("file"), it.getLong("bytes"), it.getString("sha256")) } } } ?: emptyList()
                StoreApp(o.getString("pkg"), o.getString("name"), o.getLong("versionCode"), o.getString("versionName"),
                    o.getString("file"), o.getLong("bytes"), o.getString("sha256"), splits,
                    o.optString("icon").takeIf { ICON_RE.matches(it) }, o.optString("updated").takeIf { DATE_RE.matches(it) },
                    MicrogCheck.parseNeeds(o.optString("needs")))
                    .takeIf { PKG_RE.matches(it.pkg) && Updater.validApk(it.file) && SHA_RE.matches(it.sha256) &&
                        it.splits.all { s -> Updater.validApk(s.file) && SHA_RE.matches(s.sha256) } }
            } catch (_: Exception) { null }
        }
    }

    /** Verify every APK in the install session. */
    fun verifiable(app: StoreApp) = SHA_RE.matches(app.sha256) && app.splits.all { SHA_RE.matches(it.sha256) }

    fun state(installedVersion: Long?, app: StoreApp) = when {
        installedVersion == null -> State.INSTALL
        installedVersion < app.versionCode -> State.UPDATE
        installedVersion > app.versionCode -> State.DOWNGRADE
        else -> State.OPEN
    }

    /** Owner token when compiled in, else the store key (public build). */
    fun bearer(ctx: Context): String? = BuildConfig.UPLOAD_TOKEN.takeIf { it.isNotEmpty() } ?: StoreKey.get(ctx)

    /** The Worker's /store/<name>; null when no store base is compiled in. */
    private fun url(name: String): String? = BuildConfig.STORE_BASE.takeIf { it.startsWith("https://") }?.let { "$it/store/$name" }

    /** At most [cap] bytes; reads one byte more so an oversized body fails the check. */
    internal fun readCapped(s: java.io.InputStream, cap: Int): ByteArray = s.use {
        val b = ByteArray(cap + 1); var n = 0
        while (n < b.size) { val r = it.read(b, n, b.size - n); if (r < 0) break; n += r }
        check(n <= cap) { "too big" }; b.copyOf(n)
    }
    /** Blocking. The cached or downloaded icon (file name holds pkg + versionCode, so a cached one is never stale); null on any error or when the app has no icon. */
    fun fetchIcon(ctx: Context, app: StoreApp): Bitmap? {
      return try {
        val name = app.icon ?: return null
        val f = File(File(ctx.cacheDir, "store-icons").apply { mkdirs() }, name)
        if (!f.exists()) {
            val c = Updater.open(url(name) ?: return null, bearer(ctx) ?: return null)
            try {
                check(c.responseCode == 200)
                f.writeBytes(readCapped(c.inputStream, 512 * 1024))
            } finally { c.disconnect() }
        }
        BitmapFactory.decodeFile(f.path)
      } catch (_: Throwable) { null }
    }

    /** Blocking. */
    fun fetchCatalog(ctx: Context): List<StoreApp> {
        val credential = bearer(ctx) ?: error("store access missing")
        val address = url("apps.json") ?: error("store not configured")
        val conn = Updater.open(address, credential)
        return try {
            val code = conn.responseCode
            if (code == 401 && Edition.PUBLIC) {
                StoreKey.clear(ctx, credential)
                throw StoreKeyRefused()
            }
            check(code == 200) { "store HTTP $code" }
            conn.inputStream.bufferedReader().use { parseCatalog(it.readText()) }
        } finally {
            conn.disconnect()
        }
    }

    /** Blocking. Download every file + SHA check + one PackageInstaller session; false = SHA mismatch, nothing installed. The result arrives in InstallReceiver. */
    fun installApp(ctx: Context, app: StoreApp, progress: (done: Long, total: Long) -> Unit = { _, _ -> }): Boolean {
        check(verifiable(app)) { tr("File check data is incomplete", "ข้อมูลตรวจสอบไฟล์ไม่ครบ") }
        val credential = bearer(ctx) ?: error(tr("Open the C5 store to get access again", "เปิดร้าน C5 เพื่อรับสิทธิ์อีกครั้ง"))
        val all = listOf(StoreFile(app.file, app.bytes, app.sha256)) + app.splits
        val files = all.map { File(ctx.cacheDir, it.file) }
        val total = app.totalBytes
        try {
            var before = 0L
            all.forEachIndexed { i, sf ->
                val address = url(sf.file) ?: error("store not configured")
                val ok = Updater.download(address, files[i], sf.sha256, credential) { progress(before + it, total) }
                if (!ok) return false
                before += files[i].length()
            }
            progress(total, total)
            Updater.install(ctx, files)
            return true
        } catch (e: Updater.ApkHttpError) {
            if (e.code != 401 || !Edition.PUBLIC) throw e
            StoreKey.clear(ctx, credential)
            throw StoreKeyRefused()
        } finally { files.forEach { it.delete() } } // Maps / YouTube are ~150 MB; the session already holds its own copy
    }
}
