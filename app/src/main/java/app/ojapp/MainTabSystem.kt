package app.ojapp

import android.content.Intent
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.provider.Settings

internal fun MainActivity.systemView() = screen {
        val notif = button(false, { "Notification access" }, { "✗" }) { openSettings(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        val overlay = button(false, { "Overlay permission" }, { "✗" }) { openSettings(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) }
        val ok = Ui.text(context, "✓ สิทธิ์ครบ", 27f, p.muted, bold = true).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(22), 0, 0, 0); background = Ui.box(0, dp(20), dp(2), p.line) }
        val microgBtn = col {
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.box(p.warnBg, dp(20))
            setPadding(dp(20), dp(6), dp(20), dp(6))
            addView(Ui.text(context, "แก้สิทธิ์ตำแหน่ง microG (ขาด)", 22f, p.warnInk, bold = true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            addView(Ui.text(context, MicrogCheck.HELP_TEXT, 16f, p.warnInk).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, lp(-1, -2, top = 2))
            setOnClickListener { setStatus(MicrogCheck.openSelfCheck(this@systemView)) }
        }
        refresh += {
            notif.visibility = if (notifOk()) View.GONE else View.VISIBLE
            overlay.visibility = if (overlayOk()) View.GONE else View.VISIBLE
            ok.visibility = if (notifOk() && overlayOk()) View.VISIBLE else View.GONE
            microgBtn.visibility = if (microgMissing()) View.VISIBLE else View.GONE
        }
        val perms = line { addView(notif, lp(0, -1, 1f)); addView(overlay, lp(0, -1, 1f, left = 8)); addView(ok, lp(0, -1, 1f)) }
        column("ตั้งค่า", 0,
            perms,
            microgBtn,
            owner(OwnerRow.AUTO_UPLOAD) { switchRow("Auto upload", { Prefs.autoUpload(context) }) { Prefs.setAutoUpload(context, !Prefs.autoUpload(context)); AutoUpload.kick("toggle") } },
            button(false, { "พื้นที่เก็บ" }, { storage.storageNote }) { storage.inspectStorage() },
            owner(OwnerRow.BACKUP) { button(false, { "Backup" }, { Prefs.backupAt(context).let { if (it == 0L) "ยังไม่เคย" else java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale("th")).format(it) } }) {
                setStatus("กำลังสำรอง…")
                Thread { val r = try { Backup.upload(this@systemView) } catch (t: Throwable) { "สำรองไม่สำเร็จ: $t" }; handler.post { setStatus(r) } }.start()
            } },
            button(false, { if (Edition.PUBLIC) "เปิดร้าน" else "แอป" }, { "ติดตั้ง / อัปเดตแอปในรถ" }) { store.pickStoreApps() },
        )
        column("Wi-Fi", 40,
            button(false, { "เลือก Wi-Fi" }, { "${WifiWatch.saved(context).size} saved" }) { wifi.pickWifi() },
            button(false, { "Wi-Fi auto-join: clear" }, { "${WifiWatch.saved(context).size} saved" }) { setStatus(WifiWatch.forgetAll(context)) },
        )
        column("แผนที่เดิมและก่อนเข้าศูนย์", 40,
            switchRow("ซ่อนแผนที่เดิมของรถ", { DeviceOwner.mapsHidden(context) }) {
                if (!DeviceOwner.isOwner(this@systemView)) {
                    ask("ตั้งสิทธิ์ซ่อนแผนที่", "เชื่อมต่อรถที่หน้าเว็บติดตั้ง C5 App แล้วกด ตั้งสิทธิ์ซ่อนแผนที่เดิม เมื่อเปิดสวิตช์ แอปแผนที่เดิมจะใช้งานไม่ได้จนกว่าจะปิดสวิตช์", "เข้าใจแล้ว") {}
                } else {
                    setStatus(DeviceOwner.setMapsHidden(context, !DeviceOwner.mapsHidden(context), "switch"))
                }
            },
            button(false, { if (Edition.PUBLIC) "สิทธิ์ซ่อนแผนที่" else "Device Owner" }, { DeviceOwner.label(DeviceOwner.isOwner(context), DeviceOwner.hidden(context).count { it.value }) }) {
                if (!DeviceOwner.isOwner(this@systemView)) setStatus("ตั้งสิทธิ์ซ่อนแผนที่จากหน้าเว็บติดตั้ง C5 App ขณะเสียบสาย")
                else ask("ปลดสิทธิ์ซ่อนแผนที่?", "C5 App จะแสดงแผนที่เดิมของรถทั้งหมด แล้วเลิกเป็น Device Owner · จะตั้งใหม่ได้ต้องเสียบสาย", "ปลดสิทธิ์") {
                    setStatus(DeviceOwner.release(this@systemView, "button"))
                }
            },
            button(false, { "ก่อนเข้าศูนย์" }, { "คืนค่ารถทั้งหมดที่ C5 App เปลี่ยน" }) { askServiceEnter() },
            button(false, { "กลับมาใช้" }, { if (Prefs.serviceMode(context)) "โหมดก่อนเข้าศูนย์: เปิดอยู่" else "" }) {
                setStatus(ServiceMode.leave(this@systemView).lineSequence().first())
            },
        )
}
