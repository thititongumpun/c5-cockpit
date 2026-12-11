package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoLaunchTest {
    @Test fun appRowLabelFallsBackToPackage() {
        assertEquals("Spotify", AutoLaunch.appRowLabel("Spotify", "com.spotify.music"))
        assertEquals("com.x", AutoLaunch.appRowLabel("  ", "com.x"))
    }
    @Test fun encodesAndParsesPackageOrder() {
        val pkgs = listOf("com.spotify.music", "com.google.android.apps.maps", "org.videolan.vlc")
        val raw = AutoLaunch.encodePackages(pkgs)
        assertEquals("com.spotify.music,com.google.android.apps.maps,org.videolan.vlc", raw)
        assertEquals(pkgs, AutoLaunch.parsePackages(raw))
        assertEquals(emptyList<String>(), AutoLaunch.parsePackages(""))
        assertEquals(emptyList<String>(), AutoLaunch.parsePackages(null))
    }

    @Test fun doesNotTriggerMidDriveOrShortOff() {
        val gate = AutoLaunch.PowerGate(minOffMs = 60_000L)
        // Starting mid-drive: READY without prior car-off never triggers
        assertFalse(gate.onPower(2, 100_000L, enabled = true, hasApps = true))
        // Short car-off (<= 60 s) does not trigger
        assertFalse(gate.onPower(1, 200_000L, enabled = true, hasApps = true))
        assertFalse(gate.onPower(2, 260_000L, enabled = true, hasApps = true))
    }

    @Test fun triggersOnceAfterLongOff() {
        val gate = AutoLaunch.PowerGate(minOffMs = 60_000L)
        assertFalse(gate.onPower(1, 10_000L, enabled = true, hasApps = true))
        // Duplicate mode=1 keeps original off timestamp
        assertFalse(gate.onPower(1, 50_000L, enabled = true, hasApps = true))
        assertTrue(gate.onPower(2, 70_001L, enabled = true, hasApps = true))
        // Duplicate mode=2 does not re-trigger
        assertFalse(gate.onPower(2, 75_000L, enabled = true, hasApps = true))
    }

    @Test fun respectsEnabledAndHasApps() {
        val gate = AutoLaunch.PowerGate(minOffMs = 60_000L)
        gate.onPower(1, 1_000L, enabled = false, hasApps = true)
        assertFalse(gate.onPower(2, 100_000L, enabled = false, hasApps = true))

        gate.onPower(1, 200_000L, enabled = true, hasApps = false)
        assertFalse(gate.onPower(2, 300_000L, enabled = true, hasApps = false))
    }
    @Test fun lastAppIsKept_mapsGoesLast() {
        val maps = "com.google.android.apps.maps"
        assertEquals(listOf("a.music", "b.radio", maps), AutoLaunch.order(listOf(maps, "a.music", "b.radio")))
        assertEquals(listOf("a", "b"), AutoLaunch.order(listOf("a", "b")))
        assertEquals(maps, AutoLaunch.keep(AutoLaunch.order(listOf(maps, "a"))))
        assertEquals("app.morphe.android.apps.maps", AutoLaunch.keep(listOf("app.morphe.android.apps.maps")))
        assertEquals("b", AutoLaunch.keep(listOf("a", "b")))
        assertEquals("com.spotify.music", AutoLaunch.keep(listOf("com.spotify.music")))
        assertNull(AutoLaunch.keep(emptyList()))
    }

    @Test fun gateReportsHowLongTheCarWasOff() {
        val gate = AutoLaunch.PowerGate(minOffMs = 60_000L)
        gate.onPower(2, 5_000L, enabled = true, hasApps = true)
        assertNull(gate.lastOffMs) // fresh process: no car-off seen
        gate.onPower(1, 10_000L, enabled = true, hasApps = true)
        assertFalse(gate.onPower(2, 40_000L, enabled = true, hasApps = true))
        assertEquals(30_000L, gate.lastOffMs)
    }

    @Test fun persistedOffTimeDecidesAfterRestart() {
        val g = { AutoLaunch.PowerGate() }
        // wall now 1_000_000, off since 900_000 (100 s) -> launches, src prefs
        val old = g()
        assertTrue(old.onPower(2, 5_000L, true, true, persistedOffWall = 900_000L, wallNowMs = 1_000_000L, uptimeMs = 5_000L))
        assertEquals("prefs", old.lastSrc); assertEquals(100_000L, old.lastOffMs)
        val young = g()
        assertFalse(young.onPower(2, 5_000L, true, true, persistedOffWall = 970_000L, wallNowMs = 1_000_000L, uptimeMs = 5_000L))
        assertEquals("prefs", young.lastSrc)
    }

    @Test fun freshBootCountsAsStartButLongUptimeDoesNot() {
        val boot = AutoLaunch.PowerGate()
        assertTrue(boot.onPower(2, 60_000L, true, true, uptimeMs = 60_000L))
        assertEquals("boot", boot.lastSrc)
        val mid = AutoLaunch.PowerGate()
        assertFalse(mid.onPower(2, 600_000L, true, true, uptimeMs = 600_000L))
        assertNull(mid.lastSrc); assertNull(mid.lastOffMs)
        val mem = AutoLaunch.PowerGate()
        mem.onPower(1, 10_000L, true, true)
        assertTrue(mem.onPower(2, 80_000L, true, true, uptimeMs = 80_000L))
        assertEquals("mem", mem.lastSrc)
    }

    @Test fun appsSwitchWithoutAppsStaysQuiet() {
        val g = AutoLaunch.PowerGate()
        g.onPower(1, 10_000L, enabled = true, hasApps = false)
        assertFalse(g.onPower(2, 100_000L, enabled = true, hasApps = false))
        assertFalse(AutoLaunch.PowerGate().onPower(2, 60_000L, false, false, uptimeMs = 60_000L))
    }
    @Test fun repeatedBootWindowReadyStartsOnce() {
        val g = AutoLaunch.PowerGate()
        assertTrue(g.onPower(2, 40_000L, true, true, uptimeMs = 40_000L))
        assertFalse(g.onPower(2, 50_000L, true, true, uptimeMs = 50_000L))
        g.onPower(1, 400_000L, true, true) // next power cycle starts again
        assertTrue(g.onPower(2, 500_000L, true, true, uptimeMs = 500_000L))
    }
    @Test fun carOffBeforeFirstReadyAllowsRunButRepeatBlocked() {
        val g = AutoLaunch.PowerGate()
        g.onPower(1, 1_000L, true, true)
        assertTrue(g.onPower(2, 100_000L, true, true))
        assertFalse(g.onPower(2, 101_000L, true, true, uptimeMs = 101_000L))
    }
}
