package app.ojapp

import org.junit.Assert.*
import org.junit.Test

class ParkingGuidanceTest {
    private val route = RouteLine.Core({}, { false }, {})
    private val trip = NavState.Snap("maps", sub = "1 นาที · 50 ม.")
    private val replies = mutableListOf<(List<Parking.Lot>?) -> Unit>()
    private var pins = emptyList<Parking.Lot>()
    private val session = Parking.Session({ _, cb -> replies.add(cb) }, { lots, _ -> pins = lots })

    @Test fun restartWhileParkedDropsLateReplyEvenWithSameNotificationKey() {
        route.setDest(13.81, 100.5, "voice", 0)
        route.onFix(13.809, 100.5, 0.0, 0.0, trip, 1)
        route.updateParking(session, trip)
        route.updateParking(session, NavState.Snap())
        route.updateParking(session, trip)
        replies.first()(listOf(Parking.Lot(13.81, 100.5, "Public parking")))
        assertTrue(pins.isEmpty())
        route.onFix(13.809, 100.5, 0.0, 0.0, trip, 2)
        route.updateParking(session, trip)
        assertEquals(2, replies.size)
    }

    @Test fun approachByRoadCanContinueAfterStraightLineArrival() {
        val approach = trip.copy(sub = "2 นาที · 350 ม.")
        route.setDest(13.81, 100.5, "voice", 0)
        route.onFix(13.81, 100.5, 0.0, 0.0, approach, 1)
        route.updateParking(session, approach)
        replies.single()(listOf(Parking.Lot(13.81, 100.5, "Public parking")))
        route.updateParking(session, approach.copy(sub = "2 นาที · 300 ม."))
        assertEquals(1, pins.size)
        route.updateParking(session, trip.copy(sub = "3 นาที · 800 ม."))
        assertTrue(pins.isEmpty())
        assertNull(route.target)
    }

    @Test fun newGuidanceAfterArrivalCannotReuseOldPins() {
        route.setDest(13.81, 100.5, "voice", 0)
        route.onFix(13.81, 100.5, 0.0, 0.0, trip, 1)
        route.updateParking(session, trip)
        replies.single()(listOf(Parking.Lot(13.81, 100.5, "Public parking")))
        assertEquals(1, pins.size)
        route.updateParking(session, trip.copy(sub = "3 นาที · 800 ม."))
        assertTrue(pins.isEmpty())
        assertNull(route.target)
    }
}
