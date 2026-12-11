package app.ojapp

import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.provider.Settings

internal class MainStoreDialog(private val a: MainActivity) {
    /** Set while the store dialog is up: install results and onResume redraw its rows. */
    var storeRefresh: (() -> Unit)? = null

    var storeInstalling: String? = null

    @Volatile private var storeProgress: String? = null

    /** Plan 031 (#20): ระบบ → แอป, the owner's sideloaded apps from the store catalog, house dialog style like pickGestures. */
    fun pickStoreApps(enroll: Boolean = true) {
        with(a) {
            val d = AlertDialog.Builder(this).create()
            val list = col { addView(Ui.text(context, "กำลังโหลดรายการ…", 26f, p.muted)) }
            val refreshers = mutableListOf<() -> Unit>()
            fun row(app: StoreApp, test: Boolean = false): View {
                val sub = Ui.text(this, "", 20f, p.muted)
                val warn = Ui.text(this, "ลายเซ็นไม่ตรง: ต้องลบตัวเดิมก่อน", 20f, p.warnInk, bold = true)
                val actions = line { gravity = Gravity.CENTER_VERTICAL }
                refreshers += refresh@{
                    storeProgress?.takeIf { storeInstalling == app.pkg }?.let {
                        sub.text = it; warn.visibility = View.GONE; actions.removeAllViews(); return@refresh
                    }
                    val info = installedInfo(app.pkg)
                    val st = AppStore.state(info?.longVersionCode, app, test, info?.versionName)
                    val last = InstallReceiver.last // pkg may be missing from a failure result: fall back to the app we started
                    val conflict = last?.second == android.content.pm.PackageInstaller.STATUS_FAILURE_CONFLICT && (last.first ?: storeInstalling) == app.pkg && st != AppStore.State.OPEN
                    sub.text = "ในรถ: ${info?.versionName?.let { "v$it" } ?: "ยังไม่มี"} · ล่าสุด: v${app.versionName} · ${Updater.mb(app.totalBytes)}" + (AppStore.thaiDate(app.updated)?.let { " · อัปเดต $it" } ?: "")
                    val downgrade = st == AppStore.State.DOWNGRADE
                    warn.text = if (downgrade) "ในรถใหม่กว่า: ย้อนรุ่นต้องลบตัวเดิมก่อน (ข้อมูลแอปหาย)" else "ลายเซ็นไม่ตรง: ต้องลบตัวเดิมก่อน"
                    warn.visibility = if (conflict || downgrade) View.VISIBLE else View.GONE
                    actions.removeAllViews()
                    if (conflict || (info != null && app.pkg != packageName)) {
                        val delLabel = if (conflict || downgrade) "ลบตัวเดิม" else "ลบ"
                        actions.addView(smallButton(delLabel, false) {
                            val doDelete = {
                                logRow("install", mapOf("what" to "store-delete", "pkg" to app.pkg))
                                startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:${app.pkg}")))
                            }
                            if (MicrogCheck.needsDeleteWarning(app.pkg)) {
                                ask(
                                    MicrogCheck.DELETE_TITLE,
                                    MicrogCheck.DELETE_BODY,
                                    delLabel,
                                    onCancel = { logRow("microg", mapOf("what" to "delete-warn", "confirmed" to false)) },
                                    onYes = { logRow("microg", mapOf("what" to "delete-warn", "confirmed" to true)); doDelete() },
                                )
                            } else doDelete()
                        }, lp(-2, 60, left = 12))
                    }
                    val open = st == AppStore.State.OPEN || downgrade
                    actions.addView(smallButton(when (st) { AppStore.State.INSTALL -> "ติดตั้ง"; AppStore.State.UPDATE -> "อัปเดต"; AppStore.State.REINSTALL -> "ติดตั้งซ้ำ"; else -> "เปิด" }, true) {
                        if (open) openStoreApp(app) else installStoreApp(app)
                    }, lp(-2, 60, left = 12))
                }
                val icon = appIconView(app.pkg)
                if (app.icon != null) Thread { AppStore.fetchIcon(this, app)?.let { b -> handler.post { icon.setImageBitmap(b) } } }.start()
                return line {
                    setPadding(dp(18), dp(10), dp(18), dp(10)); background = Ui.box(p.track, dp(18)); gravity = Gravity.CENTER_VERTICAL
                    addView(icon, lp(56, 56))
                    addView(col {
                        addView(Ui.text(context, app.name, 26f, p.ink, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                        addView(sub); addView(warn)
                    }, lp(0, -2, 1f, left = 14))
                    addView(actions)
                }
            }
            d.setView(dialogPanel(side = 36, top = 26) {
                val title = if (Edition.PUBLIC) "ร้าน C5" else "แอป"
                addView(dialogHeader(title, "ติดตั้งหรืออัปเดตแอปที่ใช้ในรถ", p.muted, smallButton("เสร็จ", true) { d.dismiss() }))
                addView(android.widget.ScrollView(context).apply { addView(list) }, lp(-1, -2, top = 10))
            })
            // the uninstaller returns before the package is gone (onResume refreshes too early): refresh on the real add/remove
            val pkgReceiver = object : android.content.BroadcastReceiver() {
                override fun onReceive(c: android.content.Context, i: Intent) {
                    if (i.data?.schemeSpecificPart == MicrogCheck.PKG) { MicrogCheck.check(this@with, "pkg:${i.action?.substringAfterLast('.')}"); update() }
                    storeRefresh?.invoke()
                }
            }
            registerReceiver(pkgReceiver, android.content.IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_REMOVED); addAction(Intent.ACTION_PACKAGE_ADDED); addAction(Intent.ACTION_PACKAGE_REPLACED)
                addDataScheme("package")
            })
            val mine: () -> Unit = { refreshers.forEach { it() } }
            // dismiss is delivered later: after the ช่องทดสอบ toggle reopens the store, only clear our own hook
            d.setOnDismissListener {
                if (storeRefresh === mine) storeRefresh = null
                try { unregisterReceiver(pkgReceiver) } catch (_: Exception) {}
            }
            storeRefresh = mine
            showTop(d, 1320)
            Thread {
                val access = if (enroll && StoreAccess.available() && !StoreKey.has(this)) StoreAccess.open(this) else null
                var refused = false
                val r = try {
                    Result.success(AppStore.fetchCatalog(this))
                } catch (_: StoreKeyRefused) {
                    refused = true
                    runCatching { AppStore.fetchCatalog(this) }
                } catch (e: Exception) {
                    Result.failure(e)
                }
                val keyed = StoreKey.has(this)
                val testOn = Edition.shows(OwnerRow.STORE_TEST) && Prefs.storeTest(this)
                val t = if (testOn) try { Result.success(AppStore.fetchCatalog(this, "test.json")) } catch (e: Exception) { Result.failure(e) } else null
                handler.post {
                    if (isDestroyed || !d.isShowing) return@post
                    list.removeAllViews()
                    if (Edition.PUBLIC) {
                        val source = when {
                            keyed -> "ร้าน C5"
                            refused || access == StoreAccess.State.REVOKED -> "สิทธิ์ใช้ร้าน C5 ถูกยกเลิก · แสดงรายการแอปสาธารณะ"
                            access == StoreAccess.State.RETRY -> "เปิดร้าน C5 ไม่ได้ · แสดงรายการแอปสาธารณะ"
                            else -> "รายการแอปสาธารณะ"
                        }
                        list.addView(Ui.text(this, source, 22f, p.ink, bold = true))
                        list.addView(Ui.text(this, "เปลี่ยน Maps ระหว่าง JStore กับของ C5 ต้องลบตัวเดิมก่อน (คนละลายเซ็น)", 20f, p.muted), lp(-1, -2, top = 4))
                    }
                    val apps = r.getOrNull()
                    logRow("install", mapOf("what" to "store-catalog", "count" to apps?.size, "error" to r.exceptionOrNull()?.message))
                    if (apps.isNullOrEmpty()) list.addView(Ui.text(this, if (apps == null) "โหลดรายการไม่ได้: ${r.exceptionOrNull()?.message}" else "ยังไม่มีแอปในร้าน", 26f, p.muted))
                    else apps.forEachIndexed { i, a -> list.addView(row(a), lp(-1, -2, top = if (i == 0 && !Edition.PUBLIC) 0 else 10)) }
                    if (StoreAccess.available()) {
                        if (!keyed || StoreKey.automatic(this)) {
                            list.addView(smallButton("ใช้ key เดิม", false) { pair.show { d.dismiss(); pickStoreApps() } }, lp(-2, 60, top = 14))
                        } else {
                            list.addView(smallButton("ลบ key เดิม", false) {
                                ask("ลบ store key?", "ร้านจะกลับไปใช้แหล่งสาธารณะ", "ลบ key") {
                                    StoreKey.clear(this@with)
                                    d.dismiss()
                                    pickStoreApps(enroll = false)
                                }
                            }, lp(-2, 60, top = 14))
                        }
                    }
                    // plan 113: test builds from store/test.json, off by default
                    if (Edition.shows(OwnerRow.STORE_TEST)) list.addView(smallButton("ช่องทดสอบ: ${if (testOn) "เปิด" else "ปิด"}", false) {
                        Prefs.setStoreTest(this, !testOn); logRow("install", mapOf("what" to "store-test", "on" to !testOn)); d.dismiss(); pickStoreApps()
                    }, lp(-2, 60, top = 18))
                    if (t != null) {
                        val tests = t.getOrNull()
                        logRow("install", mapOf("what" to "store-test-catalog", "count" to tests?.size, "error" to t.exceptionOrNull()?.message))
                        list.addView(Ui.text(this, "ช่องทดสอบ: รุ่นทดลอง ใช้แล้วมีปัญหา ลบแล้วติดตั้งจากรายการบน", 22f, p.warnInk, bold = true), lp(-1, -2, top = 14))
                        if (tests.isNullOrEmpty()) list.addView(Ui.text(this, if (tests == null) "โหลดช่องทดสอบไม่ได้: ${t.exceptionOrNull()?.message}" else "ยังไม่มีรุ่นทดสอบ", 22f, p.muted))
                        else tests.forEach { a -> list.addView(row(a, test = true), lp(-1, -2, top = 10)) }
                    }
                    storeRefresh?.invoke()
                }
            }.start()
        }
    }

