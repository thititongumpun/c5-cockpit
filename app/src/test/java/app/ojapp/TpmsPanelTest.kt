package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TpmsPanelTest {
    private val snap = OwnerTpms.Snap(1_000_000L, true, listOf(230.0, 231.0, null, 228.0))
    private val other = OwnerTpms.Snap(2_000_000L, false, listOf(200.0, 200.0, 200.0, 200.0))
    private val err = OwnerTpms.Res.Err("เชื่อมต่อไม่ได้")

    @Test fun carWarningComesOnlyFromTheMask() {
        assertEquals(TpmsPanel.Oem.NONE, TpmsPanel.oem(null))
        assertEquals("ยังไม่มีสัญญาณจากรถ", TpmsPanel.oemText(null)) // null is "no data", never "normal"
        assertEquals("ปกติทั้ง 4 ล้อ", TpmsPanel.oemText(0))
        assertEquals("เตือนทั้ง 4 ล้อ", TpmsPanel.oemText(15))
        assertEquals("เตือน หน้าซ้าย · หลังขวา", TpmsPanel.oemText(0b1001))
        assertTrue(TpmsPanel.warned(0b0100, 2)); assertFalse(TpmsPanel.warned(0b0100, 1)); assertFalse(TpmsPanel.warned(null, 0))
    }

    @Test fun freshFetchWinsElseCache() {
        assertEquals(other, TpmsPanel.shown(snap, OwnerTpms.Res.Ok(other)))
        assertEquals(snap, TpmsPanel.shown(snap, err))
        assertEquals(snap, TpmsPanel.shown(snap, null))
        assertNull(TpmsPanel.shown(null, OwnerTpms.Res.None))
    }

    @Test fun everyFetchState() {
        assertEquals("กำลังดึงข้อมูล…", TpmsPanel.status(false, null))
        assertEquals("ยังไม่มีข้อมูลลมยางจาก Carlinko", TpmsPanel.status(false, OwnerTpms.Res.None))
        assertEquals("ดึงข้อมูลไม่ได้: เชื่อมต่อไม่ได้", TpmsPanel.status(false, err))
        assertTrue("ค่าที่เก็บไว้" in TpmsPanel.status(true, null))
        assertTrue("ค่าที่เก็บไว้" in TpmsPanel.status(true, OwnerTpms.Res.None))
        assertTrue("ค่าที่เก็บไว้" in TpmsPanel.status(true, err))
        assertEquals("ดึงจากเซิร์ฟเวอร์แล้ว", TpmsPanel.status(true, OwnerTpms.Res.Ok(snap)))
    }

    @Test fun valuesAndMissingWheel() {
        assertEquals("33" to "PSI", TpmsPanel.value(230.0, OwnerTpms.Unit.PSI))
        assertEquals("2.3" to "bar", TpmsPanel.value(230.0, OwnerTpms.Unit.BAR))
        assertEquals("—" to "ไม่มีข้อมูล", TpmsPanel.value(snap.kpa[2], OwnerTpms.Unit.KPA))
    }

    @Test fun haStateTimeNeverClaimsAMeasurement() {
        val t = { _: Long -> "17 ธ.ค. 20:00" }
        assertEquals("17 ธ.ค. 20:00 · 12 นาทีที่แล้ว", TpmsPanel.haTime(0, 12 * 60_000L, t))
        assertEquals("17 ธ.ค. 20:00 · ล้ำหน้านาฬิการถ", TpmsPanel.haTime(10 * 60_000L, 0, t))
        assertTrue(TpmsPanel.stale(snap, snap.at + OwnerTpms.STALE_MS + 1)); assertFalse(TpmsPanel.stale(snap, snap.at + 1))
        val all = listOf(TpmsPanel.haTime(0, 5, t), TpmsPanel.link(true), TpmsPanel.link(null), TpmsPanel.status(true, null)) +
            java.io.File("src/main/java/app/ojapp/TpmsPanel.kt").readText()
        all.forEach { assertFalse(it, "วัดเมื่อ" in it) }
    }
}
