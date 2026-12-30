package app.ojapp

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSuggestion
import android.os.Handler
import android.os.Looper

/**
 * Wi-Fi state for the main-screen pill, plus networks OJApp suggests to Android so it rejoins them by itself.
 * Why: JaecooApp connects with WifiNetworkSpecifier (decompiled 2026-11-23), a connection owned by its process: it drops when
 * JaecooApp dies and Android does not rejoin it. A WifiNetworkSuggestion is kept by the system and auto-joined whenever in range.
 * Main-thread start/stop.
 */
object WifiWatch {
    /** Last (radio enabled, SSID or "" when connected but the name is hidden, null when not connected). */
    @Volatile var last: Pair<Boolean, String?>? = null; private set
    private val main = Handler(Looper.getMainLooper())
    private var cb: ConnectivityManager.NetworkCallback? = null
    private var rx: BroadcastReceiver? = null
    private lateinit var app: Context

    /** WifiInfo.getSSID() quotes UTF-8 names and returns "<unknown ssid>" without location access. */
    fun cleanSsid(raw: String?): String = when {
        raw == null || raw == WifiManager.UNKNOWN_SSID || raw == "<unknown ssid>" -> ""
        raw.length >= 2 && raw.startsWith('"') && raw.endsWith('"') -> raw.substring(1, raw.length - 1)
        else -> raw
    }

