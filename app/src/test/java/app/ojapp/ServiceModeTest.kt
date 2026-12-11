package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ServiceModeTest {
    @Test fun snapshotRoundTrip() {
        val s = ServiceMode.Snapshot(true, false, true, false, true, false, true, false, true, false)
        assertEquals(s, ServiceMode.Snapshot.fromJson(s.toJson()))
        val v = s.copy(voiceKey = true)
        assertEquals(v, ServiceMode.Snapshot.fromJson(v.toJson()))
        val m = s.copy(mapsHidden = true)
        assertEquals(m, ServiceMode.Snapshot.fromJson(m.toJson()))
    }

    @Test fun voiceKeyTogglesOnlyOnShortRelease() {
        assertEquals(true, VoiceKey.toggles(6, 3))
        assertEquals(false, VoiceKey.toggles(6, 0)) // press
        assertEquals(false, VoiceKey.toggles(6, 1)) // long press stays the car's
        assertEquals(false, VoiceKey.toggles(6, 4))
        assertEquals(false, VoiceKey.toggles(19, 3))
    }

    @Test fun malformedSnapshotIsNull() {
        assertNull(ServiceMode.Snapshot.fromJson("not json"))
        assertNull(ServiceMode.Snapshot.fromJson(null))
    }

    @Test fun freeformRestoreNeverSavedTouchesNothing() {
        assertEquals(emptyList<Pair<String, Int?>>(), ServiceMode.freeformRestore(null))
    }

    @Test fun freeformRestoreAbsentBecomesNull() {
        val r = ServiceMode.freeformRestore(listOf(1, 0, -1))
        assertEquals(listOf(1, 0, null), r.map { it.second })
    }

    @Test fun withoutServiceRemovesOnlyOurs() {
        assertEquals("com.x/.S", ServiceMode.withoutService("com.x/.S:app.ojapp/app.ojapp.LauncherTapService"))
        assertEquals("", ServiceMode.withoutService("app.ojapp/app.ojapp.LauncherTapService"))
        assertNull(ServiceMode.withoutService("com.x/.S"))
    }

}
