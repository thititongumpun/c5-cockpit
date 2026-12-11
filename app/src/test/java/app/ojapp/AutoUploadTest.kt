package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoUploadTest {
    @Test fun backoff() {
        assertEquals(60_000L, AutoUpload.backoffMs(1))
        assertEquals(120_000L, AutoUpload.backoffMs(2))
        assertEquals(960_000L, AutoUpload.backoffMs(5))
        assertEquals(1_800_000L, AutoUpload.backoffMs(6))
        assertEquals(1_800_000L, AutoUpload.backoffMs(50))
    }

    @Test fun worth() {
        assertTrue(AutoUpload.worth(true, 1, false))
        assertFalse(AutoUpload.worth(true, 0, false))
        assertFalse(AutoUpload.worth(false, 4095, false))
        assertTrue(AutoUpload.worth(false, 4096, false))
        assertTrue(AutoUpload.worth(false, 0, true))
    }

    @Test fun ok() {
        assertTrue(AutoUpload.ok("Uploaded 2 segment(s)"))
        assertTrue(AutoUpload.ok("Nothing to upload"))
        assertFalse(AutoUpload.ok("Upload failed: HTTP 500"))
        assertFalse(AutoUpload.ok("Uploaded 1/2, then: Upload failed: HTTP 500"))
        assertFalse(AutoUpload.ok("upload not configured"))
    }
}
