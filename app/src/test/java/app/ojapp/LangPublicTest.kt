package app.ojapp

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

/** English side of the pure texts that build something (dates, tile text, climate, durations); the Thai side is in each class's own test. */
class LangPublicTest {
    private fun inEnglish(block: () -> Unit) {
        val was = Locale.getDefault()
        try { Locale.setDefault(Locale.ENGLISH); block() } finally { Locale.setDefault(was) }
    }

    @Test fun dates() = inEnglish {
        assertEquals("25 Nov 2026", OfflineMap.thaiDate("thailand-20261125-z13.pmtiles"))
        assertEquals("5 Jan 2027", AppStore.thaiDate("2027-01-05"))
    }

    @Test fun gestureTiles() = inEnglish {
        assertEquals("Driver +1°C", GestureActions.shortLabel(GestureActions.Action.TEMP_DRV_UP))
        assertEquals("Passenger −1°C", GestureActions.shortLabel(GestureActions.Action.TEMP_PASS_DOWN))
        assertEquals("Fan −1", GestureActions.shortLabel(GestureActions.Action.FAN_DOWN))
        assertEquals("360 camera", GestureActions.shortLabel(GestureActions.Action.CAMERA_360))
        assertEquals("2 fingers hold", GestureActions.gestureLabel(204))
    }

    @Test fun climate() = inEnglish {
        assertEquals(HvacControl.Hud("Fan 10 / 10 · max", 10, 10), HvacControl.hud(GestureActions.Action.FAN_UP, 10, true))
        assertEquals(HvacControl.Hud("Driver 15°C · min", 0, 16), HvacControl.hud(GestureActions.Action.TEMP_DRV_DOWN, 0, true))
        assertEquals("Climate: please wait", HvacControl.hudStatus("busy"))
    }

    @Test fun joinedTexts() = inEnglish {
        val secs = MutableList(5) { 0 }.also { it[FlowTimeline.REGEN] = 402; it[FlowTimeline.COAST] = 180; it[FlowTimeline.STOP] = 5 }
        assertEquals("regen 6 min 42 s · coasting 3 min · stopped 5 s", FlowTimeline.summary(secs))
        assertEquals("450 m", RouteLine.distText(450))
        assertEquals("1.8 km", RouteLine.distText(1800))
        assertEquals("New route +8 min · −3% battery", RouteLine.impactText(8, -3))
        assertEquals("On · 2 stock map apps hidden", DeviceOwner.label(true, 2))
        assertEquals("Wi-Fi connected", StatusPills.wifiLook(true, "").first)
        assertEquals("Wi-Fi Home: could not connect: could not get an IP address · signal -80 dBm weak · Android pauses this network for ~5 min",
            WifiWatch.failText("Home", android.net.wifi.WifiManager.STATUS_SUGGESTION_CONNECTION_FAILURE_IP_PROVISIONING, -80))
    }
}
