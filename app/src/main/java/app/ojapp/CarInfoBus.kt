package app.ojapp

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import com.desaysv.ivi.vdb.event.id.carlan.bean.VDNaviDisplayArea
import com.desaysv.ivi.vdb.event.id.carlan.bean.VDNaviDisplayCluster
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Sends one setting to the car's CarInfoService over its IVDBus binder, the same call SystemUI's quick panel makes
 * (decompiled SVSystemUI, 2026-11-23): transaction 2 = set(VDEvent), VDEvent parcel = int id, Bundle{CMD_ID, VALUE int[]}, int threadType 0, long elapsedRealtime.
 * The service is exported without a permission, but it may still ignore non-system callers: that is what the DMS test checks.
 */
object CarInfoBus {
    const val DMS_MODULE = 327681 // 0x50001, CAR_INFO range
    const val DMS_CMD = 195
    const val DMS_ON = 1
    const val DMS_OFF = 2
    private const val TOKEN = "com.desaysv.ivi.vdb.IVDBus"
    // IVDBus transactions (decompiled vds.carinfo IVDBus.Stub, 2026-11-23): 1 get(VDEvent) -> VDEvent, 2 set, 4 subscribeCustomizedEvent(VDEvent, IVDBusNotify), 5 unsubscribe
    private const val TX_GET = 1
    private const val TX_SET = 2
    private const val TX_SUBSCRIBE = 4
    private const val TX_UNSUBSCRIBE = 5
    private const val NOTIFY_TOKEN = "com.desaysv.ivi.vdb.IVDBusNotify" // callback: transaction 1 onVDBusNotify(VDEvent), oneway
    private const val TIMEOUT_MS = 5_000L
    private fun carInfo() = Intent("action.desaysv.ivi.vds.carinfo.SERVICE").setPackage("com.desaysv.ivi.vds.carinfo")

    /** Parcel body after the interface token, kept pure for a unit test. */
    fun writeSet(p: Parcel, id: Int, payload: Bundle) {
        p.writeInt(1) // non-null VDEvent
        p.writeInt(id)
        p.writeBundle(payload)
        p.writeInt(0) // VDThreadType.MAIN_THREAD
        // the bus drops an event older than the last one with the same id ("obsolete event"); SystemUI stamps elapsedRealtime,
        // so use the same clock: a wall-clock stamp would make SystemUI's own later toggles look obsolete until reboot
        p.writeLong(android.os.SystemClock.elapsedRealtime())
    }

    /** Reads a VDEvent body (after its non-null flag) and returns its payload; same layout as [writeSet]. */
    private fun readPayload(p: Parcel): Bundle? {
        p.readInt() // id
        val b = p.readBundle(CarInfoBus::class.java.classLoader)
        p.readInt(); p.readLong() // threadType, time
        return b
    }

    /** Binds, sends once, unbinds (exactly once on every path). Reports the outcome on [done], always on the main thread. */
    fun set(ctx: Context, id: Int, cmd: Int, values: IntArray, done: (String) -> Unit) =
        send(ctx, carInfo(), TX_SET, id, Bundle().apply { putInt("CMD_ID", cmd); putIntArray("VALUE", values) },
            "${values.contentToString()} to $id/$cmd", { _ -> }, done = done)

    /**
     * Reads the car's last value for [id]/[cmd] from CarInfoService's cache (what the stock Settings app does with VDBus.getOnce).
     * [done] gets the values (null when the service has none yet: reply IS_NULL) and a log line, on the main thread.
     */
    fun get(ctx: Context, id: Int, cmd: Int, done: (IntArray?, String) -> Unit) {
        var values: IntArray? = null
        send(ctx, carInfo(), TX_GET, id, Bundle().apply { putInt("CMD_ID", cmd) }, "get $id/$cmd", { r ->
            val b = if (r.readInt() != 0) readPayload(r) else null
            values = b?.takeUnless { it.getBoolean("IS_NULL", false) }?.getIntArray("VALUE")
        }) { msg -> done(values, if (msg.startsWith("sent ")) "get $id/$cmd = ${values?.contentToString() ?: "none yet"}" else msg) }
    }

