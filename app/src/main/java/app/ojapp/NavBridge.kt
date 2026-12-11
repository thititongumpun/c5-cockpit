package app.ojapp

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.provider.Settings

/** Feeds the Maps turn info (NavState) to the cluster card and auto-drives the gauge-view map box. All state lives on one HandlerThread; never throws into callers. */
object NavBridge {
    private const val TICK = 250L
    fun resendDue(ticks: Int) = ticks % 12 == 0 // 12 ticks x 250 ms = 3 s
    fun resendLogged(ticks: Int) = ticks % 240 == 12 // first resend after each open, then one per minute

    enum class AutoMapAction { NONE, START, STOP_CLOSE, STOP_SILENT }

    fun isAlwaysOn(gaugeMapAlways: Boolean, evStations: Boolean) = gaugeMapAlways || evStations

    /** Pure decision for auto gauge-view map lifecycle. */
    fun autoMapAction(
        sessionOpen: Boolean,
        prefOn: Boolean,
        foreign: Boolean,
        hasLocation: Boolean,
        autoMap: Boolean,
        sent207: Boolean,
        hasOverlay: Boolean = true,
        always: Boolean = false // #36: the map stays up without a nav session
    ): AutoMapAction = when {
        (sessionOpen || always) && prefOn && !foreign ->
            if (!autoMap && hasLocation && hasOverlay) AutoMapAction.START else AutoMapAction.NONE
        !autoMap -> AutoMapAction.NONE
        foreign -> AutoMapAction.STOP_SILENT
        sent207 -> AutoMapAction.STOP_CLOSE
        else -> AutoMapAction.STOP_SILENT
    }

    private var h: Handler? = null
    private var ctx: Context? = null
    private var stillActive: () -> Boolean = { true }
    private var open = false
    private var wentSilent = false
    private var autoMap = false
    private var autoGen = 0
    private var frame: Map<String, Any>? = null
    private var lastLogged: Map<String, Any>? = null
    private var ticks = 0
    private var moved = false // a real distance seen this session
    private val noted = HashSet<String>()
    private val listener: () -> Unit = { val s = NavState.current; h?.post { guard { onSnap(s) } } }
    private val tick = Runnable { guard { onTick() } }
    private val retry = Runnable { guard { if (stillActive()) onSnap(NavState.current) } } // Maps may have ended while the listener was down
    private val late203 = Runnable { guard { if (!open && !foreign()) ctx?.let { TbtProto.send(it, mapOf("CODE" to 203)) } } }

    /** Called from NotifProbeService.onListenerConnected after the receiver is registered. */
    @Synchronized fun attach(c: Context, active: () -> Boolean) {
        val first = h == null
        if (first) h = Handler(HandlerThread("NavBridge").also { it.start() }.looper)
        ctx = c.applicationContext; stillActive = active
        if (first) NavState.listeners.add(listener)
        val recover = Prefs.tbtSession(c)
        if (recover) Prefs.setTbtSession(c, false)
        // delayed so a foreign 201/202 can latch first; never blank TurboDog's card
        if (recover) h?.postDelayed({
            guard {
                if (!foreign() && !NavState.current.active) {
                    teardown(false)
                    if (!MapSpikeService.running) ctx?.let { GaugeBox.closeStale(it, foreign = false) }
                }
            }
        }, 2000)
        h?.post { guard { onSnap(NavState.current) } }
        // #36: same 2 s wait as above so a foreign 201/202 can latch before the always-on map starts
        h?.postDelayed({ guard { if (!open) ctx?.let { syncAutoMap(it, sessionOpen = false, foreign = foreign()) } } }, 2000)
        h?.removeCallbacks(retry); h?.postDelayed(retry, 1050) // the 1 s listenSince grace in allowed() drops the post above
    }

    fun detach() { h?.removeCallbacks(retry); h?.post { guard { if (open) teardown(foreign()) } } }

    /** Card or gauge-map toggled while parked: reopen or sync now instead of waiting for a new Maps notification. */
    fun poke() {
        h?.post {
            guard {
                val c = ctx ?: return@guard
                if (!open && Prefs.tbt(c)) onSnap(NavState.current)
                if (open) syncAutoMap(c, sessionOpen = true, foreign = foreign())
                else syncAutoMap(c, sessionOpen = false, foreign = foreign()) // #36 always-on map: also starts or stops it with no nav
            }
        }
    }

    /** Called from MapSpikeService.onDestroy when an auto-started instance stops or fails to attach. */
    fun onMapStopped(gen: Int) { h?.post { guard { if (autoGen == gen) autoMap = false } } }

    private fun guard(f: () -> Unit) { try { f() } catch (_: Throwable) {} }
    private fun foreign() = CardTest.foreignActive()
    private fun allowed(c: Context) = Prefs.tbt(c) && CardTest.listenSince.let { it > 0 && SystemClock.elapsedRealtime() - it >= 1000 } && !foreign()

    private fun note(c: Context, what: String) {
        if (noted.add(what)) ProbeLog.post(c, "unparsed", mapOf("what" to what))
    }

    private fun noteMap(c: Context, msg: String) {
        if (noted.add("map:$msg")) ProbeLog.post(c, "map", mapOf("msg" to msg))
    }

