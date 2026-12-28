package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test

class ParkingTest {
    private val dLat = 1 / 110_540.0 // one metre north in degrees
    // Synthetic reviewed venue; the owner's real list is tested in owner/test (ParkingReviewedTest).
    private val venueId = "venue-example-1"
    @Before fun venues() { Parking.reviewed = mapOf(venueId to Parking.Reviewed(13.74, 100.56, setOf("ตลาดตัวอย่าง", "ตลาดตัวอย่าง ริมคลอง"))) }
    @After fun restore() { Parking.reviewed = ParkingReviewed.VENUES; Parking.visible = emptyList() }
    private fun target(label: String?, id: String? = null, m: Double = 0.0) = Parking.Target(13.8 + m * dLat, 100.5, label, id)
    private fun lot(name: String, m: Double) = Parking.Lot(13.8 + m * dLat, 100.5, name)

    // ---- which lots ----

    // TomTom Nearby Search, th-TH, 2026-12-15. Names from the searches (the first case renamed), synthetic distances.
    @Test fun observedParkingNames() {
        fun matches(name: String, vararg names: String) =
            Parking.select(target(name), names.map { lot(it, 100.0) }).map { it.name }
        assertTrue(matches("ตลาดตัวอย่าง", "ลานจอดรถบริษัท ตัวอย่าง จำกัด", "ลานจอดรถโรงพยาบาลศูนย์การแพทย์ตัวอย่าง",
            "ลานจอดรถตัวอย่าง อพาร์ทเมนท์", "ลานจอดรถสำหรับลูกค้า", "ลานจอดรถคลับตัวอย่าง", "ลานจอดรถโรงแรมตัวอย่าง").isEmpty())
        assertEquals(listOf("ลานจอดรถตลาดนัดจตุจักร"), matches("ตลาดนัดจตุจักร", "ลานจอดรถตลาดนัดจตุจักร", "ลานจอดรถ ดีดี มอลล์"))
        assertEquals(3, matches("ตลาดยิ่งเจริญ", "ลานจอดรถตลาดยิ่งเจริญ 3", "ลานจอดรถตลาดยิ่งเจริญ ประตู 2",
            "ยิ่งเจริญ พลาซ่า", "ลานจอดรถตลาดยิ่งเจริญ ประตู 1").size)
        assertEquals(listOf("ลานจอดรถ บิ๊กซี ซูเปอร์เซ็นเตอร์ ราชดำริ"), matches("บิ๊กซี ซูเปอร์เซ็นเตอร์ ราชดำริ",
            "ลานจอดรถ บิ๊กซี ซูเปอร์เซ็นเตอร์ ราชดำริ", "ลานจอดรถโรงแรมอโนมา กรุงเทพ"))
    }

