package app.ojapp

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.util.Base64
import android.view.Gravity
import android.view.WindowManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * Heading-up map (WebView, assets/map.html) placed in the cluster gauge view's map box (display 2, 1290,0 600x530).
 * Turn info is shown by the native cluster card (NavBridge); box open/close (205/207) is owned by GaugeBox.
 */
class MapSpikeService : Service() {
    private var wm: WindowManager? = null
    private var root: android.widget.FrameLayout? = null
    private var web: WebView? = null
    private var anchor: Location? = null
    private var anchorDist: Int? = null
    private var lastBearing = 0f
    private var haveCourse = false // #69: a real GPS course was seen; until then the route line's direction is the heading
    private var smoothPos: Pair<Double, Double>? = null // LowSpeedFilter output (#39)
    private var zoom = 19.0
    private var approaching = false // plan 062
    private var lastRange = -1 // #106
    private var prevFix: Location? = null
    private var autoGen = 0
    private var openedBox = false
    private var sentArrowHash: String? = "unset" // sentinel: first fix always pushes, even null
    private var sentThen: String? = "unset" // #107 next-step kind sent to the page
    private var sentDark: Boolean? = null
    private var sentCarIcon: String? = null
    private var sentCarColor: String? = null
    private var sentJvBg: String? = null // plan 107 junction background sent to the page
    private var fullSize = android.graphics.Point(1920, 720)
    private var full = false
    private var sentFull: Boolean? = null
    private var sentNav: Boolean? = null
    private var sentEvVersion = -1
    private var sentEvFilter: EvFilter? = null
    private var sentRouteVersion = -1
private var sentLanes: String? = "unset" // #107 lane row JSON sent to the page
private var sentTag: String? = null // plan 082 route tag (shown / mismatch / none) sent to the page
private var sentLimit: Int? = -1 // plan 078 speed limit sent to the page; -1 = nothing sent yet (null = no sign)
    private val sentGlance = arrayOf<String?>("unset", "unset") // route glance texts sent to the page: limit-next, glance
    private var sentSearchVersion = -1
    private val evListener: () -> Unit = { main.post { pushEv() } }
    // plan 107: the junction picture state sent to the page; Maps ending / rerouting clears it at once, without waiting for a GPS fix
    private val junction = RouteLine.JunctionSender()
    private var navOn = false
    private val navListener: () -> Unit = {
        val snap = NavState.current // capture removal even if the same key is reposted before the UI thread runs
        main.post {
            if (!snap.active || snap === NavState.current) RouteLine.updateParking(parking, snap)
            val current = NavState.current
            if (!current.active || current.rerouting) web?.let { pushJunction(it, null, -1f) }
            if (current.active != navOn) {
                navOn = current.active
                web?.let(::pushNav)
                if (navOn) retryGoogle()
                GoogleCluster.onFull() // the box is taller without a route
            }
        }
    }
    // parking near the confirmed destination in the last 2,000 m: one Worker lookup per approach, the page gets coordinates only
    private var parkJs = "[],null"
    private var sentParkJs: String? = null
    private val parking = Parking.Session(::fetchParking) { lots, badgeAt -> parkJs = Parking.js(lots, badgeAt); web?.let(::pushParking) }
    private var logProc: LogWatch? = null
    private var speedWatch: CarInfoBus.Watch? = null
    @Volatile private var canSpeedKmh: Int? = null
    @Volatile private var canSpeedAt = 0L
    private var lastSpeedSrc: String? = null
    private var pageLogged = 0
    private var netLogged = 0
    private val main = android.os.Handler(Looper.getMainLooper())
    private var wantFull = false
    private val applyFull = Runnable { if (!meterSeen) setFull(wantFull, "log") }
    // #37: the car's own broadcast; once one arrives it is authoritative and logcat-derived changes are ignored (kept for the whole service run)
    private val startupMap = StartupClusterMap()
    private var meterSeen = false
    private var meterRx: BroadcastReceiver? = null
    @Volatile private var tiles: TileCache? = null // #36 disk cache for OSM tiles
    @Volatile private var offlineTiles = false // plan 009: this page load uses the downloaded vector file
    private val tileStats = object : Runnable {
        override fun run() { tiles?.let { log(it.takeStats()) }; main.postDelayed(this, TILE_STATS_MS) }
    }

    override fun onBind(i: Intent?): IBinder? = null

