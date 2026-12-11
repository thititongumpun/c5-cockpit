package app.ojapp

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TileCacheTest {
    @get:Rule val tmp = TemporaryFolder()
    private val t = TileCache.Tile(17, 100, 200)
    private val png = byteArrayOf(1, 2, 3)

    @Test fun parse_acceptsOsmTilesOnly() {
        assertEquals(t, TileCache.parse("https://tile.openstreetmap.org/17/100/200.png"))
        assertEquals(TileCache.Tile(0, 0, 0), TileCache.parse("https://tile.openstreetmap.org/0/0/0.png"))
        assertEquals(TileCache.Tile(19, 524287, 524287), TileCache.parse("https://tile.openstreetmap.org/19/524287/524287.png"))
        listOf(
            "http://tile.openstreetmap.org/17/100/200.png",
            "https://a.tile.openstreetmap.org/17/100/200.png",
            "https://evil.example/17/100/200.png",
            "https://tile.openstreetmap.org/17/100/200.png?x=1",
            "https://tile.openstreetmap.org/17/100/200.jpg",
            "https://tile.openstreetmap.org/20/1/1.png",          // beyond maxZoom
            "https://tile.openstreetmap.org/3/8/0.png",           // x outside 2^z
            "https://tile.openstreetmap.org/3/0/8.png",
            "https://tile.openstreetmap.org/17/-1/200.png",
            "https://tile.openstreetmap.org/17/../../x.png",
            "https://tile.openstreetmap.org/17/1e3/200.png",
            "https://tile.openstreetmap.org/17/100000000000/200.png",
            "https://appassets.androidplatform.net/map.html"
        ).forEach { assertNull(it, TileCache.parse(it)) }
    }

    @Test fun fresh_30days() {
        val d = 24L * 3600 * 1000
        assertTrue(TileCache.fresh(0, 29 * d)); assertFalse(TileCache.fresh(0, 30 * d))
    }

    @Test fun evictionVictims_oldestFirstDownToNinetyPercent() {
        fun e(n: Int, size: Long, m: Long) = TileCache.Entry(File("f$n"), size, m)
        assertTrue(TileCache.evictionVictims(listOf(e(1, 50, 1), e(2, 50, 2)), 100).isEmpty())
        // total 200 over cap 100: drop oldest until <= 90
        val all = listOf(e(1, 50, 30), e(2, 50, 10), e(3, 50, 20), e(4, 50, 40))
        assertEquals(listOf("f2", "f3", "f1"), TileCache.evictionVictims(all, 100).map { it.file.name })
    }

    @Test fun get_missFetchesWritesThenHitsDisk() {
        var calls = 0
        val c = TileCache(tmp.root, { 0L }) { calls++; png }
        assertArrayEquals(png, c.get(t)); assertArrayEquals(png, c.get(t))
        assertEquals(1, calls)
        assertTrue(File(tmp.root, "17/100/200.png").isFile)
        assertTrue(c.takeStats().startsWith("tile cache hit=1 miss=1 stale=0 fail=0"))
    }

    @Test fun get_oldTileRefetchedStaleKeptWhenOffline() {
        val f = File(tmp.root, "17/100/200.png").also { it.parentFile!!.mkdirs(); it.writeBytes(byteArrayOf(9)) }
        f.setLastModified(1_000)
        val later = 1_000 + TileCache.MAX_AGE_MS + 1
        assertArrayEquals(byteArrayOf(9), TileCache(tmp.root, { later }) { null }.get(t)) // offline: stale copy
        assertArrayEquals(png, TileCache(tmp.root, { later }) { png }.get(t))             // online: refreshed
        assertArrayEquals(png, f.readBytes())
    }

    @Test fun get_offlineWithoutCopyIsNull() {
        val c = TileCache(tmp.root) { throw java.io.IOException("down") }
        assertNull(c.get(t))
        assertTrue(c.takeStats().contains("fail=1"))
    }

    @Test fun evict_removesOldestOverCap() {
        val c = TileCache(tmp.root) { null }
        listOf("1/0/0.png" to 3_000L, "1/0/1.png" to 1_000L, "1/1/0.png" to 2_000L).forEach { (p, m) ->
            File(tmp.root, p).also { it.parentFile!!.mkdirs(); it.writeBytes(ByteArray(10)); it.setLastModified(m) }
        }
        c.evict(maxBytes = 25) // 30 B > 25: the oldest goes, 20 B is under 90 % of the cap
        assertFalse(File(tmp.root, "1/0/1.png").exists())
        assertTrue(File(tmp.root, "1/1/0.png").exists()); assertTrue(File(tmp.root, "1/0/0.png").exists())
    }
}
