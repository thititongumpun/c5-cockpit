package app.ojapp


object LauncherTap {
    const val LAUNCHER = "com.desaysv.launcher"
    const val SYSTEMUI = "com.android.systemui" // owns the bottom dock; its nav button is img_navi
    val MAPS = listOf("app.morphe.android.apps.maps", "com.google.android.apps.maps")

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
    fun pickMaps(installed: (String) -> Boolean): String? = MAPS.firstOrNull(installed)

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
    /** Plan 083 probe: log Maps' route-options screen (directions screen with a destination, no navigation yet) on a change, >= 3 s apart, <= 15 per run. */
    fun routesProbeDue(inMaps: Boolean, navigating: Boolean, hasDest: Boolean, shapeChanged: Boolean, lastAt: Long, now: Long, count: Int) =
        inMaps && !navigating && hasDest && shapeChanged && count < 15 && (count == 0 || now - lastAt >= 3_000)
    private val ROUTE_HINTS = listOf("฿", "บาท", "ค่าผ่านทาง", "toll", "นาที", "กม.")
    /** Plan 083 probe: a node text that looks like a route card's time, distance or toll. */
    fun isRouteHit(s: String?): Boolean = s?.lowercase()?.let { l -> ROUTE_HINTS.any { it in l } } == true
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
