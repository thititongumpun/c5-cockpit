package app.ojapp

/** Public build: no reviewed venues, so no "มีที่จอด" badge. The owner build compiles its own list from outside the export. */
object ParkingReviewed {
    val VENUES = emptyMap<String, Parking.Reviewed>()
}
