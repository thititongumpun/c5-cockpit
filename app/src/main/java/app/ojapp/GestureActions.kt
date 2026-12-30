package app.ojapp

/**
 * #47: Assignable multi-finger swipe gestures and their actions.
 * Car broadcasts `gesture = fingers * 100 + dir` (fingers 2..4; dir 0 left, 1 right, 2 down, 3 up).
 */
object GestureActions {
    enum class Action(private val text: () -> String) {
        NONE({ tr("Do nothing", "ไม่ทำอะไร") }),
        CAMERA_360({ tr("360 camera", "กล้อง 360") }),
        TEMP_DRV_UP({ tr("Climate: driver +1°C", "แอร์: อุณหภูมิคนขับ +1°C") }),
        TEMP_DRV_DOWN({ tr("Climate: driver −1°C", "แอร์: อุณหภูมิคนขับ −1°C") }),
        TEMP_PASS_UP({ tr("Climate: passenger +1°C", "แอร์: อุณหภูมิผู้โดยสาร +1°C") }),
        TEMP_PASS_DOWN({ tr("Climate: passenger −1°C", "แอร์: อุณหภูมิผู้โดยสาร −1°C") }),
        FAN_UP({ tr("Climate: fan +1", "แอร์: พัดลม +1") }),
        FAN_DOWN({ tr("Climate: fan −1", "แอร์: พัดลม −1") }),
        AC_TOGGLE({ tr("Climate: toggle A/C", "แอร์: สลับ A/C") }),
        AUTO_TOGGLE({ tr("Climate: toggle Auto", "แอร์: สลับ Auto") }),
        RECIRC_TOGGLE({ tr("Climate: toggle recirculation", "แอร์: สลับอากาศหมุนเวียน") }),
        DOCK_TOGGLE({ tr("Hide or show dock", "แถบล่าง ซ่อน/แสดง") }), // #52: needs the bubble (refuses otherwise)
        HOME({ tr("Go home", "กลับหน้าหลัก") }),
        BACK({ tr("Back", "ย้อนกลับ") }),
        OPEN_MAPS({ tr("Open Google Maps", "เปิด Google Maps") }),
        NAV_HOME({ tr("Navigate home", "นำทางกลับบ้าน") }),
        VOICE({ tr("Gemini voice assistant", "ผู้ช่วยเสียง Gemini") }),
        GAUGE_MAP_TOGGLE({ tr("Cluster map on/off", "แผนที่หน้าปัด เปิด/ปิด") }),
        EV_TOGGLE({ tr("Chargers on cluster on/off", "สถานีชาร์จบนหน้าปัด เปิด/ปิด") }),
        DMS_OFF({ tr("Turn off DMS", "ปิด DMS") }),
        MEDIA_PLAY_PAUSE({ tr("Play or pause music", "เพลง เล่น/หยุด") }),
        MEDIA_NEXT({ tr("Next track", "เพลงถัดไป") });

        val label get() = text()
    }

    val CODES: List<Int> = listOf(200, 201, 202, 203, 300, 301, 302, 303, 400, 401, 402, 403)
    private val DIR_ARROW = listOf("←", "→", "↓", "↑")

    /** Returns (fingers, dir) for valid codes 200..203 / 300..303 / 400..403; null otherwise. */
    fun decode(code: Int): Pair<Int, Int>? {
        if (code < 200) return null
        val fingers = code / 100
        val dir = code % 100
        return if (fingers in 2..4 && dir in 0..3) fingers to dir else null
    }

    /** dir 4 = fingers held still: the car sends e.g. 204 once a second while 2 fingers stay down (car log 2026-11-25, 4 rows
     *  when the owner long-pressed). Logged only, not assignable. 205 = the 2-finger hold that makes the launcher open its card/wallpaper editor (car 2026-11-25). */
    const val HOLD = 4
    const val HOLD_2 = 204
    const val HOLD_2_EDIT = 205

