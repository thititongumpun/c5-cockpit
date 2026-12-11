package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class NavStateTest {
    @Test fun clear_onlyRemovesMatchingKey() {
        NavState.set(NavState.Snap(key = "maps|1", title = "90 ม."))
        NavState.clear("other|2")
        assertEquals("90 ม.", NavState.current.title)
        NavState.clear("maps|1")
        assertFalse(NavState.current.active)
    }
}
