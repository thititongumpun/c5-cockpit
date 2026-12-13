package app.ojapp


object LauncherTap {
    const val LAUNCHER = "com.desaysv.launcher"
    const val SYSTEMUI = "com.android.systemui" // owns the bottom dock; its nav button is img_navi
    val MAPS = listOf("app.morphe.android.apps.maps", "com.google.android.apps.maps")
    /** Every Maps we open: the phone builds and Maps Automotive (screen reads of the phone Maps keep using [MAPS]). */
    val MAPS_ALL = MAPS + BatteryProvider.MAPS_AUTO
    /** Which Maps a map button opens, first installed wins; [auto] = Maps Automotive first (Prefs.mapsAuto). */
    fun mapsOrder(auto: Boolean) = if (auto) listOf(BatteryProvider.MAPS_AUTO) + MAPS else MAPS

    // per package: SystemUI's generic iv_icon is not a nav button
    private val ids = mapOf(
        LAUNCHER to setOf("cl_nav_bg", "cl_nav_nor", "iv_icon", "iv_nav_collect", "cl_nav_work", "iv_nav_home"),
        SYSTEMUI to setOf("img_navi"))
    /** ("com.desaysv.launcher", "com.desaysv.launcher:id/cl_nav_bg") -> true */
    fun isNavCard(pkg: String?, viewId: String?): Boolean = viewId?.substringAfter(":id/", "") in (ids[pkg] ?: emptySet())
    /** Drive-to-home URI for the launcher's ⌂ button when a home point is saved; null = just open Maps. */
    fun homeNav(viewId: String?, home: String?): String? =
        if (home != null && viewId == "$LAUNCHER:id/iv_nav_home") "google.navigation:q=$home&mode=d" else null
    /** The launcher's ☆ (favourites) button on the nav card opens OJApp instead of Maps (owner 2026-11-24). */
    fun opensOjApp(viewId: String?): Boolean = viewId == "$LAUNCHER:id/iv_nav_collect"
    /** The launcher's card editor (cards + wallpaper pages) and its wallpaper preview: BaseCardConstraintLayout opens the first
     *  on its own long-press timer (LauncherActivity.v(), no setting gates it), also while a second finger is down. */
    private val DESK_EDITORS = setOf("com.android.myapplication.activity.DesktopManagementActivity", "com.android.myapplication.activity.WallpaperPreviewActivity")
    fun isDeskEditor(cls: String?): Boolean = cls in DESK_EDITORS
    /** first installed Maps package, or null */
    fun pickMaps(auto: Boolean = false, installed: (String) -> Boolean): String? = mapsOrder(auto).firstOrNull(installed)
    fun pickMaps(c: android.content.Context): String? = pickMaps(Prefs.mapsAuto(c)) { c.packageManager.getLaunchIntentForPackage(it) != null }

    /** #83: a Maps intent that starts guidance (asks "leave current navigation?" while Maps is guiding); geo: searches are not. */
    fun isNavUri(uri: String): Boolean = uri.startsWith("google.navigation:") || uri.contains("dir_action=navigate")
    /** elapsedRealtime of OJApp's last nav intent; 0 = none or already confirmed */
    @Volatile var navSentAt = 0L
    fun markNav(now: Long = android.os.SystemClock.elapsedRealtime()) { navSentAt = now; LauncherTapService.running?.afterNav() }
    const val CONFIRM_MS = 10_000L
    /** Only right after our own intent: a dialog the driver opened is left alone. */
    fun confirmWindow(sentAt: Long, now: Long) = sentAt > 0 && now - sentAt in 0..CONFIRM_MS
    val CONFIRM_TEXTS = setOf("ใช่", "Yes", "ตกลง", "OK")
    // shortcut: dialog text/ids not captured yet, tighten to the real dialog once a `nav what:"after"` row shows it
    fun isConfirm(viewId: String?, text: String?): Boolean = viewId == "android:id/button1" || text?.trim() in CONFIRM_TEXTS
    /** #107 probe: Maps' next-step chip label ("แล้ว", "Then"). startsWith, not contains: "ถึงแล้ว" is arrival text. */
    fun isThenLabel(s: String?): Boolean = s?.trim()?.let { it.startsWith("แล้ว") || it.startsWith("Then", ignoreCase = true) } == true
    // ---- plan 116 F1: Maps' directions screen (before Start) read as one snapshot; pure, unit-tested on text fixtures ----

    /** One accessibility node: id, text, content description, class (simple name), checked. */
    class Node(val id: String?, val text: String?, val desc: String?, val cls: String?, val checked: Boolean = false)

