package app.ojapp

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FavKeyTest {
    @Test fun shortPressNeverOpens() { // the button sends 19 + 38 on every press; short release is the car's regen step
        assertArrayEquals(intArrayOf(19, 38, 12), FavKey.KEYS)
        for (k in FavKey.KEYS) assertFalse(FavKey.shouldOpen(k, 3, 0L, 10_000L))
    }
    @Test fun longPressOpensOncePerHold() {
        for (k in FavKey.KEYS) assertTrue(FavKey.shouldOpen(k, 1, 0L, 10_000L))
        assertFalse(FavKey.shouldOpen(38, 1, 0L, 13_000L, held = true)) // 19 then 38 action 1 for the same hold
        assertFalse(FavKey.shouldOpen(38, 4, 0L, 10_000L)) // long release
        assertFalse(FavKey.shouldOpen(38, 2, 0L, 10_000L)) // super long press
    }
    @Test fun ignoresOtherKeysAndActions() {
        assertFalse(FavKey.shouldOpen(6, 1, 0L, 10_000L))
        assertFalse(FavKey.shouldOpen(19, 0, 0L, 10_000L))
    }
    @Test fun debouncesTwoSeconds() {
        assertFalse(FavKey.shouldOpen(38, 1, 9_000L, 10_999L))
        assertTrue(FavKey.shouldOpen(38, 1, 9_000L, 11_000L))
    }
}
