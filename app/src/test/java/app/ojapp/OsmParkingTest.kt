package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The packaged plain `parking-osm.tsv` (plan parking-osm Task 2). The real asset is read in owner/test (OsmParkingAssetTest). */
class OsmParkingTest {
    private val lat0 = 13.8
    private val lon0 = 100.5
    private val target = Parking.Target(lat0, lon0, "ตลาดตัวอย่าง", null)

    private fun metres(dLat: Double) = EvStations.haversineKm(lat0, lon0, lat0 + dLat, lon0) * 1000
    /** The largest northward offset (degrees) still within [m] metres by the same haversine the reader uses. */
    private fun within(m: Double): Double {
        var lo = 0.0; var hi = 0.01
        repeat(60) { val mid = (lo + hi) / 2; if (metres(mid) <= m) lo = mid else hi = mid }
        return lo
    }

    private fun tsv(vararg rows: String) =
        (listOf("# header line", "# (c) OpenStreetMap contributors", "# Columns: lat lon access name") + rows).joinToString("\n", postfix = "\n")
    private fun row(dLat: Double, access: String = "yes", name: String = "") = "%.9f\t%.9f\t%s\t%s".format(java.util.Locale.US, lat0 + dLat, lon0, access, name)
    private fun near(text: String, t: Parking.Target = target) = OsmParking.near(text.byteInputStream(Charsets.UTF_8), t)

    @Test fun metadataIsSkipped_namedAndUnnamedRowsRead_unnamedGetsTheGenericLabel() {
        val lots = near(tsv(row(0.0005, name = "ลานจอดรถ ตัวอย่าง"), row(0.001, name = "")))
        assertEquals(listOf("ลานจอดรถ ตัวอย่าง", "ที่จอดรถ"), lots.map { it.name })
        assertTrue(lots.all { it.osmPublic })
    }

    @Test fun trailingTabOnTheLastLine_withoutANewline_isStillAnUnnamedLot() {
        val lots = near("# h\n13.800500\t100.500000\tpublic\t") // no final \n, empty name field
        assertEquals(1, lots.size); assertEquals("ที่จอดรถ", lots[0].name)
    }

    @Test fun radiusIs500mInclusive() {
        val edge = within(500.0)
        assertTrue(metres(edge) <= 500.0)
        assertEquals(1, near(tsv(row(edge))).size)                    // 500 m: in
        assertEquals(0, near(tsv(row(edge + 1e-6))).size)             // 0.1 m further: out
        assertEquals(0, near(tsv(row(within(501.0)))).size)           // 501 m: out
        assertEquals(1, near(tsv(row(within(499.0)))).size)
    }

    @Test fun onlyExplicitYesOrPublicAccess() {
        val rows = listOf("yes", "public", "no", "private", "customers", "permissive", "destination", "permit", "unknown", "", "YES").map { row(0.0002, it, "a $it") }
        assertEquals(listOf("a yes", "a public"), near(tsv(*rows.toTypedArray())).map { it.name })
    }

    @Test fun badRowsAreSkipped_notFatal() {
        val rows = arrayOf(
            "x\t100.5\tyes\tn", "13.8001\t100.5\tyes", "13.8001\t100.5\tyes\tn\textra", "13.8001\tNaN\tyes\tn", "NaN\t100.5\tyes\tn",
            "13.8001\t1e999\tyes\tn", "99.0\t100.5\tyes\tfar", "", "   ", "\u0000\u0001ÿ garbage", row(0.0003, name = "good"))
        assertEquals(listOf("good"), near(tsv(*rows)).map { it.name })
    }

    @Test fun corruptBytes_giveNoLots_andDoNotThrow() {
        val junk = ByteArray(4096) { (it * 37 + 11).toByte() }
        assertTrue(OsmParking.near(junk.inputStream(), target).isEmpty())
        assertTrue(OsmParking.near(ByteArray(0).inputStream(), target).isEmpty())
        // a gzip stream is not the packaged plain text (AGP un-gzips the asset)
        val gz = java.io.ByteArrayOutputStream().also { o -> java.util.zip.GZIPOutputStream(o).use { it.write(tsv(row(0.0003)).toByteArray()) } }.toByteArray()
        assertTrue(OsmParking.near(gz.inputStream(), target).isEmpty())
    }

    @Test fun osmLotsPassSelection_privateNamesStayOut_duplicatesAndCapApply() {
        val rows = mutableListOf(
            row(0.0001), row(0.0001 + 10 / 110_540.0),                               // unnamed, 10 m apart: one lot
            row(0.0003 + 60 / 110_540.0),                                           // unnamed, 60 m from the first: kept
            row(0.0004, name = "ลานจอดรถ พนักงาน"), row(0.0004, name = "Staff parking"))   // private by name
        for (i in 1..8) rows += row(0.001 * i, name = "ลานจอดรถ $i")
        val picked = Parking.select(target, near(tsv(*rows.toTypedArray())))
        assertEquals(Parking.MAX_LOTS, picked.size)
        assertTrue(picked.none { it.name.contains("พนักงาน") || it.name.contains("Staff") })
        assertEquals(2, Parking.select(target, near(tsv(rows[0], rows[1], rows[2]))).size)
    }

    @Test fun noticeIsTheLeadingCommentLines() {
        assertEquals("header line\n(c) OpenStreetMap contributors\nColumns: lat lon access name", OsmParking.notice(tsv(row(0.0001)).byteInputStream()))
        assertEquals("", OsmParking.notice(ByteArray(0).inputStream()))
    }
}
