package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CardTestTest {
    @Test fun start_sequence() {
        val s = TbtProto.start()
        assertEquals(listOf(208, 202, 209), s.map { it["CODE"] })
        assertEquals(1, s[1]["DATA"]); assertEquals(java.lang.Integer::class.java, s[1]["DATA"]!!.javaClass)
        assertEquals("""{"drive_way_enabled":false,"drive_way_size":0}""", s[0]["DATA"])
    }
    @Test fun teardown_sequence() {
        val t = TbtProto.teardown()
        assertEquals(listOf(208, 203, 209), t.map { it["CODE"] })
        assertEquals(setOf("CODE"), t[1].keys)
    }
    @Test fun isForeign() {
        assertFalse(TbtProto.isForeign("OJApp test")); assertFalse(TbtProto.isForeign("OJApp")); assertTrue(TbtProto.isForeign("ถนน")); assertTrue(TbtProto.isForeign(null))
    }
    @Test fun sentJson() = assertEquals("""{"time":1,"event":"sent","extras":{"CODE":203}}""", ProbeJson.sent(1, "{\"CODE\":203}"))

    @Test fun latchActive_edges() {
        assertTrue(CardTest.latchActive(true, 0, TbtProto.NEVER, 299_999))
        assertFalse(CardTest.latchActive(true, 0, TbtProto.NEVER, 300_000))
        assertFalse(CardTest.latchActive(false, 0, TbtProto.NEVER, 1))
        assertTrue(CardTest.latchActive(false, TbtProto.NEVER, 0, 9_999))
        assertFalse(CardTest.latchActive(false, TbtProto.NEVER, 0, 10_000))
        assertTrue(CardTest.latchActive(true, 0, 295_000, 300_000)) // recent foreign 201 keeps it active
    }
    @Test fun foreignActive_clearsExpiredLatch() {
        CardTest.foreignAt = TbtProto.NEVER; CardTest.foreignOpen = true; CardTest.foreignLastAt = TbtProto.NEVER
        assertFalse(CardTest.foreignActive()); assertFalse(CardTest.foreignOpen)
    }
}
