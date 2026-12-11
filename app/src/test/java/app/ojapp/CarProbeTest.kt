package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CarProbeTest {
    @Test fun idsAreUniqueAndKeepTheControls() {
        assertEquals(CarValueProbe.IDS.size, CarValueProbe.IDS.toSet().size)
        assertTrue(CarValueProbe.IDS.contains(327682 to 44))
        assertTrue(CarValueProbe.IDS.contains(327684 to 110))
    }
}
