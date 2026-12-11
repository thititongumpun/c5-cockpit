package app.ojapp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
class TbtProtoTest {
    @Test fun homeAnswer_onlyWhenHomeSet() {
        assertEquals(mapOf("CODE" to 119, "DATA" to 19), TbtProto.homeAnswer("13.8,100.5"))
        org.junit.Assert.assertNull(TbtProto.homeAnswer(null))
    }
    @Test fun ownEcho_window() {
        assertEquals(true, TbtProto.isOwnEcho(1000, 1000)); assertEquals(true, TbtProto.isOwnEcho(3000, 1000))
        assertEquals(false, TbtProto.isOwnEcho(3001, 1000)); assertEquals(false, TbtProto.isOwnEcho(900, 1000))
        assertEquals(false, TbtProto.isOwnEcho(1000, TbtProto.NEVER))
    }
    @Test fun takeOwn_oneEchoPerSend() {
        TbtProto.noteSent(202, 1000, true); assertEquals(true, TbtProto.takeOwn(202, 1100)); assertEquals(null, TbtProto.takeOwn(202, 1200))
        TbtProto.noteSent(202, 10_000, false); assertEquals(false, TbtProto.takeOwn(202, 10_100))
        TbtProto.noteSent(202, 20_000, true); TbtProto.noteSent(202, 20_500, true)
        assertNotNull(TbtProto.takeOwn(202, 20_600)); assertNotNull(TbtProto.takeOwn(202, 20_700)); assertEquals(null, TbtProto.takeOwn(202, 20_800))
        TbtProto.noteSent(203, 30_000, true); assertEquals(null, TbtProto.takeOwn(202, 30_100)); assertEquals(null, TbtProto.takeOwn(203, 32_001))
        TbtProto.noteSent(202, 40_000, true); TbtProto.noteSent(202, 45_000, true)
        assertEquals(true, TbtProto.takeOwn(202, 45_100)); assertEquals(null, TbtProto.takeOwn(202, 45_200))
    }
    @Test fun takeOwn_gaugeBoxCodesIsolated() {
        TbtProto.noteSent(202, 60_000, true); TbtProto.noteSent(205, 60_010, true); TbtProto.noteSent(207, 60_310, true)
        assertEquals(true, TbtProto.takeOwn(205, 60_050)); assertEquals(null, TbtProto.takeOwn(205, 60_060))
        assertEquals(true, TbtProto.takeOwn(207, 60_350)); assertEquals(null, TbtProto.takeOwn(207, 60_360))
        assertEquals(true, TbtProto.takeOwn(202, 60_400)); assertEquals(null, TbtProto.takeOwn(202, 60_410))
    }
    @Test fun frame201_types() {
        val f = TbtProto.frame201(3, 150, 10, 14000, 2160, 14000, 1_795_262_160L, TbtProto.MARK, "ถนน")
        assertEquals(java.lang.Long::class.java, f["ARRIVE_TIME"]!!.javaClass)
        assertEquals(1_795_262_160L, f["ARRIVE_TIME"])
        listOf("CODE", "TURN_TYPE", "TURN_DIST", "TURN_TIME", "REMAINING_DIST", "REMAINING_TIME", "TOTAL_DIST").forEach { assertEquals(it, java.lang.Integer::class.java, f[it]!!.javaClass) }
        assertEquals(10, f["TURN_TIME"]); assertEquals(2160, f["REMAINING_TIME"]); assertEquals("OJApp", f["CURRENT_ROAD"]); assertEquals("ถนน", f["NEXT_ROAD"])
    }
}
