package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProbeLogTest {
    @Test fun segName() {
        val n = ProbeLog.segName(1795414450960, "3c77c21d")
        assertEquals("notif-1795414450960-3c77c21d.jsonl", n)
        assertTrue(LogUploader.isLogFile(n))
    }

    @Test fun pruneDropsOldestOverCap() {
        val s = listOf("notif-1000000000001-aaaaaaaa.jsonl" to 10L, "notif-1000000000002-aaaaaaaa.jsonl" to 10L, "notif-1000000000003-aaaaaaaa.jsonl" to 10L)
        assertEquals(listOf("notif-1000000000001-aaaaaaaa.jsonl"), ProbeLog.prune(s, 25))
    }

    @Test fun pruneKeepsWhatFits() {
        assertTrue(ProbeLog.prune(listOf("notif-1000000000001-aaaaaaaa.jsonl" to 10L), 25).isEmpty())
        assertTrue(ProbeLog.prune(listOf("notif-1000000000001-aaaaaaaa.jsonl" to 100L), 10).isEmpty())
    }

    @Test fun postWritesRowsInCallOrder() {
        val dir = java.nio.file.Files.createTempDirectory("probelog").toFile()
        val ctx = object : android.content.ContextWrapper(null) {
            override fun getApplicationContext() = this
            override fun getExternalFilesDir(type: String?) = dir
        }
        repeat(20) { ProbeLog.post(ctx, "t", mapOf("n" to it)) }
        val f = java.io.File(dir, "probe/notif.jsonl")
        if (Edition.PUBLIC) { Thread.sleep(200); assertFalse("public build records no logs", f.exists()); return }
        val end = System.currentTimeMillis() + 5_000
        while ((!f.exists() || f.readLines().size < 20) && System.currentTimeMillis() < end) Thread.sleep(20)
        assertEquals((0 until 20).toList(), f.readLines().map { Regex("\"n\":(\\d+)").find(it)!!.groupValues[1].toInt() })
    }
}
