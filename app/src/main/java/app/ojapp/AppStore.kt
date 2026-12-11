package app.ojapp

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONObject
import java.io.File

class StoreFile(val file: String, val bytes: Long, val sha256: String)

/** file / bytes / sha256 are the base APK; [splits] are the config APKs of a bundle (plan 032), installed in the same session. */
class StoreApp(val pkg: String, val name: String, val versionCode: Long, val versionName: String, val file: String, val bytes: Long, val sha256: String,
               val splits: List<StoreFile> = emptyList(), val icon: String? = null, val updated: String? = null,
               /** Absolute download URL, keyless entries only (GitHub / JStore); null = the Worker's /store/<file>. */
               val url: String? = null) {
    val totalBytes get() = bytes + splits.sumOf { it.bytes }
}

/** The Worker refused the store key (HTTP 401): ask for a new one. Constant message, the key is never in it. */
class StoreKeyRefused : Exception("store key refused")

/** Plan 031 (#20): the owner's sideloaded apps from the private store bucket, via the Worker's bearer `GET /store/<name>`.
 *  Plan 114: a public build uses a store key on the same /store, or, without one, the keyless public sources. */
object AppStore {
    enum class Source { OWNER, KEYED, KEYLESS }
    fun source(token: String, key: String?, public: Boolean): Source = when {
        token.isNotEmpty() -> Source.OWNER
        key != null -> Source.KEYED
        else -> Source.KEYLESS
    }

    /** DOWNGRADE: the car has a newer versionCode; Android refuses that in place, so the old one must be removed first. REINSTALL: test channel, same versionCode (a new build looks the same). */
    enum class State { INSTALL, UPDATE, OPEN, DOWNGRADE, REINSTALL }

    private val PKG_RE = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")
    private val SHA_RE = Regex("^[0-9a-fA-F]{64}$")
    private val ICON_RE = Regex("^[A-Za-z0-9._-]+\\.(png|webp)$")
    private val DATE_RE = Regex("^\\d{4}-\\d{2}-\\d{2}$")

    /** "2026-11-27" -> "27 พ.ย. 2026" (same form as the map date); null for anything else. Pure. */
    fun thaiDate(iso: String?): String? = iso?.takeIf { DATE_RE.matches(it) }?.let { OfflineMap.thaiDate("thailand-${it.replace("-", "")}-z13.pmtiles") }

    /** Store row text while installing (#80): % + MB while downloading, กำลังติดตั้ง… once every byte is in. */
    fun progressText(done: Long, total: Long): String = when {
        total > 0 && done >= total -> "กำลังติดตั้ง…"
        total > 0 -> "กำลังโหลด ${done * 100 / total}% · ${Math.round(done / 1e6)}/${Math.round(total / 1e6)} MB"
        else -> "กำลังโหลด ${Updater.mb(done)}"
    }

    /** Entries with a missing / bad field are dropped (the file name goes into a URL, the sha gates the install). */
    fun parseCatalog(json: String): List<StoreApp> {
        val arr = try { JSONObject(json).getJSONArray("apps") } catch (_: Exception) { return emptyList() }
        return (0 until arr.length()).mapNotNull { i ->
            try {
                val o = arr.getJSONObject(i)
                val splits = o.optJSONArray("splits")?.let { a -> (0 until a.length()).map { j -> a.getJSONObject(j).let { StoreFile(it.getString("file"), it.getLong("bytes"), it.getString("sha256")) } } } ?: emptyList()
                StoreApp(o.getString("pkg"), o.getString("name"), o.getLong("versionCode"), o.getString("versionName"),
                    o.getString("file"), o.getLong("bytes"), o.getString("sha256"), splits,
                    o.optString("icon").takeIf { ICON_RE.matches(it) }, o.optString("updated").takeIf { DATE_RE.matches(it) })
                    .takeIf { PKG_RE.matches(it.pkg) && Updater.validApk(it.file) && SHA_RE.matches(it.sha256) &&
                        it.splits.all { s -> Updater.validApk(s.file) && SHA_RE.matches(s.sha256) } }
            } catch (_: Exception) { null }
        }
    }

