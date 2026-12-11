package app.ojapp

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureTest {
    @Test fun isSnap() {
        assertTrue(Capture.isSnap(Capture.snapName(1795414450960)))
        assertFalse(Capture.isSnap("snap-1795414450960.txt.gz.part"))
        assertFalse(Capture.isSnap("snap-1.txt.gz"))
        assertFalse(Capture.isSnap("../snap-1795414450960.txt.gz"))
        assertFalse(Capture.isSnap("notif-1795414450960-3c77c21d.jsonl"))
    }
    @Test fun copyStopsOnInterruptedRead() {
        val src = object : java.io.InputStream() {
            var left = 5
            override fun read(): Int = if (left-- > 0) 'a'.code else throw java.io.InterruptedIOException("read interrupted")
        }
        val out = java.io.ByteArrayOutputStream()
        org.junit.Assert.assertEquals(5L, Capture.copy(src, out, 100))
        org.junit.Assert.assertEquals("aaaaa", out.toString())
    }
}
