package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhoneShareTest {
    private val now = 1_800_000_000_000L
    private fun body(id: String = "a1b2c3d4", ts: Long = now - 60_000, placeId: String? = "ChIJabc") =
        """{"id":"$id","ts":$ts,"name":"ตลาดตัวอย่าง","addr":"ถ. ทดสอบ","lat":13.9,"lon":100.45,""" +
            (if (placeId == null) "\"placeId\":null" else "\"placeId\":\"$placeId\"") + ""","src":"google","text":"x"}"""

    @Test fun fresh_newId() {
        val s = PhoneShare.fresh(body(), "old", now)!!
        assertEquals("a1b2c3d4", s.id)
        assertEquals("ตลาดตัวอย่าง", s.name)
        assertEquals("ถ. ทดสอบ", s.addr)
        assertEquals(13.9, s.lat, 0.0)
        assertEquals("ChIJabc", s.placeId)
        assertEquals("first poll, nothing seen yet", "a1b2c3d4", PhoneShare.fresh(body(), null, now)?.id)
    }

    @Test fun fresh_sameIdTooOldBadJsonEmpty() {
        assertNull(PhoneShare.fresh(body(), "a1b2c3d4", now))
        assertNull(PhoneShare.fresh(body(ts = now - PhoneShare.MAX_AGE_MS), null, now))
        assertEquals("29 min old still asked", "a1b2c3d4", PhoneShare.fresh(body(ts = now - 29 * 60_000), null, now)?.id)
        assertNull(PhoneShare.fresh("not json", null, now))
        assertNull(PhoneShare.fresh("{}", null, now))
        assertNull(PhoneShare.fresh("""{"id":"x","ts":$now,"name":"n"}""", null, now)) // no point
    }

    @Test fun fresh_nullPlaceId() {
        assertNull(PhoneShare.fresh(body(placeId = null), null, now)!!.placeId)
    }

    @Test fun navUri_placeIdOrCoords() {
        val withId = PhoneShare.fresh(body(), null, now)!!
        assertEquals(VoiceTools.placeNavUri(13.9, 100.45, "ChIJabc"), PhoneShare.navUri(withId))
        val coords = PhoneShare.fresh(body(placeId = null), null, now)!!
        assertEquals("https://www.google.com/maps/dir/?api=1&destination=13.900000,100.450000&travelmode=driving&dir_action=navigate", PhoneShare.navUri(coords))
    }
}