    /** Every gesture starts as NONE (owner 2026-11-25: 2 fingers down no longer opens the camera by itself; assign it). */
    @Suppress("UNUSED_PARAMETER") fun default(code: Int): Action = Action.NONE

    /** Parses stored "code=ACTION,…" overrides onto the default 12-gesture map, ignoring unknown entries. */
    fun parse(raw: String?): Map<Int, Action> {
        val out = CODES.associateWithTo(LinkedHashMap()) { default(it) }
        raw?.split(',')?.forEach { entry ->
            val parts = entry.trim().split('=', limit = 2)
            if (parts.size == 2) {
                val code = parts[0].trim().toIntOrNull()
                val action = Action.entries.firstOrNull { it.name == parts[1].trim() }
                if (code != null && decode(code) != null && action != null) out[code] = action
            }
        }
        return out
    }

    /** Encodes non-default entries as "code=ACTION,…" so defaults stay compact and 202=NONE round-trips. */
    fun encode(map: Map<Int, Action>): String =
        CODES.mapNotNull { code ->
            val act = map[code] ?: default(code)
            if (act == default(code)) null else "$code=${act.name}"
        }.joinToString(",")

    fun actionFor(map: Map<Int, Action>, code: Int): Action =
        if (decode(code) == null) Action.NONE else map[code] ?: default(code)

    fun gestureLabel(code: Int): String {
        val (fingers, dir) = decode(code) ?: return if (code / 100 in 2..4 && code % 100 == HOLD) tr("${code / 100} fingers hold", "${code / 100} นิ้ว ค้าง") else code.toString()
        return tr("$fingers fingers ${DIR_ARROW[dir]}", "$fingers นิ้ว ${DIR_ARROW[dir]}")
    }

    /** Warning shown in the picker for gestures the car itself also uses. (The JaecooApp warning on 300/301/303 was removed,
     *  owner 2026-11-26: nothing is set there, so it only confused.) 201 (2 fingers →) dropped, owner 2026-11-27: the car no longer uses it (#71). */
    fun warning(code: Int): String? = when (code) {
        200 -> tr("The car uses this to send the map to the cluster", "รถใช้ส่งแผนที่ไปหน้าปัด")
        else -> null
    }

    /** Picker list: no "ปิด DMS" until the car has shown DMS. An assigned gesture still runs. Pure. */
    fun pickable(all: List<Action>, dmsSeen: Boolean) = all.filter { dmsSeen || it != Action.DMS_OFF }

    /** HVAC actions go to HvacControl; everything else has its own branch in GestureCam.runAction. */
    fun isHvac(a: Action) = a in setOf(Action.TEMP_DRV_UP, Action.TEMP_DRV_DOWN, Action.TEMP_PASS_UP, Action.TEMP_PASS_DOWN,
        Action.FAN_UP, Action.FAN_DOWN, Action.AC_TOGGLE, Action.AUTO_TOGGLE, Action.RECIRC_TOGGLE)

    /** Short tile text for the picker: "แอร์: อุณหภูมิคนขับ +1°C" → "คนขับ +1°C". Pure. */
    fun shortLabel(a: Action): String = when (a) {
        Action.NONE -> tr("Not set", "ยังไม่ตั้ง")
        Action.AC_TOGGLE -> tr("A/C on/off", "A/C เปิด/ปิด")
        Action.AUTO_TOGGLE -> tr("Auto on/off", "Auto เปิด/ปิด")
        Action.RECIRC_TOGGLE -> tr("Recirculate", "อากาศหมุนเวียน")
        Action.GAUGE_MAP_TOGGLE -> tr("Cluster map", "แผนที่หน้าปัด")
        Action.EV_TOGGLE -> tr("Chargers", "สถานีชาร์จ")
        Action.VOICE -> "Gemini"
        Action.OPEN_MAPS -> "Google Maps"
        else -> a.label.removePrefix(tr("Climate: ", "แอร์: ")).removePrefix(tr("", "อุณหภูมิ")).replaceFirstChar { it.uppercase() }
    }
}
