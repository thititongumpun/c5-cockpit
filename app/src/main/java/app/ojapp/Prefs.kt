package app.ojapp

import android.content.Context

object Prefs {
    // TurboDog's small-map rect on display 2 (adb capture 2026-11-22)
    const val GAUGE_X = 1290
    const val GAUGE_Y = 0
    const val GAUGE_W = 600
    const val GAUGE_H = 530
    private fun p(c: Context) = c.getSharedPreferences("ojapp", Context.MODE_PRIVATE)
    fun favOrig(c: Context) = p(c).getInt("favOrig", Int.MIN_VALUE)
    fun setFavOrig(c: Context, v: Int) = p(c).edit().putInt("favOrig", v).apply()
    fun freeformOrig(c: Context): String? = p(c).getString("freeformOrig", null)
    fun setFreeformOrig(c: Context, v: String?) = p(c).edit().putString("freeformOrig", v).apply()
    /** plan 041: id of the last phone share shown (each share is asked once) */
    fun shareSeen(c: Context): String? = p(c).getString("shareSeen", null)
    fun setShareSeen(c: Context, id: String) { p(c).edit().putString("shareSeen", id).commit() }
    /** #59: ms of the last successful cloud backup, 0 = never */
    fun backupAt(c: Context) = p(c).getLong("backupAt", 0L)
    fun setBackupAt(c: Context, ms: Long) = p(c).edit().putLong("backupAt", ms).apply()
    /** The music app last shown on the Maps music card, offered again when nothing plays. */
    fun mapsMusicLast(c: Context): String? = p(c).getString("mapsMusicLast", null)
    fun setMapsMusicLast(c: Context, pkg: String) = p(c).edit().putString("mapsMusicLast", pkg).apply()
    fun serviceMode(c: Context) = p(c).getBoolean("serviceMode", false)
    fun setServiceMode(c: Context, on: Boolean) { p(c).edit().putBoolean("serviceMode", on).commit() }
    fun serviceSnapshot(c: Context): String? = p(c).getString("serviceSnapshot", null)
    fun setServiceSnapshot(c: Context, json: String?) { p(c).edit().putString("serviceSnapshot", json).commit() }
    fun tbt(c: Context) = p(c).getBoolean("tbt", true)
    /** The app's language by the driver's choice: "th", "en", or none = the car's ([Lang]) */
    fun lang(c: Context) = p(c).getString("lang", null)
    fun setLang(c: Context, code: String?) = p(c).edit().putString("lang", code).commit()
    fun setTbt(c: Context, on: Boolean) = p(c).edit().putBoolean("tbt", on).apply()
    fun tbtSession(c: Context) = p(c).getBoolean("tbtSession", false)
    fun setTbtSession(c: Context, on: Boolean) = p(c).edit().putBoolean("tbtSession", on).commit()
    fun gaugeMap(c: Context) = p(c).getBoolean("gaugeMap", true)
    fun setGaugeMap(c: Context, on: Boolean) = p(c).edit().putBoolean("gaugeMap", on).apply()
    /** #36: keep the gauge map running without navigation (needs gaugeMap on); default off */
    fun gaugeMapAlways(c: Context) = p(c).getBoolean("gaugeMapAlways", false)
    fun setGaugeMapAlways(c: Context, on: Boolean) = p(c).edit().putBoolean("gaugeMapAlways", on).apply()
    /** Google's own cluster map under our turn sign instead of the map we draw ([GoogleCluster]) */
    fun googleMap(c: Context) = p(c).getBoolean("googleMap", !Edition.PUBLIC) // public: off until the driver turns it on, only one car has tested it
    fun setGoogleMap(c: Context, on: Boolean) = p(c).edit().putBoolean("googleMap", on).apply()
    fun gaugeMapFullOnStart(c: Context) = p(c).getBoolean("gaugeMapFullOnStart", false)
    fun setGaugeMapFullOnStart(c: Context, on: Boolean) {
        p(c).edit().putBoolean("gaugeMapFullOnStart", on).apply {
            if (on) {
                putBoolean("gaugeMap", true)
                putBoolean("gaugeMapAlways", true)
            }
        }.apply()
    }
    /** opt-in: turn the driver monitor (DMS) off at every READY */
    fun dmsAuto(c: Context) = p(c).getBoolean("dmsAuto", false)
    fun setDmsAuto(c: Context, on: Boolean) = p(c).edit().putBoolean("dmsAuto", on).apply()
    /** The driver switched DMS on during this power mode; cleared on every power-mode change (DmsAuto). Kept across app restarts. */
    /** The car has reported DMS on or off at least once; cars without the camera never do, so the DMS controls stay hidden. */
    fun dmsSeen(c: Context) = p(c).getBoolean("dmsSeen", false)
    fun setDmsSeen(c: Context) = p(c).edit().putBoolean("dmsSeen", true).apply()
    fun dmsDriverOn(c: Context) = p(c).getBoolean("dmsDriverOn", false)
    fun setDmsDriverOn(c: Context, on: Boolean) = p(c).edit().putBoolean("dmsDriverOn", on).apply()
    /** "lat,lng" saved by the Home button; the launcher's ⌂ then navigates there (Maps without a Google account has no "Home") */
    fun home(c: Context): String? = p(c).getString("home", null)
    fun setHome(c: Context, v: String) = p(c).edit().putString("home", v).apply()
    /** #25: destinations learned at arrival (name from the Maps notification + GPS fix), newest first */
    fun places(c: Context): List<RouteLine.Pin> = RouteLine.parsePlaces(p(c).getString("places", null))
    fun setPlaces(c: Context, v: List<RouteLine.Pin>) = p(c).edit().putString("places", RouteLine.encodePlaces(v)).apply()
    fun autoUpload(c: Context) = p(c).getBoolean("autoUpload", true)
    fun setAutoUpload(c: Context, on: Boolean) = p(c).edit().putBoolean("autoUpload", on).apply()
    /** #26 / plan 071: versionCode the owner postponed (อัปเดตทีหลัง); the notice stays hidden for 24 h or until a newer one */
    fun skippedUpdate(c: Context) = p(c).getInt("skippedUpdate", 0)
    fun setSkippedUpdate(c: Context, code: Int) = p(c).edit().putInt("skippedUpdate", code).apply()
    /** plan 071: when the owner pressed อัปเดตทีหลัง (ms); the notice for that version returns after 24 h */
    fun updateLaterAt(c: Context) = p(c).getLong("updateLaterAt", 0L)
    fun setUpdateLaterAt(c: Context, ms: Long) = p(c).edit().putLong("updateLaterAt", ms).apply()
    /** #28: show playing media metadata and play state on the cluster (default on) */
    fun clusterMusic(c: Context) = p(c).getBoolean("clusterMusic", true)
    fun setClusterMusic(c: Context, on: Boolean) = p(c).edit().putBoolean("clusterMusic", on).apply()
    /** #106 gauge map view range: 0 ใกล้ (z19/z18 as before), 1 ปกติ (one level wider, default), 2 กว้าง (two levels, closest to Google Maps) */
    fun mapRange(c: Context) = p(c).getInt("mapRange", 1).coerceIn(0, 2)
    fun setMapRange(c: Context, v: Int) = p(c).edit().putInt("mapRange", v.coerceIn(0, 2)).apply()
    /** plan 107: junction picture background, "tiles" (our map, default), "google" (Maps Static image through the Worker) or "off" (no junction picture) */
    fun junctionBg(c: Context) = p(c).getString("junctionBg", null).let { if (it == "google" || it == "off") it else "tiles" }
    fun setJunctionBg(c: Context, v: String) = p(c).edit().putString("junctionBg", if (v == "google" || v == "off") v else "tiles").apply()
    /** close the launcher's wallpaper editor when a 2-finger hold opened it (WallpaperGuard); default off */
    fun noHoldWallpaper(c: Context) = p(c).getBoolean("noHoldWallpaper", false)
    fun setNoHoldWallpaper(c: Context, on: Boolean) = p(c).edit().putBoolean("noHoldWallpaper", on).apply()
    fun voiceKey(c: Context) = p(c).getBoolean("voiceKey", false)
    fun setVoiceKey(c: Context, on: Boolean) = p(c).edit().putBoolean("voiceKey", on).apply()

