package app.ojapp

import java.io.InputStream

/**
 * Reader for the owner's offline OSM extract (`assets/parking-osm.tsv`, plain text: AGP un-gzips the `.gz` source). Metadata lines start
 * with `#` (licence, source, date). Data lines are exactly `lat<TAB>lon<TAB>access<TAB>name`, access `yes` or `public`, name possibly empty.
 */
object OsmParking {
    const val ASSET = "parking-osm.tsv"
    const val RADIUS_M = 500.0
    /** Display name of a lot the extract does not name. */
    const val UNNAMED = "ที่จอดรถ"

    /** Valid rows within [RADIUS_M] (inclusive) of [target]; bad rows and non-text bytes give nothing, never an exception from parsing. */
    fun near(input: InputStream, target: Parking.Target): List<Parking.Lot> =
        input.bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.mapNotNull(::row).filter { EvStations.haversineKm(target.lat, target.lon, it.lat, it.lon) * 1000 <= RADIUS_M }.toList()
        }

    private fun row(line: String): Parking.Lot? {
        if (line.startsWith("#")) return null
        val f = line.split('\t')
        if (f.size != 4 || f[2] != "yes" && f[2] != "public") return null
        val lat = f[0].toDoubleOrNull()?.takeIf { it.isFinite() && it in -90.0..90.0 } ?: return null
        val lon = f[1].toDoubleOrNull()?.takeIf { it.isFinite() && it in -180.0..180.0 } ?: return null
        return Parking.Lot(lat, lon, f[3].trim().ifEmpty { UNNAMED }, osmPublic = true)
    }

    /** The leading `#` lines without the marker: source, © OpenStreetMap contributors and the ODbL notice, for the centre screen. */
    fun notice(input: InputStream): String =
        input.bufferedReader(Charsets.UTF_8).useLines { lines -> lines.takeWhile { it.startsWith("#") }.joinToString("\n") { it.removePrefix("#").trim() } }
}
