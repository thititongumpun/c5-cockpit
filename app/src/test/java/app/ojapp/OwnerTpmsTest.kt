package app.ojapp

import app.ojapp.OwnerTpms.Res
import app.ojapp.OwnerTpms.Snap
import app.ojapp.OwnerTpms.Unit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnerTpmsTest {
    private val ok = """{"at":1765900000000,"online":true,"kpa":[250,251.5,null,240]}"""

    @Test fun parse_exactShape() {
        assertEquals(Snap(1765900000000, true, listOf(250.0, 251.5, null, 240.0)), OwnerTpms.parse(ok))
        assertEquals(null, OwnerTpms.parse("""{"at":1,"online":null,"kpa":[null,null,null,null]}""").online)
        assertEquals(false, OwnerTpms.parse("""{"at":1,"online":false,"kpa":[1,350,null,null]}""").online)
    }

    @Test fun parse_rejectsAnythingElse() {
        listOf(
            """{"at":"1765900000000","online":true,"kpa":[250,250,250,250]}""", // string time
            """{"at":1765900000000.5,"online":true,"kpa":[250,250,250,250]}""", // fractional time
            """{"at":0,"online":true,"kpa":[250,250,250,250]}""",
            """{"online":true,"kpa":[250,250,250,250]}""",
            """{"at":1,"kpa":[250,250,250,250]}""", // online must be present (null is allowed, missing is not)
            """{"at":1,"online":"true","kpa":[250,250,250,250]}""",
            """{"at":1,"online":1,"kpa":[250,250,250,250]}""",
            """{"at":1,"online":true,"kpa":[250,250,250]}""",
            """{"at":1,"online":true,"kpa":[250,250,250,250,250]}""",
            """{"at":1,"online":true,"kpa":[250,"250",250,250]}""",
            """{"at":1,"online":true,"kpa":[0,250,250,250]}""",
            """{"at":1,"online":true,"kpa":[351,250,250,250]}""",
            """{"at":1,"online":true,"kpa":[250,250,250,250],"temp":[1,2,3,4]}""", // extra key
            """[1]""", "", "nope",
        ).forEach { bad -> assertTrue(bad, runCatching { OwnerTpms.parse(bad) }.isFailure) }
    }

    @Test fun cache_roundTrips() {
        listOf(OwnerTpms.parse(ok), Snap(1, null, listOf(null, null, null, 350.0)), Snap(2, false, listOf(1.0, 2.5, 3.0, 4.0)))
            .forEach { assertEquals(it, OwnerTpms.parse(OwnerTpms.encode(it))) }
    }

    @Test fun result_byStatus() {
        assertTrue(OwnerTpms.result(200, ok) is Res.Ok)
        assertEquals(Res.None, OwnerTpms.result(404, null))
        assertTrue(OwnerTpms.result(200, "{}") is Res.Err)
        listOf(301, 302, 307, 401, 403, 500).forEach { assertTrue("$it", OwnerTpms.result(it, ok) is Res.Err) }
    }

    @Test fun endpoint_isOriginPathHttpsOnly() {
        assertEquals("https://w.example/owner/tpms", OwnerTpms.endpoint("https://w.example/upload"))
        assertEquals(null, OwnerTpms.endpoint("http://w.example/upload"))
        assertEquals(null, OwnerTpms.endpoint(""))
    }

    @Test fun units() {
        assertEquals("250 kPa", OwnerTpms.fmt(250.0, Unit.KPA))
        assertEquals("36 PSI", OwnerTpms.fmt(250.0, Unit.PSI))
        assertEquals("2.5 bar", OwnerTpms.fmt(250.0, Unit.BAR))
        assertEquals("ไม่มีข้อมูล", OwnerTpms.fmt(null, Unit.PSI))
        assertEquals(Unit.PSI, Unit.of("nope"))
    }
}
