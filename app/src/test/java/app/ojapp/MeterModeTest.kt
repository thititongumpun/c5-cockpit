package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Test

class MeterModeTest {
    @Test fun openFull() = assertEquals(true, MapSpikeService.meterMode(1, 1))
    @Test fun openBox() = assertEquals(false, MapSpikeService.meterMode(1, 2))
    @Test fun openWithoutAreaKeepsMode() = assertEquals(null, MapSpikeService.meterMode(1, null))
    @Test fun unknownAreaKeepsMode() = assertEquals(null, MapSpikeService.meterMode(1, 3))
    @Test fun closeKeepsMode() { assertEquals(null, MapSpikeService.meterMode(0, null)); assertEquals(null, MapSpikeService.meterMode(0, 1)) }
    @Test fun missingStatusKeepsMode() = assertEquals(null, MapSpikeService.meterMode(-1, 1))
}
