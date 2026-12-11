package app.ojapp

import org.junit.Assert.*
import org.junit.Test

class AppStoreTest {
    private val sha = "a".repeat(64)
    private fun entry(extra: String = "", file: String = "com.example.app-7.apk") =
        """{"pkg":"com.example.app","name":"Example","versionCode":7,"versionName":"1.0","file":"$file","bytes":123,"sha256":"$sha"$extra}"""

    @Test fun parsesValid() {
        val a = AppStore.parseCatalog("""{"apps":[${entry()}]}""").single()
        assertEquals("com.example.app", a.pkg); assertEquals("Example", a.name)
        assertEquals(7L, a.versionCode); assertEquals("1.0", a.versionName)
        assertEquals("com.example.app-7.apk", a.file); assertEquals(123L, a.bytes); assertEquals(sha, a.sha256)
    }

    @Test fun dropsMissingOrBadFields() {
        val noSha = entry().replace(""","sha256":"$sha"""", "")
        assertTrue(AppStore.parseCatalog("""{"apps":[$noSha]}""").isEmpty())
        assertTrue("path in file", AppStore.parseCatalog("""{"apps":[${entry(file = "../x.apk")}]}""").isEmpty())
        assertTrue("split bundle", AppStore.parseCatalog("""{"apps":[${entry(file = "x.apks")}]}""").isEmpty())
        assertEquals("good one kept", 1, AppStore.parseCatalog("""{"apps":[$noSha,${entry()}]}""").size)

    }

    @Test fun distinguishesMalformedCatalogFromAnEmptyStore() {
        for (bad in listOf("nope", "{}", """{"apps":{}}""")) {
            assertThrows(org.json.JSONException::class.java) { AppStore.parseCatalog(bad) }
        }
        assertTrue(AppStore.parseCatalog("""{"apps":[]}""").isEmpty())
    }

    @Test fun ignoresExtraFields() {
        assertEquals(1, AppStore.parseCatalog("""{"v":1,"apps":[${entry(""","note":"x","id":"y"""")}]}""").size)
    }

    @Test fun stateTable() {
        val a = AppStore.parseCatalog("""{"apps":[${entry()}]}""").single()
        assertEquals(AppStore.State.INSTALL, AppStore.state(null, a))
        assertEquals(AppStore.State.UPDATE, AppStore.state(6, a))
        assertEquals(AppStore.State.OPEN, AppStore.state(7, a))
        assertEquals(AppStore.State.DOWNGRADE, AppStore.state(8, a))
    }

    @Test fun testChannelStateTable() {
        val a = AppStore.parseCatalog("""{"apps":[${entry()}]}""").single()
        assertEquals(AppStore.State.INSTALL, AppStore.state(null, a, test = true))
        assertEquals(AppStore.State.UPDATE, AppStore.state(6, a, test = true))
        assertEquals(AppStore.State.REINSTALL, AppStore.state(7, a, test = true))
        assertEquals(AppStore.State.DOWNGRADE, AppStore.state(8, a, test = true))
    }

    private fun split(n: Int, s: String = sha) = """{"file":"com.example.app-7-config.$n.apk","bytes":10,"sha256":"$s"}"""

    @Test fun parsesSplits() {
        val a = AppStore.parseCatalog("""{"apps":[${entry(""","splits":[${split(1)},${split(2)},${split(3)}]""")}]}""").single()
        assertEquals(3, a.splits.size); assertEquals(153L, a.totalBytes)
    }

    @Test fun badSplitDropsEntry() {
        assertTrue(AppStore.parseCatalog("""{"apps":[${entry(""","splits":[${split(1)},${split(2, "zz")}]""")}]}""").isEmpty())
    }

    @Test fun noSplitsKey() {
        val a = AppStore.parseCatalog("""{"apps":[${entry()}]}""").single()
        assertTrue(a.splits.isEmpty()); assertEquals(123L, a.totalBytes)
    }

    @Test fun parsesIconAndUpdated() {
        val a = AppStore.parseCatalog("""{"apps":[${entry(""","icon":"com.example.app-7.png","updated":"2026-11-27"""")}]}""").single()
        assertEquals("com.example.app-7.png", a.icon); assertEquals("2026-11-27", a.updated)
    }

    @Test fun badIconNameKeepsEntry() {
        for (bad in listOf("../x.png", "x.svg")) {
            val a = AppStore.parseCatalog("""{"apps":[${entry(""","icon":"$bad","updated":"27/11/2026"""")}]}""").single()
            assertNull(a.icon); assertNull(a.updated)
        }
    }

    @Test fun noIconNoUpdated() {
        val a = AppStore.parseCatalog("""{"apps":[${entry()}]}""").single()
        assertNull(a.icon); assertNull(a.updated)
    }

    @Test fun thaiDate() {
        assertEquals("27 \u0e1e.\u0e22. 2026", AppStore.thaiDate("2026-11-27"))
        assertNull(AppStore.thaiDate("2026-13-01")); assertNull(AppStore.thaiDate(null)); assertNull(AppStore.thaiDate("x"))
    }

    @Test fun progressText() {
        assertEquals("กำลังโหลด 0% · 0/237 MB", AppStore.progressText(0, 237_000_000))
        assertEquals("กำลังโหลด 42% · 100/237 MB", AppStore.progressText(100_000_000, 237_000_000))
        assertEquals("กำลังติดตั้ง…", AppStore.progressText(237_000_000, 237_000_000))
        assertEquals("กำลังโหลด 5.0 MB", AppStore.progressText(5_000_000, 0))
    }

    @Test fun requiresChecksumsForEveryStoreFile() {
        fun app(hash: String, splits: List<StoreFile> = emptyList()) =
            StoreApp("p.q", "n", 1, "1", "p.q.apk", 1, hash, splits)
        assertTrue(AppStore.verifiable(app(sha, listOf(StoreFile("s.apk", 1, sha)))))
        assertFalse(AppStore.verifiable(app("")))
        assertFalse(AppStore.verifiable(app(sha, listOf(StoreFile("s.apk", 1, "")))))
    }
}
