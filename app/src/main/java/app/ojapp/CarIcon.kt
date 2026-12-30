package app.ojapp

/** #40/#058: gauge-map car marker choices (icon + body colour) and preference sanitization. Ids are saved in prefs and backups: never rename or remove one. */
object CarIcon {
    val IDS = listOf("arrow", "puck", "sedan", "suv", "pickup", "sport", "crossover", "van")
    val NAMES: Map<String, String> get() = linkedMapOf(
        "arrow" to tr("Arrow", "ลูกศร"),
        "puck" to tr("Nav dot", "จุดนำทาง"),
        "sedan" to tr("Sedan", "เก๋ง"),
        "suv" to "SUV",
        "pickup" to tr("Pickup", "กระบะ"),
        "sport" to tr("Sport", "สปอร์ต"),
        "crossover" to tr("Crossover", "ครอสโอเวอร์"),
        "van" to tr("Van", "รถตู้"),
    )

    /** colour id -> body hex (map.html `setCarColor`) */
    val COLORS: Map<String, String> = linkedMapOf(
        "blue" to "#4da3ff", "white" to "#f2f4f7", "silver" to "#aab4c0", "black" to "#20242b",
        "red" to "#e5484d", "green" to "#30a46c", "orange" to "#f76b15", "yellow" to "#ffd60a",
    )
    val COLOR_NAMES: Map<String, String> get() = linkedMapOf(
        "blue" to tr("Blue", "น้ำเงิน"), "white" to tr("White", "ขาว"), "silver" to tr("Silver", "เงิน"), "black" to tr("Black", "ดำ"),
        "red" to tr("Red", "แดง"), "green" to tr("Green", "เขียว"), "orange" to tr("Orange", "ส้ม"), "yellow" to tr("Yellow", "เหลือง"),
    )

    fun sanitize(id: String?): String = if (id != null && id in IDS) id else "arrow"
    fun sanitizeColor(id: String?): String = if (id != null && id in COLORS) id else "blue"
}
