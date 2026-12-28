package app.ojapp

import java.util.Locale

/** Parking near a confirmed destination in the last 2,000 m: which TomTom lots to show, and one lookup per approach. */
object Parking {
    /** A confirmed destination (RouteLine.Core.target): Maps' own point, a Google-checked pin or a point the app gave Maps. */
    data class Target(val lat: Double, val lon: Double, val label: String?, val id: String?)
    /** [osmPublic]: set only by OsmParking for a validated row with explicit access=yes|public, never by the Worker parser. */
    data class Lot(val lat: Double, val lon: Double, val name: String, val osmPublic: Boolean = false)

    const val NEAR_M = 2000
    const val MAX_LOTS = 5
    private const val SAME_LOT_M = 30.0
    private const val MIN_NAME = 5 // a shorter venue name (บ้าน) is found inside unrelated names (หมู่บ้าน)

    private val PRIVATE = Regex("""private|staff|resident|member|ส่วนบุคคล|ส่วนตัว|พนักงาน|ผู้พักอาศัย|สมาชิก|เจ้าหน้าที่""")
    private val RESTRICTED = Regex("""customer|guest|only|ลูกค้า|เฉพาะ|ผู้ป่วย""")
    private val PUBLIC = Regex("""public|สาธารณะ""")

    private val GENERIC = setOf("ลานจอดรถ", "ที่จอดรถ", "อาคารจอดรถ", "parking", "parkinglot", "carpark", "parkinggarage")

    // Venue coordinates identify the destination only. Never draw a lot at this point.
    class Reviewed(val lat: Double, val lon: Double, val names: Set<String>)
    /** Reviewed venues by Google place id (ParkingReviewed: owner data, empty in public). A var so tests can use synthetic venues. */
    internal var reviewed: Map<String, Reviewed> = ParkingReviewed.VENUES

    /**
     * The numbered list both screens show (P1..P5 = index 0..4), published by [Session] on the main thread. Every change, also a
     * replacement with the same coordinates, gets a new list instance, so [choice] can tell a tap on an older list from a current one.
     */
    @Volatile var visible: List<Lot> = emptyList()
        internal set

    /** The lot behind button [index] of [snapshot], only while [snapshot] is still the published list (same instance); else null. */
    fun choice(snapshot: List<Lot>, index: Int): Lot? = if (snapshot === visible) snapshot.getOrNull(index) else null

    /**
     * Start guidance to the lot behind [index] of the [snapshot] a tap was captured on, re-checked here just before [launch]: a list
     * replaced meanwhile (new trip, same coordinates or another lot at that index) never launches. Only a started launch spends the list,
     * so the buttons go at once and a second tap cannot start Maps twice; a refused launch leaves it for another try. Main thread.
     */
    fun confirm(snapshot: List<Lot>, index: Int, launch: (Lot) -> Boolean): Boolean {
        val lot = choice(snapshot, index) ?: return false
        val started = launch(lot)
        if (started) visible = emptyList()
        return started
    }

    /** Open Maps with [open], and only when it started call [started] (mark the navigation, set the route destination). A missing or forbidden Maps leaves the current route alone. */
    fun handOff(lot: Lot, open: (Lot) -> Boolean, started: (Lot) -> Unit): Boolean {
        val ok = try { open(lot) } catch (_: RuntimeException) { false } // ActivityNotFoundException, SecurityException
        if (ok) started(lot)
        return ok
    }

    fun badge(t: Target): String? {
        val known = if (t.id != null) t.id in reviewed else reviewed.values.any { venue ->
            t.label?.let(RouteLine::norm) in venue.names &&
                EvStations.haversineKm(t.lat, t.lon, venue.lat, venue.lon) <= 0.1
        }
        return if (known) "มีที่จอด" else null
    }

    private val SEPARATORS = Regex("""[\s\p{P}\p{S}]+""")
    private fun key(s: String) = s.lowercase(Locale.ROOT).replace(SEPARATORS, "")

    private fun venueNames(target: Target) = target.label?.let { RouteLine.parts(it).take(2).map(::key) }
        .orEmpty().filter { it.length >= MIN_NAME && it !in GENERIC }

    private fun own(names: List<String>, lot: Lot) = key(lot.name).let { n -> names.any { it in n } }