    fun openStoreApp(app: StoreApp) {
        with(a) {
            val i = packageManager.getLaunchIntentForPackage(app.pkg)
            if (i == null) { setStatus("เปิด ${app.name} ไม่ได้: ไม่มีหน้าเปิด"); return }
            logRow("install", mapOf("what" to "store-open", "pkg" to app.pkg))
            startActivity(i)
        }
    }

    fun installStoreApp(app: StoreApp) {
        with(a) {
            if (!packageManager.canRequestPackageInstalls()) {
                try {
                    startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
                    setStatus("Allow \"Install unknown apps\" for C5 App, go back, tap again")
                } catch (_: ActivityNotFoundException) {
                    setStatus("Install blocked. Run once: adb shell appops set app.ojapp REQUEST_INSTALL_PACKAGES allow")
                }
                return
            }
            if (updateFlow.updating) { setStatus("กำลังโหลดอยู่ รอสักครู่"); return } // Updater.run clears cached APKs; one download at a time
            updateFlow.updating = true
            InstallReceiver.last = null; storeInstalling = app.pkg
            logRow("install", mapOf("what" to "store-start", "pkg" to app.pkg, "version" to app.versionCode))
            setStatus("กำลังโหลด ${app.name} (${Updater.mb(app.totalBytes)})…")
            Thread {
                var lastText: String? = null
                val progress = { done: Long, total: Long ->
                    val t = AppStore.progressText(done, total)
                    if (t != lastText) { lastText = t; handler.post { storeProgress = t; storeRefresh?.invoke() } }
                }
                val r = try { if (AppStore.installApp(this, app, progress)) "ขอติดตั้ง ${app.name} แล้ว: กด ติดตั้ง บนจอ" else "${app.name}: ดาวน์โหลดไม่ผ่าน SHA" }
                    catch (e: Exception) { logRow("install", mapOf("what" to "store-error", "pkg" to app.pkg, "msg" to e.message)); "ลง ${app.name} ไม่ได้: ${e.message}" }
                    finally { updateFlow.updating = false; handler.post { storeProgress = null } }
                handler.post { setStatus(r) }
            }.start()
        }
    }
}
