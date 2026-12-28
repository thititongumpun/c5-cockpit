package app.ojapp

import org.junit.Assert.*
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertArrayEquals
import org.junit.Test

class EvStationsTest {
    @Test fun shouldFetch_firstAndDistanceThreshold() {
        assertTrue(EvStations.shouldFetch(null, null, 13.7563, 100.5018))
        // ~1.1 km north -> no refetch
        assertFalse(EvStations.shouldFetch(13.7563, 100.5018, 13.7663, 100.5018))
        // ~3.3 km north -> refetch
        assertTrue(EvStations.shouldFetch(13.7563, 100.5018, 13.7863, 100.5018))
    }

    @Test fun dueToFetch_backsOffAfterErrorAtSameSpot() {
        // Error at (13.7563, 100.5018) at t=1000: 1s later at same spot -> false (no 300ms hammering)
        assertFalse(EvStations.dueToFetch(EvStations.State.ERROR, null, null, 13.7563, 100.5018, 1000L, 13.7563, 100.5018, 2000L))
        // 31s later at same spot -> true
        assertTrue(EvStations.dueToFetch(EvStations.State.ERROR, null, null, 13.7563, 100.5018, 1000L, 13.7563, 100.5018, 32_000L))
        // 1s later after moving > 3 km -> true immediately
        assertTrue(EvStations.dueToFetch(EvStations.State.ERROR, null, null, 13.7563, 100.5018, 1000L, 13.7863, 100.5018, 2000L))
    }

    @Test fun evEndpoint_replacesUploadPath() {
        assertEquals("https://worker.example.com/ev", EvStations.evEndpoint("https://worker.example.com/upload"))
        assertEquals("https://worker.example.com/ev", EvStations.evEndpoint("https://worker.example.com"))
        assertNull(EvStations.evEndpoint(""))
        assertNull(EvStations.evEndpoint("http://insecure.example/upload"))
    }

    @Test fun parseStations_andNearest() {
        val json = """
            {"stations":[
              {"id":"1","name":"Farther","brand":"PEA Volta","address":"A","lat":13.7900,"lon":100.5018,"distKm":3.8,"maxKw":120,"dc":true,"connectors":[{"type":"CCS","kw":120},{"type":"CCS","kw":120},{"type":"Type2","kw":22}]},
              {"id":"2","name":"Closer","brand":"EleXA","address":"B","lat":13.7600,"lon":100.5018,"distKm":0.4,"maxKw":0,"dc":false,"connectors":[{"type":"Type2","kw":0}]}
            ]}
        """.trimIndent()
        val list = EvStations.parseStations(json)
        assertEquals(2, list.size)
        assertEquals("ไม่ทราบ kW", EvStations.formatKw(list[1].maxKw))
        assertEquals("120 kW", EvStations.formatKw(list[0].maxKw))
        assertEquals("7.4 kW", EvStations.formatKw(7.4))

        val top = EvStations.nearest(list, 13.7563, 100.5018, limit = 5)
        assertEquals("2", top[0].id)
        assertTrue(top[0].distKm < top[1].distKm)

        val mapJson = EvStations.toMapJson(list)
        assertTrue(mapJson.contains("\"dc\":true"))
        assertTrue(mapJson.contains("PEA Volta"))
    }

    @Test fun connectorChips_groupsIdentical() {
        val chips = EvStations.connectorChips(
            listOf(EvConnector("CCS", 120.0), EvConnector("CCS", 120.0), EvConnector("Type2", 22.0), EvConnector("Type2", 0.0))
        )
        assertEquals(listOf(true to "DC CCS 120 kW ×2", false to "AC Type2 22 kW", false to "AC Type2 ไม่ทราบ kW"), chips)
    }