    /**
     * The destination's own lots first (its full name inside the lot's name, not private), then explicitly public lots, each by
     * distance; anything else (another shop's customers, a hospital, a bare "ลานจอดรถ") is out. One lot per name within 30 m.
     */
    fun select(target: Target, lots: List<Lot>): List<Lot> {
        val names = venueNames(target)
        fun d(l: Lot) = EvStations.haversineKm(target.lat, target.lon, l.lat, l.lon)
        val ok = lots.filter { l ->
            val n = l.name.lowercase(Locale.ROOT)
            !PRIVATE.containsMatchIn(n) && (own(names, l) || (l.osmPublic || PUBLIC.containsMatchIn(n)) && !RESTRICTED.containsMatchIn(n))
        }.sortedWith(compareBy({ !own(names, it) }, ::d))
        val out = ArrayList<Lot>()
        for (l in ok) if (out.none { key(it.name) == key(l.name) && EvStations.haversineKm(it.lat, it.lon, l.lat, l.lon) * 1000 <= SAME_LOT_M }) out += l
        return out.take(MAX_LOTS)
    }

    /**
     * TomTom's lots when they give a selectable lot; otherwise (error, quota, offline, or every result rejected) the offline extract from
     * [osm] (null = asset missing or unreadable). One source per answer, never mixed; an unusable extract leaves the primary answer, so the
     * reviewed badge is unchanged. [osm] runs at most once and only when the primary has nothing selectable.
     */
    fun withFallback(target: Target, primary: List<Lot>?, osm: () -> List<Lot>?): List<Lot>? {
        if (primary != null && select(target, primary).isNotEmpty()) return primary
        val offline = try { osm()?.let { select(target, it) } } catch (_: Exception) { null }
        return offline?.takeIf { it.isNotEmpty() } ?: primary
    }

    /**
     * One in-memory approach per navigation ([key]) and destination: the lookup runs once when the remaining distance first reaches
     * [NEAR_M], pins and badge show only within it. A new key or target, or the end (nulls), starts over; an answer of an older approach
     * is dropped. [fetch] answers null on error / quota: no pins, no retry. [show] gets the lots and the badge point (the target, or
     * null): a new point redraws even with the same badge text. Main thread only.
     */
    class Session(private val fetch: (Target, (List<Lot>?) -> Unit) -> Unit, private val show: (List<Lot>, Target?) -> Unit) {
        private var key: String? = null
        private var target: Target? = null
        private var gen = 0
        private var asked = false
        private var lots: List<Lot> = emptyList()
        private var near = false
        private var shown: Pair<List<Lot>, Target?> = emptyList<Lot>() to null
        private var stale = false // a new trip: whatever is drawn again, even identical, must be a new list for the tap check

        init { visible = emptyList() }

        fun update(key: String?, target: Target?, remainM: Int?) {
            if (key != this.key || target != this.target) {
                gen++; this.key = key; this.target = target; asked = false; lots = emptyList()
                stale = shown.first.isNotEmpty()
            }
            near = key != null && target != null && remainM != null && remainM <= NEAR_M
            if (near && !asked) {
                asked = true
                val g = gen; val t = target!!
                fetch(t) { got -> if (g == gen) { lots = select(t, got.orEmpty()); draw() } }
            }
            draw()
        }

        private fun draw() {
            val next = if (near) lots to target?.takeIf { t -> badge(t) != null && lots.none { own(venueNames(t), it) } }
                else emptyList<Lot>() to null
            if (next == shown && !stale) return
            stale = false; shown = next
            visible = next.first.toList() // a fresh instance (the choice check compares identity)
            show(next.first, next.second)
        }
    }

    /** The Worker's `{"lots":[{lat,lon,name}]}`; null for anything else (an error body, HTML). Lots without a finite point are skipped. */
    fun parseLots(json: String): List<Lot>? = try {
        val arr = org.json.JSONObject(json).optJSONArray("lots")
        arr?.let { (0 until it.length()).mapNotNull { i -> it.optJSONObject(i) } }?.mapNotNull { o ->
            val lat = o.optDouble("lat"); val lon = o.optDouble("lon")
            Lot(lat, lon, o.optString("name")).takeIf { lat.isFinite() && lon.isFinite() }
        }
    } catch (_: org.json.JSONException) { null }

    /** `setParking(pins, badge, osm)` arguments: coordinates only, no names (the page draws fixed P / มีที่จอด labels); `,true` = OSM data in use (attribution). */
    fun js(lots: List<Lot>, badgeAt: Target?): String =
        lots.joinToString(",", "[", "]") { """{"lat":${it.lat},"lon":${it.lon}}""" } + "," +
            (badgeAt?.let { """{"lat":${it.lat},"lon":${it.lon}}""" } ?: "null") + (if (lots.any { it.osmPublic }) ",true" else "")
}
