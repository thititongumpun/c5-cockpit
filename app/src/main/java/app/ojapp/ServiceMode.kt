package app.ojapp

import android.content.Context
import android.content.Intent
import android.provider.Settings
import org.json.JSONObject

/** "ก่อนเข้าศูนย์" (#59): undo every car change OJApp made, remember the switches, and put them back later. */
object ServiceMode {
    data class Snapshot(
        val gaugeMap: Boolean, val gaugeMapAlways: Boolean, val tbt: Boolean, val clusterMusic: Boolean,
        val dmsAuto: Boolean, val bubble: Boolean, val autoLaunch: Boolean, val evStations: Boolean,
        val favKeyCam: Boolean, val dockHidden: Boolean, val voiceKey: Boolean = false,
        val ownDock: Boolean = false, // plan 103: C5 App draws its own bottom dock
        val mapsHidden: Boolean = false, // plan 112: native maps hidden by Device Owner
    ) {
        fun toJson(): String = JSONObject().put("gaugeMap", gaugeMap).put("gaugeMapAlways", gaugeMapAlways).put("tbt", tbt)
            .put("clusterMusic", clusterMusic).put("dmsAuto", dmsAuto).put("bubble", bubble).put("autoLaunch", autoLaunch)
            .put("evStations", evStations).put("favKeyCam", favKeyCam).put("dockHidden", dockHidden).put("voiceKey", voiceKey).put("ownDock", ownDock).put("mapsHidden", mapsHidden).toString()

        companion object {
            /** Missing key = false; null when [s] is not JSON. */
            fun fromJson(s: String?): Snapshot? = if (s == null) null else try {
                val o = JSONObject(s)
                Snapshot(o.optBoolean("gaugeMap"), o.optBoolean("gaugeMapAlways"), o.optBoolean("tbt"), o.optBoolean("clusterMusic"),
                    o.optBoolean("dmsAuto"), o.optBoolean("bubble"), o.optBoolean("autoLaunch"), o.optBoolean("evStations"),
                    o.optBoolean("favKeyCam"), o.optBoolean("dockHidden"), o.optBoolean("voiceKey"), o.optBoolean("ownDock"), o.optBoolean("mapsHidden"))
            } catch (_: Exception) { null }
        }
    }

    /** What to write back for each freeform setting: the value, or null = leave it absent. Empty when [orig] was never saved. Pure. */
    fun freeformRestore(orig: List<Int>?): List<Pair<String, Int?>> =
        if (orig == null) emptyList() else Freeform.SETTINGS.zip(orig) { name, v -> name to (if (v == -1) null else v) }

    /** enabled_accessibility_services without any app.ojapp/ entry; null when nothing changes. Pure. */
    fun withoutService(current: String?): String? {
        if (current.isNullOrEmpty()) return null
        val parts = current.split(':')
        val kept = parts.filterNot { it.startsWith("app.ojapp/") }
        return if (kept.size == parts.size) null else kept.joinToString(":")
    }

    private fun snapshotNow(c: Context) = Snapshot(Prefs.gaugeMap(c), Prefs.gaugeMapAlways(c), Prefs.tbt(c), Prefs.clusterMusic(c),
        Prefs.dmsAuto(c), Prefs.bubble(c), Prefs.autoLaunch(c), Prefs.evStations(c), Prefs.favKeyCam(c), Prefs.dockHidden(c), Prefs.voiceKey(c), Prefs.ownDock(c), DeviceOwner.mapsHidden(c))

    private fun step(out: MutableList<String>, what: String, body: () -> String?) {
        try { out += "✓ $what" + (body()?.let { " · $it" } ?: "") } catch (t: Throwable) { out += "! $what: $t" }
    }

