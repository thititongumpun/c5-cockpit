package app.ojapp

import org.junit.Assert.*
import org.junit.Test

class WifiManualTest {
    @Test fun entriesDropReservedAndNonStrings() {
        val m = mapOf("b" to "pw", "_active" to "b", "a" to "", "n" to 5, "f" to true)
        assertEquals(listOf("a", "b"), WifiManual.entries(m))
        assertTrue(WifiManual.entries(emptyMap<String, Any>()).isEmpty())
    }
    @Test fun shouldDropManual() {
        assertFalse(WifiWatch.shouldDropManual(null, null))
        assertFalse(WifiWatch.shouldDropManual("A", "A"))
        assertTrue(WifiWatch.shouldDropManual("A", null))
        assertTrue(WifiWatch.shouldDropManual("A", "B"))
        assertFalse(WifiWatch.shouldDropManual(null, "B"))
    }
}