    fun start(ctx: Context) {
        if (cb != null) return
        app = ctx.applicationContext
        restorePending(app) // a re-add cut off by a process death (#134)
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val c = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(n: Network) { main.post { refresh("up"); apRow() }; if (!Edition.PUBLIC) for (d in longArrayOf(8_000, 45_000)) main.postDelayed({ netTest(n) }, d) } // twice: 17:39:38 the network died 64 s after up
            override fun onLost(n: Network) { main.post { refresh("lost") } }
            override fun onCapabilitiesChanged(n: Network, nc: NetworkCapabilities) { main.post { linkRow(n) } }
            override fun onLinkPropertiesChanged(n: Network, lp: android.net.LinkProperties) { main.post { linkRow(n) } }
        }
        try { cm.registerNetworkCallback(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), c); cb = c }
        catch (t: Throwable) { log("callback failed: $t") }
        // radio on/off does not reach a network callback; the dsv carsignal pair is the head unit cutting and restoring Wi-Fi
        // around power events (vendor CarDefs): logged to learn whether drops are the car's doing
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (i.action == WifiManager.SUPPLICANT_STATE_CHANGED_ACTION) { supRow(i); return }
                if (i.action != WifiManager.WIFI_STATE_CHANGED_ACTION) log("car signal ${i.action?.substringAfterLast('.')}")
                refresh("radio")
            }
        }
        app.registerReceiver(r, IntentFilter(WifiManager.WIFI_STATE_CHANGED_ACTION).apply {
            addAction("dsv.intent.action.carsignal.DISCONNECT_WIFI"); addAction("dsv.intent.action.carsignal.RESTORE_WIFI")
            @Suppress("DEPRECATION") addAction(WifiManager.SUPPLICANT_STATE_CHANGED_ACTION)
        }); rx = r
        try { app.getSystemService(WifiManager::class.java).addSuggestionConnectionStatusListener(app.mainExecutor, failed) }
        catch (t: Throwable) { log("suggestion listener failed: $t") }
        refresh("start")
    }

    // Diagnostics (2026-11-28: pocket Wi-Fi joined, but every upload failed "Unable to resolve host" while a
    // phone on it worked; the car's own cellular never resolved the Worker either): what DNS / validation each Wi-Fi gets.
    private var lastLink = ""
    private fun linkRow(n: Network) {
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val lp = cm.getLinkProperties(n) ?: return
        val nc = cm.getNetworkCapabilities(n) ?: return
        val s = "dns=${lp.dnsServers.joinToString(",") { it.hostAddress ?: "?" }} privdns=${lp.isPrivateDnsActive}/${lp.privateDnsServerName ?: "-"}" +
            " ip=${lp.linkAddresses.joinToString(",")} gw=${lp.routes.filter { it.isDefaultRoute }.joinToString(",") { it.gateway?.hostAddress ?: "?" }} validated=${nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)}" +
            " captive=${nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)} partial=${nc.hasCapability(24)}" // 24 = NET_CAPABILITY_PARTIAL_CONNECTIVITY, hidden in the API 30 SDK
        if (s != lastLink) { lastLink = s; log("link ${last?.second ?: "?"}: $s") }
    }

    /** Why Android gave up on one of our suggestions (the only join-failure reason a non-system app gets). */
    private val failed = WifiManager.SuggestionConnectionStatusListener { sug, why ->
        log("join failed ${sug.ssid}: " + when (why) {
            WifiManager.STATUS_SUGGESTION_CONNECTION_FAILURE_ASSOCIATION -> "association"
            WifiManager.STATUS_SUGGESTION_CONNECTION_FAILURE_AUTHENTICATION -> "authentication"
            WifiManager.STATUS_SUGGESTION_CONNECTION_FAILURE_IP_PROVISIONING -> "ip provisioning (DHCP)"
            else -> "unknown $why"
        })
        // tell the driver: before this only the log knew, and Android then pauses that network for minutes (car 2026-12-03 14:39)
        val ssid = sug.ssid ?: return@SuggestionConnectionStatusListener
        failedSsid = ssid
        main.post { StatusPills.say(failText(ssid, why, signal(ssid)), "!", 0xFFFF5252.toInt(), 15_000) }
    }

    @Volatile private var failedSsid: String? = null

    /** Owner 2026-12-03: a tap that Android never acted on was silent (a network paused after a wrong password, or a stronger
     *  network kept); 25 s after a connect, not on [target] and no failure reported for it = say so. */
    private fun watchJoin(c: Context, target: String) {
        failedSsid = null
        main.postDelayed({
            val cur = last?.second
            if (cur == target || failedSsid == target) return@postDelayed
            ProbeLog.post(c, "wifi", mapOf("msg" to "no try $target", "current" to cur, "dbm" to signal(target)))
            StatusPills.say(noTryText(target, cur, signal(target)), "!", 0xFFFFB300.toInt(), 15_000)
        }, 25_000)
    }

    /** Status line for a join Android never tried. Pure. */
    fun noTryText(target: String, current: String?, dbm: Int?): String = tr("Wi-Fi $target: cannot join, Android did not try · ", "Wi-Fi $target: Android ไม่ได้ลองต่อ · ") + when {
        dbm == null -> tr("not in the scan (out of range?)", "ไม่เจอในสแกน (อยู่นอกระยะ?)")
        current != null -> tr("still on the stronger $current, or paused after a wrong password · turn off $current or change the password", "ยังติด $current ที่แรงกว่า หรือเคยรหัสผิดเลยถูกพักไว้ · ปิด $current หรือ แก้รหัส")
        else -> tr("paused after a wrong password · change the password and try again", "เคยรหัสผิดเลยถูกพักไว้ · แก้รหัส แล้วลองใหม่")
    }

    /** Signal of [ssid] in the last scan (dBm), null = not seen. */
    private fun signal(ssid: String): Int? = try { app.getSystemService(WifiManager::class.java).scanResults.filter { it.SSID == ssid }.maxOfOrNull { it.level } } catch (_: Throwable) { null }

    /** Status line for a failed join. Pure. */
    fun failText(ssid: String, why: Int, dbm: Int?): String = tr("Wi-Fi $ssid: could not connect: ", "Wi-Fi $ssid ต่อไม่ได้: ") + when (why) {
        WifiManager.STATUS_SUGGESTION_CONNECTION_FAILURE_AUTHENTICATION -> tr("password not accepted (wrong, or the signal is too weak)", "รหัสไม่ผ่าน (รหัสผิด หรือสัญญาณอ่อนจนจับมือไม่ครบ)")
        WifiManager.STATUS_SUGGESTION_CONNECTION_FAILURE_ASSOCIATION -> tr("the router did not accept", "เราเตอร์ไม่รับ")
        WifiManager.STATUS_SUGGESTION_CONNECTION_FAILURE_IP_PROVISIONING -> tr("could not get an IP address", "ไม่ได้ IP")
        else -> tr("unknown reason", "ไม่ทราบสาเหตุ")
    } + (dbm?.let { tr(" · signal $it dBm", " · สัญญาณ $it dBm") + if (it < -75) tr(" weak", " อ่อน") else "" } ?: "") + tr(" · Android pauses this network for ~5 min", " · Android จะพักต่อตัวนี้ ~5 นาที")

    /** Join steps (SCANNING, ASSOCIATING, FOUR_WAY_HANDSHAKE, COMPLETED, DISCONNECTED): shows where a join stops. COMPLETED with no `up` = DHCP. */
    private var lastSup = ""
    @Suppress("DEPRECATION")
    private fun supRow(i: Intent) {
        val s = "${i.getParcelableExtra<android.net.wifi.SupplicantState>(WifiManager.EXTRA_NEW_STATE)}" +
            if (i.getIntExtra(WifiManager.EXTRA_SUPPLICANT_ERROR, 0) == WifiManager.ERROR_AUTHENTICATING) " AUTH_ERROR (wrong password / security)" else ""
        if (s != lastSup) { lastSup = s; log("sup $s") }
    }

    /** The access point we joined: band, speed, signal, security as the scan saw it (SAE = WPA3, PSK+SAE = mixed). */
    @Suppress("DEPRECATION")
    private fun apRow() = try {
        val wm = app.getSystemService(WifiManager::class.java)
        val w = wm.connectionInfo
        val caps = wm.scanResults.firstOrNull { it.BSSID == w.bssid }?.let { "${it.capabilities} width=${it.channelWidth}" } ?: "not in scan"
        log("ap ${cleanSsid(w.ssid)}: ${w.frequency}MHz ${w.linkSpeed}Mbps ${w.rssi}dBm bssid=${w.bssid} $caps")
    } catch (t: Throwable) { log("ap failed: $t") }

    /** On this network only (not the default one): DNS for the Worker host and google.com, then TCP by raw IP to the router and to 1.1.1.1:443.
     *  Reading: DNS FAIL + 1.1.1.1 ok = only DNS is broken · 1.1.1.1 FAIL + gw alive = the router has no internet (SIM / APN) ·
     *  gw timeout = not even the router answers (client isolation, MAC filter, radio). `ECONNREFUSED` counts as alive. */
    private fun netTest(n: Network) = Thread {
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val lp = cm.getLinkProperties(n) ?: return@Thread // network already gone
        fun timed(what: String, f: () -> String): String {
            val t0 = System.currentTimeMillis()
            val r = try { "ok ${f()}" } catch (t: Throwable) { "FAIL ${t.message}" }
            return "$what $r ${System.currentTimeMillis() - t0}ms"
        }
        fun tcp(ip: String, port: Int) = timed("tcp $ip:$port") { n.socketFactory.createSocket().use { it.connect(java.net.InetSocketAddress(ip, port), 4_000) }; "" }
        val hosts = listOfNotNull(BuildConfig.UPLOAD_URL.takeIf { it.isNotBlank() }?.let { android.net.Uri.parse(it).host }, "www.google.com")
        val gw = lp.routes.firstOrNull { it.isDefaultRoute && it.gateway is java.net.Inet4Address }?.gateway?.hostAddress
        val r = hosts.map { h -> timed(h) { n.getAllByName(h).joinToString(",") { it.hostAddress ?: "?" } } } +
            (if (gw != null) listOf(tcp(gw, 80), tcp(gw, 53)) else listOf("no IPv4 gateway")) + tcp("1.1.1.1", 443) + "default=${cm.activeNetwork == n}"
        main.post { log("net test ${last?.second ?: "?"}: ${r.joinToString(" · ")}") }
    }.start()

    fun stop() {
        cb?.let { try { app.getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) } catch (_: Throwable) {} }
        rx?.let { try { app.unregisterReceiver(it) } catch (_: Throwable) {} }
        if (cb != null) try { app.getSystemService(WifiManager::class.java).removeSuggestionConnectionStatusListener(failed) } catch (_: Throwable) {}
        cb = null; rx = null
    }

    // Manual-join networks (plan 072): joined by adding a suggestion on a tap, removed again once we are off it, so Android never rejoins by itself.
    private const val JOIN_GRACE_MS = 60_000L
    @Volatile private var manualUp = false // refresh() runs on the ConnectivityManager thread, joinManual and the delayed check on main
    @Volatile private var manualAt = 0L

    /** True when the manual suggestion for [active] should be removed: we hold one and are not on that network. Pure. */
    fun shouldDropManual(active: String?, current: String?): Boolean = active != null && active != current

    /** Removes the active manual suggestion once the connection is over; during the join grace the switch A -> M is not mistaken for a loss. */
    private fun manualCheck(c: Context, current: String?) {
        val a = WifiManual.active(c) ?: return
        if (a == current) { manualUp = true; return }
        if (shouldDropManual(a, current) && (manualUp || System.currentTimeMillis() - manualAt > JOIN_GRACE_MS)) dropManual(c)
    }

    private fun dropManual(c: Context) {
        val a = WifiManual.active(c) ?: return
        val wm = c.getSystemService(WifiManager::class.java)
        removeSsid(wm, a)
        WifiManual.setActive(c, null); manualUp = false
        ProbeLog.post(c, "wifi", mapOf("msg" to "manual off $a"))
    }

    /** Tap on a manual network: add it as the top-priority suggestion (no password asked); it is removed again when the connection ends. */
    fun joinManual(ctx: Context, ssid: String): String {
        val c = ctx.applicationContext
        val pass = WifiManual.password(c, ssid) ?: return tr("Wi-Fi: cannot join, $ssid is not saved yet", "Wi-Fi: ยังไม่ได้บันทึก $ssid")
        if (WifiManual.active(c) != null) dropManual(c)
        val wm = c.getSystemService(WifiManager::class.java)
        removeSsid(wm, ssid)
        val r = wm.addNetworkSuggestions(listOf(build(ssid, pass, 10)))
        if (r != WifiManager.STATUS_NETWORK_SUGGESTIONS_SUCCESS) return tr("Wi-Fi: joining $ssid failed (code $r)", "Wi-Fi: ต่อ $ssid ไม่สำเร็จ (code $r)")
        WifiManual.setActive(c, ssid); manualUp = false; manualAt = System.currentTimeMillis()
        main.postDelayed({ manualCheck(c, last?.second) }, JOIN_GRACE_MS + 1_000) // a join that never happened must not leave the suggestion behind
        val dbm = try { wm.scanResults.filter { it.SSID == ssid }.maxOfOrNull { it.level } } catch (_: Throwable) { null }
        ProbeLog.post(c, "wifi", mapOf("msg" to "manual join $ssid", "dbm" to dbm))
        val r2 = connectTo(c, ssid)
        return if (dbm == null) tr("Wi-Fi: $ssid is not in the last scan (out of range?) · trying anyway", "Wi-Fi: ไม่เจอ $ssid ในการสแกนล่าสุด (อยู่นอกระยะ?) · ลองต่อให้แล้ว") else r2 // M is a suggestion now: connectTo re-adds it at priority 10 and drops the current C5 App network so Android really leaves it
    }

    /** Auto -> manual: keep name + password here and remove Android's suggestion. [secured] = the network has a password (an open one has none to read). */
    fun makeManual(ctx: Context, ssid: String, secured: Boolean): String {
        val pass = if (secured) savedPassphrase(ctx, ssid) else ""
        if (pass == null) return tr("Wi-Fi: cannot read the saved password of $ssid, use Change password first", "Wi-Fi: อ่านรหัสที่บันทึกไว้ของ $ssid ไม่ได้ ใช้ แก้รหัส ก่อน") // nothing changed
        WifiManual.put(ctx, ssid, pass)
        forget(ctx, ssid)
        return tr("Wi-Fi: $ssid joins only when you tap it", "Wi-Fi: $ssid ต่อเองเมื่อกดเท่านั้น")
    }

    /** Manual -> auto: back to a normal suggestion Android joins by itself. */
    fun makeAuto(ctx: Context, ssid: String): String {
        val msg = suggest(ctx, ssid, WifiManual.password(ctx, ssid) ?: "")
        if (WifiManual.active(ctx) == ssid) WifiManual.setActive(ctx, null) // suggest() just replaced that suggestion, nothing to remove later
        WifiManual.remove(ctx, ssid)
        return msg
    }

    /** Forget a manual network (and its suggestion when it is the one joined right now). */
    fun forgetManual(ctx: Context, ssid: String): String {
        if (WifiManual.active(ctx) == ssid) dropManual(ctx)
        WifiManual.remove(ctx, ssid)
        val msg = tr("Wi-Fi: forgot $ssid", "Wi-Fi: ลืม $ssid แล้ว")
        ProbeLog.post(ctx, "wifi", mapOf("msg" to msg)); return msg
    }

    @Suppress("DEPRECATION") // connectionInfo is the only SSID source on API 30 for a non-system app
    private fun refresh(why: String) {
        val wm = app.getSystemService(WifiManager::class.java)
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val onWifi = cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
        val now = wm.isWifiEnabled to if (onWifi) cleanSsid(wm.connectionInfo?.ssid) else null
        if (now == last) return
        last = now
        manualCheck(app, now.second) // also covers start(): manualAt is 0 then, so a suggestion left from before a restart goes unless we are on it
        StatusPills.wifi(now.first, now.second)
        log("$why: ${StatusPills.wifiLook(now.first, now.second).first}")
    }

    /** Adds (or replaces) a suggestion; Android joins it on its own when in range. Empty password = open network. Returns a status line. */
    fun suggest(ctx: Context, ssid: String, password: String): String {
        val b = WifiNetworkSuggestion.Builder().setSsid(ssid)
        if (password.isNotEmpty()) b.setWpa2Passphrase(password) // shortcut: WPA2/mixed only; add setWpa3Passphrase if a WPA3-only network shows up
        val wm = ctx.getSystemService(WifiManager::class.java)
        val s = b.build()
        removeSsid(wm, ssid) // replace: a changed password must not leave the old one
        val r = wm.addNetworkSuggestions(listOf(s))
        val msg = if (r == WifiManager.STATUS_NETWORK_SUGGESTIONS_SUCCESS) "Wi-Fi saved for auto-join: $ssid" else "Wi-Fi save failed for $ssid (code $r)"
        ProbeLog.post(ctx, "wifi", mapOf("msg" to msg)); return msg // ctx, not app: suggest can run before start()
    }

    /** A scanned network for the picker: name, needs a password, signal in dBm. */
    data class Net(val ssid: String, val secured: Boolean, val level: Int)

    /** Signal bars 1..4 from dBm (Android's own 4-level cut points, roughly). Pure. */
    fun bars(level: Int): Int = when { level >= -55 -> 4; level >= -67 -> 3; level >= -78 -> 2; else -> 1 }

    /** One row per name (strongest signal), strongest first, hidden names dropped. Pure. */
    fun networks(scan: List<Net>): List<Net> =
        scan.filter { it.ssid.isNotBlank() }.groupBy { it.ssid }.map { (_, v) -> v.maxByOrNull { it.level }!! }.sortedByDescending { it.level }

    /** Scans and calls back on the main thread with networks(); falls back to the last results when the scan is throttled. Needs location. */
    fun scan(ctx: Context, done: (List<Net>) -> Unit) {
        val c = ctx.applicationContext
        val wm = c.getSystemService(WifiManager::class.java)
        var fired = false
        lateinit var r: BroadcastReceiver
        val finish = {
            if (!fired) {
                fired = true
                try { c.unregisterReceiver(r) } catch (_: Throwable) {}
                val list = try { wm.scanResults.map { Net(it.SSID ?: "", it.capabilities.let { k -> "WPA" in k || "RSN" in k || "SAE" in k || "WEP" in k }, it.level) } } catch (_: SecurityException) { emptyList() }
                done(networks(list))
            }
        }
        r = object : BroadcastReceiver() { override fun onReceive(x: Context, i: Intent) { main.post(finish) } }
        c.registerReceiver(r, IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION))
        @Suppress("DEPRECATION") val started = try { wm.startScan() } catch (_: Throwable) { false }
        main.postDelayed(finish, if (started) 8_000 else 0)
    }

    fun saved(ctx: Context): List<String> = try { ctx.getSystemService(WifiManager::class.java).networkSuggestions.mapNotNull { it.ssid } } catch (_: Throwable) { emptyList() }

    /** The password OJApp itself saved for this SSID (API 30 lets an app read back its own suggestions); null when none. */
    fun savedPassphrase(ctx: Context, ssid: String): String? = try { ctx.getSystemService(WifiManager::class.java).networkSuggestions.firstOrNull { it.ssid == ssid }?.passphrase } catch (_: Throwable) { null }

    /** Password to save for a secured network, or null = refuse. An empty box keeps the saved password instead of wiping it. Pure. */
    fun saveAction(secured: Boolean, typed: String, saved: String?): String? = when {
        !secured -> ""
        typed.isNotEmpty() -> typed
        else -> saved
    }

    private fun build(ssid: String, pass: String?, priority: Int) = WifiNetworkSuggestion.Builder().setSsid(ssid).setPriority(priority)
        .apply { if (!pass.isNullOrEmpty()) setWpa2Passphrase(pass) }.build()

    /** Removes our suggestion(s) for [ssid] only. Never pass an empty list to removeNetworkSuggestions: Android reads it as "remove ALL of this app's suggestions" (car log 2026-12-03 14:00:33 / 14:06:30: a manual join and a save wiped every saved network). */
    private fun removeSsid(wm: WifiManager, ssid: String) {
        val m = wm.networkSuggestions.filter { it.ssid == ssid }
        if (m.isNotEmpty()) wm.removeNetworkSuggestions(m)
    }

    /** Removes OJApp's saved suggestion for [ssid]; Android drops the connection if it came through it. Networks saved by another app cannot be touched. */
    fun forget(ctx: Context, ssid: String): String {
        pending(ctx).edit().remove(ssid).apply() // forgotten in the 30 s gap: do not bring it back
        val wm = ctx.getSystemService(WifiManager::class.java)
        val mine = wm.networkSuggestions.filter { it.ssid == ssid }
        val msg = when {
            mine.isEmpty() -> tr("Wi-Fi: $ssid was saved by another app, cannot forget it here", "Wi-Fi: $ssid บันทึกโดยแอปอื่น ลืมจากที่นี่ไม่ได้")
            wm.removeNetworkSuggestions(mine) == WifiManager.STATUS_NETWORK_SUGGESTIONS_SUCCESS -> tr("Wi-Fi: forgot $ssid", "Wi-Fi: ลืม $ssid แล้ว")
            else -> tr("Wi-Fi: forgetting $ssid failed", "Wi-Fi: ลืม $ssid ไม่สำเร็จ")
        }
        ProbeLog.post(ctx, "wifi", mapOf("msg" to msg)); return msg
    }

    /** What a tap on "เชื่อมต่อ" can do with suggestions only (no system permission to switch directly). Pure. */
    enum class Switch { ALREADY, NOT_SAVED, DROP_CURRENT, PREFER_ONLY }
    fun switchPlan(target: String, current: String?, mine: Set<String>): Switch = when {
        target == current -> Switch.ALREADY
        target !in mine -> Switch.NOT_SAVED
        current != null && current in mine -> Switch.DROP_CURRENT
        else -> Switch.PREFER_ONLY
    }

    /** What to do with a network removed by connectTo when its re-add is due. Pure. */
    enum class Restore { ADD, SKIP_SAVED, SKIP_MANUAL }
    fun restoreAction(ssid: String, mine: Set<String>, manual: Boolean): Restore = when {
        ssid in mine -> Restore.SKIP_SAVED // re-saved by the owner in the gap: never overwrite with the old password
        manual -> Restore.SKIP_MANUAL      // plan 072 network: manualCheck removes it on purpose
        else -> Restore.ADD
    }

    /** Switches to a network OJApp saved: [target] gets the top priority, the current network (when OJApp saved it) is removed so Android
     *  leaves it and joins the best remaining one, then is saved back at a low priority 30 s later (password kept). */
    fun connectTo(ctx: Context, target: String): String {
        val c = ctx.applicationContext
        val wm = c.getSystemService(WifiManager::class.java)
        val ours = wm.networkSuggestions
        val current = last?.second
        val plan = switchPlan(target, current, ours.mapNotNull { it.ssid }.toSet())
        if (plan == Switch.ALREADY) return tr("Wi-Fi: already on $target", "Wi-Fi: ต่อ $target อยู่แล้ว")
        if (plan == Switch.NOT_SAVED) return tr("Wi-Fi: cannot connect, $target is not saved yet", "Wi-Fi: ยังไม่ได้บันทึก $target")
        val t = ours.first { it.ssid == target }
        wm.removeNetworkSuggestions(listOf(t)); val added = wm.addNetworkSuggestions(listOf(build(target, t.passphrase, 10)))
        val msg = if (plan == Switch.DROP_CURRENT) {
            val cur = ours.first { it.ssid == current }
            pending(c).edit().putString(current!!, cur.passphrase ?: "").commit() // on disk BEFORE the remove: a death after it must not lose A
            wm.removeNetworkSuggestions(listOf(cur))
            main.postDelayed({ restorePending(c) }, 30_000)
            tr("Wi-Fi: switching from $current to $target", "Wi-Fi: กำลังสลับจาก $current ไป $target")
        } else if (current == null) tr("Wi-Fi: connecting to $target", "Wi-Fi: กำลังต่อ $target") else tr("Wi-Fi: $target is now preferred (cannot switch by itself: $current was saved by another app)", "Wi-Fi: ตั้ง $target เป็นตัวหลักแล้ว ($current บันทึกโดยแอปอื่น สลับเองไม่ได้)")
        ProbeLog.post(c, "wifi", mapOf("msg" to msg, "add" to added))
        watchJoin(c, target)
        return msg // add != 0 = Android refused the suggestion
    }

    fun forgetAll(ctx: Context): String {
        pending(ctx).edit().clear().apply()
        val wm = ctx.getSystemService(WifiManager::class.java)
        val r = wm.removeNetworkSuggestions(emptyList()) // empty list = remove every suggestion of this app
        return if (r == WifiManager.STATUS_NETWORK_SUGGESTIONS_SUCCESS) "Wi-Fi auto-join list cleared" else "clear failed (code $r)"
    }

    // Networks connectTo removed to make Android leave them (#134): kept here until re-added, so a process death in the
    // 30 s gap no longer loses the password. Own private file, like WifiManual, so Backup never uploads it.
    private fun pending(c: Context) = c.applicationContext.getSharedPreferences("wifi_restore", Context.MODE_PRIVATE)

    /** Re-adds every pending network at priority 0 and logs each result; an entry stays until Android accepts it. */
    fun restorePending(ctx: Context) {
        val c = ctx.applicationContext
        val p = pending(c)
        val entries = p.all.filterValues { it is String }
        if (entries.isEmpty()) return
        val wm = c.getSystemService(WifiManager::class.java)
        val mine = try { wm.networkSuggestions.mapNotNull { it.ssid }.toSet() } catch (_: Throwable) { return }
        for ((ssid, pass) in entries) {
            val a = restoreAction(ssid, mine, WifiManual.password(c, ssid) != null)
            val r = if (a == Restore.ADD) try { wm.addNetworkSuggestions(listOf(build(ssid, pass as String, 0))) } catch (t: Throwable) { -1 } else null
            val done = r == null || r == WifiManager.STATUS_NETWORK_SUGGESTIONS_SUCCESS || r == WifiManager.STATUS_NETWORK_SUGGESTIONS_ERROR_ADD_DUPLICATE
            if (done) p.edit().remove(ssid).apply()
            ProbeLog.post(c, "wifi", mapOf("msg" to "readd $ssid", "action" to a.name, "add" to r)) // SSID only, never the password
        }
    }

    private fun log(msg: String) = ProbeLog.post(app, "wifi", mapOf("msg" to msg))
}
