package app.ojapp

import app.ojapp.VoiceTools.Cmd
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class VoiceToolsTest {
    private fun p(name: String, args: String = "{}") = VoiceTools.parse(name, JSONObject(args))

    @Test fun placeNavUri_exactGooglePlace() {
        assertEquals("https://www.google.com/maps/dir/?api=1&destination=13.123457,100.765432" +
            "&destination_place_id=ChIJ_example_place_0000&travelmode=driving&dir_action=navigate",
            VoiceTools.placeNavUri(13.1234567, 100.7654321, "ChIJ_example_place_0000"))
        // an id with reserved characters cannot break the query string
        assertTrue(VoiceTools.placeNavUri(13.0, 100.0, "a&b=c/d").contains("destination=13.000000,100.000000&destination_place_id=a%26b%3Dc%2Fd&travelmode"))
    }

    @Test fun unknownToolAndBadArgsRunNothing() {
        assertTrue(p("open_window") is Cmd.Bad)
        assertTrue(p("seat_heat", """{"on":true}""") is Cmd.Bad)
        assertTrue(p("hvac_step", """{"what":"seat","direction":"up"}""") is Cmd.Bad)
        assertTrue(p("hvac_step", """{"what":"fan"}""") is Cmd.Bad)
        assertTrue(p("hvac_set_temp", """{"side":"driver"}""") is Cmd.Bad)
        assertTrue(p("hvac_set_temp", """{"side":"rear","celsius":24}""") is Cmd.Bad)
        assertTrue(p("hvac_switch", """{"what":"ac","on":"yes"}""") is Cmd.Bad)
        assertTrue(p("hvac_switch", """{"what":"defrost","on":true}""") is Cmd.Bad)
        assertTrue(p("car_status", """{"what":"odometer"}""") is Cmd.Bad)
        assertTrue(p("media", """{"action":"stop"}""") is Cmd.Bad)
        assertTrue(p("navigate") is Cmd.Bad)
        assertTrue(p("open_app", """{"name":"  "}""") is Cmd.Bad)
        assertTrue(p("gauge_map") is Cmd.Bad)
        assertTrue(p("youtube_search") is Cmd.Bad)
    }

    @Test fun youtubeSearch() {
        assertEquals(Cmd.YouTube("ลาบานูน", false), p("youtube_search", """{"query":" ลาบานูน "}"""))
        assertEquals(Cmd.YouTube("Bie The Ska", true), p("youtube_search", """{"query":"Bie The Ska","channel":true}"""))
        assertEquals(Cmd.YouTube("Bie The Ska", true), p("youtube_search", """{"query":"Bie The Ska","channel":"true"}"""))
        assertEquals(Cmd.YouTube("505", false, true), p("youtube_search", """{"query":"505","play":true}"""))
        assertEquals(Cmd.YouTube("Bie The Ska", true, false), p("youtube_search", """{"query":"Bie The Ska","channel":true,"play":true}""")) // a channel is never auto-played
        assertEquals(Cmd.MapSearch("ร้านกาแฟ"), p("map_search", """{"query":"ร้านกาแฟ"}"""))
        assertTrue(p("map_search") is Cmd.Bad)
    }

    @Test fun stepsAndTemperatureAreClamped() {
        assertEquals(Cmd.HvacStep(GestureActions.Action.FAN_DOWN, 2), p("hvac_step", """{"what":"fan","direction":"down","steps":2}"""))
        assertEquals(Cmd.HvacStep(GestureActions.Action.FAN_UP, 1), p("hvac_step", """{"what":"fan","direction":"up"}"""))
        assertEquals(Cmd.HvacStep(GestureActions.Action.FAN_UP, VoiceTools.MAX_STEPS), p("hvac_step", """{"what":"fan","direction":"up","steps":99}"""))
        assertEquals(Cmd.HvacStep(GestureActions.Action.TEMP_PASS_DOWN, 1), p("hvac_step", """{"what":"temp_passenger","direction":"down","steps":-3}"""))
        assertEquals(Cmd.HvacTemp(true, 9), p("hvac_set_temp", """{"side":"driver","celsius":24}"""))
        assertEquals(Cmd.HvacTemp(false, 9), p("hvac_set_temp", """{"side":"passenger","celsius":24.4}"""))
        assertEquals(Cmd.HvacTemp(true, 16), p("hvac_set_temp", """{"side":"driver","celsius":31}"""))
        assertEquals(Cmd.HvacTemp(true, 0), p("hvac_set_temp", """{"side":"driver","celsius":15}"""))
        // out of range is refused, never clamped (#24: "ลมระดับ 6" once became 15 °C)
        for (c in listOf(6, 14, 32, 40, -5)) assertTrue(p("hvac_set_temp", """{"side":"driver","celsius":$c}""") is Cmd.Bad)
        assertEquals(Cmd.HvacFan(6), p("hvac_set_fan", """{"level":6}"""))
        assertEquals(Cmd.HvacFan(1), p("hvac_set_fan", """{"level":1}"""))
        assertEquals(Cmd.HvacFan(10), p("hvac_set_fan", """{"level":10}"""))
        for (l in listOf("0", "11", "-1", "null")) assertTrue(p("hvac_set_fan", """{"level":$l}""") is Cmd.Bad)
        assertTrue(p("hvac_set_fan", "{}") is Cmd.Bad)
    }

    @Test fun distanceLine_allFields() {
        assertEquals("อีก 14 กม. ประมาณ 25 นาที ถึงราว 17:01 ถึงแล้วแบตเหลือราว 62%", VoiceTools.distanceLine(null, 14_000, 1500, "17:01", 62))
        assertEquals("ไป บ้าน อีก 5.4 กม. ประมาณ 1 ชม. 5 นาที ถึงราว 9:30 ถึงแล้วแบตเหลือราว 50%", VoiceTools.distanceLine("บ้าน", 5400, 3900, "9:30", 50))
    }

    @Test fun headingHome_plausible() = assertTrue(VoiceTools.headingHome(14_000, 10_000.0))

    @Test fun headingHome_mapsMuchShorterThanCrow() = assertFalse(VoiceTools.headingHome(3_000, 12_000.0))

    @Test fun headingHome_mapsFarLongerThanCrow() = assertFalse(VoiceTools.headingHome(40_000, 5_000.0))

    @Test fun distanceLine_noBattery() = assertEquals("อีก 14 กม. ประมาณ 25 นาที ถึงราว 17:01", VoiceTools.distanceLine(null, 14_000, 1500, "17:01", null))

    @Test fun distanceLine_underOneKm() = assertEquals("อีก 600 ม.", VoiceTools.distanceLine(null, 600, null, null, null))

    @Test fun mapsEveryDeclaredFunction() {
        assertEquals(Cmd.HvacSwitch(GestureActions.Action.AC_TOGGLE, 2), p("hvac_switch", """{"what":"ac","on":false}"""))
        assertEquals(Cmd.HvacSwitch(GestureActions.Action.RECIRC_TOGGLE, 1), p("hvac_switch", """{"what":"recirculation","on":true}"""))
        assertEquals(Cmd.Camera, p("camera_360"))
        assertEquals(Cmd.Navigate(null), p("navigate", """{"destination":"Home"}"""))
        assertEquals(Cmd.Navigate("เซ็นทรัลลาดพร้าว"), p("navigate", """{"destination":"เซ็นทรัลลาดพร้าว"}"""))
        assertEquals(Cmd.Charger(EvFilter.DC, true), p("find_charger", """{"type":"dc","navigate":true}"""))
        assertEquals(Cmd.Charger(EvFilter.ALL, false), p("find_charger"))
        assertEquals("เชียงใหม่", (p("find_charger", """{"near":"เชียงใหม่"}""") as Cmd.Charger).near)
        assertEquals(Cmd.ChargerAvail, p("charger_availability"))
        assertEquals(Cmd.ChargerPick(2), p("charger_pick", """{"number":2}"""))
        assertTrue(p("charger_pick") is Cmd.Bad)
        assertEquals(Cmd.Status("battery"), p("car_status", """{"what":"battery"}"""))
        assertEquals(Cmd.Status("outside_temp"), p("car_status", """{"what":"outside_temp"}"""))
        assertEquals(Cmd.SplitApps("Maps", "Spotify"), p("split_apps", """{"left":"Maps","right":"Spotify"}"""))
        assertEquals(Cmd.CloseApp("YouTube"), p("close_app", """{"name":"YouTube"}"""))
        assertEquals(Cmd.Media("next"), p("media", """{"action":"next"}"""))
        assertEquals(Cmd.GaugeMap(false), p("gauge_map", """{"on":false}"""))
        assertEquals(Cmd.EvOnGauge(true), p("ev_on_gauge", """{"on":true}"""))
        assertEquals(Cmd.DmsOff, p("dms_off"))
        assertEquals(Cmd.Trip("เขาใหญ่"), p("trip_plan", """{"destination":"เขาใหญ่"}"""))
        assertEquals(Cmd.Trip(null), p("trip_plan", """{"destination":"บ้าน"}"""))
        assertTrue(p("trip_plan") is Cmd.Bad)
        assertEquals(Cmd.TripGo(true), p("trip_go", """{"stop":true}"""))
        assertEquals(Cmd.TripGo(false), p("trip_go", """{"stop":false}"""))
        assertEquals(Cmd.TripGo(false, true), p("trip_go", """{"stop":false,"avoid_tolls":true}"""))
        assertEquals(Cmd.TripGo(true, false, 2), p("trip_go", """{"stop":true,"number":2}"""))
        assertTrue(p("trip_go", """{"stop":true,"number":0}""") is Cmd.Bad)
        assertEquals(Cmd.TripStops, p("trip_stops"))
        assertEquals(Cmd.DistanceLeft(null), p("distance_left"))
        assertEquals(Cmd.DistanceLeft(null), p("distance_left", """{"destination":" "}"""))
        assertEquals(Cmd.DistanceLeft("บ้าน"), p("distance_left", """{"destination":"บ้าน"}"""))
        assertEquals(Cmd.Navigate("บางแสน", true), p("navigate", """{"destination":"บางแสน","avoid_tolls":true}"""))
        assertEquals("google.navigation:q=13.1,100.9&mode=d&avoid=t", VoiceTools.navUri("13.1,100.9", true))
        assertEquals("google.navigation:q=x&mode=d", VoiceTools.navUri("x", false))
        assertEquals("https://www.google.com/maps/dir/?api=1&destination=13.100000,100.900000&travelmode=driving&dir_action=navigate", VoiceTools.navUri("13.1,100.9", false))
        assertTrue(p("trip_go", """{"stop":"yes"}""") is Cmd.Bad)
        // every declared name parses to something other than "unknown function"
        val d = VoiceTools.declarations()
        for (i in 0 until d.length()) {
            val name = d.getJSONObject(i).getString("name")
            (p(name) as? Cmd.Bad)?.let { assertFalse(name, it.error.startsWith("unknown")) }
        }
        assertEquals(25, d.length())
        val names = (0 until d.length()).map { d.getJSONObject(it).getString("name") }
        assertTrue("trip_plan" in names && "trip_stops" in names && "trip_go" in names && "place_pick" in names && "distance_left" in names)
    }

    @Test fun chargersWithAFreeConnectorComeFirst() {
        fun st(name: String, km: Double, kw: Double = 120.0) = EvStation(name, name, "", "", 13.8, 100.5, km, kw, true, emptyList())
        val r = VoiceTools.rankChargers(listOf(
            VoiceTools.ChargerHit(st("A", 0.8)),
            VoiceTools.ChargerHit(st("B", 2.5), 2, 4),
            VoiceTools.ChargerHit(st("C", 1.2), 0, 2),
            VoiceTools.ChargerHit(st("D", 4.0), 1, 1),
        ))
        assertEquals(listOf("B", "D", "A", "C"), r.map { it.s.name })
        val line = VoiceTools.chargersLine(r.take(2))
        assertEquals("1) B 2.5 กม. DC 120 kW ว่าง 2/4 หัว 2) D 4.0 กม. DC 120 kW ว่าง 1/1 หัว ให้บอกผู้ใช้ทุกที่ แล้วถามว่าจะไปอันไหน แล้วเรียก charger_pick", line)
        assertEquals("ตำบลช้างคลาน อำเภอเมืองเชียงใหม่ เชียงใหม่", VoiceTools.shortAddr("123 ถนนช้างคลาน ตำบลช้างคลาน อำเภอเมืองเชียงใหม่ เชียงใหม่ 50100 ประเทศไทย"))
        assertEquals("", VoiceTools.shortAddr(""))
        assertEquals("a b", VoiceTools.shortAddr("a, b"))
        assertFalse("ว่าง" in VoiceTools.chargersLine(listOf(VoiceTools.ChargerHit(st("A", 0.8)))).substringBefore(" ให้บอก"))
    }

    @Test fun sameNamePlacesAndPickLine() {
        fun g(name: String, lat: Double = 13.87, lon: Double = 100.48, addr: String = "") =
            RouteLine.GeoHit(name, lat, lon, "google", 3, "id", addr)
        assertTrue(VoiceTools.sameName(listOf(g("ร้านอาหารตัวอย่าง สาขาตัวอย่างหนึ่ง"), g("ร้านอาหารตัวอย่าง สาขาตัวอย่างสอง"))))
        assertTrue(VoiceTools.sameName(listOf(g("ร้านอาหารตัวอย่าง"), g("ร้านอาหารตัวอย่าง สาขาตัวอย่างหนึ่ง"))))
        assertFalse(VoiceTools.sameName(listOf(g("เซ็นทรัลเวิลด์"), g("เซ็นทรัล ลาดพร้าว"))))
        assertFalse(VoiceTools.sameName(listOf(g("ร้านอาหารตัวอย่าง"))))
        val hits = listOf(
            g("ร้านอาหารตัวอย่าง สาขาตัวอย่างหนึ่ง", 13.87, 100.48, "ต.ตัวอย่างหนึ่ง อ.เมืองตัวอย่าง"),
            g("ร้านอาหารตัวอย่าง สาขาตัวอย่างสอง", 13.76, 100.44, "ถนนตัวอย่างสอง แขวงตัวอย่างหนึ่ง เขตตัวอย่างสอง กรุงเทพมหานคร 10170"),
        )
        val line = VoiceTools.pickLine(hits, doubleArrayOf(13.872, 100.481))
        assertTrue(line, line.startsWith("มี 2 ที่ชื่อนี้: 1) ร้านอาหารตัวอย่าง สาขาตัวอย่างหนึ่ง · ต.ตัวอย่างหนึ่ง อ.เมืองตัวอย่าง · < 1 กม. 2) ร้านอาหารตัวอย่าง สาขาตัวอย่างสอง · ถนนตัวอย่างสอง แขวงตัวอย่างหนึ่ง เขตตัว… · 13 กม."))
        assertTrue(line, line.endsWith("ให้อ่านทุกที่พร้อมหมายเลข แล้วถามว่าไปหมายเลขไหน"))
        val noFix = VoiceTools.pickLine(hits, null)
        assertFalse(noFix, "กม." in noFix)
        assertEquals(Cmd.PlacePick(2), p("place_pick", """{"number":2}"""))
        assertTrue(p("place_pick") is Cmd.Bad)
    }

    /** Car log 2026-12-05 17:46: the answer "บ้านสวนใหญ่" was heard as "ภูมิเก้า" and navigate went to another province, 597 km. */
    @Test fun answerToThePlaceListNeverGeocodesAMisheardName() {
        val names = listOf("ไก่ย่างตัวอย่าง สาขาแยกสะพานบ้านสวนใหญ่", "ไก่ย่างตัวอย่าง สาขาทองดีงาม (เยื้องมหาวิทยาลัยตัวอย่าง)", "ไก่ย่างตัวอย่าง สาขาทองดีสุข")
        fun pick(to: String) = VoiceTools.pendingPick(to, names)
        assertEquals(VoiceTools.PICK_ASK, pick("ภูมิเก้า"))
        assertEquals(VoiceTools.PICK_ASK, pick("99"))
        for (s in listOf("1", "หนึ่ง", "หมายเลข 1", "อันแรก", "บ้านสวนใหญ่", "สาขาบ้านสวนใหญ่", "ไก่ย่างตัวอย่าง สาขาบ้านสวนใหญ่", "ไก่ย่างตัวอย่างบ้านสวนใหญ่")) assertEquals(s, 0, pick(s))
        assertEquals(1, pick("สอง")); assertEquals(1, pick("ทองดีงาม"))
        assertEquals(2, pick("หมายเลขสาม")); assertEquals(2, pick("ไปทองดีสุข"))
        assertEquals(VoiceTools.PICK_ASK, pick("ทองดี")) // two branches
        assertEquals(VoiceTools.PICK_PASS, pick("ไก่ย่างตัวอย่าง")) // said the chain again: list again
        assertEquals(0, VoiceTools.pendingPick("ทองดีงาม", names.drop(1))) // the two names share "…สาขาทองดี"
    }

    @Test fun matchAppByLabel() {
        val apps = listOf("com.google.android.youtube" to "YouTube", "com.google.android.apps.youtube.music" to "YouTube Music", "app.morphe.android.apps.maps" to "Maps", "com.spotify.music" to "Spotify")
        assertEquals("com.google.android.youtube", VoiceTools.matchApp(apps, "youtube"))
        assertEquals("com.google.android.apps.youtube.music", VoiceTools.matchApp(apps, "YouTube Music"))
        assertEquals("app.morphe.android.apps.maps", VoiceTools.matchApp(apps, "Google Maps"))
        assertEquals("com.spotify.music", VoiceTools.matchApp(apps, "spot"))
        assertNull(VoiceTools.matchApp(apps, "Netflix"))
        assertNull(VoiceTools.matchApp(apps, " "))
    }

    @Test fun youtubeResultsParsedAndReadOut() {
        val html = """x{"videoRenderer":{"videoId":"E4lwRzvd86c","title":{"runs":[{"text":"ยาม - Labanoon [Official Audio]"}]},"ownerText":{"runs":[{"text":"MusicbugsOfficial"}]},"lengthText":{"accessibility":{"accessibilityData":{"label":"4 นาที"}},"simpleText":"4:10"}}},""" +
            """{"videoRenderer":{"videoId":"eMEAYjlO_UM","title":{"runs":[{"text":"ฝุ่น \u0026 คนหลงทาง"}]},"ownerText":{"runs":[{"text":"Genierock"}]}}}"""
        val hits = VoiceTools.parseYtResults(html)
        assertEquals(listOf("E4lwRzvd86c", "eMEAYjlO_UM"), hits.map { it.id })
        assertEquals(VoiceTools.YtHit("E4lwRzvd86c", "ยาม - Labanoon [Official Audio]", "MusicbugsOfficial", "4:10"), hits[0])
        assertEquals("ฝุ่น & คนหลงทาง", hits[1].title)
        assertEquals("", hits[1].length)
        assertTrue(VoiceTools.parseYtResults("<html>consent</html>").isEmpty())
        val line = VoiceTools.readOut("ลาบานูน", hits)
        assertTrue(line, line.startsWith("ค้นหา ลาบานูน ใน YouTube แล้ว เจอ 1) ยาม - Labanoon [Official Audio] ช่อง MusicbugsOfficial ยาว 4:10 2) ฝุ่น & คนหลงทาง ช่อง Genierock"))
        assertEquals(Cmd.YouTubePick(2), p("youtube_pick", """{"number":2}"""))
        assertTrue(p("youtube_pick") is Cmd.Bad)
    }

    @Test fun roundTripOk_needsHomeAwayFromItAndAUsablePercent() {
        val home = doubleArrayOf(13.75, 100.50)
        assertTrue(VoiceTools.roundTripOk(home, 13.85, 100.50, 36.0, 16.0))
        assertFalse(VoiceTools.roundTripOk(null, 13.85, 100.50, 36.0, 16.0)) // no Home point
        assertFalse(VoiceTools.roundTripOk(home, 13.752, 100.50, 36.0, 16.0)) // the destination is home (~220 m)
        assertFalse(VoiceTools.roundTripOk(home, 13.85, 100.50, null, 16.0))
        assertFalse(VoiceTools.roundTripOk(home, 13.85, 100.50, -4.0, 16.0)) // cannot even reach the destination
        assertFalse(VoiceTools.roundTripOk(home, 13.85, 100.50, 36.0, null))
    }

    @Test fun homeLeg_cachePerPointAndShortTimeout() {
        val home = doubleArrayOf(13.75, 100.50)
        val key = VoiceTools.homeKey(13.85001, 100.50001, home)
        assertEquals(key, VoiceTools.homeKey(13.85003, 100.50002, home)) // same pin re-resolved a few metres away
        assertNotEquals(key, VoiceTools.homeKey(13.86, 100.50, home))
        assertEquals(21_000, VoiceTools.cachedHome(key to 21_000, key))
        assertNull(VoiceTools.cachedHome(key to 21_000, VoiceTools.homeKey(13.86, 100.50, home)))
        assertNull(VoiceTools.cachedHome(null, key))
        assertTrue(VoiceTools.HOME_CONNECT_MS + VoiceTools.HOME_READ_MS <= 4_000)
    }
}
