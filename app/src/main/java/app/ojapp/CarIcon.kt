package app.ojapp

/** #40/#058: gauge-map car marker choices (icon + body colour) and preference sanitization. Ids are saved in prefs and backups: never rename or remove one. */
object CarIcon {
    val IDS = listOf("arrow", "puck", "sedan", "suv", "pickup", "sport", "crossover", "van")
    val NAMES: Map<String, String> = linkedMapOf(
        "arrow" to "ลูกศร",
        "puck" to "จุดนำทาง",
        "sedan" to "เก๋ง",
        "suv" to "SUV",
        "pickup" to "กระบะ",
        "sport" to "สปอร์ต",
        "crossover" to "ครอสโอเวอร์",
        "van" to "รถตู้",
    )

    /** colour id -> body hex (map.html `setCarColor`) */
    val COLORS: Map<String, String> = linkedMapOf(
        "blue" to "#4da3ff", "white" to "#f2f4f7", "silver" to "#aab4c0", "black" to "#20242b",
        "red" to "#e5484d", "green" to "#30a46c", "orange" to "#f76b15", "yellow" to "#ffd60a",
    )
    val COLOR_NAMES: Map<String, String> = linkedMapOf(
        "blue" to "น้ำเงิน", "white" to "ขาว", "silver" to "เงิน", "black" to "ดำ",
        "red" to "แดง", "green" to "เขียว", "orange" to "ส้ม", "yellow" to "เหลือง",
    )

    fun sanitize(id: String?): String = if (id != null && id in IDS) id else "arrow"
    fun sanitizeColor(id: String?): String = if (id != null && id in COLORS) id else "blue"
}
