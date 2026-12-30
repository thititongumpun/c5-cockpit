package app.ojapp

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class LangTest {
    @Test fun thaiOnlyWhenTheSystemIsThai() {
        val was = Locale.getDefault()
        try {
            for ((locale, shown) in listOf(Locale("th", "TH") to "ไทย", Locale.ENGLISH to "English", Locale("vi", "VN") to "English")) {
                Locale.setDefault(locale)
                assertEquals(locale.toString(), shown, tr("English", "ไทย"))
            }
        } finally { Locale.setDefault(was) }
    }
}
