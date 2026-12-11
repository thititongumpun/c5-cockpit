package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import app.ojapp.GestureActions.Action as A

class GestureActionsTest {
    @Test fun decodeValidAndInvalidCodes() {
        assertEquals(12, GestureActions.CODES.size)
        assertEquals(2 to 0, GestureActions.decode(200))
        assertEquals(2 to 2, GestureActions.decode(202))
        assertEquals(3 to 3, GestureActions.decode(303))
        assertEquals(4 to 1, GestureActions.decode(401))
        for (bad in listOf(-1, 0, 100, 199, 204, 299, 304, 404, 500)) {
            assertNull("expected null for $bad", GestureActions.decode(bad))
        }
    }

    @Test fun defaultIsNoneEverywhere() {
        for (code in GestureActions.CODES) assertEquals(GestureActions.Action.NONE, GestureActions.default(code))
        assertEquals(GestureActions.Action.NONE, GestureActions.default(999))
    }

    @Test fun parseAndEncodeRoundTripAndIgnoreUnknown() {
        val def = GestureActions.parse(null)
        assertEquals(GestureActions.Action.NONE, def[202])
        assertEquals(GestureActions.Action.NONE, def[303])
        assertEquals("", GestureActions.encode(def))

        val custom = GestureActions.parse("202=CAMERA_360,303=FAN_UP,300=TEMP_PASS_UP,999=FAN_UP,301=BOGUS,bad")
        assertEquals(GestureActions.Action.CAMERA_360, custom[202])
        assertEquals(GestureActions.Action.FAN_UP, custom[303])
        assertEquals(GestureActions.Action.TEMP_PASS_UP, custom[300])
        assertEquals(GestureActions.Action.NONE, custom[301])

        val encoded = GestureActions.encode(custom)
        assertEquals(custom, GestureActions.parse(encoded))
        assertTrue(encoded.contains("202=CAMERA_360"))
        assertTrue(encoded.contains("303=FAN_UP"))
    }

    @Test fun warningsOnlyOnCarGestures() {
        assertNotNull(GestureActions.warning(200))
        assertNull(GestureActions.warning(201))
        assertEquals("คนขับ +1°C", GestureActions.shortLabel(GestureActions.Action.TEMP_DRV_UP))
        assertEquals("พัดลม −1", GestureActions.shortLabel(GestureActions.Action.FAN_DOWN))
        for (c in listOf(202, 203, 300, 301, 302, 303, 400, 401, 402, 403)) {
            assertNull("expected no warning for $c", GestureActions.warning(c))
        }
    }

    @Test fun holdCodesAreNamedButNotAssignable() {
        assertEquals("2 นิ้ว ค้าง", GestureActions.gestureLabel(204))
        assertEquals("3 นิ้ว ค้าง", GestureActions.gestureLabel(304))
        assertEquals("205", GestureActions.gestureLabel(205))
        assertNull(GestureActions.decode(204))
        assertEquals(GestureActions.Action.NONE, GestureActions.actionFor(GestureActions.parse("204=CAMERA_360"), 204))
    }

    @Test
    fun hold205LogsAsNoneAndIsNotASwipe() {
        assertEquals(null, GestureActions.decode(GestureActions.HOLD_2_EDIT))
        assertEquals(GestureActions.Action.NONE, GestureActions.actionFor(GestureActions.parse(null), 205))
    }

    @Test fun newActionsRoundTrip() {
        val m = GestureActions.parse(GestureActions.encode(mapOf(303 to GestureActions.Action.HOME, 302 to GestureActions.Action.MEDIA_NEXT)))
        assertEquals(GestureActions.Action.HOME, m[303])
        assertEquals(GestureActions.Action.MEDIA_NEXT, m[302])
        assertEquals(GestureActions.Action.FAN_DOWN, GestureActions.parse("202=FAN_DOWN")[202])
    }

    @Test fun isHvacOnlyForAirActions() {
        val air = setOf(A.TEMP_DRV_UP, A.TEMP_DRV_DOWN, A.TEMP_PASS_UP, A.TEMP_PASS_DOWN, A.FAN_UP, A.FAN_DOWN, A.AC_TOGGLE, A.AUTO_TOGGLE, A.RECIRC_TOGGLE)
        for (x in A.entries) assertEquals(x.name, x in air, GestureActions.isHvac(x))
    }

    @Test fun shortLabelsAreShort() {
        for (x in GestureActions.Action.entries) assertTrue(x.name, GestureActions.shortLabel(x).length <= 17) // 17 = existing DOCK_TOGGLE label
    }
}