    val YOUR_LOCATION = setOf("ตำแหน่งของคุณ", "Your location") // Maps' own UI strings, not places
    const val ORIGIN_PREFIX = "ตำแหน่งเริ่มต้น, "
    const val DEST_PREFIX = "จุดหมาย, "

    /** [km] / [min] / [walkMin] / [steps] / [via] / [avoidTolls] = what the screen shows for the selected route (null / empty = not on screen). */
    class Directions(val origin: String?, val dest: String?, val loaded: Boolean, val km: Int?, val min: Int?, val walkMin: Int?,
                     val via: List<String>, val steps: Int?, val avoidTolls: Boolean?) {
        /** A reading of the trip Maps will start from here: origin = the car, a real destination, the route card loaded. Everything else is ignored, no word list. */
        val isTrip get() = origin in YOUR_LOCATION && !dest.isNullOrBlank() && dest !in YOUR_LOCATION && loaded
    }

    private val KM = Regex("""^\((.+)\)$""")
    private val DUR = Regex("""^(?:(\d+) ชม\. ?)?(\d+) นาที$""")
    private val CARD = Regex("""เลือกเส้นทาง (?:(\d+) ชม\. ?)?(\d+) นาที(?: โดยใช้(?:ถนน)? ?(.+))?""")
    private val WALK = Regex("""โหมดเดินเท้า: (\d+) นาที""")
    private val STEPS = Regex("""ขั้นตอนที่ \d+ จาก (\d+)""")
    private fun mins(h: String?, m: String) = (h?.toIntOrNull() ?: 0) * 60 + m.toInt()

    /** Maps Automotive's place card (the card with Start): its title is the destination name (emulator 2026-12-13, id `place_details_title`). */
    fun placeCardName(nodes: List<Node>): String? = nodes.firstOrNull { it.id == "place_details_title" }?.text?.trim()?.takeIf(String::isNotEmpty)

    fun parseDirections(nodes: List<Node>): Directions {
        fun descs(prefix: String) = nodes.firstNotNullOfOrNull { it.desc?.takeIf { d -> d.startsWith(prefix) }?.removePrefix(prefix)?.trim()?.takeIf(String::isNotEmpty) }
        val kmAt = nodes.indexOfFirst { it.text?.let { t -> KM.matchEntire(t.trim()) } != null }
        val km = if (kmAt < 0) null else TurnText.distanceMeters(KM.matchEntire(nodes[kmAt].text!!.trim())!!.groupValues[1])
        val card = nodes.firstNotNullOfOrNull { it.desc?.let { d -> CARD.find(d) } }
        val min = card?.let { mins(it.groupValues[1].ifEmpty { null }, it.groupValues[2]) }
            ?: nodes.take(maxOf(kmAt, 0)).lastOrNull { it.text?.trim()?.let { t -> DUR.matches(t) } == true }?.text?.trim()?.let { DUR.matchEntire(it)!!.let { m -> mins(m.groupValues[1].ifEmpty { null }, m.groupValues[2]) } }
        return Directions(
            origin = descs(ORIGIN_PREFIX), dest = descs(DEST_PREFIX),
            loaded = km != null && nodes.any { it.desc == "เริ่ม" || it.desc == "Start" },
            km = km, min = min,
            walkMin = nodes.firstNotNullOfOrNull { it.desc?.let { d -> WALK.find(d)?.groupValues?.get(1)?.toInt() } },
            via = card?.groupValues?.get(3)?.split(" และ ")?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList(),
            steps = nodes.firstNotNullOfOrNull { it.desc?.let { d -> STEPS.find(d)?.groupValues?.get(1)?.toInt() } },
            avoidTolls = nodes.firstOrNull { it.desc == "เลี่ยงค่าผ่านทาง" && it.cls == "CompoundButton" }?.checked,
        )
    }

    /** #107: Maps' next-step description ("แล้ว เลี้ยวซ้าย เข้าสู่ …") -> map.html arrow kind; null = nothing to draw (arrival, unknown). */
    fun thenKind(desc: String?): String? {
        val d = desc?.takeIf { isThenLabel(it) }?.lowercase() ?: return null
        return when {
            "กลับรถ" in d || "u-turn" in d -> "uturn"
            "วงเวียน" in d || "roundabout" in d -> "round"
            "เบี่ยงซ้าย" in d || "ชิดซ้าย" in d || "slight left" in d || "keep left" in d -> "sleft"
            "เบี่ยงขวา" in d || "ชิดขวา" in d || "slight right" in d || "keep right" in d -> "sright"
            "เลี้ยวซ้าย" in d || "turn left" in d -> "left"
            "เลี้ยวขวา" in d || "turn right" in d -> "right"
            "ตรงไป" in d || "straight" in d -> "straight"
            else -> null
        }
    }
}
