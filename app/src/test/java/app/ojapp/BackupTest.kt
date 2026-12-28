package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class BackupTest {
    @Test fun roundTripKeepsTypes() {
        val prefs = mapOf("b" to true, "i" to 7, "l" to 9_000_000_000L, "f" to 1.5f, "s" to "x", "ss" to setOf("a", "b"))
        val d = Backup.decode(Backup.encode(prefs, mapOf("history" to "[]"), 42L))!!
        assertEquals(42L, d.at)
        assertEquals(prefs, d.prefs)
        assertEquals(mapOf<String, Any>("history" to "[]"), d.trips)
    }

    @Test fun excludedKeysDroppedBothWays() {
        val s = Backup.encode(mapOf("home" to "1,2", "serviceMode" to true, "bubbleX2" to 5), emptyMap<String, Any>(), 1L)
        assertFalse(s.contains("serviceMode")); assertFalse(s.contains("bubbleX2"))
        val raw = """{"v":1,"at":1,"prefs":{"home":{"t":"s","v":"1,2"},"serviceMode":{"t":"b","v":true}},"trips":{}}"""
        assertEquals(setOf("home"), Backup.decode(raw)!!.prefs.keys)
    }

    @Test fun parkingConsentAndQueuedLinksNeverLeaveTheCar() {
        val s = Backup.encode(mapOf("home" to "1,2", "tgNotify" to true, "tgParking" to true, "tgOutbox" to "[\"x https://maps.google.com/?q=1,2\"]", "tgParkScrub" to true), emptyMap<String, Any>(), 1L)
        assertFalse(s.contains("tgParking")); assertFalse(s.contains("tgOutbox")); assertFalse(s.contains("tgParkScrub")); assertFalse(s.contains("maps.google"))
        // an older backup that still carries them restores only the ordinary settings
        val raw = """{"v":1,"at":1,"prefs":{"home":{"t":"s","v":"1,2"},"tgNotify":{"t":"b","v":true},"tgParking":{"t":"b","v":true},"tgOutbox":{"t":"s","v":"[\"ทริป · จอด https://maps.google.com/?q=13.7,100.5\"]"}},"trips":{}}"""
        assertEquals(mapOf<String, Any>("home" to "1,2", "tgNotify" to true), Backup.decode(raw)!!.prefs)
    }

    @Test fun malformedIsNull() {
        assertNull(Backup.decode("nope"))
        assertNull(Backup.decode("""{"v":1,"at":1,"prefs":{"k":{"t":"zz","v":1}},"trips":{}}"""))
    }

    @Test fun otherVersionIsNull() {
        assertNull(Backup.decode("""{"v":2,"at":1,"prefs":{},"trips":{}}"""))
        assertNotNull(Backup.decode("""{"v":1,"at":1,"prefs":{},"trips":{}}"""))
    }

    private val day = 24 * 3_600_000L
    private fun act(at: Long, code: Int?, has: Boolean = false) = Backup.startAction(at, 100 * day, code, has)

    @Test fun neverBackedUp404Uploads() = assertEquals(Backup.Action.UPLOAD, act(0, 404))
    @Test fun neverBackedUp200AsksRestore() = assertEquals(Backup.Action.ASK_RESTORE, act(0, 200, true))
    @Test fun neverBackedUpErrorDoesNothing() {
        for (c in listOf(-1, 500, 401)) assertEquals(Backup.Action.NONE, act(0, c))
        assertEquals(Backup.Action.NONE, act(0, 200, false)) // 200 with a malformed body
    }
    @Test fun staleBackupUploads() = assertEquals(Backup.Action.UPLOAD, act(92 * day, null))
    @Test fun freshBackupDoesNothing() = assertEquals(Backup.Action.NONE, act(99 * day, null))
}
