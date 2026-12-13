package app.ojapp

import app.ojapp.OwnDock.Item
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OwnDockTest {
    @Test fun targetMissingIsNull() {
        assertNull(OwnDock.target(Item.CARPLAY, emptySet()))
        assertNull(OwnDock.target(Item.NAVI, emptySet()))
        assertNull(OwnDock.target(Item.MUSIC, setOf("x.music"), null))
        assertNull(OwnDock.target(Item.PHONE, emptySet()))
    }

    @Test fun targetInstalled() {
        assertEquals("home", OwnDock.target(Item.HOME, emptySet()))
        assertEquals("com.desaysv.svlinkset", OwnDock.target(Item.CARPLAY, setOf("com.desaysv.svlinkset")))
        assertEquals("app.morphe.android.apps.maps", OwnDock.target(Item.NAVI, setOf("com.google.android.apps.maps", "app.morphe.android.apps.maps")))
        assertEquals("x.music", OwnDock.target(Item.MUSIC, setOf("x.music"), "x.music"))
        val both = setOf("app.morphe.android.apps.maps", "app.morphe.android.apps.maps.automotive")
        assertEquals("app.morphe.android.apps.maps.automotive", OwnDock.target(Item.NAVI, both, mapsAuto = true))
        assertEquals("app.morphe.android.apps.maps", OwnDock.target(Item.NAVI, both))
    }

    @Test fun tempTextRange() {
        assertEquals("15\u00b0", OwnDock.tempText(0))
        assertEquals("31\u00b0", OwnDock.tempText(16))
    }

    @Test fun tempTextUnknown() {
        assertEquals("\u2014", OwnDock.tempText(null))
        assertEquals("\u2014", OwnDock.tempText(17))
    }
}