    @Test fun marketEvidence() {
        // A reviewed market: six nearby lots, none tied to the market or explicitly public
        val market = target("ตลาดตัวอย่าง", venueId)
        val unrelated = listOf(
            lot("ที่จอดรถลูกค้า โลตัส ตัวอย่าง", 120.0), lot("ลานจอดรถ คอนโด ตัวอย่าง", 180.0), lot("ที่จอดรถพนักงาน บริษัทตัวอย่าง", 200.0),
            lot("ลานจอดรถ", 260.0), lot("ที่จอดรถเฉพาะผู้ป่วย โรงพยาบาลตัวอย่าง", 300.0), lot("Private Parking", 350.0),
        )
        var selected = Parking.select(market, unrelated)
        assertTrue(selected.isEmpty())

        // Chatuchak: the market's own lot first although a public one is nearer
        val chatuchak = target("ตลาดนัดจตุจักร")
        selected = Parking.select(chatuchak, listOf(lot("ลานจอดรถสาธารณะ กทม.", 80.0), lot("ที่จอดรถลูกค้า ร้านตัวอย่าง", 60.0), lot("ลานจอดรถ ตลาดนัดจตุจักร", 400.0)))
        assertEquals(listOf("ลานจอดรถ ตลาดนัดจตุจักร", "ลานจอดรถสาธารณะ กทม."), selected.map { it.name })

        // Ying Charoen: label with a branch in brackets; a duplicate (OSM split) collapses, a second gate stays, a private lot of the market goes
        val ying = target("ตลาดยิ่งเจริญ (สะพานใหม่)")
        selected = Parking.select(ying, listOf(
            lot("Public Parking", 50.0), lot("ที่จอดรถตลาดยิ่งเจริญ", 150.0), lot("ที่จอดรถ ตลาดยิ่งเจริญ", 165.0),
            lot("ที่จอดรถตลาดยิ่งเจริญ", 320.0), lot("ที่จอดรถส่วนบุคคล ตลาดยิ่งเจริญ", 100.0),
        ))
        assertEquals(listOf(150.0, 320.0, 50.0), selected.map { Math.round((it.lat - 13.8) / dLat).toDouble() })

        // a mall, not a market: its own parking, a public lot; another shop's customer lot is out
        val mall = target("เซ็นทรัลเวิลด์")
        selected = Parking.select(mall, listOf(lot("ที่จอดรถลูกค้า บิ๊กซี ตัวอย่าง", 40.0), lot("Public Parking Ratchaprasong", 90.0), lot("ลานจอดรถ CentralWorld เซ็นทรัลเวิลด์", 300.0)))
        assertEquals(listOf("ลานจอดรถ CentralWorld เซ็นทรัลเวิลด์", "Public Parking Ratchaprasong"), selected.map { it.name })

        // six distinct public lots: the five nearest
        selected = Parking.select(target(null), (1..6).map { lot("ลานจอดรถสาธารณะ $it", 70.0 * (7 - it)) })
        assertEquals(5, selected.size)
        assertEquals((6 downTo 2).map { "ลานจอดรถสาธารณะ $it" }, selected.map { it.name })

        // a short label never matches by containment (บ้าน in หมู่บ้าน)
        assertTrue(Parking.select(target("บ้าน"), listOf(lot("ลานจอดรถหมู่บ้านตัวอย่าง", 50.0))).isEmpty())
    }

    @Test fun badgeRequiresReviewedIdentity() {
        assertEquals("มีที่จอด", Parking.badge(target("ตลาดตัวอย่าง", venueId)))
        assertEquals("มีที่จอด", Parking.badge(target(null, venueId)))
        assertNull(Parking.badge(target("ตลาดตัวอย่าง")))                  // the name alone
        assertNull(Parking.badge(target("ตลาดนัดจตุจักร", "ChIJexample0123456"))) // another venue
    }

    @Test fun automotiveWithoutIdNeedsBothNameAndPosition() {
        val market = Parking.Target(13.74027, 100.55988, "ตลาดตัวอย่าง ริมคลอง", null)   // ~33 m from the venue
        assertEquals("มีที่จอด", Parking.badge(market))
        assertNull(Parking.badge(market.copy(label = "ตัวอย่าง คอร์เนอร์")))
        assertNull(Parking.badge(market.copy(id = "different")))
        assertNull(Parking.badge(market.copy(lat = 13.749)))
        s.update("auto", market.copy(label = "ตลาดตัวอย่าง"), 450)
        done.single()(listOf(Parking.Lot(13.74, 100.55988, "ที่จอดรถตลาดตัวอย่าง")))
        assertEquals(1, visible.size)
        assertNull(badge)
    }

    @Test fun publicBuildHasNoReviewedVenues() {
        if (BuildConfig.PUBLIC) assertTrue(ParkingReviewed.VENUES.isEmpty())
    }

    @Test fun genericDestinationsDoNotClaimUnrelatedLots() {
        for (name in listOf("ลานจอดรถ", "ที่จอดรถ", "Parking", "Parking Lot")) {
            assertTrue(Parking.select(target(name), listOf(lot("$name โรงพยาบาล", 50.0))).isEmpty())
        }
    }

    // ---- one approach ----

