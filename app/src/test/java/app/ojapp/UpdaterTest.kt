package app.ojapp

import org.junit.Assert.*
import org.junit.Test

class UpdaterTest {
    @Test fun publicBase() {
        assertEquals("https://github.com/o/c5-cockpit/releases/latest/download", Updater.publicBase("o/c5-cockpit"))
        listOf("", "o", "o/r/x", "o/r?x").forEach { assertNull(it, Updater.publicBase(it)) }
    }
    @Test fun apkNames() {
        assertTrue(Updater.validApk("ojapp-probe-123.apk"))
        listOf("../x.apk", "a/b.apk", "x.apk/", "x.txt", ".apk", "a b.apk", "x.apk\n").forEach { assertFalse(it, Updater.validApk(it)) }
    }
    @Test fun staleApks() {
        assertEquals(listOf("ojapp-probe-10.apk", "ojapp-probe-20.apk"), Updater.staleApks(listOf("ojapp-probe-10.apk", "ojapp-probe-20.apk", "ojapp-probe-30.apk"), 20))
        assertTrue(Updater.staleApks(listOf("probe-upload.zip", "other-5.apk", "ojapp-probe-.apk", "ojapp-probe-5.apk.tmp", "ojapp-probe-99999999999.apk"), 20).isEmpty())
        assertTrue(Updater.staleApks(emptyList(), 20).isEmpty())
    }
    @Test fun parseAndSha() {
        val v = Updater.parse("""{"versionCode":42,"versionName":"0.1.42","apk":"ojapp-probe-42.apk","sha256":"ABcd12"}""")!!
        assertEquals(42, v.code); assertEquals("ojapp-probe-42.apk", v.apk)
        assertTrue(Updater.shaMatches("abcd12", v.sha256))
        assertFalse(Updater.shaMatches("abcd13", v.sha256))
        assertNull(Updater.parse("{}"))
    }
    @Test fun releaseNotes() {
        val base = """"versionCode":42,"versionName":"0.1.42","apk":"ojapp-probe-42.apk","sha256":"ab""""
        assertTrue("old file: no notes", Updater.parse("{$base}")!!.notes.isEmpty())
        val v = Updater.parse("""{$base,"notes":["แผนที่ Google บนหน้าปัด","แท็บ แผนที่ สั้นลง"]}""")!!
        assertEquals(listOf("แผนที่ Google บนหน้าปัด", "แท็บ แผนที่ สั้นลง"), v.notes)
        assertEquals("0.1.42", v.name) // a note never reads as another field
        assertEquals("0.1.42 · 9.5 MB", Updater.noticeBody("0.1.42", "9.5 MB", emptyList()))
        assertEquals("0.1.42 · 9.5 MB\n\n• a\n• b", Updater.noticeBody("0.1.42", "9.5 MB", listOf("a", "b")))
        assertEquals(6, Updater.noticeBody("n", "s", List(9) { "x" }).lines().count { it.startsWith("• ") }) // the box must fit the screen
    }
    @Test fun shouldPrompt() {
        val h = Updater.LATER_MS
        assertTrue(Updater.shouldPrompt(latest = 30, installed = 20, laterCode = 0, laterAt = 0, now = 5 * h, wifi = true))
        assertFalse("no Wi-Fi", Updater.shouldPrompt(30, 20, 0, 0, 5 * h, false))
        assertFalse("same", Updater.shouldPrompt(20, 20, 0, 0, 5 * h, true))
        assertFalse("older", Updater.shouldPrompt(10, 20, 0, 0, 5 * h, true))
        assertFalse("postponed within 24 h", Updater.shouldPrompt(30, 20, 30, 5 * h, 5 * h + h - 1, true))
        assertTrue("postponed, after 24 h", Updater.shouldPrompt(30, 20, 30, 5 * h, 6 * h, true))
        assertTrue("newer than the postponed one", Updater.shouldPrompt(31, 20, 30, 5 * h, 5 * h + 1, true))
    }
    @Test fun otaBase() {
        assertEquals("https://w.example/ota", Updater.otaBase("https://w.example/upload", "tok"))
        assertNull("no token", Updater.otaBase("https://w.example/upload", ""))
        assertNull("http", Updater.otaBase("http://w.example/upload", "tok"))
        assertNull("no url", Updater.otaBase("", "tok"))
    }
    private val json = """{"versionCode":42,"versionName":"0.1.42","apk":"ojapp-probe-42.apk","sha256":"ab"}"""
    private val bases = listOf("https://w/ota" to true)
    @Test fun latestFromWorker() {
        val calls = mutableListOf<String>()
        val f = Updater.latestFrom(bases) { u, _ -> calls += u; json }!!
        assertEquals("https://w/ota", f.base); assertTrue(f.auth); assertEquals(42, f.info.code)
        assertEquals(listOf("https://w/ota/version.json"), calls)
        assertNull("throws", Updater.latestFrom(bases) { _, _ -> throw java.io.IOException("x") })
        assertNull("bad json", Updater.latestFrom(bases) { _, _ -> "not json" })
    }
    @Test fun bearerOnlyToTheStore() {
        val b = "https://w.example"
        assertTrue(Updater.bearerAllowed("https://w.example/store/apps.json", b))
        assertTrue(Updater.bearerAllowed("https://w.example/ota/version.json", b))
        assertFalse(Updater.bearerAllowed("https://w.example/upload", b))
        assertFalse(Updater.bearerAllowed("https://w.example.evil.com/store/x", b))
        assertFalse(Updater.bearerAllowed("https://file.japp.cloud/x.apk", b))
        assertFalse(Updater.bearerAllowed("http://w.example/store/x", b))
        assertFalse("user info: the real host is evil.com", Updater.bearerAllowed("https://w.example" + "@evil.com/store/x", b)) // split: not an email for tools/export-scan.sh
        // same host only: a dot-segment path still goes to the Worker, which checks the key per route (store key opens GET /store/* only)
        assertTrue(Updater.bearerAllowed("https://w.example/store/../keys", b))
        assertFalse(Updater.bearerAllowed("http://w.example/store/x", "http://w.example"))
        assertFalse(Updater.bearerAllowed("/store/x", ""))
        assertFalse(Updater.bearerAllowed("https://github.com/store/x", ""))
        // the real owner config (no-op on a fork without keystore/); fixed message so a failure never prints the Worker URL
        Updater.otaBase(BuildConfig.UPLOAD_URL, BuildConfig.UPLOAD_TOKEN)?.let { assertTrue("owner OTA passes the bearer rule", Updater.bearerAllowed("$it/version.json", BuildConfig.STORE_BASE)) }
        BuildConfig.STORE_BASE.takeIf { it.isNotEmpty() }?.let { assertTrue("owner store passes the bearer rule", Updater.bearerAllowed("$it/store/apps.json", it)) }
    }
    /** The bearer is refused for a foreign host, and a bearer request never follows a redirect (a 3xx cannot carry it elsewhere). */
    @Test fun openGuardsTheBearer() {
        val b = "https://w.example"
        val e = assertThrows(IllegalArgumentException::class.java) { Updater.open("https://github.com/x.apk", "tok", b) }
        assertEquals("bearer to a foreign host", e.message)
        assertThrows(IllegalArgumentException::class.java) { Updater.open("https://w.example/upload", "tok", b) }
        assertThrows(IllegalArgumentException::class.java) { Updater.open("https://w.example/store/x", "tok", "") }
        val c = Updater.open("https://w.example/store/apps.json", "tok", b)
        assertFalse(c.instanceFollowRedirects)
        assertTrue("public APK updates keep redirects (GitHub assets redirect)", Updater.open("https://github.com/x.apk").instanceFollowRedirects)
        assertThrows(IllegalArgumentException::class.java) { Updater.open("http://w.example/store/x") }
    }
    @Test fun parsesThePublicReleaseFile() {
        // the exact line tools/release.sh prints into dist/version.json
        val line = """{"versionCode":29948528,"versionName":"0.2.29948528","apk":"ojapp-probe-29948528.apk","sha256":"${"a".repeat(64)}"}"""
        val v = Updater.parse(line)!!
        assertEquals(29948528, v.code)
        assertTrue(Updater.validApk(v.apk))
        assertEquals(listOf("ojapp-probe-29948528.apk"), Updater.staleApks(listOf("ojapp-probe-29948528.apk"), 29948528))
    }
    @Test fun publicBaseGetsNoBearer() {
        // no bearer = redirects followed, so GitHub's hop to its CDN works
        assertFalse(Updater.bearerAllowed("${Updater.publicBase("o/r")}/version.json", "https://store.example"))
    }
    @Test fun sizeText() {
        assertEquals("5.6 MB", Updater.mb(5604512))
        assertEquals("0.0 MB", Updater.mb(0))
        assertEquals("12.3 MB", Updater.mb(12_345_678))
    }

