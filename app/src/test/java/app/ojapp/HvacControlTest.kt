package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HvacControlTest {
    @Test fun nextTempStepsClampsAndRejectsInvalid() {
        assertNull(HvacControl.nextTemp(null, up = true))
        assertNull(HvacControl.nextTemp(-1, up = true))
        assertNull(HvacControl.nextTemp(17, up = false))
        // Up: 0..15 -> +1, 16 (31°C) -> null
        assertEquals(1, HvacControl.nextTemp(0, up = true))
        assertEquals(8, HvacControl.nextTemp(7, up = true))
        assertEquals(16, HvacControl.nextTemp(15, up = true))
        assertNull(HvacControl.nextTemp(16, up = true))
        // Down: 1..16 -> -1, 0 (15°C) -> null
        assertEquals(15, HvacControl.nextTemp(16, up = false))
        assertEquals(7, HvacControl.nextTemp(8, up = false))
        assertEquals(0, HvacControl.nextTemp(1, up = false))
        assertNull(HvacControl.nextTemp(0, up = false))
    }

    @Test fun nextFanStepsNeverWritesZeroAndRejectsInvalid() {
        assertNull(HvacControl.nextFan(null, up = true))
        assertNull(HvacControl.nextFan(-1, up = true))
        assertNull(HvacControl.nextFan(11, up = false))
        // Up from 0 (off) -> 1; 9 -> 10; 10 -> null
        assertEquals(1, HvacControl.nextFan(0, up = true))
        assertEquals(2, HvacControl.nextFan(1, up = true))
        assertEquals(10, HvacControl.nextFan(9, up = true))
        assertNull(HvacControl.nextFan(10, up = true))
        // Down at 0 or 1 -> null (never write 0); 2 -> 1; 10 -> 9
        assertNull(HvacControl.nextFan(0, up = false))
        assertNull(HvacControl.nextFan(1, up = false))
        assertEquals(1, HvacControl.nextFan(2, up = false))
        assertEquals(9, HvacControl.nextFan(10, up = false))
    }

    @Test fun recircTargetMapsInsideAndOutside() {
        assertEquals(2, HvacControl.recircTarget(0)) // inside -> write outside [2]
        assertEquals(1, HvacControl.recircTarget(1)) // outside -> write inside [1]
        assertEquals(1, HvacControl.recircTarget(2)) // outside -> write inside [1]
        assertNull(HvacControl.recircTarget(null))
        assertNull(HvacControl.recircTarget(-1))
        assertNull(HvacControl.recircTarget(3))
    }

    @Test fun acAndAutoTargetToggleAndRejectNull() {
        assertEquals(2, HvacControl.acTarget(1))
        assertEquals(1, HvacControl.acTarget(2))
        assertEquals(1, HvacControl.acTarget(0))
        assertNull(HvacControl.acTarget(null))

        assertEquals(2, HvacControl.autoTarget(1))
        assertEquals(1, HvacControl.autoTarget(2))
        assertEquals(1, HvacControl.autoTarget(0))
        assertNull(HvacControl.autoTarget(null))
    }

    @Test fun settleResolvesLagWithinWindowOnly() {
        assertNull(HvacControl.settle(null, HvacControl.Settle(5, 6, 1000L), 1200L))
        assertEquals(5, HvacControl.settle(5, null, 1200L))

        val up = HvacControl.Settle(from = 5, target = 6, atMs = 1000L)
        assertEquals(6, HvacControl.settle(5, up, 1400L))
        assertEquals(6, HvacControl.settle(6, up, 1400L))
        assertEquals(4, HvacControl.settle(4, up, 1400L))
        assertEquals(7, HvacControl.settle(7, up, 1400L))
        assertEquals(6, HvacControl.settle(5, up, 2499L))
        assertEquals(5, HvacControl.settle(5, up, 2500L))
        assertEquals(5, HvacControl.settle(5, up, 999L))

        val down = HvacControl.Settle(from = 8, target = 6, atMs = 1000L)
        assertEquals(6, HvacControl.settle(8, down, 1400L))
        assertEquals(6, HvacControl.settle(7, down, 1400L))
        assertEquals(6, HvacControl.settle(6, down, 1400L))
        assertEquals(9, HvacControl.settle(9, down, 1400L))
        assertEquals(5, HvacControl.settle(5, down, 1400L))

        val recircIn = HvacControl.Settle(from = 2, target = 0, atMs = 1000L)
        assertEquals(0, HvacControl.settle(2, recircIn, 1400L))
        assertEquals(0, HvacControl.settle(1, recircIn, 1400L))
        assertEquals(0, HvacControl.settle(0, recircIn, 1400L))
    }

    @Test fun readOkMatchesCarInfoBusGetMessages() {
        assertTrue(HvacControl.readOk("get 327690/10 = [5]"))
        assertTrue(HvacControl.readOk("get 327690/10 = none yet"))
        assertFalse(HvacControl.readOk("sent [1] to 327690/18"))
        assertFalse(HvacControl.readOk("timeout"))
    }

    @Test fun threeQuickTempUpSwipesWithStuckCacheStepUpward() {
        var mem: HvacControl.Settle? = null
        val written = ArrayList<Int>()
        for (t in longArrayOf(1000L, 1200L, 1400L)) {
            val settled = HvacControl.settle(5, mem, t)
            val target = HvacControl.nextTemp(settled, true)!!
            written += target
            mem = HvacControl.nextSettle(mem, settled!!, target, t)
        }
        assertEquals(listOf(6, 7, 8), written)
        assertEquals(HvacControl.Settle(5, 8, 1000L), mem)
        // after the window the entry restarts from the new read
        assertEquals(HvacControl.Settle(8, 9, 3000L), HvacControl.nextSettle(mem, 8, 9, 3000L))
    }

    @Test fun defrostGuardBlocksOnlyRecircInsideAndAcOff() {
        assertTrue(HvacControl.isDefrostBlocking(GestureActions.Action.RECIRC_TOGGLE, 1, 1))
        assertFalse(HvacControl.isDefrostBlocking(GestureActions.Action.RECIRC_TOGGLE, 2, 1))
        assertTrue(HvacControl.isDefrostBlocking(GestureActions.Action.AC_TOGGLE, 2, 1))
        assertFalse(HvacControl.isDefrostBlocking(GestureActions.Action.AC_TOGGLE, 1, 1))
        assertFalse(HvacControl.isDefrostBlocking(GestureActions.Action.RECIRC_TOGGLE, 1, 2))
        assertFalse(HvacControl.isDefrostBlocking(GestureActions.Action.AC_TOGGLE, 2, null))
    }

    @Test fun hudShowsLevelAndLimits() {
        assertEquals(HvacControl.Hud("พัดลม 3 / 10", 3, 10), HvacControl.hud(GestureActions.Action.FAN_UP, 3, false))
        assertEquals(HvacControl.Hud("พัดลม 10 / 10 · สูงสุด", 10, 10), HvacControl.hud(GestureActions.Action.FAN_UP, 10, true))
        assertEquals(HvacControl.Hud("พัดลม 1 / 10 · ต่ำสุด", 1, 10), HvacControl.hud(GestureActions.Action.FAN_DOWN, 1, true))
        assertEquals(HvacControl.Hud("พัดลม ปิด", 0, 10), HvacControl.hud(GestureActions.Action.FAN_DOWN, 0, true))
        assertEquals(HvacControl.Hud("คนขับ 24°C", 9, 16), HvacControl.hud(GestureActions.Action.TEMP_DRV_UP, 9, false))
        assertEquals(HvacControl.Hud("ผู้โดยสาร 15°C · ต่ำสุด", 0, 16), HvacControl.hud(GestureActions.Action.TEMP_PASS_DOWN, 0, true))
        assertEquals(HvacControl.Hud("คนขับ 31°C · สูงสุด", 16, 16), HvacControl.hud(GestureActions.Action.TEMP_DRV_UP, 16, true))
        assertEquals(HvacControl.Hud("คนขับ: ค่า 31"), HvacControl.hud(GestureActions.Action.TEMP_DRV_UP, 31, true)) // raw outside 0..16: no bar, no °C guess
        assertEquals(HvacControl.Hud("แอร์: อากาศภายใน"), HvacControl.hud(GestureActions.Action.RECIRC_TOGGLE, 1, false))
        assertEquals(HvacControl.Hud("แอร์: A/C ปิด"), HvacControl.hud(GestureActions.Action.AC_TOGGLE, 2, false))
    }

    @Test fun hudStatusTexts() {
        assertEquals("แอร์: รถยังไม่ READY", HvacControl.hudStatus("แอร์: skipped: not READY"))
        assertEquals("แอร์: รอสักครู่", HvacControl.hudStatus("แอร์: skipped: busy"))
        assertEquals("แอร์: ไล่ฝ้าเปิดอยู่ ไม่เปลี่ยน", HvacControl.hudStatus("แอร์: skipped: defrost"))
        assertEquals("แอร์: ไม่สำเร็จ", HvacControl.hudStatus("แอร์: bind failed"))
    }

    @Test fun directTargetWritesTheLevelOnce() {
        assertEquals(8, HvacControl.directTarget(GestureActions.Action.TEMP_DRV_DOWN, 10, 8)) // 25 -> 23 °C in one write
        assertEquals(16, HvacControl.directTarget(GestureActions.Action.TEMP_PASS_UP, 0, 16))
        assertEquals(7, HvacControl.directTarget(GestureActions.Action.FAN_UP, 3, 7))
        assertEquals(null, HvacControl.directTarget(GestureActions.Action.FAN_DOWN, 3, 0)) // fan never written 0
        assertEquals(null, HvacControl.directTarget(GestureActions.Action.TEMP_DRV_UP, 5, 17))
        assertEquals(null, HvacControl.directTarget(GestureActions.Action.TEMP_DRV_UP, 5, 5)) // already
        assertEquals(null, HvacControl.directTarget(GestureActions.Action.TEMP_DRV_UP, null, 5))
        assertEquals(null, HvacControl.directTarget(GestureActions.Action.AC_TOGGLE, 1, 2))
    }

    @Test fun rightHandDriveSeatIds() {
        assertEquals(13, HvacControl.CMD_TEMP_DRV_READ); assertEquals(78, HvacControl.CMD_TEMP_DRV_WRITE)
        assertEquals(10, HvacControl.CMD_TEMP_PASS_READ); assertEquals(76, HvacControl.CMD_TEMP_PASS_WRITE)
    }

    @Test fun passengerFollowsOnlyWhileSyncOn() {
        assertNull(HvacControl.passengerFollow(0, 10))
        assertNull(HvacControl.passengerFollow(null, 10))
        assertEquals(10, HvacControl.passengerFollow(1, 10))
        assertEquals(10, HvacControl.passengerFollow(2, 10))
        assertNull(HvacControl.passengerFollow(2, 17))
    }
}
