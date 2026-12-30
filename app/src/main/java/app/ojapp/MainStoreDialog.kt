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
    fun pickStoreApps() {
        with(a) {
            val d = AlertDialog.Builder(this).create()
            val list = col { addView(Ui.text(context, tr("Loading the list…", "กำลังโหลดรายการ…"), 26f, p.muted)) }
            val refreshers = mutableListOf<() -> Unit>()
            var catalog = emptyList<StoreApp>()
            fun row(app: StoreApp): View {
                val sub = Ui.text(this, "", 20f, p.muted)
                val warn = Ui.text(this, tr("Different signature: remove the installed app first", "ลายเซ็นไม่ตรง: ต้องลบตัวเดิมก่อน"), 20f, p.warnInk, bold = true)
                val actions = line { gravity = Gravity.CENTER_VERTICAL }
                refreshers += refresh@{
                    storeProgress?.takeIf { storeInstalling == app.pkg }?.let {
                        sub.text = it; warn.visibility = View.GONE; actions.removeAllViews(); return@refresh
                    }
                    val info = installedInfo(app.pkg)
                    val st = AppStore.state(info?.longVersionCode, app)
                    val last = InstallReceiver.last // pkg may be missing from a failure result: fall back to the app we started
                    val conflict = last?.second == android.content.pm.PackageInstaller.STATUS_FAILURE_CONFLICT && (last.first ?: storeInstalling) == app.pkg && st != AppStore.State.OPEN
                    val have = info?.versionName?.let { "v$it" }
                    sub.text = tr("In car: ${have ?: "none"} · latest: v${app.versionName} · ${Updater.mb(app.totalBytes)}", "ในรถ: ${have ?: "ยังไม่มี"} · ล่าสุด: v${app.versionName} · ${Updater.mb(app.totalBytes)}") +
                        (AppStore.thaiDate(app.updated)?.let { tr(" · updated $it", " · อัปเดต $it") } ?: "")
                    val downgrade = st == AppStore.State.DOWNGRADE
                    val open = st == AppStore.State.OPEN || downgrade
                    val microg = (if (open) MicrogCheck.installedNeed(this, app.pkg) else MicrogCheck.neededBy(app)).takeIf { all -> all.none { installedInfo(it) != null } }.orEmpty()
                    warn.text = when {
                        downgrade -> tr("The car has a newer version: remove it first to go back (app data is lost)", "ในรถใหม่กว่า: ย้อนรุ่นต้องลบตัวเดิมก่อน (ข้อมูลแอปหาย)")
                        conflict -> tr("Different signature: remove the installed app first", "ลายเซ็นไม่ตรง: ต้องลบตัวเดิมก่อน")
                        else -> microg.joinToString(tr(" or ", " หรือ ")) { MicrogCheck.label(it) }.let { tr("Install $it first", "ต้องติดตั้ง $it ก่อน") }
                    }
                    warn.visibility = if (conflict || downgrade || microg.isNotEmpty()) View.VISIBLE else View.GONE
                    actions.removeAllViews()
                    if (conflict || (info != null && app.pkg != packageName)) {
                        val delLabel = if (conflict || downgrade) tr("Remove old", "ลบตัวเดิม") else tr("Remove", "ลบ")
                        actions.addView(smallButton(delLabel, false) {
                            val doDelete = {
                                logRow("install", mapOf("what" to "store-delete", "pkg" to app.pkg))
                                startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:${app.pkg}")))
                            }
                            if (MicrogCheck.needsDeleteWarning(app.pkg)) {
                                ask(
                                    MicrogCheck.deleteTitle(app.pkg),
                                    MicrogCheck.deleteBody(app.pkg, MicrogCheck.dependents(this, app.pkg)),
                                    delLabel,
                                    onCancel = { logRow("microg", mapOf("what" to "delete-warn", "confirmed" to false)) },
                                    onYes = { logRow("microg", mapOf("what" to "delete-warn", "confirmed" to true)); doDelete() },
                                )
                            } else doDelete()
                        }, lp(-2, 60, left = 12))
                    }
                    actions.addView(smallButton(when (st) { AppStore.State.INSTALL -> tr("Install", "ติดตั้ง"); AppStore.State.UPDATE -> tr("Update", "อัปเดต"); else -> tr("Open", "เปิด") }, true) {
                        if (microg.isNotEmpty()) needMicrog(app, microg, catalog) else if (open) openStoreApp(app) else installStoreApp(app)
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
                val title = if (Edition.PUBLIC) tr("C5 Store", "ร้าน C5") else "แอป"
                addView(dialogHeader(title, tr("Install or update car apps", "ติดตั้งหรืออัปเดตแอปที่ใช้ในรถ"), p.muted, smallButton(tr("Done", "เสร็จ"), true) { d.dismiss() }))
                addView(android.widget.ScrollView(context).apply { addView(list) }, lp(-1, -2, top = 10))
            })
            // the uninstaller returns before the package is gone (onResume refreshes too early): refresh on the real add/remove
            val pkgReceiver = object : android.content.BroadcastReceiver() {
                override fun onReceive(c: android.content.Context, i: Intent) {
                    if (i.data?.schemeSpecificPart in MicrogCheck.ALL) { MicrogCheck.check(this@with, "pkg:${i.action?.substringAfterLast('.')}"); update() }
                    storeRefresh?.invoke()
                }
            }
            registerReceiver(pkgReceiver, android.content.IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_REMOVED); addAction(Intent.ACTION_PACKAGE_ADDED); addAction(Intent.ACTION_PACKAGE_REPLACED)
                addDataScheme("package")
            })
            val mine: () -> Unit = { refreshers.forEach { it() } }
            // dismiss is delivered later: after a reopen (ลองอีกครั้ง), only clear our own hook
            d.setOnDismissListener {
                if (storeRefresh === mine) storeRefresh = null
                try { unregisterReceiver(pkgReceiver) } catch (_: Exception) {}
            }
            storeRefresh = mine
            showTop(d, 1320)
            Thread {
                var access: StoreAccess.State? = null
                fun loadCatalog(): List<StoreApp> {
                    if (StoreAccess.available() && !StoreKey.has(this)) {
                        access = StoreAccess.open(this)
                        check(access == StoreAccess.State.OPEN) { "store access unavailable" }
                    }
                    return AppStore.fetchCatalog(this)
                }
                val r = runCatching {
                    try {
                        loadCatalog()
                    } catch (_: StoreKeyRefused) {
                        // An old credential may have expired. Reuse this installation's proof.
                        loadCatalog()
                    }
                }
                handler.post {
                    if (isDestroyed || !d.isShowing) return@post
                    list.removeAllViews()
                    val apps = r.getOrNull()
                    catalog = apps.orEmpty()
                    val error = r.exceptionOrNull()
                    logRow("install", mapOf("what" to "store-catalog", "count" to apps?.size, "error" to error?.javaClass?.simpleName))
                    when {
                        apps == null -> {
                            val revoked = access == StoreAccess.State.REVOKED
                            val note = if (revoked) tr("Your C5 Store access was withdrawn", "สิทธิ์ใช้ร้าน C5 ถูกยกเลิก") else tr("Cannot open the C5 Store · check the internet and try again", "เปิดร้าน C5 ไม่ได้ · ตรวจสอบอินเทอร์เน็ตแล้วลองอีกครั้ง")
                            list.addView(Ui.text(this, note, 26f, p.muted))
                            if (!revoked) list.addView(smallButton(tr("Try again", "ลองอีกครั้ง"), true) {
                                d.dismiss()
                                pickStoreApps()
                            }, lp(-2, 60, top = 12))
                        }
                        apps.isEmpty() -> list.addView(Ui.text(this, tr("No apps in the store yet", "ยังไม่มีแอปในร้าน"), 26f, p.muted))
                        else -> apps.forEachIndexed { i, app -> list.addView(row(app), lp(-1, -2, top = if (i == 0) 0 else 10)) }
                    }
                    storeRefresh?.invoke()
                }
            }.start()
        }
    }

    /** [app] works with any of [microgs] and none is in the car: offer the first one that the same catalog has; [app]'s own button works after it. */
    private fun needMicrog(app: StoreApp, microgs: List<String>, catalog: List<StoreApp>) {
        with(a) {
            val row = microgs.firstNotNullOfOrNull { microg -> catalog.firstOrNull { it.pkg == microg } }
            val microg = row?.pkg ?: microgs.first()
            val name = MicrogCheck.label(microg)
            logRow("microg", mapOf("what" to "needed", "pkg" to app.pkg, "microg" to microg, "inStore" to (row != null)))
            if (row == null) { setStatus(tr("Cannot install ${app.name}: the store does not have $name yet", "ลง ${app.name} ไม่ได้: ร้านยังไม่มี $name")); return }
            ask(tr("Install $name first", "ต้องติดตั้ง $name ก่อน"), tr("This ${app.name} version uses $name · it installs beside other microG apps, keep the old one\n\nWhen it is installed, tap the ${app.name} button again", "${app.name} รุ่นนี้ใช้ $name · ลงคู่กับ microG ตัวอื่นได้ ไม่ต้องลบตัวเดิม\n\nลงเสร็จแล้วกดปุ่มของ ${app.name} อีกครั้ง"),
                tr("Install $name", "ติดตั้ง $name"), onYes = { installStoreApp(row) })
        }
    }

    fun openStoreApp(app: StoreApp) {
        with(a) {
            val i = packageManager.getLaunchIntentForPackage(app.pkg)
            if (i == null) { setStatus(tr("Cannot open ${app.name}: it has no screen to open", "เปิด ${app.name} ไม่ได้: ไม่มีหน้าเปิด")); return }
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
            if (updateFlow.updating) { setStatus(tr("A download is running, please wait", "กำลังโหลดอยู่ รอสักครู่")); return } // Updater.run clears cached APKs; one download at a time
            updateFlow.updating = true
            InstallReceiver.last = null; storeInstalling = app.pkg
            logRow("install", mapOf("what" to "store-start", "pkg" to app.pkg, "version" to app.versionCode))
            setStatus(tr("Downloading ${app.name} (${Updater.mb(app.totalBytes)})…", "กำลังโหลด ${app.name} (${Updater.mb(app.totalBytes)})…"))
            Thread {
                var lastText: String? = null
                val progress = { done: Long, total: Long ->
                    val t = AppStore.progressText(done, total)
                    if (t != lastText) { lastText = t; handler.post { storeProgress = t; storeRefresh?.invoke() } }
                }
                val r = try { if (AppStore.installApp(this, app, progress)) tr("${app.name}: tap Install on the screen", "ขอติดตั้ง ${app.name} แล้ว: กด ติดตั้ง บนจอ") else tr("${app.name}: download failed the SHA check", "${app.name}: ดาวน์โหลดไม่ผ่าน SHA") }
                    catch (e: Exception) {
                        logRow("install", mapOf("what" to "store-error", "pkg" to app.pkg, "error" to e.javaClass.simpleName))
                        when (e) {
                            is StoreKeyRefused -> tr("Open the C5 Store again to check access", "เปิดร้าน C5 อีกครั้งเพื่อตรวจสอบสิทธิ์")
                            is java.io.IOException -> tr("Could not download ${app.name} · check the internet and try again", "ดาวน์โหลด ${app.name} ไม่สำเร็จ · ตรวจสอบอินเทอร์เน็ตแล้วลองอีกครั้ง")
                            else -> tr("Cannot install ${app.name}: ${e.message}", "ลง ${app.name} ไม่ได้: ${e.message}")
                        }
                    }
                    finally { updateFlow.updating = false; handler.post { storeProgress = null } }
                handler.post { setStatus(r) }
            }.start()
        }
    }
}
