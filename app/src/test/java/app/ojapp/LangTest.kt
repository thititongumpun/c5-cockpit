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

    @Test fun theDriversChoiceBeatsTheSystem() {
        val was = Locale.getDefault()
        try {
            Locale.setDefault(Locale("th", "TH"))
            Lang.chosen = "en"; assertEquals("English", tr("English", "ไทย")); assertEquals("en", Lang.code("vi"))
            Lang.chosen = "th"; Locale.setDefault(Locale.ENGLISH); assertEquals("ไทย", tr("English", "ไทย"))
            Lang.chosen = null; assertEquals("English", tr("English", "ไทย")); assertEquals("vi", Lang.code("vi"))
        } finally { Lang.chosen = null; Locale.setDefault(was) }
    }

    @Test fun onlyTheTwoLanguagesCanBeStored() {
        assertEquals(listOf("th", "en", null, null, null), listOf("th", "en", "vi", "", null).map(Lang::known))
    }
}
