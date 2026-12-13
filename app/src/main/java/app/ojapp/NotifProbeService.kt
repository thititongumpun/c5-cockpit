package app.ojapp

import android.app.Notification
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Icon
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.widget.RemoteViews
import java.io.File
import java.security.MessageDigest

class NotifProbeService : NotificationListenerService() {
    // JaecooApp ships a patched Maps under app.morphe.*; Maps Automotive (plan 117) posts the same navigation notification.
    // Not in LauncherTap.MAPS: the launcher's Maps choice and the screen reads stay with the phone Maps.
    private val mapsPkgs = LauncherTap.MAPS.toSet() + BatteryProvider.MAPS_AUTO
    private val pkgs = mapsPkgs + setOf("com.waze", "com.astrob.turbodog")
    private var receiver: BroadcastReceiver? = null
    private val dir by lazy { File(getExternalFilesDir(null), "probe").also { File(it, "img").mkdirs() } }

    override fun onNotificationPosted(sbn: StatusBarNotification) = handle(sbn, "posted")
    override fun onNotificationRemoved(sbn: StatusBarNotification) = handle(sbn, "removed")
    // pick up a navigation that was already running when the listener (re)connected
    override fun onListenerConnected() {
        Telemetry.start(this, "listener")
        DockProbe.recover(this)
        DmsAuto.start(this)
        WifiWatch.start(this)
        PhoneShare.start(this)
        GestureCam.start(this)
        FavKey.start(this)
        VoiceKey.start(this)
        AutoUpload.start(this)
        ClusterMusic.start(this)
        Bubble.sync(this)
        OwnDock.sync(this) // plan 103: before Dock.onStart, so a hidden car dock sees our dock
        Dock.onStart(this) // #52: after the bubble is up
        TripRecorder.resume(this)
        try { activeNotifications?.forEach { handle(it, "posted") } } catch (_: Throwable) {}
        try {
            if (receiver == null) { // onListenerConnected fires on every rebind: register once
                val r = object : BroadcastReceiver() {
                    override fun onReceive(c: Context, i: Intent) {
                        val code = try { i.getIntExtra("CODE", 0) } catch (_: Throwable) { 0 }
                        if (i.action == TbtProto.ASK_ACTION) { // launcher -> nav app questions: answer 119 only, other codes are not logged
                            if (code == 119) try { TbtProto.answerHome(c, "asked") } catch (_: Throwable) {}
                            return
                        }
                        val now = SystemClock.elapsedRealtime()
                        val echo = try { if (i.action == TbtProto.ACTION && code != 201) TbtProto.takeOwn(code, now) else null } catch (_: Throwable) { null }
                        val own = try { code == 201 && !TbtProto.isForeign(i.getStringExtra("CURRENT_ROAD")) } catch (_: Throwable) { false }
                        if (!own && echo != false) try { append(CarProbe.describeIntent(c, i)) } catch (_: Throwable) {} // our own 250 ms frames would flood the log
                        try {
                            if (i.action == TbtProto.ACTION) when (code) { // only turbodog frames drive the latch
                                201 -> if (TbtProto.isForeign(i.getStringExtra("CURRENT_ROAD"))) { CardTest.foreignAt = now; CardTest.foreignLastAt = now; CardTest.foreignOpen = true }
                                202 -> if (echo == null) { CardTest.foreignLastAt = now; CardTest.foreignOpen = true }
                                203 -> if (echo == null) { CardTest.foreignLastAt = now; CardTest.foreignOpen = false }
                                else -> if (echo == null) CardTest.foreignLastAt = now
                            }
                        } catch (_: Throwable) {}
                    }
                }
                registerReceiver(r, IntentFilter().apply { CarProbe.ACTIONS.forEach(::addAction); addAction(TbtProto.ASK_ACTION) })
                receiver = r
                CardTest.listenSince = SystemClock.elapsedRealtime(); CardTest.listening = true
            }
            TbtProto.answerHome(this, "start")
            if (!Edition.PUBLIC) Thread { CarProbe.probePackages(this) }.start() // public: no package / TTS probe, its rows are dropped anyway
            CarProbe.watchTts(this)
            NavBridge.attach(this) { // is the Maps nav notification still posted?
                try { val k = NavState.current.key; activeNotifications?.any { it.key == k && it.notification.category == Notification.CATEGORY_NAVIGATION } ?: false } catch (_: Throwable) { true }
            }
        } catch (t: Throwable) {
            try { append("""{"time":${System.currentTimeMillis()},"event":"error","error":${ExtrasJson.quote(t.toString())}}""") } catch (_: Throwable) {}
        }
    }
    private fun stopAll() { PhoneShare.stop(); NavBridge.detach(); DmsAuto.stop(); ClusterMusic.stop(); GestureCam.stop(this); FavKey.stop(); VoiceKey.stop(); unregister() }
    override fun onListenerDisconnected() = stopAll()
    // destroy also drops the Wi-Fi watch and undoes a dock probe; a listener disconnect keeps both
    override fun onDestroy() { DockProbe.restore(this, "service-stop"); WifiWatch.stop(); stopAll(); super.onDestroy() }
    private fun unregister() { try { receiver?.let { unregisterReceiver(it) } } catch (_: Throwable) {}; receiver = null; CardTest.listening = false; CardTest.listenSince = 0L }