    /** Entries the install can check: every file has a SHA-256 (a keyless source may give none: listed, never installed). Pure. */
    fun verifiable(app: StoreApp) = SHA_RE.matches(app.sha256) && app.splits.all { SHA_RE.matches(it.sha256) }

    // shortcut: keyless update state compares version names (no versionCode in JStore or the GitHub API), a row may say อัปเดต when the names differ in form; read versionCode from the APK if that happens
    fun state(installedVersion: Long?, app: StoreApp, test: Boolean = false, installedName: String? = null) = when {
        installedVersion == null -> State.INSTALL
        app.versionCode == 0L -> if (installedName == app.versionName || (installedName != null && app.versionName.startsWith("$installedName."))) State.OPEN else State.UPDATE
        installedVersion < app.versionCode -> State.UPDATE
        installedVersion > app.versionCode -> State.DOWNGRADE
        test -> State.REINSTALL
        else -> State.OPEN
    }

    private const val MICROG_URL = "https://api.github.com/repos/MorpheApp/MicroG-RE/releases/latest"
    private const val JSTORE_URL = "https://japp.cloud/api/apps.json"
    val KEYLESS_PKGS = setOf("app.morphe.android.apps.maps", "app.morphe.android.youtube", "app.morphe.android.apps.youtube.music")
    private val KEYLESS_HOSTS = setOf("github.com", "file.japp.cloud")
    private val MICROG_ASSET_RE = Regex("^microg-[0-9.]+-icon-arm64-v8a\\.apk$")
    private val SIZE_RE = Regex("^([0-9]+(?:\\.[0-9]+)?)\\s*(KB|MB|GB)$", RegexOption.IGNORE_CASE)

    /** Keyless downloads: https on an exact allowed host, no user info. Pure. */
    fun keylessUrlOk(url: String): Boolean = try {
        val u = java.net.URI(url)
        u.scheme == "https" && u.rawUserInfo == null && u.host in KEYLESS_HOSTS
    } catch (_: Exception) { false }

    /** MicroG RE from its latest GitHub release: the arm64 icon APK, with GitHub's own digest as the SHA-256; null when either is missing. */
    fun parseMicrog(githubLatestJson: String): StoreApp? = try {
        val o = JSONObject(githubLatestJson)
        val assets = o.getJSONArray("assets")
        (0 until assets.length()).map { assets.getJSONObject(it) }.firstOrNull { MICROG_ASSET_RE.matches(it.optString("name")) }?.let { a ->
            val sha = a.optString("digest").removePrefix("sha256:")
            StoreApp(MicrogCheck.PKG, "MicroG RE", 0, o.getString("tag_name"), "${MicrogCheck.PKG}.apk", a.getLong("size"), sha, url = a.getString("browser_download_url"))
                .takeIf { SHA_RE.matches(sha) && keylessUrlOk(it.url!!) }
        }
    } catch (_: Exception) { null }

    /** "153.27 MB" -> bytes (decimal units); 0 when unreadable. Only the row's size text uses it. */
    private fun sizeBytes(s: String): Long = SIZE_RE.matchEntire(s.trim())?.let { m ->
        val n = m.groupValues[1].toDouble()
        Math.round(n * when (m.groupValues[2].uppercase()) { "KB" -> 1e3; "MB" -> 1e6; else -> 1e9 })
    } ?: 0L