    /** Select the full map area after the stock navi service has enabled the cluster composite. */
    /**
     * The car's own "map to cluster" swipe (vds.navi adapter f.java) sends area 10 AND DISPLAY_TO_CLUSTER "true";
     * area 10 alone was ignored on the car (2026-12-09 log: 3 sends, no `meter area=1`). In order, one after the other;
     * [isCurrent] is only checked before the first message so a cancel never leaves half a sequence.
     */
    fun openFullClusterMap(ctx: Context, isCurrent: () -> Boolean, done: (String) -> Unit) {
        val carlan = Intent(ClusterMusic.CARLAN_ACTION).setPackage(ClusterMusic.CARLAN_PKG)
        send(ctx, carlan, TX_SET, 721702, VDNaviDisplayArea(10, "true").toPayload(), "NAVIGATION_DISPLAY_AREA 10", { _ -> }, isCurrent) { r1 ->
            if (!r1.startsWith("sent ")) return@send done(r1)
            send(ctx, carlan, TX_SET, 721699, VDNaviDisplayCluster("true", "true", 0, "false", "false").toPayload(),
                "DISPLAY_TO_CLUSTER true", { _ -> }) { r2 -> done(if (r2.startsWith("sent ")) "$r1 + DISPLAY_TO_CLUSTER true" else "$r1, then $r2") }
        }
    }

    /** 360 camera: what the launcher's "ภาพพาโนรามา" tile sends (decompiled vds.rvc SettingManager.onSet: 786834 = AVM_ICON_PRESS, Bundle{value}; launcher sends 0). */
    fun avmPress(ctx: Context, done: (String) -> Unit) =
        send(ctx, Intent("action.desaysv.ivi.vds.rvc.SERVICE").setPackage("com.desaysv.ivi.vds.rvc"), TX_SET, 786834,
            Bundle().apply { putInt("value", 0) }, "AVM_ICON_PRESS 0", { _ -> }, done = done)

    /**
     * Notify feed from a VDS [service] for event [id] while started (subscribe payload [sub]). CarInfo: our IVDBusNotify binder gets
     * onSubscribeCustomizedEvent, Bundle{CMD_ID_ARRAY}
     * with Bundle{CMD_ID, VALUE int[]} as CAN data arrives. Stays bound; a carinfo restart reconnects and subscribes again.
     * [onValue] and [log] run on the main thread. Main-thread start/stop.
     */
    class Watch(ctx: Context, private val service: Intent, private val id: Int, private val sub: Bundle, private val what: String,
                private val onNotify: (Bundle) -> Unit, private val log: (String) -> Unit) {
        /** CarInfo change feed: Bundle{CMD_ID, VALUE int[]} per CAN update. */
        constructor(ctx: Context, id: Int, cmds: IntArray, onValue: (Int, IntArray) -> Unit, log: (String) -> Unit) :
            this(ctx, carInfo(), id, Bundle().apply { putIntArray("CMD_ID_ARRAY", cmds) }, "$id/${cmds.contentToString()}", { b ->
                val cmd = b.getInt("CMD_ID", -1); val v = b.getIntArray("VALUE")
                if (cmd >= 0 && v != null) onValue(cmd, v)
            }, log)
        private val app = ctx.applicationContext
        private val main = Handler(Looper.getMainLooper())
        private val active = AtomicBoolean(false)
        @Volatile private var bus: IBinder? = null
        private val notifier = object : Binder() {
            init { attachInterface(null, NOTIFY_TOKEN) }
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                if (code != 1) return super.onTransact(code, data, reply, flags)
                data.enforceInterface(NOTIFY_TOKEN)
                val b = if (data.readInt() != 0) readPayload(data) else null
                // a notify that was already in flight when stop() ran must not reach a stopped owner
                if (b != null) main.post { if (active.get()) onNotify(b) }
                return true
            }
        }
        private val conn = object : ServiceConnection {
            override fun onServiceConnected(n: ComponentName, b: IBinder) {
                bus = b
                Thread { call(b, TX_SUBSCRIBE, "subscribe") }.start() // transact blocks: off the main thread
            }
            override fun onServiceDisconnected(n: ComponentName) { bus = null; post("${service.`package`} disconnected; waiting for it to come back") }
        }
        private fun post(msg: String) = main.post { log(msg) }
        private fun call(b: IBinder, tx: Int, label: String) {
            val data = Parcel.obtain(); val reply = Parcel.obtain()
            post(try {
                data.writeInterfaceToken(TOKEN)
                writeSet(data, id, sub)
                data.writeStrongBinder(notifier)
                b.transact(tx, data, reply, 0)
                reply.readException()
                "$label ${this.what} ok"
            } catch (t: Throwable) { "$label ${this.what} failed: $t" } finally { data.recycle(); reply.recycle() })
        }

