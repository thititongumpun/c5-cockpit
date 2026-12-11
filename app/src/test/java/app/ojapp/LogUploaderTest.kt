package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LogUploaderTest {
    @Test fun includesNotifLogsOnly() {
        assertFalse(LogUploader.isLogFile("notif.jsonl"))
        assertTrue(LogUploader.isLogFile("notif-1700000000000.jsonl"))
        assertFalse(LogUploader.isLogFile("img"))
        assertFalse(LogUploader.isLogFile("notif.jsonl.bak"))
        assertFalse(LogUploader.isLogFile("../notif.jsonl"))
    }

    @Test fun segIdOnlyForSegmentNames() {
        assertEquals("1795414450960-3c77c21d", LogUploader.segId("notif-1795414450960-3c77c21d.jsonl"))
        listOf("notif-old.jsonl", "notif-1700000000000.jsonl", "notif-1795414450960-3C77C21D.jsonl", "../notif-1795414450960-3c77c21d.jsonl")
            .forEach { assertNull(it, LogUploader.segId(it)) }
    }
}
