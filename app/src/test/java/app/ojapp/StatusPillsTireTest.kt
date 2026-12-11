package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Test

class StatusPillsTireTest {
    private val gray = 0xFF80868B.toInt(); private val green = 0xFF3DDC84.toInt(); private val red = 0xFFFF5252.toInt()
    @Test fun noData() = assertEquals(Triple("ลมยาง ไม่มีข้อมูล", gray, ""), StatusPills.tireLook(null))
    @Test fun normal() = assertEquals(Triple("ลมยางปกติ", green, ""), StatusPills.tireLook(0))
    @Test fun frontLeftRearLeft() = assertEquals(Triple("ลมยางเตือน ล้อ 1 3", red, "1 3"), StatusPills.tireLook(0b0101))
    @Test fun all() = assertEquals("1 2 3 4", StatusPills.tireLook(0b1111).third)
    @Test fun highBitIgnored() = assertEquals(Triple("ลมยางปกติ", green, ""), StatusPills.tireLook(0x10))
}
