package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Test

class CarPanelGuardTest {
    private fun d(b: Boolean?, a: Boolean?, c9b: Int? = null, c9a: Int? = null) = CarPanelGuard.shouldClose(b, a, c9b, c9a)

    @Test fun closesOnlyWhenItAppearedBecauseOfUs() {
        assertEquals(true, d(false, true))
        assertEquals(false, d(false, false))
        assertEquals(false, d(true, true)) // the owner opened it
        assertEquals(false, d(true, false))
    }

    @Test fun unknownWindowsFallBackToCmd9() {
        assertEquals(true, d(null, null, 0, 1))
        assertEquals(false, d(null, null, 1, 1))
        assertEquals(false, d(null, null, 0, 0))
        assertEquals(false, d(null, null, null, null))
        assertEquals(true, d(false, null, 0, 1))
        assertEquals(true, d(false, false, 2, 1)) // window list missed the overlay, cmd 9 caught it
        assertEquals(false, d(true, false, 0, 1)) // owner had it open
    }

    @Test fun cmd9ChecksBitZero() {
        assertEquals(true, d(false, false, 2, 3)) // bit 0 flipped 0 -> 1 (row1 + another bit)
        assertEquals(false, d(false, false, 3, 1)) // bit 0 was already 1 (panel already active)
        assertEquals(false, d(false, false, 0, 2)) // bit 0 stayed 0 (hide)
    }

    @Test fun usesCloseHvacBtNeverLatchingClosePanel() {
        assertEquals("com.desaysv.svhvac.CLOSE_HVAC_BT", CarPanelGuard.TYPE_CLOSE)
        assertEquals("com.desaysv.svhvac.OPEN_PANEL", CarPanelGuard.TYPE_OPEN)
    }

    @Test fun healRunsOnceOnlyWhenReadyAndNotYetHealed() {
        assertEquals(false, CarPanelGuard.needsHeal(power = 0, healed = false, healing = false))
        assertEquals(false, CarPanelGuard.needsHeal(power = 1, healed = false, healing = false))
        assertEquals(false, CarPanelGuard.needsHeal(power = null, healed = false, healing = false))
        assertEquals(true, CarPanelGuard.needsHeal(power = 2, healed = false, healing = false))
        assertEquals(false, CarPanelGuard.needsHeal(power = 2, healed = true, healing = false))
        assertEquals(false, CarPanelGuard.needsHeal(power = 2, healed = false, healing = true))
    }
}
