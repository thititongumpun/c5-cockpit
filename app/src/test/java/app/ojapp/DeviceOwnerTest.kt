package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceOwnerTest {
    @Test fun releaseBlockedByListsHiddenPackages() {
        assertEquals(listOf("b"), DeviceOwner.releaseBlockedBy(mapOf("a" to false, "b" to true)))
        assertTrue(DeviceOwner.releaseBlockedBy(mapOf("a" to false, "b" to false)).isEmpty())
    }

    @Test fun labelTexts() {
        assertEquals("ไม่ได้เป็น (ตั้งผ่านสาย / หน้าเว็บ)", DeviceOwner.label(false, 0))
        assertEquals("เป็นอยู่", DeviceOwner.label(true, 0))
        assertEquals("เป็นอยู่ · ซ่อนแผนที่เดิม 2 แอป", DeviceOwner.label(true, 2))
    }

    @Test fun nativeMapsList() {
        assertEquals(4, DeviceOwner.NATIVE_MAPS.size)
        assertTrue("com.astrob.turbodog" in DeviceOwner.NATIVE_MAPS)
    }
}
