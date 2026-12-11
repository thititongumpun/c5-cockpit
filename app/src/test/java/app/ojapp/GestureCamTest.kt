package app.ojapp

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import app.ojapp.GestureActions.Action as A

class GestureCamTest {
    @Test fun hvacRepeatInsideDebounceIsSuppressed() {
        assertFalse(GestureCam.isRepeat(null, 1000L))
        assertTrue(GestureCam.isRepeat(1000L, 1599L))
        assertFalse(GestureCam.isRepeat(1000L, 1600L))
    }

    @Test fun hudLabelOnlyForActionsWithoutOwnResult() {
        val ownResult = listOf(A.TEMP_DRV_UP, A.TEMP_DRV_DOWN, A.TEMP_PASS_UP, A.TEMP_PASS_DOWN, A.FAN_UP, A.FAN_DOWN,
            A.AC_TOGGLE, A.AUTO_TOGGLE, A.RECIRC_TOGGLE, A.NAV_HOME, A.GAUGE_MAP_TOGGLE, A.EV_TOGGLE, A.DMS_OFF,
            A.MEDIA_PLAY_PAUSE, A.MEDIA_NEXT, A.VOICE, A.NONE)
        ownResult.forEach { assertFalse(it.name, it in GestureCam.LABEL_ONLY) }
        assertTrue(A.HOME in GestureCam.LABEL_ONLY)
    }
}
