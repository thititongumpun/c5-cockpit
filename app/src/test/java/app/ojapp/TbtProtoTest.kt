package app.ojapp
import org.junit.Assert.assertEquals
import org.junit.Test
class TbtProtoTest {
    @Test fun homeAnswer_onlyWhenHomeSet() {
        assertEquals(mapOf("CODE" to 119, "DATA" to 19), TbtProto.homeAnswer("13.8,100.5"))
        org.junit.Assert.assertNull(TbtProto.homeAnswer(null))
    }
    @Test fun marked_everyFrameButThe201() {
        (TbtProto.start() + TbtProto.teardown() + listOf(mapOf("CODE" to 205), mapOf("CODE" to 207), TbtProto.homeAnswer("1,2")!!)).forEach {
            assertEquals(it + (TbtProto.OWN to true), TbtProto.marked(it, true)); assertEquals(false, TbtProto.marked(it, false)[TbtProto.OWN])
        }
        val turn = TbtProto.frame201(3, 150, 10, 1, 1, 1, 1L, TbtProto.MARK, "")
        assertEquals(turn, TbtProto.marked(turn, false)) // known by CURRENT_ROAD
    }
    @Test fun frame201_types() {
        val f = TbtProto.frame201(3, 150, 10, 14000, 2160, 14000, 1_795_262_160L, TbtProto.MARK, "ถนน")
        assertEquals(java.lang.Long::class.java, f["ARRIVE_TIME"]!!.javaClass)
        assertEquals(1_795_262_160L, f["ARRIVE_TIME"])
        listOf("CODE", "TURN_TYPE", "TURN_DIST", "TURN_TIME", "REMAINING_DIST", "REMAINING_TIME", "TOTAL_DIST").forEach { assertEquals(it, java.lang.Integer::class.java, f[it]!!.javaClass) }
        assertEquals(10, f["TURN_TIME"]); assertEquals(2160, f["REMAINING_TIME"]); assertEquals("OJApp", f["CURRENT_ROAD"]); assertEquals("ถนน", f["NEXT_ROAD"])
    }
}
