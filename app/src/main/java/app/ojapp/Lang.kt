package app.ojapp

/** English by default, Thai when the system language is Thai. Read on every call; an overlay built earlier keeps its texts until it is rebuilt. */
fun tr(en: String, th: String) = if (java.util.Locale.getDefault().language == "th") th else en
