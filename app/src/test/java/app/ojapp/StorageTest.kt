package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StorageTest {
    @Test
    fun formattingAndLogFields() {
        assertEquals("10.0 GB", Storage.formatGb(10_737_418_240L))
        assertEquals("1.5 GB", Storage.formatSize(1_610_612_736L))
        assertEquals("450.0 MB", Storage.formatSize(471_859_200L))

        val r = Storage.fromPackages(
            10L, 20L,
            listOf(
                Storage.PkgUsage("com.example.maps", 500_000_000L, 2_000_000_000L, 100_000_000L),
                Storage.PkgUsage("com.spotify.music", 150_000_000L, 4_200_000_000L, 900_000_000L),
            ),
        )
        val fields = Storage.logFields(r)
        assertEquals(10L, fields["free"])
        assertEquals(20L, fields["total"])
        assertEquals(2, fields["pkg_count"])
        @Suppress("UNCHECKED_CAST")
        val top = fields["top"] as List<Map<String, Any?>>
        assertEquals("com.spotify.music", top[0]["pkg"])
        assertEquals(5_250_000_000L, top[0]["total"])

        val emptyFields = Storage.logFields(Storage.fromPackages(1L, 2L, emptyList()))
        assertEquals(0, emptyFields["pkg_count"])
        assertEquals(emptyList<Any>(), emptyFields["top"])
        val json = ProbeJson.row(1L, "storage", emptyFields)
        assertTrue(json.contains("\"pkg_count\":0"))
        assertTrue(json.contains("\"top\":[]"))
    }

    @Test
    fun fromPackagesSortsBiggestFirst() {
        val r = Storage.fromPackages(5L, 10L, listOf(Storage.PkgUsage("a", 1, 1, 1), Storage.PkgUsage("b", 5, 5, 5)), "why")
        assertEquals(listOf("b", "a"), r.packages.map { it.name })
        assertEquals("why", r.note)
        assertFalse(r.isEmpty)
        assertTrue(Storage.fromPackages(null, null, emptyList()).isEmpty)
    }
}
