package app.ojapp

/** Rows only the owner build shows (plan 114 hidden list). [label] = the row's literal in Main*.kt, checked by EditionTest; null = no single literal. */
enum class OwnerRow(val label: String?) {
    MARK("Mark"), UPLOAD("Upload"), CAPTURE(null), AUTO_UPLOAD("Auto upload"), BACKUP("Backup"), DEVICE_OWNER("Device Owner"),
    HIDE_CAR_MAPS("ซ่อนแผนที่เดิมของรถ"), STORE_TEST(null), VOICE("ผู้ช่วยเสียง"), VOICE_KEY("ปุ่มเสียงพวงมาลัย → Gemini"),
    LOW_BATT_VOICE("เตือนแบตไม่พอ (ผู้ช่วยพูดเอง)"), JUNCTION_BG("ภาพทางแยก"), AUTOLAUNCH_TEST("ทดลอง"), TELEGRAM("ส่งสรุปทริปเข้า Telegram"),
}

/** True in the open-source build (-Ppublic): no owner Worker, token or owner-only features. */
object Edition {
    val PUBLIC: Boolean = BuildConfig.PUBLIC
    fun shows(row: OwnerRow, public: Boolean = PUBLIC): Boolean = !public
    internal fun tabs(public: Boolean = PUBLIC): List<MainActivity.Tab> = MainActivity.Tab.entries.filter { !public || it != MainActivity.Tab.EV }
    fun actions(public: Boolean = PUBLIC): List<GestureActions.Action> =
        GestureActions.Action.entries.filter { !public || (it != GestureActions.Action.VOICE && it != GestureActions.Action.EV_TOGGLE) }
}
