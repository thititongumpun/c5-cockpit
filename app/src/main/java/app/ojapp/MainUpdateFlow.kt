package app.ojapp

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.provider.Settings

internal class MainUpdateFlow(private val a: MainActivity) {
    @Volatile var updating = false
    private var asking = false

    fun checkUpdate() {
        with(a) {
            if (!packageManager.canRequestPackageInstalls()) { // blocked: the confirm dialog would refuse, so never download
                try {
                    startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
                    setStatus("Allow \"Install unknown apps\" for C5 App, go back, tap Check update again")
                } catch (_: ActivityNotFoundException) {
                    setStatus("Install blocked. Run once: adb shell appops set app.ojapp REQUEST_INSTALL_PACKAGES allow")
                }
                return
            }
            if (updating) return // a second run would delete the APK the first is still downloading
            updating = true
            setStatus("Checking...")
            Thread {
                val r = try { Updater.run(this, BuildConfig.VERSION_CODE) { m -> handler.post { setStatus(m) } } }
                        catch (e: Exception) { "Update error: ${e.message}" } finally { updating = false }
                handler.post { setStatus(r) }
            }.start()
        }
    }

    /** Silent unless a newer, not skipped version exists: no Wi-Fi, an error or "up to date" show nothing. */
    fun maybeAutoCheck() {
        with(a) {
            if (!onWifi()) return
            val now = android.os.SystemClock.elapsedRealtime()
            // onResume fires after every settings screen: fetch at most every 10 min, between fetches use the last answer
            if (Updater.lastAutoCheck != 0L && now - Updater.lastAutoCheck < 600_000) return promptIfNewer()
            Updater.lastAutoCheck = now
            Thread {
                try {
                    val f = Updater.latest() ?: return@Thread
                    Updater.available = f.info to (if (f.info.code > BuildConfig.VERSION_CODE) Updater.apkSize(f) else null)
                    handler.post { update(); promptIfNewer() }
                } catch (_: Exception) {}
            }.start()
        }
    }

    fun promptIfNewer() {
        with(a) {
            val (v, bytes) = newer() ?: return
            if (!resumed || updating) return
            if (asking) return
            if (!Updater.shouldPrompt(v.code, BuildConfig.VERSION_CODE, Prefs.skippedUpdate(this), Prefs.updateLaterAt(this), System.currentTimeMillis(), onWifi())) return
            // owner 2026-11-29: notice only, nothing downloads until อัปเดตเลย (was: auto download, #26)
            asking = true
            logRow("update", linkedMapOf("what" to "notice", "code" to v.code, "bytes" to bytes))
            ask("มี C5 App รุ่นใหม่", Updater.noticeBody(v.name, sizeText(bytes), v.notes), "อัปเดตเลย", "อัปเดตทีหลัง", {
                asking = false
                Prefs.setSkippedUpdate(this, v.code); Prefs.setUpdateLaterAt(this, System.currentTimeMillis())
                logRow("update", linkedMapOf("what" to "later", "code" to v.code))
            }) { asking = false; logRow("update", linkedMapOf("what" to "now", "code" to v.code)); checkUpdate() }
        }
    }

    fun onWifi(): Boolean {
        with(a) {
            val cm = getSystemService(ConnectivityManager::class.java)
            // a phone hotspot reports metered, so NOT_METERED is not required
            return cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }
    }

    /** #66: map.json check; non-forced = the once-a-day open check. */
    fun checkMapUpdate(force: Boolean) {
        with(a) {
            if (force && OfflineMap.running) { setStatus("กำลังโหลดแผนที่อยู่"); return }
            OfflineMap.check(this, force) { mf, failed ->
                when {
                    mf != null -> if (resumed && !isFinishing) askMapUpdate(mf)
                    failed -> setStatus("เช็กแผนที่ไม่ได้ ลองใหม่ภายหลัง")
                    else -> setStatus("แผนที่ล่าสุดแล้ว")
                }
            }
        }
    }

    fun askMapUpdate(mf: MapFile) {
        with(a) {
            val wifi = OfflineMap.unmeteredWifi(this)
            val mb = mf.bytes / 1_000_000
            OfflineMap.log(this, "ask", mf.file, if (wifi) "wifi" else "metered")
            ask("มีแผนที่ใหม่", "แผนที่ ${OfflineMap.thaiDate(mf.file)} · $mb MB" + if (wifi) "" else "\nโหลดตอนนี้จะใช้เน็ตมือถือ/hotspot ประมาณ $mb MB",
                "โหลดเลย", if (wifi) "ไว้ทีหลัง" else "รอ Wi-Fi", {
                    OfflineMap.log(this, "choice", mf.file, if (wifi) "later" else "wait")
                    if (!wifi) { Prefs.setMapWanted(this, mf.file); setStatus("จะโหลดแผนที่ใหม่ตอนต่อ Wi-Fi") }
                }) { OfflineMap.log(this, "choice", mf.file, "now"); OfflineMap.start(this, auto = false, allowMetered = true) }
        }
    }

    /** Tools switch `แผนที่ออฟไลน์` (#13): off = OSM again (file kept); on = use the file, or download it first (Wi-Fi only). Applies when the gauge map opens next. */
    fun toggleOfflineMap() {
        with(a) {
            when {
                Prefs.offlineMap(this) -> { Prefs.setOfflineMap(this, false); setStatus("แผนที่ออนไลน์ (OSM) · ใช้ตอนเปิดแผนที่หน้าปัดครั้งหน้า") }
                OfflineMap.current(this) != null -> { Prefs.setOfflineMap(this, true); setStatus("แผนที่ออฟไลน์ · ใช้ตอนเปิดแผนที่หน้าปัดครั้งหน้า") }
                else -> OfflineMap.start(this, auto = false)
            }
        }
    }
}
