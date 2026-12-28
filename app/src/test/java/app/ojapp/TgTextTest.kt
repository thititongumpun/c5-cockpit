package app.ojapp

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class TgTextTest {
    private fun trip(id: Long = 1, km: Double = 18.2, kwh: Double? = 2.6, price: Double = 4.7, soc0: Double? = 80.1, soc1: Double? = 72.4) =
        Trip(id, id + 600_000, km, kwh, price, 80, true, soc0, soc1)

    @Test fun tripTextHasEveryPart() {
        assertEquals("ทริป 18.2 กม. · 2.6 kWh · ฿12 · แบต 80.1→72.4%", TgText.trip(trip()))
        assertEquals("ทริป 18.2 กม. · 2.6 kWh · ฿12 · แบต 80.1→72.4% · 12V 13.1 V", TgText.trip(trip(), 13.1))
        assertEquals("ทริป 18.2 กม. · 2.6 kWh · ฿12 · แบต 80.1→72.4% · ⚠️ 12V ต่ำ 12.5 V ควรเช็คแบต", TgText.trip(trip(), 12.5))
    }

    @Test fun tripTextOmitsMissingParts() {
        assertEquals("12V 13.1 V (ดับรถแล้ว 3 นาที)", TgText.rest(13.13))
        assertEquals("⚠️ แบต 12V ต่ำ 12.5 V (ดับรถแล้ว 3 นาที) ควรเช็คแบต", TgText.rest(12.5))
        assertEquals("ทริป 3.0 กม.", TgText.trip(trip(km = 3.0, kwh = null, soc0 = null, soc1 = null)))
        assertEquals("ทริป 3.0 กม. · 0.4 kWh", TgText.trip(trip(km = 3.0, kwh = 0.4, price = 0.0, soc0 = 66.9, soc1 = null)))
    }

    @Test fun monthText() {
        assertEquals("พ.ย. 2026: 42 ทริป · 812 กม. · 118 kWh · ฿555", TgText.month("พ.ย. 2026", TripStore.Totals(42, 811.6, 117.8, 554.6)))
    }

    private fun at(y: Int, m: Int, d: Int) = Calendar.getInstance().apply { clear(); set(y, m, d, 12, 0) }.timeInMillis

    @Test fun prevMonthIsTheClosedCalendarMonth() {
        val m = TgText.prevMonth(at(2026, Calendar.DECEMBER, 1))
        assertEquals("2026-11", m.key)
        assertEquals("พ.ย. 2026", m.label)
        assertEquals(TripStore.startOfMonth(at(2026, Calendar.NOVEMBER, 15)), m.fromMs)
        assertEquals(TripStore.startOfMonth(at(2026, Calendar.DECEMBER, 20)), m.untilMs)
        val j = TgText.prevMonth(at(2027, Calendar.JANUARY, 1))
        assertEquals("2026-12", j.key)
        assertEquals("ธ.ค. 2026", j.label)
    }

    @Test fun totalsUntilExcludesTheNewMonth() {
        val m = TgText.prevMonth(at(2026, Calendar.DECEMBER, 1))
        val inNov = trip(id = at(2026, Calendar.NOVEMBER, 30))
        val inDec = trip(id = at(2026, Calendar.DECEMBER, 1))
        val t = TripStore.totals(listOf(inDec, inNov), m.fromMs, m.untilMs)
        assertEquals(1, t.count)
        assertEquals(18.2, t.km, 1e-9)
        assertEquals(2, TripStore.totals(listOf(inDec, inNov), m.fromMs).count) // default keeps the old behaviour
    }

    @Test fun statusJsonUsesNullForUnknownValues() {
        val o = JSONObject(TgText.statusJson(1000, 72.4, null, 0, 1, 13.9, 100.45, trip(kwh = null)))
        assertEquals(1000, o.getLong("ts"))
        assertEquals(72.4, o.getDouble("soc"), 1e-9)
        assertTrue(o.isNull("v12"))
        assertEquals(0, o.getInt("tireMask"))
        assertEquals(13.9, o.getDouble("lat"), 1e-9)
        val t = o.getJSONObject("lastTrip")
        assertEquals(18.2, t.getDouble("km"), 1e-9)
        assertTrue(t.isNull("kwh"))
        assertTrue(t.isNull("cost"))
        assertEquals(600_001, t.getLong("endMs"))
        val none = JSONObject(TgText.statusJson(1, null, null, null, null, null, null, null))
        assertTrue(none.isNull("lastTrip") && none.isNull("lat") && none.isNull("soc"))
    }

    private val utc = java.text.SimpleDateFormat("d/M HH:mm", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
    private val parked = ParkedCar.Point(13.741234, 100.561234, 3_600_000)

    @Test fun noPoint() {
        assertEquals("", TgText.parkingLink(null))
        assertEquals("ทริป 18.2 กม. · 2.6 kWh · ฿12 · แบต 80.1→72.4% · จอด ไม่มีพิกัด", TgText.tripMessage(trip(), null, share = true))
        assertEquals(TgText.trip(trip()), TgText.tripMessage(trip(), null, share = false))
        assertEquals(TgText.trip(trip()), TgText.stripParking(TgText.tripMessage(trip(), null, share = true)))
    }

    @Test fun linkIsDatedWithTheFixTime() =
        assertEquals(" · จอด 1/1 01:00 https://maps.google.com/?q=13.741234,100.561234", TgText.parkingLink(parked, utc))

    @Test fun disabledSharingNeverSendsCoordinates() {
        val m = TgText.tripMessage(trip(), parked, share = false)
        assertEquals(TgText.trip(trip()), m)
        assertFalse(m.contains("13.74") || m.contains("100.56") || m.contains("maps.google"))
        // a failed send after opt-out (or a deletion) queues the summary only
        assertEquals(listOf("a", TgText.trip(trip())), TgText.queue(listOf("a"), TgText.tripMessage(trip(), parked, true, utc), keepLink = false))
    }

    @Test fun offlineRetryKeepsTheOriginalTimeAndPoint() {
        val m = TgText.tripMessage(trip(), parked, share = true, fmt = utc)
        assertEquals(TgText.trip(trip()) + " · จอด 1/1 01:00 https://maps.google.com/?q=13.741234,100.561234", m)
        assertEquals(listOf("a", m), TgText.queue(listOf("a"), m, keepLink = true)) // queued byte for byte, resent later as is
    }

    @Test fun scrubKeepsEveryTripSummary() {
        val m = TgText.tripMessage(trip(), parked, share = true, fmt = utc)
        assertEquals(listOf(TgText.trip(trip()), "12V 13.1 V (ดับรถแล้ว 3 นาที)"), TgText.scrub(listOf(m, "12V 13.1 V (ดับรถแล้ว 3 นาที)")))
        assertEquals(TgText.trip(trip()), TgText.stripParking(TgText.stripParking(m)))
    }
}
