package app.ojapp

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupClusterMapTest {
    @Test fun disabledPreferenceKeepsNativeBoxMode() {
        val startup = StartupClusterMap()
        startup.start(enabled = false)
        assertNull(startup.onMeter(false, ownsBox = true))
    }

    @Test fun requestsFullOnceAfterOpeningOwnBox() {
        val startup = StartupClusterMap()
        startup.start(enabled = true)
        assertNull(startup.onMeter(null, ownsBox = true))
        val request = startup.onMeter(false, ownsBox = true)!!
        assertTrue(startup.isCurrent(request))
        assertNull(startup.onMeter(false, ownsBox = true))
        assertTrue(startup.isCurrent(request))
        assertNull(startup.onMeter(true, ownsBox = true))
        assertFalse(startup.isCurrent(request))
    }

    @Test fun alreadyFullOrForeignDoesNotRequestLater() {
        for ((mode, ownsBox) in listOf(true to true, false to false)) {
            val startup = StartupClusterMap()
            startup.start(enabled = true)
            assertNull(startup.onMeter(mode, ownsBox))
            assertNull(startup.onMeter(false, ownsBox = true))
        }
    }

    @Test fun teardownAndNewStartInvalidatePreviousRequest() {
        val startup = StartupClusterMap()
        startup.start(enabled = true)
        val request = startup.onMeter(false, ownsBox = true)!!
        startup.stop()
        assertFalse(startup.isCurrent(request))
        assertNull(startup.onMeter(false, ownsBox = true))
        startup.start(enabled = true)
        val next = startup.onMeter(false, ownsBox = true)!!
        assertFalse(startup.isCurrent(request))
        assertTrue(startup.isCurrent(next))
        startup.onMeter(null, ownsBox = true)
        assertFalse(startup.isCurrent(next))
    }
}
