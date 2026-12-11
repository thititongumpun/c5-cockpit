package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CarIconTest {
    @Test fun sanitizeUnknownFallsBackToArrow() {
        assertEquals("arrow", CarIcon.sanitize(null))
        assertEquals("arrow", CarIcon.sanitize("tank"))
        assertEquals("pickup", CarIcon.sanitize("pickup"))
        assertEquals("puck", CarIcon.sanitize("puck"))
        assertEquals("crossover", CarIcon.sanitize("crossover"))
        assertEquals("van", CarIcon.sanitize("van"))
    }

    @Test fun oldIdsStillSanitizeToThemselves() {
        for (id in listOf("arrow", "sedan", "suv", "pickup", "sport")) assertEquals(id, CarIcon.sanitize(id))
    }

    @Test fun namesCoverAllIds() {
        assertEquals(CarIcon.IDS.toSet(), CarIcon.NAMES.keys)
        assertEquals(8, CarIcon.IDS.size)
    }

    @Test fun sanitizeColorUnknownFallsBackToBlue() {
        assertEquals("blue", CarIcon.sanitizeColor(null))
        assertEquals("blue", CarIcon.sanitizeColor("pink"))
        assertEquals("red", CarIcon.sanitizeColor("red"))
        assertEquals("black", CarIcon.sanitizeColor("black"))
    }

    @Test fun colorsAreEightValidHexWithNames() {
        assertEquals(8, CarIcon.COLORS.size)
        assertEquals(CarIcon.COLORS.keys, CarIcon.COLOR_NAMES.keys)
        assertTrue(CarIcon.COLORS.values.all { Regex("^#[0-9a-f]{6}$", RegexOption.IGNORE_CASE).matches(it) })
        assertEquals("#4da3ff", CarIcon.COLORS["blue"])
    }
}