    private val both = """{"versionCode":5,"versionName":"1.5","apk":"a.apk","sha256":"ab","notes":["ไทย","สอง"],"notesEn":["One","Two"]}"""

    @Test fun englishNotesBesideThai() {
        val v = Updater.parse(both)!!
        assertEquals(listOf("ไทย", "สอง"), v.notes)
        assertEquals(listOf("One", "Two"), v.notesEn)
        val was = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale("th"))
            assertEquals(v.notes, v.shownNotes)
            java.util.Locale.setDefault(java.util.Locale.ENGLISH)
            assertEquals(v.notesEn, v.shownNotes)
            java.util.Locale.setDefault(java.util.Locale("vi"))
            assertEquals(v.notesEn, v.shownNotes)
            // an old file, or a version with no English section, still says what is new
            assertEquals(listOf("ไทย"), Updater.parse("""{"versionCode":5,"versionName":"1.5","apk":"a.apk","sha256":"ab","notes":["ไทย"]}""")!!.shownNotes)
            assertEquals(listOf("ไทย"), Updater.parse("""{"versionCode":5,"versionName":"1.5","apk":"a.apk","sha256":"ab","notes":["ไทย"],"notesEn":[]}""")!!.shownNotes)
        } finally { java.util.Locale.setDefault(was) }
    }

    /** Installed versions read the new file with this regex (copied from the released Updater.parse): it must still find the Thai list. */
    @Test fun oldAppReadsNewFile() {
        val notes = Regex("\"notes\"\\s*:\\s*\\[([^\\]]*)]").find(both)?.groupValues?.get(1)
            ?.let { Regex("\"([^\"]*)\"").findAll(it).map { m -> m.groupValues[1] }.toList() }
        assertEquals(listOf("ไทย", "สอง"), notes)
    }
}