    private fun onSnap(s: NavState.Snap) {
        val c = ctx ?: return
        if (!s.active) { if (open) teardown(foreign()); return }
        val dist = TurnText.distanceMeters(s.title)
        if (!open && (dist == null || !allowed(c))) return
        if (dist == null && !s.title.isNullOrEmpty()) note(c, "title:" + s.title)
        if (TurnText.keepLastFrame(dist, s.title, s.text, s.sub)) return // rerouting: keep the last good frame, no "0 m"
        if (s.iconHash != null && TurnText.turnType(s.iconHash) == 0) note(c, "icon:" + s.iconHash)
        val now = System.currentTimeMillis() / 1000
        val sub = TurnText.parseSub(s.sub)
        if (sub == null && !s.sub.isNullOrEmpty()) note(c, "sub:" + s.sub)
        val remainSec = sub?.first ?: 0
        val remainDist = sub?.second ?: dist ?: 0
        val next = TurnText.cardRoad(s.text)
        // no distance text (arrival, some "0 m" frames) still carries Google's icon: type 0 left the card with just its divider bar
        if ((dist ?: 0) > 0) moved = true
        frame = TbtProto.frame201(TurnText.turnType(s.iconHash), TurnText.shownDist(dist, sub?.second, moved), 10, remainDist, remainSec, remainDist, now + remainSec, TbtProto.MARK, next)
        if (!open) start(c)
    }

    private fun start(c: Context) {
        CardTest.bridgeOpen = true
        h?.removeCallbacks(late203) // a flap within 500 ms must not blank the new card
        sendStart(c)
        open = true; wentSilent = false; ticks = 0; lastLogged = null
        syncAutoMap(c, sessionOpen = true, foreign = foreign())
        h?.removeCallbacks(tick); h?.post(tick)
    }

    /** The only place a card of ours is opened; marks it for crash recovery. */
    private fun sendStart(c: Context) { TbtProto.start().forEach { TbtProto.send(c, it) }; Prefs.setTbtSession(c, true) }

    private fun syncAutoMap(c: Context, sessionOpen: Boolean, foreign: Boolean) {
        val prefOn = Prefs.gaugeMap(c)
        val hasLoc = c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasBgLoc = c.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasOverlay = Settings.canDrawOverlays(c)
        val always = isAlwaysOn(Prefs.gaugeMapAlways(c), Prefs.evStations(c))
        when (autoMapAction(sessionOpen, prefOn, foreign, hasLoc, autoMap, GaugeBox.sent207, hasOverlay, always)) {
            AutoMapAction.START -> {
                if (!hasBgLoc) noteMap(c, "auto gauge map: no background location permission")
                val g = ++autoGen
                try {
                    c.startForegroundService(Intent(c, MapSpikeService::class.java)
                        .putExtra(MapSpikeService.EXTRA_GEN, g))
                    autoMap = true
                    ProbeLog.post(c, "map", mapOf("msg" to "auto map START gen=$g why=${if (sessionOpen) "nav" else "always"}"))
                } catch (t: Throwable) {
                    noteMap(c, "auto gauge map start failed: $t")
                }
            }
            AutoMapAction.STOP_CLOSE, AutoMapAction.STOP_SILENT -> {
                ProbeLog.post(c, "map", mapOf("msg" to "auto map STOP sessionOpen=$sessionOpen always=$always prefOn=$prefOn foreign=$foreign"))
                autoMap = false
                GaugeBox.close(c, foreign)
                try { c.stopService(Intent(c, MapSpikeService::class.java)) } catch (_: Throwable) {}
            }
            AutoMapAction.NONE -> {
                if ((sessionOpen || always) && prefOn && !foreign && !autoMap) {
                    if (!hasLoc) noteMap(c, "skip auto gauge map: no location permission")
                    if (!hasOverlay) noteMap(c, "skip auto gauge map: no overlay permission")
                }
            }
        }
    }

    private fun onTick() {
        val c = ctx ?: return
        if (!open) return
        h?.postDelayed(tick, TICK) // re-post first: an exception below must not kill the loop
        if (!Prefs.tbt(c)) { teardown(foreign()); return }
        if (foreign()) {
            if (!wentSilent) {
                wentSilent = true
                Prefs.setTbtSession(c, false) // not ours to blank after a crash
                syncAutoMap(c, sessionOpen = true, foreign = true)
            }
        } else { // silent while TurboDog guides: never blank its card
            if (wentSilent) {
                wentSilent = false; ticks = 0
                if (frame != null) { sendStart(c); syncAutoMap(c, sessionOpen = true, foreign = false) } // our card is gone: reopen before 201s
            }
            if (++ticks % 20 == 0 && !stillActive()) { teardown(false); return }
            if (autoMap && !Prefs.gaugeMap(c)) syncAutoMap(c, sessionOpen = true, foreign = false)
            // the cluster opens its card only on a 202 received in map mode, so keep re-sending the start trio
            if (frame != null && resendDue(ticks)) TbtProto.start().forEach { TbtProto.send(c, it, resendLogged(ticks)) }
            frame?.let { f ->
                val changed = f.filterKeys { it != "ARRIVE_TIME" } != lastLogged // ARRIVE_TIME moves every second
                TbtProto.send(c, f, changed)
                if (changed) lastLogged = f.filterKeys { it != "ARRIVE_TIME" }
            }
        }
    }

    private fun teardown(silent: Boolean) {
        val c = ctx
        h?.removeCallbacks(tick)
        open = false; frame = null; moved = false; CardTest.bridgeOpen = false
        if (c == null) return
        syncAutoMap(c, sessionOpen = false, foreign = silent)
        Prefs.setTbtSession(c, false)
        if (silent) return
        TbtProto.teardown().forEach { TbtProto.send(c, it) }
        h?.postDelayed(late203, 500)
    }

}
