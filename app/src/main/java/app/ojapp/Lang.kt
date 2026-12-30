package app.ojapp

/** The app's language: the driver's choice (ระบบ → ภาษา), else the car's system language. */
object Lang {
    /** "th" or "en"; null follows the car. Set from the stored choice when the process starts ([App]). */
    @Volatile var chosen: String? = null
    val LABELS = listOf(null to null, "th" to "ไทย", "en" to "English") // null label: "Same as the car" in the language shown

    fun known(stored: String?) = stored?.takeIf { it == "th" || it == "en" }
    fun code(system: String = java.util.Locale.getDefault().language) = chosen ?: system
    fun load(c: android.content.Context) { chosen = known(Prefs.lang(c)) }
}

/** The app's start: the chosen language is there before a service, receiver or screen builds a text. */
class App : android.app.Application() {
    override fun onCreate() { super.onCreate(); Lang.load(this) }
}

/** English by default, Thai when [Lang.code] is Thai. Read on every call; an overlay built earlier keeps its texts until it is rebuilt. */
fun tr(en: String, th: String) = if (Lang.code() == "th") th else en