    private val done = ArrayList<(List<Parking.Lot>?) -> Unit>()
    private var visible = listOf<Parking.Lot>()
    private var badge: Parking.Target? = null // where the "มีที่จอด" badge is drawn
    private var shows = 0
    private val s = Parking.Session({ _, cb -> done += cb }, { l, b -> visible = l; badge = b; shows++ })

    @Test fun approachOnce() {
        val t = target("ตลาดนัดจตุจักร")
        val lots = listOf(lot("ลานจอดรถ ตลาดนัดจตุจักร", 100.0))
        s.update("k", t, 2001); assertEquals(0, done.size)
        s.update("k", t, 2000); assertEquals(1, done.size)
        done[0](lots); assertEquals(lots, visible)
        s.update("k", t, 1999); assertEquals(lots, visible)
        s.update("k", t, null); assertTrue(visible.isEmpty())          // missing distance hides, no new lookup
        s.update("k", t, 2100); assertTrue(visible.isEmpty())
        s.update("k", t, 1800); assertEquals(lots, visible)
        s.update("k", t, 1700); s.update("k", t, 1700)
        assertEquals(1, done.size)
        assertEquals(3, shows)                                          // no repeated draw of the same pins
    }

    @Test fun newTrip() {
        val a = target("ตลาดนัดจตุจักร"); val b = target("ตลาดยิ่งเจริญ", m = 5000.0)
        s.update("k", a, 350); assertEquals(1, done.size)                // a short trip: one lookup on entry
        s.update("k", b, 340); assertEquals(2, done.size)                // destination replaced
        s.update(null, null, null)                                       // navigation ended
        s.update("k", b, 330); assertEquals(3, done.size)                // restarted: same key, same place, new lookup
        val newPins = listOf(lot("ที่จอดรถตลาดยิ่งเจริญ", 5100.0))
        done[2](newPins)
        done[0](listOf(lot("ลานจอดรถ ตลาดนัดจตุจักร", 100.0))); done[1](listOf(lot("ลานจอดรถสาธารณะ เก่า", 5050.0)))
        assertEquals(newPins, visible)
    }

    @Test fun failure_emptyOrQuota_noPolling() {
        val t = target("ตลาดตัวอย่าง", venueId)
        s.update("k", t, 900); done[0](null)                             // network error or quota: no pins
        assertTrue(visible.isEmpty()); assertEquals(t, badge)            // the reviewed badge needs no lookup
        repeat(5) { s.update("k", t, 800 - it) }
        assertEquals(1, done.size)
        s.update("k", t, 2500); assertNull(badge)                        // outside the threshold: nothing
        s.update(null, null, null); assertTrue(visible.isEmpty()); assertNull(badge)
        val e = target("ตลาดนัดจตุจักร")
        s.update("k2", e, 500); done[1](emptyList()); assertTrue(visible.isEmpty()); s.update("k2", e, 400)
        assertEquals(2, done.size)
    }

    @Test fun badgeMovesWithANewTarget_evenWithTheSameText() {
        val a = target("ตลาดตัวอย่าง", venueId); val b = target("ตลาดตัวอย่าง", venueId, m = 80.0)
        s.update("k", a, 900); done[0](null); assertEquals(a, badge)
        s.update("k", b, 800); assertEquals(b, badge)                    // same "มีที่จอด", new point: drawn again there
        assertEquals(2, shows)
    }

    // ---- the numbered list both screens share (Parking.visible: P1..P5 = index 0..4) ----

    @Test fun selectionExpires() {
        val t = target("ตลาดนัดจตุจักร")
        val lots = listOf(lot("ลานจอดรถ ตลาดนัดจตุจักร 1", 100.0), lot("ลานจอดรถ ตลาดนัดจตุจักร 2", 200.0))
        s.update("k", t, 500); done[0](lots)
        val previous = Parking.visible
        assertEquals(lots, previous)
        assertEquals(lots[1], Parking.choice(previous, 1))
        // a new trip with the same coordinates: the old tap is dead, the new list has its own identity
        s.update("k2", t, 500); done[1](lots)
        assertEquals(lots, Parking.visible)
        assertNull(Parking.choice(previous, 0))
        assertEquals(lots[0], Parking.choice(Parking.visible, 0))
    }