    /** Plan 077: the assistant speaks up by itself when the battery will not reach the destination. */
    fun lowBattVoice(c: Context) = p(c).getBoolean("lowBattVoice", true)
    fun setLowBattVoice(c: Context, on: Boolean) = p(c).edit().putBoolean("lowBattVoice", on).apply()
    /** Voice alerts already started on [day] ("YYYY-MM-DD"); a new day starts at 0. */
    fun lowBattToday(c: Context, day: String) = if (p(c).getString("lowBattDay", "") == day) p(c).getInt("lowBattN", 0) else 0
    fun bumpLowBatt(c: Context, day: String) = p(c).edit().putString("lowBattDay", day).putInt("lowBattN", lowBattToday(c, day) + 1).apply()
    fun favKeyCam(c: Context) = p(c).getBoolean("favKeyCam", false)
    fun setFavKeyCam(c: Context, on: Boolean) = p(c).edit().putBoolean("favKeyCam", on).apply()
    /** #29: auto-launch selected apps at car READY after car-off > 60 s (default off) */
    fun autoLaunch(c: Context) = p(c).getBoolean("autoLaunch", false)
    fun setAutoLaunch(c: Context, on: Boolean) = p(c).edit().putBoolean("autoLaunch", on).apply()
    fun autoLaunchApps(c: Context): List<String> = AutoLaunch.parsePackages(p(c).getString("autoLaunchApps", ""))
    fun setAutoLaunchApps(c: Context, pkgs: List<String>) = p(c).edit().putString("autoLaunchApps", AutoLaunch.encodePackages(pkgs)).apply()
    /** #70: wall-clock ms of the last car-off (power mode 1), 0 = none; kept so a reboot does not lose it */
    fun carOffAt(c: Context) = p(c).getLong("carOffAt", 0L)
    fun setCarOffAt(c: Context, ms: Long) { p(c).edit().putLong("carOffAt", ms).commit() }
    /** #31: floating-window bounds l,t,r,b from the size editor; null = default (Freeform.rect) */
    fun freeformRect(c: Context): IntArray? = p(c).getString("freeformRect", null)?.split(",")?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 4 }?.toIntArray()
    fun setFreeformRect(c: Context, r: IntArray?) = p(c).edit().putString("freeformRect", r?.joinToString(",")).apply()
    /** แบ่งจอ: seam x in px (0 = middle) and the last pair (left, right) */
    fun splitX(c: Context) = p(c).getInt("splitX", 0)
    fun setSplitX(c: Context, x: Int) = p(c).edit().putInt("splitX", x).apply()
    fun splitApps(c: Context): List<String> = AutoLaunch.parsePackages(p(c).getString("splitApps", "")).take(2)
    fun setSplitApps(c: Context, pkgs: List<String>) = p(c).edit().putString("splitApps", AutoLaunch.encodePackages(pkgs)).apply()
    /** #32: the bubble opens apps full screen (true) or as a floating window */
    fun bubbleFull(c: Context) = p(c).getBoolean("bubbleFull", true)
    fun setBubbleFull(c: Context, on: Boolean) = p(c).edit().putBoolean("bubbleFull", on).apply()
    /** #32: floating bubble on/off, its position and the pinned apps (max Bubble.MAX_APPS) */
    fun bubble(c: Context) = p(c).getBoolean("bubble", false)
    fun setBubble(c: Context, on: Boolean) = p(c).edit().putBoolean("bubble", on).apply()
    /** #52: the car's bottom dock is hidden by us (Dock). commit(): the flag must be on disk before the car is told. */
    /** Plan 103: C5 App draws its own bottom dock (and hides the car's). Default off. */
    fun ownDock(c: Context) = p(c).getBoolean("ownDock", false)
    fun setOwnDock(c: Context, on: Boolean) { p(c).edit().putBoolean("ownDock", on).apply() }
    fun dockHidden(c: Context) = p(c).getBoolean("dockHidden", false)
    fun setDockHidden(c: Context, on: Boolean) { p(c).edit().putBoolean("dockHidden", on).commit() }
    /** One-shot CarPanelGuard heal for cars latched by 0.2.29938539's CLOSE_PANEL. */
    fun hvacPanelHeal(c: Context) = p(c).getBoolean("hvacPanelHeal", false)
    fun setHvacPanelHeal(c: Context, done: Boolean) = p(c).edit().putBoolean("hvacPanelHeal", done).apply()
    // new keys (2026-11-25): the old saved spot is dropped so the bubble starts bottom-right; -1 = not dragged yet
    fun bubbleX(c: Context) = p(c).getInt("bubbleX2", -1)
    fun bubbleY(c: Context) = p(c).getInt("bubbleY2", -1)
    fun setBubblePos(c: Context, x: Int, y: Int) = p(c).edit().putInt("bubbleX2", x).putInt("bubbleY2", y).apply()
    fun bubbleApps(c: Context): List<String> = AutoLaunch.parsePackages(p(c).getString("bubbleApps", "")).take(Bubble.MAX_APPS)
    fun setBubbleApps(c: Context, pkgs: List<String>) = p(c).edit().putString("bubbleApps", AutoLaunch.encodePackages(pkgs)).apply()
    /** Plan 104: own dock theme id ("" = follow the car night bit; HomeTheme.resolve). */
    fun homeTheme(c: Context): String = p(c).getString("homeTheme", "") ?: ""
    fun setHomeTheme(c: Context, id: String) = p(c).edit().putString("homeTheme", id).apply()
    /** #33: record trips by itself (READY to car off) and the fuel price in THB per litre entered once (0 = not set) */
    fun tripAuto(c: Context) = p(c).getBoolean("tripAuto", true)
    fun setTripAuto(c: Context, on: Boolean) = p(c).edit().putBoolean("tripAuto", on).apply()
    /** #87: Telegram trip + monthly summaries (the Worker sends them); [tgMonthSent] = "YYYY-MM" of the last month already sent. */
    fun tgNotify(c: Context) = p(c).getBoolean("tgNotify", true)
    fun setTgNotify(c: Context, on: Boolean) = p(c).edit().putBoolean("tgNotify", on).apply()
    /** Owner opt-in: append the parked point to the car-off Telegram message. Off by default; never backed up. */
    fun tgParking(c: Context) = p(c).getBoolean("tgParking", false)
    fun setTgParking(c: Context, on: Boolean) = p(c).edit().putBoolean("tgParking", on).apply()
    /** Set on the UI thread when parking links must leave the outbox; cleared once scrubbed (survives a process death). */
    fun tgParkScrub(c: Context) = p(c).getBoolean("tgParkScrub", false)
    fun setTgParkScrub(c: Context, on: Boolean) = p(c).edit().putBoolean("tgParkScrub", on).apply()
    /** Telegram texts that failed to send (no network after car off: the pocket Wi-Fi loses power, the car SIM has no DNS); sent on the next upload. */
    fun tgOutbox(c: Context): List<String> = p(c).getString("tgOutbox", null)?.let { org.json.JSONArray(it) }?.let { a -> (0 until a.length()).map(a::getString) } ?: emptyList()
    fun setTgOutbox(c: Context, v: List<String>) = p(c).edit().putString("tgOutbox", org.json.JSONArray(v.takeLast(10)).toString()).apply()
    fun tgMonthSent(c: Context) = p(c).getString("tgMonthSent", null)
    fun setTgMonthSent(c: Context, key: String) = p(c).edit().putString("tgMonthSent", key).apply()
    fun elecPrice(c: Context) = p(c).getString("elecPrice", null)?.toDoubleOrNull() ?: 0.0 // THB/kWh (EV: no fuel)
    fun setElecPrice(c: Context, v: Double) = p(c).edit().putString("elecPrice", v.toString()).apply()
    /** #34: EV charging stations on the gauge map and centre-screen list (default off) */
    fun evStations(c: Context) = p(c).getBoolean("evStations", false)
    fun setEvStations(c: Context, on: Boolean) = p(c).edit().putBoolean("evStations", on).apply()
    /** Plan 117: nationwide DC badges on Maps Automotive; own switch, not the TomTom list above (owner 2026-12-13). Default on. */
    /** Owner 2026-12-13: the map buttons (launcher card, dock, ⌂, voice, EV, gesture) open Maps Automotive when it is installed. */
    fun mapsAuto(c: Context) = p(c).getBoolean("mapsAuto", true)
    fun setMapsAuto(c: Context, on: Boolean) = p(c).edit().putBoolean("mapsAuto", on).apply()
    fun evMapsBadges(c: Context) = p(c).getBoolean("evMapsBadges", true)
    fun setEvMapsBadges(c: Context, on: Boolean) = p(c).edit().putBoolean("evMapsBadges", on).apply()
    /** #42: EV station filter (ALL / AC / DC), default ALL */
    fun evFilter(c: Context): EvFilter = EvFilter.fromName(p(c).getString("evFilter", null))
    fun setEvFilter(c: Context, f: EvFilter) = p(c).edit().putString("evFilter", f.name).apply()
    /** #13 / plan 009: gauge map from the downloaded Thailand vector file instead of OSM raster; turns true when a verified download lands (OfflineMap), the Tools switch can go back */
    fun offlineMap(c: Context) = p(c).getBoolean("offlineMap", false)
    fun setOfflineMap(c: Context, on: Boolean) = p(c).edit().putBoolean("offlineMap", on).apply()
    /** map update (#66): last successful check of maps/map.json (ms), and the file the owner chose to wait for Wi-Fi for */
    fun mapCheckAt(c: Context) = p(c).getLong("mapCheckAt", 0L)
    fun setMapCheckAt(c: Context, ms: Long) = p(c).edit().putLong("mapCheckAt", ms).apply()
    fun mapWanted(c: Context): String? = p(c).getString("mapWanted", null)
    fun setMapWanted(c: Context, file: String?) = p(c).edit().putString("mapWanted", file).apply()
    /** #40: gauge-map car marker icon id (CarIcon.IDS), unknown values fall back to "arrow" */
    fun carIcon(c: Context): String = CarIcon.sanitize(p(c).getString("carIcon", null))
    fun setCarIcon(c: Context, id: String) = p(c).edit().putString("carIcon", CarIcon.sanitize(id)).apply()
    /** #058: gauge-map car body colour id (CarIcon.COLORS), unknown values fall back to "blue" */
    fun carColor(c: Context): String = CarIcon.sanitizeColor(p(c).getString("carColor", null))
    fun setCarColor(c: Context, id: String) = p(c).edit().putString("carColor", CarIcon.sanitizeColor(id)).apply()
    /** #47: user-assignable multi-finger swipe gestures ("code=ACTION,…"), all default to NONE */
    fun gestureMap(c: Context): Map<Int, GestureActions.Action> = GestureActions.parse(p(c).getString("gestureMap", null))
    fun setGestureMap(c: Context, map: Map<Int, GestureActions.Action>) = p(c).edit().putString("gestureMap", GestureActions.encode(map)).apply()
}