        fun start() {
            if (!active.compareAndSet(false, true)) return
            val ok = try { app.bindService(service, conn, Context.BIND_AUTO_CREATE) } catch (t: Throwable) { post("bind failed: $t"); false }
            if (!ok) { active.set(false); post("bind refused") }
        }

        fun stop() {
            if (!active.compareAndSet(true, false)) return
            bus?.let { b -> Thread { call(b, TX_UNSUBSCRIBE, "unsubscribe") }.start() } // best effort: the service also drops us when our process dies
            bus = null
            try { app.unbindService(conn) } catch (_: Throwable) {}
        }
    }

    const val VR_ON = 3
    const val VR_OFF = 4
    /** The car's voice assistant: VR_STATUS_CONTROL 524291 on vds.vr, Bundle{status: VDAsr}: 4 = RELEASE the mic (as when the
     *  rear camera opens), 3 = SEIZE it back. Restored from #23 (used in the car 0.1.29924767…0.1.29925629) for #24's mic. */
    fun vrControl(ctx: Context, value: Int, done: (String) -> Unit) =
        send(ctx, Intent("action.desaysv.ivi.vds.vr.SERVICE").setPackage("com.desaysv.ivi.vds.vr"), TX_SET, 524291,
            Bundle().apply { putParcelable("status", com.desaysv.ivi.vdb.event.id.vr.bean.VDAsr(value)) }, "VR_STATUS_CONTROL $value", { _ -> }, done = done)

    /** iFlytek speech client: extra "stopvr" or "resumevr" = our package (what JaecooApp sends). Returns a log text. */
    fun iflytek(ctx: Context, cmd: String): String = try {
        val i = Intent().setComponent(ComponentName("com.iflytek.cutefly.speechclient.hmi", "com.iflytek.auto.speechclient.sdk.SpeechClientService"))
            .putExtra(cmd, ctx.packageName)
        if (ctx.startService(i) != null) "iflytek $cmd ok" else "iflytek $cmd: no service"
    } catch (t: Throwable) { "iflytek $cmd failed: $t" }

    private fun send(ctx: Context, i: Intent, tx: Int, id: Int, payload: Bundle, what: String, read: (Parcel) -> Unit, isCurrent: () -> Boolean = { true }, done: (String) -> Unit) {
        val app = ctx.applicationContext
        val main = Handler(Looper.getMainLooper())
        val finished = AtomicBoolean(false)
        // the connection doubles as the handler token for its timeout
        fun finish(conn: ServiceConnection, msg: String) {
            if (!finished.compareAndSet(false, true)) return
            main.removeCallbacksAndMessages(conn)
            try { app.unbindService(conn) } catch (_: Throwable) {}
            main.post { done(msg) }
        }
        val conn = object : ServiceConnection {
            override fun onServiceConnected(n: ComponentName, b: IBinder) {
                if (finished.get()) return // a reconnect after we finished must not send twice
                // transact blocks: keep it off the main thread
                Thread {
                    if (finished.get() || !isCurrent()) {
                        finish(this, "cancelled $what")
                        return@Thread
                    }
                    val data = Parcel.obtain(); val reply = Parcel.obtain()
                    val r = try {
                        data.writeInterfaceToken(TOKEN)
                        writeSet(data, id, payload)
                        check(b.transact(tx, data, reply, 0)) { "service rejected transaction $tx" }
                        reply.readException()
                        read(reply)
                        "sent $what"
                    } catch (t: Throwable) { "send failed: $t" } finally { data.recycle(); reply.recycle() }
                    finish(this, r)
                }.start()
            }
            override fun onServiceDisconnected(n: ComponentName) {}
        }
        main.postDelayed({ finish(conn, "timeout") }, conn, TIMEOUT_MS)
        val ok = try { app.bindService(i, conn, Context.BIND_AUTO_CREATE) } catch (t: Throwable) { finish(conn, "bind failed: $t"); return }
        if (!ok) finish(conn, "bind refused")
    }
}