    /** Maps / YouTube / YT Music from the public JStore catalog; sha256 kept only when 64 hex, else "" (listed, refused at install). */
    fun parseJstore(json: String): List<StoreApp> {
        val arr = try { org.json.JSONArray(json) } catch (_: Exception) { return emptyList() }
        return (0 until arr.length()).mapNotNull { i ->
            try {
                val o = arr.getJSONObject(i)
                val pkg = o.getString("packageName")
                val url = o.getString("downloadUrl")
                if (pkg !in KEYLESS_PKGS || !keylessUrlOk(url)) return@mapNotNull null
                StoreApp(pkg, o.getString("name"), 0, o.getString("version"), "$pkg.apk", sizeBytes(o.optString("fileSize")),
                    o.optString("sha256").takeIf { SHA_RE.matches(it) } ?: "", url = url)
            } catch (_: Exception) { null }
        }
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
    private const val JSON_CAP = 2 * 1024 * 1024

    /** Third-party JSON (no bearer) is capped at 2 MB; the Worker catalog is read as before. */
    private fun getText(url: String, bearer: String? = null): String? {
        val c = Updater.open(url, bearer)
        return try {
            if (c.responseCode == 404) return null
            if (c.responseCode == 401 && bearer != null && BuildConfig.UPLOAD_TOKEN.isEmpty()) throw StoreKeyRefused()
            check(c.responseCode == 200) { "${url.substringAfterLast('/')} HTTP ${c.responseCode}" }
            if (bearer == null) String(readCapped(c.inputStream, JSON_CAP), Charsets.UTF_8) else c.inputStream.bufferedReader().readText()
        } finally { c.disconnect() }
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

    /** Blocking. Owner / key: the Worker catalog (throws on network / HTTP errors, StoreKeyRefused on 401; 404 = empty).
     *  Keyless: microG + JStore, each in its own try so one failing source still lists the other. */
    fun fetchCatalog(ctx: Context, name: String = "apps.json"): List<StoreApp> {
        val b = bearer(ctx)
        if (source(BuildConfig.UPLOAD_TOKEN, b, Edition.PUBLIC) == Source.KEYLESS) {
            if (name != "apps.json") return emptyList()
            // one row per failed source: fixed source name + exception class only (no URL, no key)
            fun <T> part(src: String, f: () -> T): T? = try { f() } catch (e: Exception) {
                ProbeLog.post(ctx, "install", mapOf("what" to "store-source-error", "source" to src, "err" to e.javaClass.simpleName)); null }
            val microg = part("github-microg") { getText(MICROG_URL)?.let(::parseMicrog) }
            val jstore = part("jstore") { getText(JSTORE_URL)?.let(::parseJstore) }
            if (microg == null && jstore == null) error("keyless sources unreachable")
            return listOfNotNull(microg) + jstore.orEmpty()
        }
        return try {
            getText(url(name) ?: error("store not configured"), b)?.let(::parseCatalog) ?: emptyList()
        } catch (e: StoreKeyRefused) {
            StoreKey.clear(ctx, b)
            throw e
        }
    }

    /** Blocking. Download every file + SHA check + one PackageInstaller session; false = SHA mismatch, nothing installed. The result arrives in InstallReceiver. */
    fun installApp(ctx: Context, app: StoreApp, progress: (done: Long, total: Long) -> Unit = { _, _ -> }): Boolean {
        if (!verifiable(app)) error("ไม่มี SHA-256 จากแหล่ง จึงไม่ติดตั้ง") // never install unverified (a keyless source may give no hash)
        if (app.url != null && !keylessUrlOk(app.url)) error("bad source")
        val all = listOf(StoreFile(app.file, app.bytes, app.sha256)) + app.splits
        val files = all.map { File(ctx.cacheDir, it.file) }
        val total = app.totalBytes
        try {
            var before = 0L
            all.forEachIndexed { i, sf ->
                // keyless: the absolute URL, no bearer; else the Worker with the owner token / store key
                val ok = if (app.url != null) Updater.download(app.url, files[i], sf.sha256) { progress(before + it, total) }
                    else Updater.download(url(sf.file) ?: error("store not configured"), files[i], sf.sha256, bearer(ctx) ?: error("store not configured")) { progress(before + it, total) }
                if (!ok) return false
                before += files[i].length()
            }
            progress(total, total)
            if (app.url != null && ctx.packageManager.getPackageArchiveInfo(files[0].path, 0)?.packageName != app.pkg) error("แพ็กเกจไม่ตรง")
            Updater.install(ctx, files)
            return true
        } finally { files.forEach { it.delete() } } // Maps / YouTube are ~150 MB; the session already holds its own copy
    }
}