    private fun handle(sbn: StatusBarNotification, event: String) {
        try {
            if (sbn.packageName !in pkgs) return
            val ih = try { sbn.notification.getLargeIcon()?.let { iconHash(it) } } catch (_: Throwable) { null }
            try { append(describe(sbn, event, ih)) } catch (_: Throwable) {} // a failed log write must not freeze the HUD
            if (sbn.packageName in mapsPkgs) {
                val nav = sbn.notification.category == Notification.CATEGORY_NAVIGATION
                val e = sbn.notification.extras
                val title = e?.getCharSequence(Notification.EXTRA_TITLE)?.toString()
                val text = e?.getCharSequence(Notification.EXTRA_TEXT)?.toString()
                val sub = e?.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()
                val idle = sbn.packageName == BatteryProvider.MAPS_AUTO && TurnText.drivingModeOnly(title, text, sub)
                if (event == "removed" || !nav || idle) NavState.clear(sbn.key)
                else NavState.set(NavState.Snap(sbn.key, title, text, sub, sbn.notification.getLargeIcon(), ih))
            }
        } catch (t: Throwable) {
            try { append("""{"time":${System.currentTimeMillis()},"event":"error","error":${ExtrasJson.quote(t.toString())}}""") } catch (_: Throwable) {}
        }
    }

    private fun describe(sbn: StatusBarNotification, event: String, ih: String?): String {
        val n = sbn.notification
        fun rv(r: RemoteViews?) = if (r == null) "null" else """{"present":true,"layoutId":${r.layoutId}}"""
        val extras = try {
            @Suppress("UNCHECKED_CAST")
            ExtrasJson.extras((n.extras?.let { CarProbe.norm(it) } as Map<String, Any?>?) ?: emptyMap()) { saveImage(it) }
        } catch (t: Throwable) { ExtrasJson.quote("extras error: $t") }
        @Suppress("DEPRECATION")
        val cv = n.contentView
        fun icon(f: () -> Icon?) = try { f()?.let { saveImage(it) } } catch (t: Throwable) { null }
        return buildString {
            append("""{"time":${System.currentTimeMillis()},"event":"$event","pkg":${ExtrasJson.quote(sbn.packageName)}""")
            append(""","id":${sbn.id},"tag":${q(sbn.tag)},"key":${q(sbn.key)},"category":${q(n.category)}""")
            append(""","flags":${n.flags},"channelId":${q(n.channelId)},"ongoing":${sbn.isOngoing}""")
            append(""","contentView":${rv(cv)},"bigContentView":${rv(n.bigContentView)},"headsUpContentView":${rv(n.headsUpContentView)}""")
            append(""","smallIcon":${q(icon { n.smallIcon })},"largeIcon":${q(ih?.let { "$it.png" })}""")
            append(""","extras":$extras}""")
        }
    }

    private fun q(s: String?) = if (s == null) "null" else ExtrasJson.quote(s)

    private fun saveImage(v: Any): String? = iconHash(v)?.let { "$it.png" }

    /** 16-hex SHA-256 prefix of the PNG; also writes img/<hash>.png once. */
    private fun iconHash(v: Any): String? = try {
        val bmp: Bitmap? = when (v) {
            is Bitmap -> v
            is Icon -> when (val d = v.loadDrawable(this)) {
                null -> null
                is BitmapDrawable -> d.bitmap
                else -> {
                    val w = d.intrinsicWidth.takeIf { it > 0 } ?: 96
                    val h = d.intrinsicHeight.takeIf { it > 0 } ?: 96
                    Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { d.setBounds(0, 0, w, h); d.draw(Canvas(it)) }
                }
            }
            else -> null
        }
        if (bmp == null) null else {
            val out = java.io.ByteArrayOutputStream()
            bmp.copy(Bitmap.Config.ARGB_8888, false).compress(Bitmap.CompressFormat.PNG, 100, out)
            val bytes = out.toByteArray()
            val name = MessageDigest.getInstance("SHA-256").digest(bytes).take(8).joinToString("") { "%02x".format(it) }
            if (!Edition.PUBLIC) { // public: hash only (TurnText maps it to the arrow), no probe/ file
                val f = File(File(dir, "img"), "$name.png")
                if (!f.exists()) f.writeBytes(bytes)
            }
            name
        }
    } catch (t: Throwable) { null }

    private fun append(line: String) = ProbeLog.append(this, line)
}
