package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StatusPillsPressureTest {
    private val now = 10_000_000_000L
    private fun snap(ageMs: Long, vararg kpa: Double?) = OwnerTpms.Snap(now - ageMs, true, kpa.toList())
    private val green = 0xFF3DDC84.toInt()  // StatusPills GREEN: latest, fetched OK
    private val white = 0xFFFFFFFF.toInt()  // anything not proven latest
    private fun look(s: OwnerTpms.Snap?, failed: Boolean = false, verified: Boolean = true, u: OwnerTpms.Unit = OwnerTpms.Unit.PSI) =
        StatusPills.pressureLook(s, u, now, failed, verified)

    @Test fun frontAboveRear_inTheChosenUnit() {
        val p = look(snap(60_000, 230.0, 231.0, 220.0, 221.0), u = OwnerTpms.Unit.KPA)
        assertEquals("230 231\n220 221", p.grid)
        assertEquals("kPa", p.note)
        assertEquals(green, p.color)
        assertEquals("ลมยาง หน้า 230 231 หลัง 220 221 kPa", p.desc)
        assertEquals("33 34\n32 32", look(snap(0, 230.0, 231.0, 220.0, 221.0)).grid)
    }

    @Test fun missingWheel_isADash() {
        assertEquals("33 —\n32 32", look(snap(0, 230.0, null, 220.0, 221.0)).grid)
    }

    @Test fun olderThanAnHour_isWhiteWithNoOldWord() {
        val p = look(snap(OwnerTpms.STALE_MS + 1, 230.0, 231.0, 220.0, 221.0))
        assertEquals(OwnerTpms.STALE_MS, 3_600_000L)
        assertEquals("PSI", p.note)
        assertFalse((p.grid + p.note).contains("เก่า"))
        assertEquals(white, p.color)
        assertTrue(p.desc.endsWith("ข้อมูลเก่า"))  // spoken age stays
        assertEquals(green, look(snap(OwnerTpms.STALE_MS, 230.0, 231.0, 220.0, 221.0)).color)
    }

    @Test fun cachedButNotYetFetched_isWhite() {
        val p = look(snap(0, 230.0, 231.0, 220.0, 221.0), verified = false)
        assertEquals(white, p.color)
        assertEquals("PSI", p.note)
    }

    @Test fun failedFetch_keepsTheCacheButSaysSo() {
        val p = look(snap(0, 230.0, 231.0, 220.0, 221.0), failed = true)
        assertEquals("33 34\n32 32", p.grid)
        assertEquals("PSI ดึงไม่ได้", p.note)
        assertEquals(white, p.color)
    }

    @Test fun failedAndOld_saysFailedNotOld() {
        val p = look(snap(3 * 86_400_000L, 230.0, 231.0, 220.0, 221.0), failed = true)
        assertEquals("PSI ดึงไม่ได้", p.note)
        assertEquals(white, p.color)
        assertTrue(p.desc.endsWith("ข้อมูลเก่า ดึงไม่ได้"))
    }

    @Test fun noCache_saysMissingOrFailed() {
        val none = look(null)
        assertEquals("— —\n— —", none.grid)
        assertEquals("ลมยาง ไม่มีข้อมูล", none.note)
        assertEquals(white, none.color)
        assertEquals("ลมยาง ดึงไม่ได้", look(null, failed = true).note)
    }

    @Test fun colourNeverDependsOnPressure() {
        assertEquals(green, look(snap(0, 100.0, 100.0, 100.0, 100.0)).color)
        assertEquals(green, look(snap(0, 400.0, 400.0, 400.0, 400.0)).color)
    }

    @Test fun futureTimeIsNotCurrent() {
        val p = look(snap(-120000L, 230.0, 231.0, 220.0, 221.0))
        assertEquals(white, p.color)
        assertEquals("PSI เช็กเวลา", p.note)
    }

    @Test fun missingSnapshotDoesNotPassOffTheCacheAsCurrent() {
        assertTrue(StatusPills.fetchFailed(OwnerTpms.Res.None, hasCache = true))
        assertFalse(StatusPills.fetchFailed(OwnerTpms.Res.None, hasCache = false))
    }
}
