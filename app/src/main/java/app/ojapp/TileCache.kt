package app.ojapp

import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * #36 persistent OSM tile cache behind the gauge-map WebView (MapSpikeService.shouldInterceptRequest).
 * Disk layout filesDir/tiles/z/x/y.png; a copy younger than [MAX_AGE_MS] is served without the network, an older one is refetched
 * (and still served if the refetch fails). Total size is capped at [MAX_BYTES]: the oldest files by mtime go, checked once per [EVICT_EVERY] writes.
 * [get] is called from WebView IO threads.
 */
class TileCache(
    private val dir: File,
    private val now: () -> Long = System::currentTimeMillis,
    private val fetch: (Tile) -> ByteArray?
) {
    data class Tile(val z: Int, val x: Int, val y: Int) { val rel get() = "$z/$x/$y.png" }
    data class Entry(val file: File, val size: Long, val mtime: Long)

    private val hit = AtomicLong(); private val stale = AtomicLong(); private val miss = AtomicLong(); private val fail = AtomicLong()
    private val diskBytes = AtomicLong(); private val netBytes = AtomicLong()
    private val writes = AtomicInteger()
    private val evicting = AtomicBoolean()
    private val cacheBytes = AtomicLong(-1) // -1 until the first eviction scan

    /** PNG bytes for [t] or null (the caller lets the WebView load it itself). */
    fun get(t: Tile): ByteArray? {
        val f = File(dir, t.rel)
        val onDisk = f.isFile
        if (onDisk && fresh(f.lastModified(), now())) {
            val b = try { f.readBytes() } catch (_: Throwable) { null }
            if (b != null) { hit.incrementAndGet(); diskBytes.addAndGet(b.size.toLong()); return b }
        }
        val net = try { fetch(t) } catch (_: Throwable) { null }
        if (net != null) {
            miss.incrementAndGet(); netBytes.addAndGet(net.size.toLong())
            try { write(f, net) } catch (_: Throwable) {} // a full disk must not break the map: serve the tile anyway
            return net
        }
        val old = if (onDisk) try { f.readBytes() } catch (_: Throwable) { null } else null
        if (old != null) { stale.incrementAndGet(); diskBytes.addAndGet(old.size.toLong()) } else fail.incrementAndGet()
        return old
    }

    private fun write(f: File, b: ByteArray) {
        f.parentFile!!.mkdirs()
        val tmp = File(f.parentFile, f.name + ".tmp" + Thread.currentThread().id)
        tmp.writeBytes(b)
        if (!tmp.renameTo(f)) { tmp.delete(); return }
        cacheBytes.updateAndGet { if (it >= 0) it + b.size else it }
        if (writes.incrementAndGet() % EVICT_EVERY == 1) evict()
    }

    /** Scans the cache and deletes the oldest files over the cap. One scan at a time. */
    fun evict(maxBytes: Long = MAX_BYTES) {
        if (!evicting.compareAndSet(false, true)) return
        try {
            val all = dir.walkTopDown().filter { it.isFile }.map { Entry(it, it.length(), it.lastModified()) }.toList()
            val victims = evictionVictims(all, maxBytes)
            victims.forEach { it.file.delete() }
            cacheBytes.set(all.sumOf { it.size } - victims.sumOf { it.size })
        } finally { evicting.set(false) }
    }

    /** One summary line for the log, counters restart from zero. */
    fun takeStats(): String {
        val s = "tile cache hit=${hit.getAndSet(0)} miss=${miss.getAndSet(0)} stale=${stale.getAndSet(0)} fail=${fail.getAndSet(0)} " +
            "disk=${diskBytes.getAndSet(0) shr 10}KB net=${netBytes.getAndSet(0) shr 10}KB cache=${cacheBytes.get().let { if (it < 0) "?" else "${it shr 20}MB" }}"
        return s
    }

    companion object {
        const val MAX_BYTES = 300L * 1024 * 1024
        const val MAX_AGE_MS = 30L * 24 * 3600 * 1000
        const val EVICT_EVERY = 200
        private const val MAX_TILE_BYTES = 1 shl 20
        private val URL_RE = Regex("^https://tile\\.openstreetmap\\.org/(\\d{1,2})/(\\d{1,8})/(\\d{1,8})\\.png$")

        /** Only OSM's own z/x/y.png with ints in the tile grid (z 0..19, x and y below 2^z); anything else is not ours to cache. Pure. */
        fun parse(url: String): Tile? {
            val m = URL_RE.matchEntire(url) ?: return null
            val z = m.groupValues[1].toInt()
            val x = m.groupValues[2].toLongOrNull() ?: return null
            val y = m.groupValues[3].toLongOrNull() ?: return null
            if (z > 19 || x >= (1L shl z) || y >= (1L shl z)) return null
            return Tile(z, x.toInt(), y.toInt())
        }

        fun fresh(mtime: Long, now: Long) = now - mtime < MAX_AGE_MS

        /** Oldest-first files to delete so the rest fits 90 % of [maxBytes]; nothing while the total is within [maxBytes]. Pure. */
        fun evictionVictims(all: List<Entry>, maxBytes: Long): List<Entry> {
            var total = all.sumOf { it.size }
            if (total <= maxBytes) return emptyList()
            val out = ArrayList<Entry>()
            for (e in all.sortedBy { it.mtime }) { if (total <= maxBytes * 9 / 10) break; out.add(e); total -= e.size }
            return out
        }

        /** OSM tile policy: identify the app (no personal data) and refer from the page origin. Null on any failure or non-PNG. */
        fun fetchOsm(t: Tile, versionName: String): ByteArray? {
            val c = URL("https://tile.openstreetmap.org/${t.rel}").openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 4000; c.readTimeout = 6000
                c.setRequestProperty("User-Agent", "OJApp/$versionName (car head unit)")
                c.setRequestProperty("Referer", "https://${MapSpikeService.ASSET_HOST}/")
                if (c.responseCode != 200 || c.contentType?.startsWith("image/") != true) return null
                val b = c.inputStream.use { it.readBytes() }
                return if (b.isEmpty() || b.size > MAX_TILE_BYTES) null else b
            } finally { c.disconnect() }
        }
    }
}
