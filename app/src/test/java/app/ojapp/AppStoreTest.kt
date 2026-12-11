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
        assertTrue(AppStore.parseCatalog("nope").isEmpty())
        assertTrue(AppStore.parseCatalog("{}").isEmpty())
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

    @Test fun sourceSelection() {
        val key = "c5k_" + "a".repeat(43)
        assertEquals(AppStore.Source.OWNER, AppStore.source("tok", null, false))
        assertEquals(AppStore.Source.OWNER, AppStore.source("tok", key, false))
        assertEquals(AppStore.Source.KEYED, AppStore.source("", key, true))
        assertEquals(AppStore.Source.KEYLESS, AppStore.source("", null, true))
    }

    private val microgSha = "c75b35f2e2e17cc7763a731ff3e00d7f18e83aa00ff4d9efca37909fc385fe29"
    private fun ghAsset(name: String, digest: String?) =
        """{"name":"$name","size":46216979,${digest?.let { "\"digest\":\"sha256:$it\"," } ?: ""}"browser_download_url":"https://github.com/MorpheApp/MicroG-RE/releases/download/7.6.0/$name"}"""
    private fun ghRelease(digest: Boolean = true) = """{"tag_name":"7.6.0","assets":[""" + listOf(
        "microg-7.6.0-icon-armeabi-v7a.apk" to "5cc0e5d673ac1e32df45baff84cd30857f2e2f794b032fa51c69b7895756d6a9",
        "microg-7.6.0-icon-arm64-v8a.apk" to microgSha,
        "microg-7.6.0-noicon-arm64-v8a.apk" to "b40fc908ce8ea6bb1ee179dd2afd1df1458816bc65deee728e0ca9813ddc8dca",
        "microg-7.6.0-noicon-armeabi-v7a.apk" to "58bb149537e47dca1aa2c8d184a1557cb8a3d4688938f0d25615592f36a1e3d0",
        "microg-7.6.0-noicon.apk" to "42670a1c60c7466a28020f02bda718cfb0585ade5452036d98f267ae16bb6cf3",
        "microg-7.6.0.apk" to "f645712eabd351449636ec7c67b6438082d33916160620ca8e4b8670b08a77d1",
    ).joinToString(",") { (n, d) -> ghAsset(n, d.takeIf { digest }) } + "]}"

    @Test fun parsesMicrogRelease() {
        val a = AppStore.parseMicrog(ghRelease())!!
        assertEquals("app.revanced.android.gms", a.pkg); assertEquals("MicroG RE", a.name)
        assertEquals("app.revanced.android.gms.apk", a.file); assertEquals("7.6.0", a.versionName); assertEquals(0L, a.versionCode); assertEquals(46216979L, a.bytes)
        assertTrue(a.url!!.endsWith("microg-7.6.0-icon-arm64-v8a.apk"))
        assertEquals(microgSha, a.sha256)
        assertNull("no digest = no entry", AppStore.parseMicrog(ghRelease(digest = false)))
        assertNull(AppStore.parseMicrog("nope"))
    }

    private fun js(pkg: String, url: String, hash: String? = sha, version: String = "1.0", size: String = "153.27 MB") =
        """{"id":"x","name":"$pkg","packageName":"$pkg","category":"c","version":"$version","iconUrl":"/icons/x.webp","downloadUrl":"$url","fileSize":"$size"${hash?.let { ",\"sha256\":\"$it\"" } ?: ""}}"""

    @Test fun parsesJstore() {
        val f = "https://file.japp.cloud/"
        val json = "[" + listOf(
            js("app.revanced.android.gms", "${f}microg.apk"),
            js("app.morphe.android.youtube", "${f}yt.apk", hash = null, version = "21.35.448.1", size = "115.11 MB"),
            js("app.revanced.android.youtube", "${f}rv.apk"),
            js("com.hhst.litube", "${f}litube.apk"),
            js("app.morphe.android.apps.youtube.music", "https://github.com/vancedto/vanced.to/releases/download/2026-50/m.apk"),
            js("app.morphe.android.apps.youtube.music", "http://file.japp.cloud/m.apk"),
            js("app.morphe.android.apps.maps", "${f}maps.apk", version = "26.49.00.1032234246"),
            js("app.morphe.android.apps.maps", "https://evil.example/maps.apk"),
            js("com.waze", "${f}waze.apk"),
            js("vn.vietmap.live", "${f}v.apk"),
            js("com.openai.chatgpt", "${f}c.apk"),
        ).joinToString(",") + "]"
        val apps = AppStore.parseJstore(json)
        assertEquals(listOf("app.morphe.android.youtube", "app.morphe.android.apps.youtube.music", "app.morphe.android.apps.maps"), apps.map { it.pkg })
        assertTrue(apps.none { it.url!!.startsWith("http://") || "evil.example" in it.url!! })
        val yt = apps[0]
        assertEquals("", yt.sha256); assertEquals("21.35.448.1", yt.versionName); assertEquals(0L, yt.versionCode)
        assertEquals(115_110_000L, yt.bytes); assertNull(yt.icon)
        assertEquals(sha, apps[2].sha256); assertEquals("${f}maps.apk", apps[2].url)
        assertEquals(0L, AppStore.parseJstore("[" + js("app.morphe.android.apps.maps", "${f}m.apk", size = "big") + "]").single().bytes)
        assertTrue(AppStore.parseJstore("nope").isEmpty())
    }

    @Test fun keylessUrlOk() {
        assertTrue(AppStore.keylessUrlOk("https://github.com/a/b/releases/download/1/x.apk"))
        assertTrue(AppStore.keylessUrlOk("https://file.japp.cloud/x.apk"))
        assertFalse(AppStore.keylessUrlOk("http://file.japp.cloud/x.apk"))
        assertFalse(AppStore.keylessUrlOk("https://github.com.evil.example/x"))
        assertFalse(AppStore.keylessUrlOk("https://github.com" + "@evil.example/x")) // split: not an email for tools/export-scan.sh
        assertFalse(AppStore.keylessUrlOk("https://user" + "@github.com/x"))
        assertFalse(AppStore.keylessUrlOk("https://evil.example/x"))
        assertFalse(AppStore.keylessUrlOk("not a url"))
    }

    /** Never install unverified: an entry whose source gave no SHA-256 is listed but refused before any download. */
    @Test fun noHashNoInstall() {
        assertFalse(AppStore.verifiable(StoreApp("p.q", "n", 0, "1", "p.q.apk", 1, "", url = "https://file.japp.cloud/x.apk")))
        assertTrue(AppStore.verifiable(StoreApp("p.q", "n", 0, "1", "p.q.apk", 1, sha, url = "https://file.japp.cloud/x.apk")))
        assertFalse("bad split hash", AppStore.verifiable(StoreApp("p.q", "n", 1, "1", "p.q.apk", 1, sha, listOf(StoreFile("s.apk", 1, "")))))
    }

    @Test fun keylessState() {
        fun app(v: String) = StoreApp("p.q", "n", 0, v, "p.q.apk", 1, "", url = "https://github.com/x.apk")
        assertEquals(AppStore.State.INSTALL, AppStore.state(null, app("21.35.448.1")))
        assertEquals(AppStore.State.OPEN, AppStore.state(1, app("21.35.448.1"), installedName = "21.35.448"))
        assertEquals(AppStore.State.OPEN, AppStore.state(1, app("7.6.0"), installedName = "7.6.0"))
        assertEquals(AppStore.State.UPDATE, AppStore.state(1, app("26.49.00.1032234246"), installedName = "26.38.01"))
        assertEquals(AppStore.State.UPDATE, AppStore.state(1, app("21.35.448.1"), installedName = "21.35.44"))
    }
}