    @Test fun statusText_coversRequiredThaiStates() {
        val now = 1_000_000L
        assertNull(EvStations.statusText(EvStations.Snapshot(), switchOn = false, hasGps = false, nowMs = now))
        assertEquals("รอ GPS…", EvStations.statusText(EvStations.Snapshot(state = EvStations.State.WAITING_GPS), true, hasGps = false, now))
        assertEquals("กำลังหาสถานี…", EvStations.statusText(EvStations.Snapshot(state = EvStations.State.LOADING), true, hasGps = true, now))
        assertEquals("ไม่พบสถานีใน 25 กม.", EvStations.statusText(EvStations.Snapshot(state = EvStations.State.EMPTY), true, hasGps = true, now))
        assertEquals("ไม่มีเน็ต", EvStations.statusText(EvStations.Snapshot(state = EvStations.State.NO_NET), true, hasGps = true, now))

        val oldStation = EvStation("1", "N", "B", "A", 13.7, 100.5, 1.0, 50.0, true, emptyList())
        val cachedNoNet = EvStations.Snapshot(state = EvStations.State.NO_NET, stations = listOf(oldStation), fetchedAtMs = now - 180_000L)
        assertEquals("ไม่มีเน็ต · แสดงผลล่าสุด (3 นาทีที่แล้ว)", EvStations.statusText(cachedNoNet, true, hasGps = true, now))
    }

    @Test fun navUri_routesToTheExactPoint() {
        assertEquals("https://www.google.com/maps/dir/?api=1&destination=13.756300,100.501800&travelmode=driving&dir_action=navigate", EvStations.navUri(13.7563, 100.5018))
    }

    private fun sampleStationsForFilter(): List<EvStation> = listOf(
        EvStation("1", "DC One", "EleXA", "A", 13.75, 100.50, 1.0, 120.0, true, emptyList()),
        EvStation("2", "AC One", "PEA", "B", 13.76, 100.50, 2.0, 22.0, false, emptyList()),
        EvStation("3", "AC Two", "MEA", "C", 13.77, 100.50, 3.0, 7.4, false, emptyList()),
    )

    @Test fun filterDcOnly() {
        val out = EvStations.filterStations(sampleStationsForFilter(), EvFilter.DC)
        assertEquals(listOf("1"), out.map { it.id })
    }

    @Test fun filterAcOnly() {
        val out = EvStations.filterStations(sampleStationsForFilter(), EvFilter.AC)
        assertEquals(listOf("2", "3"), out.map { it.id })
    }

    @Test fun filterAllUnchanged() {
        val input = sampleStationsForFilter()
        val out = EvStations.filterStations(input, EvFilter.ALL)
        assertEquals(input, out)
    }

    @Test fun nearestHonoursLimit30() {
        assertEquals(30, EvStations.LIST_LIMIT)
        // 40 stations in reverse order from origin (13.7563, 100.5018)
        val many = (40 downTo 1).map { i ->
            EvStation("s$i", "Station $i", "B", "Addr", 13.7563 + i * 0.002, 100.5018, 0.0, 50.0, true, emptyList())
        }
        val top = EvStations.nearest(many, 13.7563, 100.5018, EvStations.LIST_LIMIT)
        assertEquals(30, top.size)
        assertEquals((1..30).map { "s$it" }, top.map { it.id })
        assertTrue(top.zipWithNext().all { (a, b) -> a.distKm <= b.distKm })
    }

    @Test fun evFilter_fromNameAndEmptyMessage() {
        assertEquals(EvFilter.ALL, EvFilter.fromName(null))
        assertEquals(EvFilter.ALL, EvFilter.fromName("UNKNOWN"))
        assertEquals(EvFilter.AC, EvFilter.fromName("AC"))
        assertEquals(EvFilter.DC, EvFilter.fromName("DC"))
        assertNull(EvStations.emptyFilterText(EvFilter.ALL))
        assertEquals("ไม่มีสถานี AC ในรัศมี", EvStations.emptyFilterText(EvFilter.AC))
        assertEquals("ไม่มีสถานี DC ในรัศมี", EvStations.emptyFilterText(EvFilter.DC))
    }

    @Test fun parseAvail_andText() {
        val l = EvStations.parseAvail("""{"connectors":[{"type":"CCS","total":2,"available":1,"occupied":1,"outOfService":0,"unknown":0},{"type":"Type2","total":1,"available":0}]}""")
        assertEquals(listOf(EvAvail("CCS", 1, 2), EvAvail("Type2", 0, 1)), l)
        assertEquals("CCS ว่าง 1/2 หัว · Type2 ว่าง 0/1 หัว", EvStations.availText(l))
        assertEquals("ไม่มีข้อมูลหัวว่าง", EvStations.availText(emptyList()))
        assertEquals("abc", EvStations.parseStations("""[{"id":"1","lat":1.0,"lon":2.0,"avail":"abc"}]""")[0].avail)
        assertNull(EvStations.parseStations("""[{"id":"1","lat":1.0,"lon":2.0}]""")[0].avail)
    }

