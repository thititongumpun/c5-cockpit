package app.ojapp

import android.content.res.Configuration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeThemeTest {
    @Test fun nightBitPicksNightTokens() {
        assertSame(HomeTheme.NIGHT, HomeTheme.resolve("auto", true))
        assertSame(HomeTheme.DAY, HomeTheme.resolve("auto", false))
        assertEquals(0xFF0B0F14.toInt(), HomeTheme.NIGHT.canvas)
        assertEquals(0xFFE9EEF3.toInt(), HomeTheme.DAY.canvas)
    }

    @Test fun forcedIdWins() {
        assertSame(HomeTheme.DAY, HomeTheme.resolve("day", true))
        assertSame(HomeTheme.NIGHT, HomeTheme.resolve("night", false))
    }

    @Test fun unknownOrOldIdIsAuto() {
        for (old in listOf(null, "", "light", "sport", "carbon", "zzz")) {
            assertSame(HomeTheme.NIGHT, HomeTheme.resolve(old, true))
            assertSame(HomeTheme.DAY, HomeTheme.resolve(old, false))
        }
    }

    @Test fun uiModeNightBit() {
        assertTrue(HomeTheme.isNight(Configuration.UI_MODE_NIGHT_YES))
        assertTrue(HomeTheme.isNight(Configuration.UI_MODE_NIGHT_UNDEFINED))
        assertFalse(HomeTheme.isNight(Configuration.UI_MODE_NIGHT_NO or Configuration.UI_MODE_TYPE_NORMAL))
    }
}
