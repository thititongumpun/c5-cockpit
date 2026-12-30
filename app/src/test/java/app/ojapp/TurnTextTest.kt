package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TurnTextTest {
    @Test fun tripLine() {
        assertEquals("14 กม. · 17:01", TurnText.tripLine("36 นาที · 14 กม. · จะมาถึง 17:01 น."))
        assertEquals("950 ม. · 20:27", TurnText.tripLine("5 นาที · 950 ม. · จะมาถึง 20:27 น."))
        assertEquals("1.0 กม.", TurnText.tripLine("1 ชม. 5 นาที · 1.0 กม."))
        assertEquals(null, TurnText.tripLine("กำลังกำหนดเส้นทางใหม่..."))
        assertEquals(null, TurnText.tripLine(""))
        assertEquals(null, TurnText.tripLine(null))
    }

    @Test fun keepLastFrameOnlyForDistanceLessTitle() {
        assertTrue(TurnText.keepLastFrame(null, "กำลังกำหนดเส้นทางใหม่...", null, null))
        assertTrue(TurnText.keepLastFrame(null, "", "กำลังกำหนดเส้นทางใหม่", null))
        assertFalse(TurnText.keepLastFrame(null, "ถึงจุดหมายแล้ว", null, null))
        assertFalse(TurnText.keepLastFrame(null, "", null, null))
        assertFalse(TurnText.keepLastFrame(null, null, null, null))
        assertFalse(TurnText.keepLastFrame(250, "กำลังกำหนดเส้นทางใหม่", null, null))
    }
    @Test fun tripDistanceUntilMoved() {
        assertEquals(15000, TurnText.shownDist(0, 15000, moved = false)) // parked at start
        assertEquals(15000, TurnText.shownDist(null, 15000, moved = false))
        assertEquals(0, TurnText.shownDist(0, 15000, moved = true)) // real "0 m" at a turn
        assertEquals(250, TurnText.shownDist(250, 15000, moved = false))
        assertEquals(0, TurnText.shownDist(0, null, moved = false))
    }
    @Test fun distance() {
        assertEquals(250, TurnText.distanceMeters("250 ม."))
        assertEquals(0, TurnText.distanceMeters("0 ม."))
        assertEquals(1200, TurnText.distanceMeters("1.2 กม.")) // km title format is from the plan, not seen in logs
        assertEquals(14000, TurnText.distanceMeters("14 กม."))
        // Maps Automotive on the car (log 2026-12-13 12:18): feet and miles
        assertEquals(0, TurnText.distanceMeters("0 ฟุต")); assertEquals(152, TurnText.distanceMeters("500 ฟุต")); assertEquals(4506, TurnText.distanceMeters("2.8 ไมล์"))
        assertNull(TurnText.distanceMeters("")); assertNull(TurnText.distanceMeters(null)); assertNull(TurnText.distanceMeters("abc"))
    }
    @Test fun sub() {
        assertEquals(2160 to 14000, TurnText.parseSub("36 นาที · 14 กม. · จะมาถึง 17:01 น."))
        assertEquals(300 to 950, TurnText.parseSub("5 นาที · 950 ม. · จะมาถึง 20:27 น."))
        assertEquals(7920 to 160934, TurnText.parseSub("2 ชม. 12 นาที · 100 ไมล์ · จะมาถึง 14:32 น."))
        assertEquals(3900 to 1000, TurnText.parseSub("1 ชม. 5 นาที · 1.0 กม. · จะมาถึง 20:27 น."))
        assertNull(TurnText.parseSub("กำลังกำหนดเส้นทางใหม่...")); assertNull(TurnText.parseSub("")); assertNull(TurnText.parseSub(null))
    }
    @Test fun road() {
        assertEquals("ถนน ตัวอย่าง", TurnText.road("มุ่งสู่ ถนน ตัวอย่าง"))
        assertEquals("ซอย ตัวอย่าง 38", TurnText.road("ซอย ตัวอย่าง 38"))
        assertEquals("ถนน ตัวอย่าง", TurnText.road("วิ่งตรงต่อไปบน ถนน ตัวอย่าง"))
        assertEquals("กำลังกำหนดเส้นทางใหม่...", TurnText.road("กำลังกำหนดเส้นทางใหม่..."))
        assertEquals("", TurnText.road(null))
        // cluster card: no "ถนน" / "ถ.", full text (owner IMG_1559)
        assertEquals("วิภาวดีรังสิต", TurnText.cardRoad("มุ่งสู่ ถนน วิภาวดีรังสิต"))
        assertEquals("ซอย ตัวอย่าง 38", TurnText.cardRoad("ซอย ตัวอย่าง 38")) // never cut
        assertEquals("ทล. 9", TurnText.cardRoad("ทางหลวงหมายเลข 9"))
        assertEquals("ทล. 31", TurnText.cardRoad("มุ่งสู่ ถนนหมายเลข 31"))
        assertEquals("วิภาวดีรังสิต", TurnText.cardRoad("ถ. วิภาวดีรังสิต"))
        assertEquals("", TurnText.cardRoad(null))
    }
    // Google Maps in English: values from the Maps Automotive APK (no-break space before the distance unit)
    @Test fun englishDistance() {
        assertEquals(250, TurnText.distanceMeters("250\u00a0m")); assertEquals(1200, TurnText.distanceMeters("1.2\u00a0km"))
        assertEquals(152, TurnText.distanceMeters("500\u00a0ft")); assertEquals(152, TurnText.distanceMeters("500\u00a0feet"))
        assertEquals(4506, TurnText.distanceMeters("2.8\u00a0mi")); assertEquals(4506, TurnText.distanceMeters("2.8\u00a0miles"))
        assertEquals(91, TurnText.distanceMeters("100\u00a0yd")); assertEquals(305, TurnText.distanceMeters("1,000\u00a0ft"))
        assertEquals(14000, TurnText.distanceMeters("14 km"))
        assertNull(TurnText.distanceMeters("5 min")); assertNull(TurnText.distanceMeters("5 minutes")); assertNull(TurnText.distanceMeters("toward 5th"))
    }
    @Test fun englishSubAndTripLine() {
        assertEquals(2160 to 14000, TurnText.parseSub("36 min · 14\u00a0km · 5:01 PM ETA"))
        assertEquals(3900 to 1000, TurnText.parseSub("1 hr 5 min · 1.0\u00a0km · 17:01 ETA"))
        assertEquals(3900 to 1000, TurnText.parseSub("1h 5m · 1.0\u00a0km"))
        assertEquals(7260 to 160934, TurnText.parseSub("2 hours 1 minute · 100\u00a0mi"))
        assertEquals(7200 to 950, TurnText.parseSub("2 hr · 950\u00a0m"))
        assertNull(TurnText.parseSub("Rerouting..."))
        assertEquals("14\u00a0km · 5:01 PM", TurnText.tripLine("36 min · 14\u00a0km · 5:01 PM ETA"))
        assertEquals("14\u00a0km · 5:01\u202fpm", TurnText.tripLine("36 min · 14\u00a0km · 5:01\u202fpm ETA"))
        assertEquals("14\u00a0km · 17:01", TurnText.tripLine("36 min · 14\u00a0km · 17:01 ETA"))
    }
    @Test fun englishRoadAndStates() {
        assertEquals("Sukhumvit Rd", TurnText.road("toward Sukhumvit Rd")); assertEquals("Sukhumvit Rd", TurnText.cardRoad("towards Sukhumvit Rd"))
        assertTrue(TurnText.isRerouting("Rerouting...")); assertTrue(TurnText.isRerouting("กำลังกำหนดเส้นทางใหม่..."))
        assertFalse(TurnText.isRerouting("Sukhumvit Rd")); assertFalse(TurnText.isRerouting(null))
        assertTrue(TurnText.keepLastFrame(null, "Rerouting...", null, null))
        assertTrue(TurnText.drivingModeOnly("Driving with Google Maps", null, null))
        assertFalse(TurnText.drivingModeOnly("1.8\u00a0km", "Phitsanulok Rd", "1 hr 56 min · 90\u00a0km"))
    }

    @Test fun turnType() {
        assertEquals(3, TurnText.turnType("2e2eff3803618dca")); assertEquals(2, TurnText.turnType("7463bb70adf1d002"))
        assertEquals(9, TurnText.turnType("d91883d2e9a090da")); assertEquals(15, TurnText.turnType("4eee84f06d3b9be8"))
        assertEquals(29, TurnText.turnType("e7efcc2e77011ae0")); assertEquals(26, TurnText.turnType("6fa504529be36892")); assertEquals(28, TurnText.turnType("b839ea0e72a6a21f")); assertEquals(0, TurnText.turnType("0000000000000000")); assertEquals(0, TurnText.turnType(null))
        assertEquals(4, TurnText.turnType("acb25c5d3ac1dc5f")); assertEquals(5, TurnText.turnType("bbcbe489c2aef538")); assertEquals(4, TurnText.turnType("7a4f65bbc743f3ac"))
        assertEquals(15, TurnText.turnType("c16ba17e61b83e4a")); assertEquals(9, TurnText.turnType("13c05525a5f21c12"))
        assertEquals(4, TurnText.turnType("7b75d3cc03be1be0")); assertEquals(5, TurnText.turnType("e2d602b2aa47f964")); assertEquals(15, TurnText.turnType("ac5fe87620be57be"))
    }

    @Test fun drivingModeOnly_isNotATrip() {
        assertTrue(TurnText.drivingModeOnly("อยู่ในโหมดขับรถของ Google Maps", null, null))
        assertFalse(TurnText.drivingModeOnly("1.8 กม.", "ถ. พิษณุโลก", "1 ชม. 56 นาที · 90 กม."))
        assertFalse(TurnText.drivingModeOnly(null, "สยามพารากอน", null)) // phone Maps arrival frame
    }
}
