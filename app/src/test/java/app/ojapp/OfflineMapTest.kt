package app.ojapp

import org.junit.Assert.*
import org.junit.Test

class OfflineMapTest {
    private val sha = "98a27a43ebbbdcb2a7716e6469a9b485c148751cdbd3df52140f065ea225669f"

    @Test fun rangeBounded() = assertEquals(0L..16383L, OfflineMap.parseRange("bytes=0-16383", 1_000_000))
    @Test fun rangeOpenEnded() = assertEquals(100L..999L, OfflineMap.parseRange("bytes=100-", 1000))
    @Test fun rangeClamped() = assertEquals(900L..999L, OfflineMap.parseRange("bytes=900-5000", 1000))
    @Test fun rangeRejected() {
        listOf("bytes=1000-", "bytes=5-2", "items=0-1", "bytes=-500", "bytes=a-b", "bytes=0-1,5-6", "").forEach { assertNull(it, OfflineMap.parseRange(it, 1000)) }
        assertNull(OfflineMap.parseRange(null, 1000))
    }

    @Test fun parseValid() {
        val m = OfflineMap.parse("""{"file":"thailand-20261125-z13.pmtiles","bytes":244374360,"sha256":"$sha","maxzoom":13}""")!!
        assertEquals("thailand-20261125-z13.pmtiles", m.file); assertEquals(244374360L, m.bytes); assertEquals(sha, m.sha256); assertEquals(13, m.maxzoom)
    }
    @Test fun parseRejects() {
        assertNull("path traversal", OfflineMap.parse("""{"file":"../x.pmtiles","bytes":5,"sha256":"$sha","maxzoom":13}"""))
        assertNull("other name", OfflineMap.parse("""{"file":"world.pmtiles","bytes":5,"sha256":"$sha","maxzoom":13}"""))
        assertNull("no sha", OfflineMap.parse("""{"file":"thailand-20261125-z13.pmtiles","bytes":5,"maxzoom":13}"""))
        assertNull("short sha", OfflineMap.parse("""{"file":"thailand-20261125-z13.pmtiles","bytes":5,"sha256":"abc","maxzoom":13}"""))
        assertNull("bytes not a number", OfflineMap.parse("""{"file":"thailand-20261125-z13.pmtiles","bytes":"big","sha256":"$sha","maxzoom":13}"""))
        assertNull("zero bytes", OfflineMap.parse("""{"file":"thailand-20261125-z13.pmtiles","bytes":0,"sha256":"$sha","maxzoom":13}"""))
        assertNull("no maxzoom", OfflineMap.parse("""{"file":"thailand-20261125-z13.pmtiles","bytes":5,"sha256":"$sha"}"""))
    }

    @Test fun newerByDate() {
        assertTrue(OfflineMap.isNewer("thailand-20261201-z13.pmtiles", "thailand-20261125-z13.pmtiles"))
        assertTrue("no map yet", OfflineMap.isNewer("thailand-20261201-z13.pmtiles", null))
    }
    @Test fun notNewer() {
        assertFalse("same file", OfflineMap.isNewer("thailand-20261125-z13.pmtiles", "thailand-20261125-z13.pmtiles"))
        assertFalse("older", OfflineMap.isNewer("thailand-20261101-z13.pmtiles", "thailand-20261125-z13.pmtiles"))
        assertFalse("same date other zoom", OfflineMap.isNewer("thailand-20261125-z14.pmtiles", "thailand-20261125-z13.pmtiles"))
        assertFalse("malformed latest", OfflineMap.isNewer("world.pmtiles", "thailand-20261125-z13.pmtiles"))
        assertFalse("malformed current", OfflineMap.isNewer("thailand-20261201-z13.pmtiles", "junk"))
    }
    @Test fun thaiDateLabel() {
        assertEquals("25 พ.ย. 2026", OfflineMap.thaiDate("thailand-20261125-z13.pmtiles"))
        assertEquals("5 ม.ค. 2027", OfflineMap.thaiDate("thailand-20270105-z13.pmtiles"))
        assertNull(OfflineMap.thaiDate("thailand-20261325-z13.pmtiles"))
        assertNull(OfflineMap.thaiDate("x"))
        assertNull(OfflineMap.thaiDate(null))
    }
}