    /** Main thread. Returns one line per item, prefixed ✓ or !. */
    fun enter(ctx: Context): String {
        val c = ctx.applicationContext
        val out = mutableListOf<String>()
        // read before the switches go off, so the backup keeps the owner's real settings; the PUT runs beside the undo steps
        val backupResult = java.util.concurrent.atomic.AtomicReference("ยังไม่เสร็จ")
        val up = if (Edition.PUBLIC) null else { // public: no cloud backup, no backup line
            val body = Backup.snapshot(c)
            Thread { backupResult.set(try { Backup.send(c, body) } catch (t: Throwable) { "$t" }) }.also { it.start() }
        }
        step(out, tr("Save switches", "บันทึกสวิตช์ไว้")) {
            if (!Prefs.serviceMode(c)) Prefs.setServiceSnapshot(c, snapshotNow(c).toJson()) // a second tap must not overwrite the real one
            Prefs.setServiceMode(c, true)
            null
        }
        step(out, tr("Turn off C5 App switches", "ปิดสวิตช์ของ C5 App")) {
            Prefs.setGaugeMap(c, false); Prefs.setGaugeMapAlways(c, false); Prefs.setTbt(c, false); Prefs.setDmsAuto(c, false)
            Prefs.setBubble(c, false); Prefs.setAutoLaunch(c, false); Prefs.setEvStations(c, false)
            ClusterMusic.setEnabled(c, false)
            VoiceKey.setEnabled(c, false)
            FavKey.setEnabled(c, false) // also puts the Favorite key value back
            Prefs.setOwnDock(c, false) // plan 103: own dock off, the car dock comes back through OWN_DOCK_GONE
            OwnDock.sync(c)
            Bubble.sync(c)
            NavBridge.poke()
            c.stopService(Intent(c, MapSpikeService::class.java))
            null
        }
        step(out, tr("Show the dock", "แสดงแถบล่าง")) { Dock.on(c, Dock.Event.USER_OFF, "service", say = false); DockProbe.restore(c, "service"); null }
        if (!Edition.PUBLIC) step(out, "แสดงแผนที่เดิมของรถ") { if (DeviceOwner.isOwner(c)) DeviceOwner.setMapsHidden(c, false, "service") else "ไม่ได้เป็น Device Owner" }
        step(out, tr("Restore floating windows", "คืนค่าหน้าต่างลอย")) {
            val list = freeformRestore(Freeform.decodeOrig(Prefs.freeformOrig(c)))
            if (list.isEmpty()) tr("Old floating window values cannot be restored: never saved (left on)", "ค่าหน้าต่างลอยเดิมไม่ได้บันทึกไว้ (เปิดไว้ตามเดิม)")
            else { list.forEach { (n, v) -> if (v == null) Settings.Global.putString(c.contentResolver, n, null) else Settings.Global.putInt(c.contentResolver, n, v) }; null }
        }
        step(out, tr("Turn off C5 App Accessibility", "ปิด Accessibility ของ C5 App")) {
            val cur = Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            val next = withoutService(cur)
            if (next == null) tr("Nothing to turn off", "ไม่มีให้ปิด") else {
                Settings.Secure.putString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, next)
                if (next.isEmpty()) Settings.Secure.putInt(c.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0)
                null
            }
        }
        if (up != null) step(out, "สำรองข้อมูลขึ้นคลาวด์") { up.join(4000); backupResult.get() } // 4 s, not 10: the main thread must not ANR
        return out.joinToString("\n")
    }

    /** Main thread. Puts the saved switches back. */
    fun leave(ctx: Context): String {
        val c = ctx.applicationContext
        val snap = Snapshot.fromJson(Prefs.serviceSnapshot(c))
        Prefs.setServiceMode(c, false)
        if (snap == null) return tr("No saved values, turn the switches on yourself", "ไม่มีค่าที่บันทึกไว้ เปิดสวิตช์เองได้")
        val out = mutableListOf<String>()
        step(out, tr("Restore C5 App switches", "คืนสวิตช์ของ C5 App")) {
            Prefs.setGaugeMap(c, snap.gaugeMap); Prefs.setGaugeMapAlways(c, snap.gaugeMapAlways); Prefs.setTbt(c, snap.tbt)
            Prefs.setDmsAuto(c, snap.dmsAuto); Prefs.setBubble(c, snap.bubble); Prefs.setAutoLaunch(c, snap.autoLaunch)
            Prefs.setEvStations(c, snap.evStations)
            FavKey.setEnabled(c, snap.favKeyCam)
            VoiceKey.setEnabled(c, snap.voiceKey)
            ClusterMusic.setEnabled(c, snap.clusterMusic)
            Prefs.setOwnDock(c, snap.ownDock)
            OwnDock.sync(c)
            Bubble.sync(c)
            NavBridge.poke()
            if (snap.mapsHidden) DeviceOwner.setMapsHidden(c, true, "service")
            null
        }
        step(out, tr("Turn on floating windows", "เปิดหน้าต่างลอย")) { Freeform.enable(c) }
        step(out, tr("Turn on Accessibility", "เปิด Accessibility")) {
            val next = Telemetry.withService(Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES))
            if (next == null) tr("Already on", "เปิดอยู่แล้ว") else {
                Settings.Secure.putString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, next)
                Settings.Secure.putInt(c.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
                null
            }
        }
        Prefs.setServiceSnapshot(c, null)
        return out.joinToString("\n")
    }
}
