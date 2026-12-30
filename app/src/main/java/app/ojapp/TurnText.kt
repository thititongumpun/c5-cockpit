package app.ojapp

// Parses what Google Maps writes, in Thai or English: both are always accepted (other apps' text, never tr).
object TurnText {
    private val dist = Regex("""^\s*(\d+(?:\.\d+)?) (กม\.|ม\.|ฟุต|ไมล์)""")
    // Maps in English puts a no-break space before the unit and commas in thousands
    private val distEn = Regex("""^\s*(\d+(?:,\d{3})*(?:\.\d+)?)[ \u00a0](km|miles|mi|m|feet|ft|yd)\b""")
    private val dur = Regex("""^(?:(\d+) ชม\.)? ?(?:(\d+) นาที)?$""")
    private val durEn = Regex("""^(?:(\d+) ?(?:hours?|hr|h))? ?(?:(\d+) ?(?:minutes?|min|m))?$""")
    private val prefixes = listOf("มุ่งสู่ ", "วิ่งตรงต่อไปบน ", "toward ", "towards ")
    private val icons = mapOf(
        "2e2eff3803618dca" to 3, "7463bb70adf1d002" to 2, "ae8a66b62dd45c46" to 19, "b7941194e52429b8" to 9, "d91883d2e9a090da" to 9,
        "4eee84f06d3b9be8" to 15, // roundabouts: 26-30 are the clockwise (left-hand traffic) set; 11/12/25 loop the wrong way (roundabout test 2026-11-23)
        "6fa504529be36892" to 26, "e7efcc2e77011ae0" to 29, "b839ea0e72a6a21f" to 28,
        "acb25c5d3ac1dc5f" to 4, "bbcbe489c2aef538" to 5, "c16ba17e61b83e4a" to 15, "13c05525a5f21c12" to 9,
        "7b75d3cc03be1be0" to 4, "e2d602b2aa47f964" to 5, "ac5fe87620be57be" to 15, // keep left / keep right (fork) / destination pin
        "950faa9640e04196" to 19, "df19b2561fb305f5" to 9, // U-turn (second drawing) / merge (like 13c0), unmapped in car logs 11-26 and 12-07
        "7a4f65bbc743f3ac" to 4) // exit left off a highway (ทางออก 2-09, car log 2026-11-23); exit right hash not seen yet

    /** "250 ม." -> 250, "1.2 กม." -> 1200, "500 ฟุต" -> 152, "1 ไมล์" -> 1609, same for "m" / "km" / "ft" / "mi" / "yd"; anything else null. */
    fun distanceMeters(s: String?): Int? {
        val m = s?.let { dist.find(it) ?: distEn.find(it) } ?: return null
        val v = m.groupValues[1].replace(",", "").toDouble()
        return Math.round(v * when (m.groupValues[2]) { "ม.", "m" -> 1.0; "กม.", "km" -> 1000.0; "ฟุต", "ft", "feet" -> 0.3048; "yd" -> 0.9144; else -> 1609.344 }).toInt()
    }

    /** Plan 117: after guidance Maps Automotive keeps its navigation notification up as "อยู่ในโหมดขับรถของ Google Maps"
     *  (no distance, no text, no sub text; car 2026-12-13): that is not a trip. */
    fun drivingModeOnly(title: String?, text: String?, sub: String?) = distanceMeters(title) == null && text.isNullOrBlank() && sub.isNullOrBlank()

    /** "36 นาที · 14 กม. · จะมาถึง 17:01 น." -> (remainSec 2160, remainDist 14000); null when unparsable. */
    fun parseSub(sub: String?): Pair<Int, Int>? {
        val p = sub?.split(" · ") ?: return null
        if (p.size < 2 || p[0].isBlank()) return null
        val t = p[0].replace('\u00a0', ' ').trim()
        val m = dur.matchEntire(t) ?: durEn.matchEntire(t) ?: return null
        val d = distanceMeters(p[1]) ?: return null
        return ((m.groupValues[1].toIntOrNull() ?: 0) * 3600 + (m.groupValues[2].toIntOrNull() ?: 0) * 60) to d
    }

    // keeps the AM/PM of an English 12-hour clock
    private val clock = Regex("""\d{1,2}:\d{2}(?:[ \u00a0\u202f]?[AaPp][Mm])?""")

    /** "36 นาที · 14 กม. · จะมาถึง 17:01 น." -> "14 กม. · 17:01" (Maps' own distance and clock text); no clock -> just the distance; null when unparsable. */
    fun tripLine(sub: String?): String? {
        if (parseSub(sub) == null) return null
        val p = sub!!.split(" · ")
        val c = p.getOrNull(2)?.let { clock.find(it)?.value }
        return if (c == null) p[1].trim() else "${p[1].trim()} · $c"
    }

    fun road(text: String?): String {
        val t = text ?: return ""
        return prefixes.firstOrNull { t.startsWith(it) }?.let { t.removePrefix(it) } ?: t
    }

    /** Cluster card road line (owner photo IMG_1559 2026-12-01: "ถนน วิภาวดีรังสิต" was too wide, so the car scrolled it): the full text,
     *  shorter: no leading "ถนน" / "ถ." (car log 09:04: Maps writes "ถ. วิภาวดีรังสิต"), "ถนนหมายเลข 31" / "ทางหลวงหมายเลข 31" -> "ทล. 31". Never cut (owner: full text). */
    fun cardRoad(text: String?): String =
        road(text).trim().replace(Regex("""^(?:ถนน|ทางหลวง)\s*หมายเลข\s*"""), "ทล. ").let { r -> listOf("ถนน", "ถ.").firstOrNull { r.startsWith(it) }?.let { r.removePrefix(it) } ?: r }.trim()
            .replace("ทางหลวงหมายเลข ", "ทล. ")

    const val REROUTING = "กำลังกำหนดเส้นทางใหม่"
    fun isRerouting(s: String?) = s != null && (s.startsWith(REROUTING) || s.startsWith("Rerouting"))

    /** Rerouting frames carry no distance: keep the last good frame instead of "0 m" with a turn icon. Arrival keeps the icon with 0. */
    fun keepLastFrame(dist: Int?, title: String?, text: String?, sub: String?): Boolean =
        dist == null && listOf(title, text, sub).any(::isRerouting)

    /** Parked at the start Maps says "0 m" (or nothing) until the car joins the route: show the trip distance instead. */
    fun shownDist(dist: Int?, trip: Int?, moved: Boolean): Int =
        if (!moved && (dist ?: 0) == 0 && trip != null) trip else dist ?: 0

    /** 16-hex icon hash (no ".png") -> cluster TURN_TYPE; unknown -> 0 (no arrow). */
    fun turnType(hash: String?): Int = icons[hash] ?: 0
}