    @Test fun wanted_evScreenOrRecentMapsPoll() {
        assertTrue(EvStations.wanted(evScreen = true, badges = false, polledAt = 0, now = 1_000_000))
        assertFalse(EvStations.wanted(evScreen = false, badges = true, polledAt = 0, now = 1_000_000)) // Maps never asked
        assertTrue(EvStations.wanted(evScreen = false, badges = true, polledAt = 950_000, now = 1_000_000))
        assertFalse(EvStations.wanted(evScreen = false, badges = true, polledAt = 800_000, now = 1_000_000)) // 200 s ago
        assertFalse(EvStations.wanted(evScreen = false, badges = false, polledAt = 999_000, now = 1_000_000))
    }

    @Test fun lastKnown_prefersRecentGpsOnlyDuringShortGaps() {
        val now = 100_000_000_000L
        // A Maps poll 22 s after the gauge's last fix can see a newer network fix > 3 km away.
        assertTrue(EvStations.preferGps("gps", now - 22_000_000_000L, now))
        assertFalse(EvStations.preferGps("network", now - 1_000_000L, now))
        assertFalse(EvStations.preferGps("gps", now - 60_000_000_000L, now))
        assertFalse(EvStations.preferGps("gps", 0L, now))
        assertFalse(EvStations.preferGps("gps", now + 1L, now))
    }

    @Test fun pick_gpsFirst_otherProvidersOnlyAsFallback() {
        val now = 100_000_000_000L
        val gps = "gps" to now - 10_000_000_000L
        val oldGps = "gps" to now - 90_000_000_000L
        val net = "network" to now - 1_000_000_000L
        fun pick(fixes: List<Pair<String, Long>>, fallback: Boolean) =
            EvStations.pick(fixes, { it.first }, { it.second }, now, fallback)
        assertEquals(gps, pick(listOf(net, gps), fallback = false))
        assertEquals(gps, pick(listOf(net, gps), fallback = true))
        assertNull(pick(listOf(net, oldGps), fallback = false)) // GPS gap after the first list: keep it
        assertEquals(net, pick(listOf(oldGps, net), fallback = true)) // newest by uptime seeds the first list
    }

    @Test fun freshFix_onlyWhileTheGaugeMapFeedsIt() {
        val fix = doubleArrayOf(13.7, 100.5)
        assertArrayEquals(fix, EvStations.freshFix(fix, 995_000, 1_000_000), 0.0)
        assertNull(EvStations.freshFix(fix, 900_000, 1_000_000)) // gauge map stopped 100 s ago
        assertNull(EvStations.freshFix(fix, 0, 1_000_000))
        assertNull(EvStations.freshFix(null, 995_000, 1_000_000))
    }

    @Test fun mapFree_asksOneOfTheNearestThreeDcAtATime() {
        fun st(id: String, avail: String?, dc: Boolean = true) = EvStation(id, id, "", "", 13.7, 100.5, 0.0, 50.0, dc, emptyList(), avail)
        val near = listOf(st("ac", "ac", dc = false), st("none", null), st("a", "a"), st("b", "b"), st("c", "c"), st("far", "far"))
        val now = 10_000_000L
        assertEquals("a", EvStations.nextFree(near, emptyMap(), now))
        val free = hashMapOf("a" to EvStations.MapFree(1, 2, now - 1_000))
        assertEquals("b", EvStations.nextFree(near, free, now))
        free["b"] = EvStations.MapFree(0, 0, now - 2_000); free["c"] = EvStations.MapFree(1, 1, now - 3_000)
        assertNull(EvStations.nextFree(near, free, now)) // all young, also the failed one; "far" is never asked
        free["b"] = EvStations.MapFree(0, 2, now - 300_000); free["c"] = EvStations.MapFree(1, 1, now - 400_000)
        assertEquals("c", EvStations.nextFree(near, free, now)) // the oldest first
    }

    @Test fun mapFree_countsDcPlugsOnly() {
        val list = listOf(EvAvail("CCS", 2, 4), EvAvail("Type2", 3, 3), EvAvail("CHAdeMO", 1, 1))
        val f = EvStations.dcFree(list, 5L)
        assertEquals(3, f.free); assertEquals(5, f.total); assertEquals(5L, f.at)
        assertEquals(0, EvStations.dcFree(null, 5L).total)
    }
}