    @Test fun selectionExpires_synchronousAnswer_stillGetsANewIdentity() {
        val sync = Parking.Session({ _, cb -> cb(listOf(lot("ลานจอดรถ ตลาดนัดจตุจักร", 100.0))) }, { _, _ -> })
        val t = target("ตลาดนัดจตุจักร")
        sync.update("k", t, 500)
        val previous = Parking.visible
        sync.update("k2", t, 500) // same lots, same target, new trip
        assertEquals(previous, Parking.visible)
        assertNull(Parking.choice(previous, 0))
        assertEquals(previous[0], Parking.choice(Parking.visible, 0))
        sync.update(null, null, null)
    }

    @Test fun lostDistanceClearsTheSharedList() {
        val t = target("ตลาดนัดจตุจักร")
        s.update("k", t, 500); done[0](listOf(lot("ลานจอดรถ ตลาดนัดจตุจักร", 100.0)))
        val previous = Parking.visible
        assertEquals(1, previous.size)
        s.update("k", t, null)
        assertTrue(Parking.visible.isEmpty()); assertNull(Parking.choice(previous, 0))
        s.update("k", t, 400) // back in range: the old snapshot stays dead, the list is new
        assertEquals(1, Parking.visible.size); assertNull(Parking.choice(previous, 0))
        s.update(null, null, null)
        assertTrue(Parking.visible.isEmpty())
    }

    @Test fun badgeAloneHasNoButton() {
        val t = target("ตลาดตัวอย่าง", venueId)
        s.update("k", t, 500); done[0](null)
        assertEquals(t, badge)
        assertTrue(Parking.visible.isEmpty())
        assertNull(Parking.choice(Parking.visible, 0))
    }

    @Test fun choiceNeedsTheCurrentSnapshotAndARealIndex() {
        val t = target("ตลาดนัดจตุจักร")
        s.update("k", t, 500); done[0](listOf(lot("ลานจอดรถ ตลาดนัดจตุจักร", 100.0)))
        val now = Parking.visible
        assertNull(Parking.choice(now, -1)); assertNull(Parking.choice(now, 1)); assertNull(Parking.choice(now, 5))
        assertNull(Parking.choice(now.toMutableList(), 0)) // a copy is not the published list
        assertEquals(now[0], Parking.choice(now, 0))
        s.update(null, null, null)
    }

    // ---- confirm: the tap's own snapshot is re-checked just before Maps starts (parking-select Task 2) ----

    @Test fun staleDialog() {
        val sync = Parking.Session({ _, cb -> cb(listOf(lot("ลานจอดรถ ตลาดนัดจตุจักร", 100.0))) }, { _, _ -> })
        val t = target("ตลาดนัดจตุจักร")
        sync.update("k", t, 500)
        val previous = Parking.visible
        sync.update("k2", t, 500) // the dialog is open and a new trip publishes the same coordinates at the same index
        assertEquals(previous, Parking.visible)
        assertFalse(Parking.confirm(previous, 0) { error("stale launch") })
        sync.update(null, null, null)
    }

    @Test fun staleDialog_aDifferentLotAtTheSameIndex() {
        val t = target("ตลาดนัดจตุจักร")
        s.update("k", t, 500); done[0](listOf(lot("ลานจอดรถ ตลาดนัดจตุจักร", 100.0)))
        val previous = Parking.visible
        s.update("k2", t, 500); done[1](listOf(lot("ลานจอดรถ ตลาดนัดจตุจักร ฝั่งตรงข้าม", 300.0)))
        val launched = ArrayList<Parking.Lot>()
        assertFalse(Parking.confirm(previous, 0) { launched += it; true })
        assertTrue(launched.isEmpty())
        assertTrue(Parking.confirm(Parking.visible, 0) { launched += it; true }) // only the current list picks, and its own lot
        assertEquals(listOf("ลานจอดรถ ตลาดนัดจตุจักร ฝั่งตรงข้าม"), launched.map { it.name })
        s.update(null, null, null)
    }