    private var reattaches = 0

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        autoGen = intent?.getIntExtra(EXTRA_GEN, 0) ?: 0
        running = true; reattaches = 0; current = this
        try {
            log("start auto=true gen=$autoGen rerun=${web != null}")
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("mapspike", "Map test", NotificationManager.IMPORTANCE_LOW))
            startForeground(2, Notification.Builder(this, "mapspike").setContentTitle("C5 App gauge map")
                .setSmallIcon(android.R.drawable.ic_dialog_map).build())
            detach()
            startupMap.start(Prefs.gaugeMapFullOnStart(this))
            attach()
        } catch (t: Throwable) {
            status = "gauge map failed: $t"; log(status!!)
            detach()
            running = false
            if (openedBox) { openedBox = false; GaugeBox.close(this) }
            if (autoGen != 0) NavBridge.onMapStopped(autoGen)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    @SuppressLint("MissingPermission", "SetJavaScriptEnabled")
    private fun attach() {
        pageLogged = 0; netLogged = 0
        tiles = TileCache(java.io.File(filesDir, "tiles")) { TileCache.fetchOsm(it, BuildConfig.VERSION_NAME) }
        main.removeCallbacks(tileStats); main.postDelayed(tileStats, TILE_STATS_MS)
        val display = getSystemService(DisplayManager::class.java).getDisplay(2) ?: error("no cluster display 2")
        val ctx: Context = createDisplayContext(display).createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
        if (BuildConfig.DEBUG) WebView.setWebContentsDebuggingEnabled(true) // plan 107: emulator checks drive the real page over devtools (debug builds only)
        val w = WebView(ctx).apply {
            setBackgroundColor(PAGE_BG)
            settings.javaScriptEnabled = true
            // OSM tile servers block anonymous WebViews: identify the app and serve the page from an https origin so tiles get a Referer
            settings.userAgentString = "OJApp/${BuildConfig.VERSION_NAME} (personal car cluster test)"
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? {
                    TileCache.parse(r.url.toString())?.let { t ->
                        return tiles?.get(t)?.let { WebResourceResponse("image/png", null, 200, "OK", mapOf("Access-Control-Allow-Origin" to "*"), java.io.ByteArrayInputStream(it)) }
                    }
                    if (r.url.host != ASSET_HOST) return null
                    val path = r.url.path?.trimStart('/') ?: return null
                    if (path == "tiles/thailand.pmtiles") return tilesFile(r.url.getQueryParameter("r"), r.requestHeaders)
                    if (path == "jvmap") return jvMap(r.url)
                    val mime = when { path.endsWith(".html") -> "text/html"; path.endsWith(".css") -> "text/css"; else -> "application/javascript" }
                    return try { WebResourceResponse(mime, "utf-8", assets.open(path)) } catch (_: java.io.IOException) { null }
                }
                override fun onPageFinished(v: WebView, url: String) { if (v === web) pushSigns(v) }
                // without this override a dead renderer kills the whole app (map and turn card vanish)
                override fun onRenderProcessGone(v: WebView, d: android.webkit.RenderProcessGoneDetail): Boolean {
                    log("renderer gone crashed=${d.didCrash()}")
                    android.os.Handler(Looper.getMainLooper()).post {
                        if (v === web && ++reattaches > 3) { log("renderer gone too often, stopping"); stopSelf() }
                        else if (v === web) { detach(); try { attach() } catch (t: Throwable) { log("reattach failed: $t"); stopSelf() } }
                    }
                    return true
                }
                override fun onReceivedHttpError(v: WebView, r: WebResourceRequest, e: WebResourceResponse) {
                    if (netLogged++ < 50) log("http ${e.statusCode} ${r.url.host}${r.url.path}") // 403/429 = OSM is throttling or blocking us
                }
                override fun onReceivedError(v: WebView, r: WebResourceRequest, e: android.webkit.WebResourceError) {
                    if (netLogged++ < 50) log("neterr ${e.errorCode} ${e.description} ${r.url.host}${r.url.path}")
                }
            }
            // the car's WebView version is unknown: log it and any page errors so a blank map is diagnosable from uploaded logs
            webChromeClient = object : android.webkit.WebChromeClient() {
                override fun onConsoleMessage(m: android.webkit.ConsoleMessage): Boolean {
                    val t = m.message()
                    if (t.startsWith("ojlog ")) { if (pageLogged++ < 3000) log(t.substring(6)); return true }
                    if (m.messageLevel() == android.webkit.ConsoleMessage.MessageLevel.ERROR && consoleLogged++ < 50)
                        log("js ${m.message()} @${m.sourceId()}:${m.lineNumber()}")
                    return true
                }
            }
            offlineTiles = Prefs.offlineMap(this@MapSpikeService) && OfflineMap.current(this@MapSpikeService) != null
            loadUrl("https://$ASSET_HOST/map.html?lang=${Lang.code()}" + if (offlineTiles) "&tiles=offline" else "")
        }
        display.getRealSize(fullSize)
        val lp = WindowManager.LayoutParams(fullSize.x, fullSize.y, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START; x = 0; y = 0 // map.html places the map in the gauge box or full screen
        }
        web = w
        val frame = android.widget.FrameLayout(ctx).apply { addView(GoogleCluster.createView(ctx)); addView(w) } // Google's map under our page
        root = frame
        val winMgr = ctx.getSystemService(WindowManager::class.java)
        winMgr.addView(frame, lp)
        wm = winMgr
        val lm = getSystemService(LocationManager::class.java)
        lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 300L, 0f, gps, Looper.getMainLooper())
        EvStations.listeners.add(evListener)
        NavState.listeners.add(navListener)
        pushEv()
        if (Prefs.evStations(this)) {
            try {
                lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)?.let {
                    if (System.currentTimeMillis() - it.time < 60_000L) onFix(it)
                }
            } catch (_: SecurityException) {}
        }
        if (GaugeBox.open(this)) openedBox = true
        watchMeter()
        watchFullScreen()
        startSpeedWatch()
        retryGoogle()
        status = "gauge map on"
        log("$status webview=${WebView.getCurrentWebViewPackage()?.versionName} free=${android.os.StatFs(filesDir.path).availableBytes shr 20}MB tiles=${if (offlineTiles) "offline" else "osm"}")
    }

    /** Plan 107 Google mode: the junction background from the Worker; any failure = 404 and the page uses the tiles picture. IO thread. */
    private fun jvMap(u: android.net.Uri): WebResourceResponse {
        val q = JunctionMap.workerQuery(u.getQueryParameter("lat"), u.getQueryParameter("lon"), u.getQueryParameter("z"), u.getQueryParameter("night"))
        val (bytes, info) = when {
            Prefs.junctionBg(this) != "google" -> null to "mode_tiles"
            q == null -> null to "bad_query"
            else -> JunctionMap.fetch(q)
        }
        if (bytes != null) return WebResourceResponse(info, null, 200, "OK", emptyMap(), java.io.ByteArrayInputStream(bytes))
        log("junction static fail err=$info")
        return WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), java.io.ByteArrayInputStream(ByteArray(0)))
    }

    /** Plan 009: the downloaded PMTiles file to the page, answering its HTTP Range requests (the pmtiles reader asks for 16 KB header, directories, tiles). Runs on the WebView's IO thread. */
    private fun tilesFile(query: String?, headers: Map<String, String>): WebResourceResponse {
        // map.html sends the range as ?r= (WebView 95 failed every Range-header fetch with net::ERR_FAILED, car 2026-11-26) and gets a plain 200
        val range = query ?: headers["Range"] ?: headers["range"]
        val f = OfflineMap.current(this)
        val r = f?.let { OfflineMap.parseRange(range, it.length()) }
        val res = when {
            f == null -> WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), java.io.ByteArrayInputStream(ByteArray(0)))
            r == null -> WebResourceResponse("text/plain", "utf-8", 416, "Range Not Satisfiable", mapOf("Content-Range" to "bytes */${f.length()}"), java.io.ByteArrayInputStream(ByteArray(0)))
            else -> {
                // shortcut: the slice is read into memory; the reader's requests are 16 KB..a few MB. Upgrade to a bounded stream if a request ever asks for tens of MB.
                val buf = ByteArray((r.last - r.first + 1).toInt())
                java.io.RandomAccessFile(f, "r").use { it.seek(r.first); it.readFully(buf) }
                val hdr = mapOf("Content-Range" to "bytes ${r.first}-${r.last}/${f.length()}", "Accept-Ranges" to "bytes", "Content-Length" to "${buf.size}")
                if (query != null) WebResourceResponse("application/octet-stream", null, 200, "OK", hdr, java.io.ByteArrayInputStream(buf))
                else WebResourceResponse("application/octet-stream", null, 206, "Partial Content", hdr, java.io.ByteArrayInputStream(buf))
            }
        }
        if (tilesLogged < 5 || res.statusCode >= 400) { tilesLogged++; log("tiles via=${if (query != null) "query" else "header"} range=$range status=${res.statusCode}") }
        return res
    }
    private var tilesLogged = 0

    /**
     * Holding the cluster's O key makes SVVDSMap log "sendAMapOpenScreenBroadcast: modeInfo: 1" (full screen, the whole display 2
     * is shown) or "2" (back to the map box). Its broadcast is package-targeted, so the log is the only signal (needs READ_LOGS
     * from adb). Without the grant logcat only shows our own lines and the map simply stays in the box.
     */
    private fun watchFullScreen() {
        if (checkSelfPermission(android.Manifest.permission.READ_LOGS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            log("fullscreen follow off: READ_LOGS not granted (tools/install.sh)"); return
        }
        // the first run replays this boot's buffer, so the last line seen is the current mode; a restart uses -T 1 (no replay), so the mode may be stale if full screen toggles during the restart gap, until the next toggle
        logProc = LogWatch(listOf("-v", "brief", "-s", "ActivityUtil:I"), listOf("-v", "brief", "-T", "1", "-s", "ActivityUtil:I"), { log("fullscreen watch: $it") }) { l ->
            // the first run replays this boot's logcat: without the 250 ms settle every old toggle re-laid-out the map (8-12 flips at start)
            MODE.find(l)?.let { m -> main.post { if (meterSeen) return@post; wantFull = m.groupValues[1] == "1"; main.removeCallbacks(applyFull); main.postDelayed(applyFull, 250) } }
        }.also { it.start() }
    }

    /** #37: vds.navi sends this implicit, permissionless broadcast ~2 s after our CODE=207, on every "hold O" and on screen sleep/wake. */
    private fun watchMeter() {
        if (meterRx != null) return
        meterRx = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                when (i.action) {
                    Intent.ACTION_SCREEN_ON -> {
                        startupMap.start(Prefs.gaugeMapFullOnStart(c))
                        retryGoogle()
                        return
                    }
                    Intent.ACTION_SCREEN_OFF -> {
                        startupMap.stop()
                        return
                    }
                    // the car closes the map box when its map app goes, and sends no status=0 (car, 2026-12-30)
                    Intent.ACTION_PACKAGE_REMOVED -> {
                        if (openedBox && i.data?.schemeSpecificPart in DeviceOwner.NATIVE_MAPS) main.postDelayed({
                            if (openedBox && web != null) { log("stock map gone: box again"); GaugeBox.close(c); startupMap.start(Prefs.gaugeMapFullOnStart(c)); GaugeBox.open(c) }
                        }, 3000)
                        return
                    }
                }
                val status = i.getIntExtra("map_status", -1)
                val area = if (i.hasExtra("map_area")) i.getIntExtra("map_area", 0) else null
                log("meter status=$status area=${area ?: "-"} pos=${i.getIntArrayExtra("mini_map_position_size")?.joinToString(",") ?: "-"}")
                meterSeen = true
                main.removeCallbacks(applyFull)
                val mode = meterMode(status, area)
                val request = startupMap.onMeter(mode, openedBox && GaugeBox.sent207 && !CardTest.foreignActive())
                mode?.let { setFull(it, "broadcast") }
                if (request != null) {
                    val isCurrent = {
                        startupMap.isCurrent(request) && GaugeBox.sent207 &&
                            Prefs.gaugeMapFullOnStart(c) && !CardTest.foreignActive()
                    }
                    // the cluster sends its box-open broadcast in a ~0.5 s burst; a request sent inside it was undone (car 2026-12-09 20:20)
                    main.postDelayed({
                        CarInfoBus.openFullClusterMap(c, isCurrent) { result ->
                            log("fullscreen startup: $result")
                            // the cluster goes full without a `meter area=1` broadcast (car 2026-12-09 20:26), so follow our own request
                            if (result.startsWith("sent ") && isCurrent()) setFull(true, "startup")
                        }
                    }, 1500)
                }
            }
        }.also { receiver ->
            registerReceiver(receiver, IntentFilter(ACTION_METER).apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            })
            registerReceiver(receiver, IntentFilter(Intent.ACTION_PACKAGE_REMOVED).apply { addDataScheme("package") })
        }
    }

    private fun startSpeedWatch() {
        CarInfoBus.get(this, READONLY_MODULE, SPEED_CMD) { v, _ ->
            if (v != null) decodeCanSpeedKmh(v)?.let { canSpeedKmh = it; canSpeedAt = android.os.SystemClock.elapsedRealtime() }
        }
        speedWatch = CarInfoBus.Watch(this, READONLY_MODULE, intArrayOf(SPEED_CMD), { cmd, v ->
            if (cmd == SPEED_CMD) decodeCanSpeedKmh(v)?.let { canSpeedKmh = it; canSpeedAt = android.os.SystemClock.elapsedRealtime() }
        }, { log("speed: $it") }).also { it.start() }
    }

    private fun setFull(f: Boolean, src: String) {
        if (f == full) return
        full = f
        log("fullscreen=$f src=$src")
        web?.let(::pushFull)
        GoogleCluster.onFull()
    }

    // the page may still be loading (setFull undefined): onFix retries until JS confirms
    private fun pushFull(w: WebView) {
        if (full == sentFull) return
        val f = full; sentFull = f
        w.evaluateJavascript("window.setFull?(setFull($f),1):0") { r -> if (r != "1" && web === w) sentFull = null }
    }

    /** Maps guides: in the box Google's window is shorter then and the page fills the strip under it. Retried like [pushFull]. */
    private fun pushNav(w: WebView) {
        if (navOn == sentNav) return
        val n = navOn; sentNav = n
        w.evaluateJavascript("window.setNav?(setNav($n),1):0") { r -> if (r != "1" && web === w) sentNav = null }
    }

    /** Google's map is on the driver display: the page above it is see-through and keeps only the turn sign. The page confirms first, so there is never a hole in our own map. */
    private fun pushSigns(w: WebView) {
        val on = googleShown
        if (!on) w.setBackgroundColor(PAGE_BG)
        w.evaluateJavascript("window.setSigns?(setSigns($on),1):0") { r ->
            if (r == "1" && web === w && on && googleShown) w.setBackgroundColor(Color.TRANSPARENT)
        }
    }

    /** Map start, guidance start, screen on: [GoogleCluster] may have given up before (Maps still starting, an update). */
    private fun retryGoogle() { if (GoogleCluster.wanted(this)) GoogleCluster.start(this) }

    private fun pushEv() {
        val w = web ?: return
        val on = Prefs.evStations(this)
        val filter = Prefs.evFilter(this)
        val snap = EvStations.snapshot
        val targetVer = if (on) snap.version else -2
        if (targetVer == sentEvVersion && (!on || filter == sentEvFilter)) return
        if (on && snap.stations.isNotEmpty() && (lastLat == null || lastLon == null)) return
        sentEvVersion = targetVer
        sentEvFilter = if (on) filter else null
        val filtered = if (on) EvStations.filterStations(snap.stations, filter) else emptyList()
        // pin only the nearest LIST_LIMIT: draw() rotates every pin per frame, 100 pins would undo #39
        val shown = EvStations.nearest(filtered, lastLat, lastLon, EvStations.LIST_LIMIT)
        val json = EvStations.toMapJson(shown)
        val shownCount = shown.size
        val filteredCount = filtered.size
        w.evaluateJavascript("window.setEv?(setEv($json),1):0") { r ->
            if (r != "1" && web === w) {
                sentEvVersion = -1
                sentEvFilter = null
            } else if (r == "1") {
                log("ev pins=$shownCount of=$filteredCount filter=${filter.name}")
            }
        }
    }

    /**
     * Worker `GET /parking` (TomTom) off the main thread; the answer comes back on it. When that gives no selectable lot (no Worker, offline,
     * error, quota, or everything rejected) the owner's offline OSM extract answers instead, read here once; the session drops an answer of
     * a trip that ended meanwhile. Null = nothing usable. Public build: neither source (the reviewed badge still shows).
     */
    private fun fetchParking(t: Parking.Target, done: (List<Parking.Lot>?) -> Unit) {
        if (Edition.PUBLIC) return done(null)
        val base = EvStations.evEndpoint(BuildConfig.UPLOAD_URL, "/parking")
        val token = BuildConfig.UPLOAD_TOKEN
        Thread {
            var code = -1
            val primary = if (base == null || token.isBlank()) null else try {
                val c = java.net.URL("$base?lat=${"%.5f".format(java.util.Locale.US, t.lat)}&lon=${"%.5f".format(java.util.Locale.US, t.lon)}")
                    .openConnection() as java.net.HttpURLConnection
                try {
                    c.connectTimeout = 10_000; c.readTimeout = 10_000
                    c.setRequestProperty("Authorization", "Bearer $token")
                    code = c.responseCode
                    if (code == 200) Parking.parseLots(c.inputStream.bufferedReader().use { it.readText() }) else null
                } finally { c.disconnect() }
            } catch (_: Throwable) { null }
            val got = Parking.withFallback(t, primary) { try { assets.open(OsmParking.ASSET).use { OsmParking.near(it, t) } } catch (_: Throwable) { null } }
            main.post { log("parking http=$code lots=${got?.size} osm=${got?.any { it.osmPublic } == true}"); done(got) } // counts only: no place, key or body
        }.start()
    }

    // same confirm-or-retry as pushEv; detach() clears sentParkJs so a reloaded page gets the current state again
    private fun pushParking(w: WebView) {
        val js = parkJs
        if (js == sentParkJs) return
        sentParkJs = js
        w.evaluateJavascript("window.setParking?(setParking($js),1):0") { r -> if (r != "1" && web === w) sentParkJs = null }
    }

    /** #25: the trimmed route line (or "[]" = none) whenever RouteLine changed it; same confirm-or-retry as pushEv. */
    private fun pushRoute(w: WebView) {
        // 039: destination search card ("กำลังค้นหา…" / found / not found); same confirm-or-retry
        val sv = RouteLine.statusVersion
        if (sv != sentSearchVersion) {
            sentSearchVersion = sv
            w.evaluateJavascript("window.setSearch?(setSearch(${RouteLine.searchJs}),1):0") { r -> if (r != "1" && web === w) sentSearchVersion = -1 }
        }
        val v = RouteLine.version
        if (v == sentRouteVersion) return
        sentRouteVersion = v
        w.evaluateJavascript("window.setRoute?(setRoute(${RouteLine.js}, ${RouteLine.jamsJs}),1):0") { r -> if (r != "1" && web === w) sentRouteVersion = -1 }
    }

    /** Route glance text into element [id] (null hides it), [ms] > 0 = the page hides it after that long by itself; same confirm-or-retry as pushEv. */
    private fun pushGlance(w: WebView, i: Int, id: String, t: String?, ms: Int = 0) {
        if (t == sentGlance[i]) return
        sentGlance[i] = t
        w.evaluateJavascript("window.setGlance?(setGlance('$id',${t?.let(ExtrasJson::quote) ?: "null"},$ms),1):0") { r -> if (r != "1" && web === w) sentGlance[i] = "unset" }
    }

    /** Plan 107: the verified junction payload while Maps' distance is 0 < est <= 500 m, else null (ordinary map); same confirm-or-retry as pushEv. */
    private fun pushJunction(w: WebView, snap: NavState.Snap?, est: Float) {
        val js = RouteLine.junctionJs?.takeIf { !googleShown && Prefs.junctionBg(this) != "off" && snap != null && snap.active && !snap.rerouting && RouteLine.junctionVisible(est, junction.shows(RouteLine.junctionKey)) }
        if (!junction.due(js)) return
        junction.sent(js, RouteLine.junctionKey)
        w.evaluateJavascript("window.setJunction?(setJunction(${js ?: "null"}),1):0") { r -> if (r != "1" && web === w) junction.reset() }
        log("junction ${if (js == null) "-" else RouteLine.junctionKey} est=${est.toInt()}")
    }

    private var consoleLogged = 0
    private fun log(msg: String) = ProbeLog.post(this, "map", mapOf("msg" to msg))

    private val gps = object : LocationListener {
        override fun onLocationChanged(l: Location) = onFix(l)
        @Deprecated("API<29") override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
        override fun onProviderEnabled(p: String) {}
        override fun onProviderDisabled(p: String) {}
    }

    private var lastFixAt = 0L
    private var lastFixLogAt = 0L
    private var maxFixGap = 0L
    private var maxFixAge = 0L
    private var lastLat: Double? = null
    private var lastLon: Double? = null

    private var lastLoc: Location? = null // #106: re-run on a range change; parked, the head unit may send no new fix for minutes

    private fun onFix(l: Location) {
        val w = web ?: return
        lastLoc = l
        val tNow = android.os.SystemClock.elapsedRealtime()
        if (lastFixAt != 0L) maxFixGap = maxOf(maxFixGap, tNow - lastFixAt)
        maxFixAge = maxOf(maxFixAge, (android.os.SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000)
        if (lastFixAt != 0L && tNow - lastFixLogAt >= 10_000) { lastFixLogAt = tNow; log("fix gap max ms=$maxFixGap spd=${"%.1f".format(java.util.Locale.US, l.speed)} brg=${lastBearing.toInt()} gps=${if (l.hasBearing()) l.bearing.toInt() else -1} age=$maxFixAge"); maxFixGap = 0; maxFixAge = 0 }
        lastFixAt = tNow; lastLat = l.latitude; lastLon = l.longitude
        val d = NavState.current.takeIf { it.active }?.title?.let(TurnText::distanceMeters)
        // dead-reckon between Maps updates: Maps distance is coarse text, GPS moves every 300 ms
        if (d != anchorDist) { anchorDist = d; anchor = l }
        val est = d?.let { (it - (anchor?.distanceTo(l) ?: 0f)).coerceAtLeast(0f) } ?: -1f
        // close zoom shows sois in town; zoom out on fast roads so the turn shows earlier. Hysteresis (30/50 km/h) stops flapping
        val sz = chooseZoom(zoom, canSpeedKmh, canSpeedAt, android.os.SystemClock.elapsedRealtime(), l.speed)
        zoom = sz.zoom
        val range = Prefs.mapRange(this)
        if (range != lastRange) { lastRange = range; log("range $range") }
        val (shownZoom, ap) = shownZoom(zoom, range, est, approaching)
        if (ap != approaching) { approaching = ap; log("approach ${if (ap) "on" else "off"} est=${est.toInt()}") }
        if (sz.src != lastSpeedSrc) { lastSpeedSrc = sz.src; log("speed src=${sz.src}") }
        val p = prevFix
        gpsCourse(l.speed, canSpeedKmh.takeIf { it == 0 || isCanSpeedFresh(it, canSpeedAt, tNow) }, if (l.hasBearing()) l.bearing else null, p?.distanceTo(l), p?.bearingTo(l))  // a CAN 0 holds until the next CAN event (feed sends nothing while parked); ponytail: if the watch dies silently at 0 the heading freezes until it restarts
            ?.let { lastBearing = it; haveCourse = true }
        // keep the old point until the car has moved: at 300 ms fixes consecutive points are often <3 m apart
        if (prevFix.let { it == null || it.distanceTo(l) > 3f }) prevFix = l
        val snap = NavState.current.takeIf { it.active }
        val hash = snap?.iconHash
        if (hash != sentArrowHash) {
            sentArrowHash = hash
            val js = snap?.arrow?.let(::arrowDataUrl)?.let { "'$it'" } ?: "null"
            // page may still be loading (setArrow undefined): retry on the next fix unless JS confirms
            w.evaluateJavascript("window.setArrow?(setArrow($js),1):0") { r -> if (r != "1" && web === w) sentArrowHash = "unset" }
        }
        // Google's chip first; TomTom steps only when our Maps build sends no steps of its own (#107; car 2026-12-13: Maps Automotive said
        // "no next step" and the TomTom guess blinked a wrong chip for 3 min)
        val then = snap?.let { NavState.thenKind(it) ?: RouteLine.thenKind.takeIf { !NavState.googleAlive() } }
        if (then != sentThen) {
            sentThen = then
            w.evaluateJavascript("window.setThen?(setThen(${then?.let(ExtrasJson::quote) ?: "null"}),1):0") { r -> if (r != "1" && web === w) sentThen = "unset" }
            log("then ${then ?: "-"}")
        }
        // Google's lanes (our Maps' navinfo) only on the last LANES_NEAR_M before the turn, like the TomTom fallback
        val lanes = snap?.let { NavState.lanesJs(it) }?.takeIf { est in 0f..LANES_NEAR_M } ?: RouteLine.lanesJs
        if (lanes != sentLanes) {
            sentLanes = lanes
            w.evaluateJavascript("window.setLanes?(setLanes(${lanes ?: "null"}),1):0") { r -> if (r != "1" && web === w) sentLanes = "unset" }
            log("lanes ${lanes ?: "-"}")
        }
        val tag = RouteLine.tag.let { t -> if (t == "shown") "shown:${RouteLine.src ?: "tomtom"}" else t } // plan 116 B5: who drew the line
        if (tag != sentTag) {
            sentTag = tag
            w.evaluateJavascript("window.setRouteTag?(setRouteTag(${ExtrasJson.quote(tag)}),1):0") { r -> if (r != "1" && web === w) sentTag = null }
            log("tag $tag")
        }
        val limit = RouteLine.limitKmh
        if (limit != sentLimit) {
            sentLimit = limit
            w.evaluateJavascript("window.setLimit?(setLimit(${limit ?: "null"}),1):0") { r -> if (r != "1" && web === w) sentLimit = -1 }
            log("limit ${limit ?: "-"}")
        }
        val dark = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) != android.content.res.Configuration.UI_MODE_NIGHT_NO
        if (dark != sentDark) {
            sentDark = dark
            w.evaluateJavascript("window.setDark?(setDark($dark),1):0") { r -> if (r != "1" && web === w) sentDark = null }
            log("theme dark=$dark")
        }
        val carIcon = Prefs.carIcon(this)
        if (carIcon != sentCarIcon) {
            sentCarIcon = carIcon
            w.evaluateJavascript("window.setCarIcon?(setCarIcon(${ExtrasJson.quote(carIcon)}),1):0") { r -> if (r != "1" && web === w) sentCarIcon = null }
        }
        val jvBg = Prefs.junctionBg(this)
        if (jvBg != sentJvBg) {
            sentJvBg = jvBg
            w.evaluateJavascript("window.setJvBg?(setJvBg('$jvBg'),1):0") { r -> if (r != "1" && web === w) sentJvBg = null }
        }
        val carColor = Prefs.carColor(this)
        if (carColor != sentCarColor) {
            sentCarColor = carColor
            w.evaluateJavascript("window.setCarColor?(setCarColor(${ExtrasJson.quote(CarIcon.COLORS.getValue(carColor))}),1):0") { r -> if (r != "1" && web === w) sentCarColor = null }
        }
        pushFull(w)
        pushNav(w)
        if (EvStations.wanted(this)) EvStations.onLocation(this, l.latitude, l.longitude)
        pushEv()
        val smoothSpd = smoothSpeedMs(canSpeedKmh, canSpeedAt, android.os.SystemClock.elapsedRealtime(), l.hasSpeed(), l.speed)
        RouteLine.onFix(this, l.latitude, l.longitude, (if (smoothSpd.isNaN()) 0f else smoothSpd) * 3.6, lastBearing.toDouble(), NavState.current)
        RouteLine.updateParking(parking, NavState.current)
        pushParking(w)
        pushRoute(w)
        pushGlance(w, 0, "limit-next", RouteLine.limitNext)
        pushGlance(w, 1, "glance", RouteLine.glance, RouteLine.glanceMs)
        pushJunction(w, snap, est)
        val sp = LowSpeedFilter.smooth(smoothPos, l.latitude, l.longitude, smoothSpd); smoothPos = sp
        val dp = RouteLine.drawPos(sp.first, sp.second) // car drawn on the route line when within 25 m (plan 027)
        // #69: parked at the start of a trip there is no GPS course yet (map stayed north-up, car pointed off the road): face along the route
        if (!haveCourse && dp.size > 2 && dp[2].toFloat() != lastBearing) { lastBearing = dp[2].toFloat(); log("brg src=route ${dp[2].toInt()}") }
        w.evaluateJavascript("window.upd&&upd(${dp[0]},${dp[1]},$lastBearing,$shownZoom,$est,${if (smoothSpd.isNaN()) "-1" else "%.2f".format(java.util.Locale.US, smoothSpd)})", null)
    }

    private fun arrowDataUrl(icon: android.graphics.drawable.Icon): String? = try {
        val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        val d = icon.loadDrawable(this)!!
        d.setBounds(0, 0, 64, 64); d.draw(Canvas(bmp))
        val out = java.io.ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        "data:image/png;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    } catch (t: Throwable) { log("arrow failed: $t"); null }

    private fun detach() {
        startupMap.stop()
        main.removeCallbacks(tileStats)
        tiles?.let { log("${it.takeStats()} (stop)") }; tiles = null
        EvStations.listeners.remove(evListener)
        NavState.listeners.remove(navListener)
        junction.reset()
        sentEvVersion = -1
        sentEvFilter = null
        sentRouteVersion = -1
        sentLanes = "unset"
        sentTag = null
        sentLimit = -1
        sentGlance.fill("unset")
        sentSearchVersion = -1
        sentParkJs = null
        try { getSystemService(LocationManager::class.java).removeUpdates(gps) } catch (_: Throwable) {}
        val w = web; val m = wm; val r = root
        logProc?.stop(); logProc = null; speedWatch?.stop(); speedWatch = null; canSpeedKmh = null; canSpeedAt = 0L; smoothPos = null; lastSpeedSrc = null; main.removeCallbacks(applyFull); if (!meterSeen) full = false; sentFull = null
        meterRx?.let { try { unregisterReceiver(it) } catch (_: Throwable) {} }; meterRx = null
        web = null; wm = null; root = null; anchor = null; anchorDist = null; sentArrowHash = "unset"; sentThen = "unset"; sentDark = null; sentCarIcon = null; sentCarColor = null; sentJvBg = null
        if (w != null) {
            try { m?.removeView(r); r?.removeView(w) } catch (_: Throwable) {}
            try { w.destroy() } catch (_: Throwable) {}
        }
    }

    override fun onDestroy() {
        if (current === this) current = null
        log("gauge map off")
        GoogleCluster.stop(this)
        RouteLine.onMapStop() // fixes stop here: save a pending arrival, drop the destination
        parking.update(null, null, null) // a late parking answer is dropped
        if (openedBox) {
            openedBox = false
            GaugeBox.close(this)
        }
        detach()
        running = false
        if (autoGen != 0) NavBridge.onMapStopped(autoGen)
        if (status?.contains("failed") != true) status = null
        super.onDestroy()
    }

    data class SpeedZoom(val zoom: Double, val src: String)

    companion object {
        const val ASSET_HOST = "appassets.androidplatform.net" // reserved host WebViewAssetLoader uses; never a real server
        private val MODE = Regex("sendAMapOpenScreenBroadcast: modeInfo: (\\d)")
        const val LANES_NEAR_M = 300f // #107 Google lane row shown this close to the turn (TomTom lanes use the same 300 m)
        const val ACTION_METER = "desay.broadcast.map.meter.interaction"

        /** `map_status` 1 open / 0 close, `map_area` 1 full 1920x720 / 2 small box (only with status 1). true = full, false = box, null = no change. */
        fun meterMode(status: Int, area: Int?): Boolean? = if (status == 1) when (area) { 1 -> true; 2 -> false; else -> null } else null

        const val READONLY_MODULE = 327684
        const val SPEED_CMD = 119 // SPEED_GAUGE_DISPLAY (JaecooApp TripRecorderService)
        const val SPEED_STALE_MS = 3_000L
        const val TILE_STATS_MS = 10 * 60_000L

        /** CarInfo 327684/119: 2-byte BE uint16 km/h (0xFFFF or >400 = invalid, per JaecooApp TripRecorderService). Pure. */
        fun decodeCanSpeedKmh(v: IntArray): Int? {
            if (v.size < 2) return null
            val raw = ((v[0] and 0xFF) shl 8) or (v[1] and 0xFF)
            return if (raw == 0xFFFF || raw > 400) null else raw
        }

        fun isCanSpeedFresh(canKmh: Int?, canAtMs: Long, nowMs: Long, staleMs: Long = SPEED_STALE_MS): Boolean =
            canKmh != null && nowMs >= canAtMs && (nowMs - canAtMs) < staleMs

        /**
         * #69 heading for the heading-up map: the GPS course while really moving, null = keep the last one. Pure.
         * GPS course is noise at <= 1.5 m/s, and GPS speed can spike while the car stands, so a fresh CAN speed of 0 wins.
         * Some sources (the emulator) report speed but no heading (or exactly 0): then the course from the last kept fix when it is > 3 m away.
         */
        fun gpsCourse(gpsMps: Float, freshCanKmh: Int?, gpsBearing: Float?, movedM: Float?, movedBearing: Float?): Float? = when {
            gpsMps <= 1.5f || freshCanKmh == 0 -> null
            gpsBearing != null && gpsBearing != 0f -> gpsBearing
            movedM != null && movedM > 3f -> movedBearing
            else -> null
        }

        /** Speed in m/s for [LowSpeedFilter.smooth]: fresh CAN speed, else GPS speed if [hasGpsSpeed], else NaN. Pure. */
        fun smoothSpeedMs(
            canKmh: Int?,
            canAtMs: Long,
            nowMs: Long,
            hasGpsSpeed: Boolean,
            gpsMps: Float,
            staleMs: Long = SPEED_STALE_MS,
        ): Float = when {
            isCanSpeedFresh(canKmh, canAtMs, nowMs, staleMs) -> canKmh!! / 3.6f
            hasGpsSpeed -> gpsMps
            else -> Float.NaN
        }

        /** Plan 062: the round cluster window shows ~250 px ahead of the car = ~73 m at z19, so a turn at 100 m was off the map.
         *  While a turn is near use at most z18 (~146 m ahead). Enter at est <= 300 m, leave when est > 350 m or no turn (est < 0):
         *  after the turn Maps' distance jumps to the next maneuver, which ends it. */
        fun approachZoom(speedZoom: Double, est: Float, approaching: Boolean): Pair<Double, Boolean> {
            val on = est >= 0f && est <= (if (approaching) 350f else 300f)
            return (if (on) minOf(speedZoom, 18.0) else speedZoom) to on
        }

        /** #106: zoom sent to the page. The range widens the SPEED zoom first, then the turn approach caps it at z18 as before
         *  (so at ปกติ/กว้าง the approach adds nothing: those are already <= z18). [speedZoom] stays the hysteresis state. */
        fun shownZoom(speedZoom: Double, range: Int, est: Float, approaching: Boolean): Pair<Double, Boolean> =
            approachZoom(speedZoom - range.coerceIn(0, 2), est, approaching)
        /** Pure zoom choice: CAN speed when newer than [staleMs], else GPS [gpsMps] (m/s). Hysteresis: >50 km/h -> 18.0, <30 km/h -> 19.0 (owner 2026-11-25: z18 too small to read). */
        fun chooseZoom(currentZoom: Double, canKmh: Int?, canAtMs: Long, nowMs: Long, gpsMps: Float, staleMs: Long = SPEED_STALE_MS): SpeedZoom {
            val canFresh = isCanSpeedFresh(canKmh, canAtMs, nowMs, staleMs)
            val src = if (canFresh) "can" else "gps"
            val kmh = if (canFresh) canKmh!!.toFloat() else gpsMps * 3.6f
            val z = when {
                kmh > 50f -> 18.0
                kmh < 30f -> 19.0
                else -> currentZoom
            }
            return SpeedZoom(z, src)
        }
        const val EXTRA_GEN = "gen"
        /** #66: a new map file became current: send the running map its own start intent again (rerun = detach + attach), so the WebView re-reads the file. */
        fun restart(c: Context) {
            val s = current ?: return
            if (running) try { c.startForegroundService(Intent(c, MapSpikeService::class.java).putExtra(EXTRA_GEN, s.autoGen)) } catch (_: Throwable) {}
        }
        @Volatile var running = false
        private var current: MapSpikeService? = null // main thread only
        /** #106: the ระยะมองแผนที่ setting changed: redraw at once with the last fix (main thread). */
        fun rangeChanged() { current?.let { s -> s.lastLoc?.let(s::onFix) } }
        internal val PAGE_BG = Color.rgb(11, 15, 23)
        fun full() = current?.full == true
        fun nav() = current?.navOn == true
        /** Our page covers display 2: true = it shows only the turn sign over Google's map ([GoogleCluster]), false = our own map. Main thread. */
        var googleShown = false
            private set
        fun showGoogle(show: Boolean) {
            if (googleShown == show) return
            googleShown = show
            current?.let { s -> s.web?.let(s::pushSigns) }
        }
        /** The แผนที่ Google switch changed (main thread). */
        fun googleChanged() { current?.let { if (GoogleCluster.wanted(it)) it.retryGoogle() else GoogleCluster.stop(it) } }
        @Volatile var status: String? = null
    }
}


/** A native map open may request fullscreen once. A mode change or teardown supersedes it. */
internal class StartupClusterMap {
    private var awaitingMode = false
    @Volatile private var revision = 0

    fun start(enabled: Boolean) { awaitingMode = enabled; revision++ }
    fun stop() { awaitingMode = false; revision++ }

    fun onMeter(mode: Boolean?, ownsBox: Boolean): Int? {
        // The cluster repeats its box-open broadcast while the fullscreen request may still be binding.
        if (!awaitingMode && mode == false && ownsBox) return null
        revision++
        if (mode == null || !awaitingMode) return null
        awaitingMode = false
        return if (!mode && ownsBox) revision else null
    }

    fun isCurrent(request: Int): Boolean = revision == request
}
