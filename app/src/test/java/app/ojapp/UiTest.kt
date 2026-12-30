package app.ojapp

import org.junit.Assert.*
import org.junit.Test

class UiTest {
    @Test fun dmsSide() {
        assertEquals(true, Ui.dmsSide("on (bus 12:00:00)"))
        assertEquals(false, Ui.dmsSide("off (get 12:00:00)"))
        assertNull(Ui.dmsSide("car off (car 12:00:00)"))
        assertNull(Ui.dmsSide("unknown 7 (bus 12:00:00)"))
        assertNull(Ui.dmsSide("? (no signal yet)"))
    }
    /** Android order: off is the left half, on is the right half; unknown lights neither. */
    @Test fun halves() {
        assertTrue(Ui.halfLit(state = false, left = true)); assertFalse(Ui.halfLit(false, left = false))
        assertTrue(Ui.halfLit(state = true, left = false)); assertFalse(Ui.halfLit(true, left = true))
        assertFalse(Ui.halfLit(null, true)); assertFalse(Ui.halfLit(null, false))
        assertFalse("left half sets off", Ui.halfValue(left = true)); assertTrue("right half sets on", Ui.halfValue(left = false))
    }
    @Test fun bannerResult() {
        listOf("Checking...", "Downloading 0.1.5...", "APKs: uploading\u2026", "Capture: recording 60 s, do the action now").forEach { assertEquals(it, Ui.Result.BUSY, Ui.result(it)) }
        listOf("Update error: timeout", "SHA-256 mismatch, update discarded", "Install status 1: INSTALL_FAILED_ABORTED", "Mirror: not allowed (result 0)",
            "Home: no GPS fix yet, open Maps until it shows your position, then press again", "version.json HTTP 500").forEach { assertEquals(it, Ui.Result.ERROR, Ui.result(it)) }
        listOf("Mark", "\u0e01\u0e32\u0e23\u0e4c\u0e14\u0e40\u0e25\u0e35\u0e49\u0e22\u0e27: \u0e40\u0e1b\u0e34\u0e14", "Up to date (0.1.5)", "Home saved: 13.7,100.5 (fix 2 s old)").forEach { assertEquals(it, Ui.Result.OK, Ui.result(it)) }
        assertEquals("an error while busy is an error", Ui.Result.ERROR, Ui.result("Upload failed..."))
    }
    @Test fun bannerTime() {
        assertEquals(4000L, Ui.bannerMs(Ui.Result.OK))
        assertTrue(Ui.bannerMs(Ui.Result.ERROR) > Ui.bannerMs(Ui.Result.OK))
        assertTrue("busy waits for its result", Ui.bannerMs(Ui.Result.BUSY) > Ui.bannerMs(Ui.Result.ERROR))
    }

    @Test fun englishErrorWordsCountOnlyInEnglish() {
        assertEquals(Ui.Result.OK, Ui.result("DMS: request timed out")) // Thai car: as before
        val was = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.ENGLISH)
            assertEquals(Ui.Result.ERROR, Ui.result("DMS: request timed out"))
            assertEquals(Ui.Result.ERROR, Ui.result("Cannot install แผนที่: x")) // Thai data inside an English error
        } finally { java.util.Locale.setDefault(was) }
    }
}
