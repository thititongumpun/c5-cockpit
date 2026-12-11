package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JunctionMapTest {
    @Test fun workerQuery_passesOnlyWhatMapHtmlBuilds() {
        assertEquals("lat=13.806333&lon=100.500000&z=18&w=640&h=640&night=1", JunctionMap.workerQuery("13.806333", "100.500000", "18", "1"))
        assertEquals("lat=13.8&lon=100.5&z=17&w=640&h=640&night=0", JunctionMap.workerQuery("13.8", "100.5", "17", "0"))
        assertNull(JunctionMap.workerQuery(null, "100.5", "18", "0"))
        assertNull(JunctionMap.workerQuery("13", "100.5", "18", "0"))            // map.html always sends decimals
        assertNull(JunctionMap.workerQuery("13.8&key=x", "100.5", "18", "0"))   // nothing can be smuggled into the Worker query
        assertNull(JunctionMap.workerQuery("13.8", "100.5", "14", "0"))
        assertNull(JunctionMap.workerQuery("13.8", "100.5", "21", "0"))
        assertNull(JunctionMap.workerQuery("13.8", "100.5", "18", "2"))
        assertNull(JunctionMap.workerQuery("13.8", "100.5", "18", null))
    }

    @Test fun usable_onlyA200Image_elseThePageFallsBackToTiles() {
        assertTrue(JunctionMap.usable(200, "image/png"))
        assertFalse(JunctionMap.usable(429, "application/json")) // daily cap
        assertFalse(JunctionMap.usable(502, "application/json")) // Google refused / API not enabled
        assertFalse(JunctionMap.usable(200, "application/json"))
        assertFalse(JunctionMap.usable(200, null))
    }
}