    @Test fun confirm_badIndexOrACopyNeverLaunches() {
        val t = target("ตลาดนัดจตุจักร")
        s.update("k", t, 500); done[0](listOf(lot("ลานจอดรถ ตลาดนัดจตุจักร", 100.0)))
        val now = Parking.visible
        for (i in listOf(-1, 1, 5)) assertFalse(Parking.confirm(now, i) { error("no lot there") })
        assertFalse(Parking.confirm(now.toMutableList(), 0) { error("a copy is not the published list") })
        s.update(null, null, null)
    }

    @Test fun confirm_launchedOnce_thenTheListIsSpent() {
        val t = target("ตลาดนัดจตุจักร")
        s.update("k", t, 500); done[0](listOf(lot("ลานจอดรถ ตลาดนัดจตุจักร", 100.0)))
        val now = Parking.visible
        var n = 0
        assertTrue(Parking.confirm(now, 0) { n++; true })
        assertEquals(1, n)
        assertTrue(Parking.visible.isEmpty())                      // the buttons go at once, not at the next fix
        assertFalse(Parking.confirm(now, 0) { n++; true }); assertEquals(1, n) // a second tap cannot start Maps again
        s.update(null, null, null)
    }

    @Test fun confirm_refusedLaunch_leavesTheListAndCancelCostsNothing() {
        val t = target("ตลาดนัดจตุจักร")
        s.update("k", t, 500); done[0](listOf(lot("ลานจอดรถ ตลาดนัดจตุจักร", 100.0)))
        val now = Parking.visible
        assertFalse(Parking.confirm(now, 0) { false })             // Maps missing / refused
        assertTrue(Parking.visible === now)                        // still the current list: P1 can be tried again; cancel never calls confirm
        s.update(null, null, null)
    }

    @Test fun handOff_marksAndRoutesOnlyAfterMapsStarted() {
        val l = lot("ลานจอดรถ ตลาดนัดจตุจักร", 100.0)
        val seen = ArrayList<String>()
        assertTrue(Parking.handOff(l, { seen += "open"; true }) { seen += "started" })
        assertEquals(listOf("open", "started"), seen)
        seen.clear()
        assertFalse(Parking.handOff(l, { seen += "open"; false }) { seen += "started" }) // Maps missing
        assertFalse(Parking.handOff(l, { throw SecurityException("forbidden") }) { seen += "started" })
        assertFalse(Parking.handOff(l, { throw IllegalStateException("gone") }) { seen += "started" })
        assertEquals(listOf("open"), seen)
    }

    @Test fun lotsFromTheWorker() {
        assertEquals(listOf(Parking.Lot(13.81, 100.51, "ลานจอดรถสาธารณะ")),
            Parking.parseLots("""{"lots":[{"lat":13.81,"lon":100.51,"name":"ลานจอดรถสาธารณะ"},{"lat":"x","lon":1,"name":"a"},{"lat":1e999,"lon":1,"name":"b"}]}"""))
        assertEquals(emptyList<Parking.Lot>(), Parking.parseLots("""{"lots":[]}"""))
        assertNull(Parking.parseLots("""{"error":"daily cap reached"}"""))
        assertNull(Parking.parseLots("<html>"))
    }

    // ---- offline OSM fallback (plan parking-osm Task 2) ----

    private fun osmLot(name: String, m: Double) = Parking.Lot(13.8 + m * dLat, 100.5, name, osmPublic = true)

