package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class NavStateTest {
    @Test fun rebindDropsOnlyMissingNavigation() {
        NavState.set(NavState.Snap(key = "auto", sub = "5 นาที · 950 ม."))
        NavState.reconcile(listOf("auto"))
        assertEquals("950 ม.", StatusPills.distanceText(NavState.current))
        NavState.reconcile(listOf("other"))
        assertNull(StatusPills.distanceText(NavState.current))
    }

    @Test fun clear_onlyRemovesMatchingKey() {
        NavState.set(NavState.Snap(key = "maps|1", title = "90 ม."))
        NavState.clear("other|2")
        assertEquals("90 ม.", NavState.current.title)
        NavState.clear("maps|1")
        assertFalse(NavState.current.active)
    }

    @Test fun sourceSwitch() {
        val sub = "36 นาที · 14 กม. · จะมาถึง 17:01 น."
        NavState.set(NavState.Snap(key = "phone", title = "200 ม.", sub = sub))
        NavState.set(NavState.Snap(key = "auto", title = "300 ม.", sub = sub))
        NavState.clear("phone")
        assertEquals("auto", NavState.current.key)
        assertEquals("14 กม.", StatusPills.distanceText(NavState.current))
        NavState.clear("auto")
        assertNull(StatusPills.distanceText(NavState.current))
    }
}