    @Test fun emptyAfterFiltering() {
        val t = target("ตลาดตัวอย่าง")
        assertEquals(1, Parking.select(t, listOf(osmLot("ที่จอดรถ", 100.0))).size)               // explicit public access: kept without a name match
        assertTrue(Parking.select(t, listOf(lot("ที่จอดรถ", 100.0))).isEmpty())                  // the same lot from TomTom: not enough evidence
        assertTrue(Parking.select(t, listOf(osmLot("ลานจอดรถ พนักงาน", 100.0), osmLot("Customer only", 100.0))).isEmpty())
    }

    @Test fun fallback_sixRejectedTomTomResults_useTheExtract() {
        val t = target("ตลาดตัวอย่าง")
        val rejected = List(6) { lot("ลานจอดรถบริษัท $it", 100.0 + it) }
        val osm = listOf(osmLot("ที่จอดรถ", 200.0))
        assertEquals(osm, Parking.withFallback(t, rejected) { osm })
    }

    @Test fun fallback_429_timeout_offline_useTheExtractOnce() {
        val t = target("ตลาดตัวอย่าง"); var reads = 0
        val osm = listOf(osmLot("ที่จอดรถ", 200.0))
        assertEquals(osm, Parking.withFallback(t, null) { reads++; osm })                       // error, quota or no network: primary = null
        assertEquals(1, reads)
        assertEquals(osm, Parking.withFallback(t, emptyList()) { osm })
    }

    @Test fun fallback_aGoodTomTomAnswerNeverOpensTheAsset() {
        val t = target("ตลาดนัดจตุจักร")
        val tt = listOf(lot("ลานจอดรถ ตลาดนัดจตุจักร", 100.0))
        var reads = 0
        assertEquals(tt, Parking.withFallback(t, tt) { reads++; listOf(osmLot("ที่จอดรถ", 50.0)) })
        assertEquals(0, reads)
    }

    @Test fun fallback_missingOrUselessAsset_keepsThePrimaryAnswer() {
        val t = target("ตลาดตัวอย่าง", venueId)
        assertNull(Parking.withFallback(t, null) { null })                                      // asset missing or unreadable
        assertEquals(emptyList<Parking.Lot>(), Parking.withFallback(t, emptyList()) { null })
        assertEquals(emptyList<Parking.Lot>(), Parking.withFallback(t, emptyList()) { listOf(osmLot("ลานจอดรถ พนักงาน", 50.0)) }) // nothing selectable
        s.update("k", t, 900); done[0](Parking.withFallback(t, null) { null })
        assertTrue(visible.isEmpty()); assertEquals(t, badge)                                   // the reviewed badge stays
    }

    @Test fun fallback_oldOfflineAnswerCannotReviveEndedGuidance() {
        val t = target("ตลาดตัวอย่าง")
        s.update("k", t, 900); s.update(null, null, null)                                       // the trip ended while the file was read
        done[0](listOf(osmLot("ที่จอดรถ", 100.0)))
        assertTrue(visible.isEmpty())
        s.update("k", t, 800); assertEquals(2, done.size)                                      // a restart asks again, the old answer stays dropped
        done[0](listOf(osmLot("ที่จอดรถ", 100.0))); assertTrue(visible.isEmpty())
    }

    @Test fun extractLotsReachThePageWithTheAttributionFlag() {
        assertEquals("""[{"lat":${13.8 + 100 * dLat},"lon":100.5}],null,true""", Parking.js(listOf(osmLot("ที่จอดรถ", 100.0)), null))
        assertEquals("[],null", Parking.js(emptyList(), null))
        assertFalse(Parking.parseLots("""{"lots":[{"lat":13.81,"lon":100.51,"name":"public"}]}""")!![0].osmPublic) // the Worker parser never sets it
    }

    @Test fun pageArguments_coordinatesOnly() {
        val js = Parking.js(listOf(lot("<b>\"x</b>", 100.0)), target("ร้าน\"');alert(1)//", m = 5.0))
        assertEquals("""[{"lat":${13.8 + 100 * dLat},"lon":100.5}],{"lat":${13.8 + 5 * dLat},"lon":100.5}""", js)
        assertEquals("[],null", Parking.js(emptyList(), null))
    }
}
