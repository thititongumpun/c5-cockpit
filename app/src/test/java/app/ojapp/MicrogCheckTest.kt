package app.ojapp

import org.junit.Assert.*
import org.junit.Test

class MicrogCheckTest {
    @Test fun warningTextOnlyWhenInstalledAndMissingLocation() {
        assertNull(MicrogCheck.warningText(null))
        assertNull("not installed", MicrogCheck.warningText(MicrogCheck.Status(installed = false, fine = false, coarse = false, bg = false)))
        assertNull("all granted", MicrogCheck.warningText(MicrogCheck.Status(installed = true, fine = true, coarse = true, bg = true)))
        assertNull("fine + bg granted", MicrogCheck.warningText(MicrogCheck.Status(installed = true, fine = true, coarse = false, bg = true)))

        assertEquals(MicrogCheck.WARN_TEXT, MicrogCheck.warningText(MicrogCheck.Status(installed = true, fine = false, coarse = false, bg = false)))
        assertEquals(MicrogCheck.WARN_TEXT, MicrogCheck.warningText(MicrogCheck.Status(installed = true, fine = true, coarse = true, bg = false)))
        assertEquals(MicrogCheck.WARN_TEXT, MicrogCheck.warningText(MicrogCheck.Status(installed = true, fine = false, coarse = false, bg = true)))
    }

    @Test fun statusFlags() {
        val ok = MicrogCheck.Status(installed = true, fine = true, coarse = true, bg = true)
        assertTrue(ok.granted); assertFalse(ok.missing)

        val missingBg = MicrogCheck.Status(installed = true, fine = true, coarse = true, bg = false)
        assertFalse(missingBg.granted); assertTrue(missingBg.missing)

        val absent = MicrogCheck.Status(installed = false, fine = false, coarse = false, bg = false)
        assertFalse(absent.granted); assertFalse(absent.missing)
    }

    @Test fun warningIsErrorAndInstalledNoticeIsOk() {
        assertEquals(Ui.Result.ERROR, Ui.result(MicrogCheck.WARN_TEXT))
        assertEquals(Ui.Result.OK, Ui.result(MicrogCheck.INSTALLED_TEXT))
    }

    @Test fun deleteWarningOnlyForMicrog() {
        assertTrue(MicrogCheck.needsDeleteWarning("app.morphe.android.gms"))
        assertTrue(MicrogCheck.needsDeleteWarning("app.revanced.android.gms"))
        assertFalse(MicrogCheck.needsDeleteWarning("app.morphe.android.youtube"))
        assertFalse(MicrogCheck.needsDeleteWarning("app.morphe.android.apps.maps"))
    }

    @Test fun microgInstalledMatch() {
        assertTrue(MicrogCheck.isMicrogInstalled("app.revanced.android.gms", 0))
        assertTrue(MicrogCheck.isMicrogInstalled("app.morphe.android.gms", 0))
        assertFalse(MicrogCheck.isMicrogInstalled("app.revanced.android.gms", 5))
        assertFalse(MicrogCheck.isMicrogInstalled("app.revanced.android.gms", -1))
        assertFalse(MicrogCheck.isMicrogInstalled("app.morphe.android.youtube", 0))
        assertFalse(MicrogCheck.isMicrogInstalled(null, 0))
    }

    @Test fun clientsToCloseOnlyThoseOfTheInstalledMicrog() {
        val needs = mapOf(
            "app.morphe.android.apps.maps" to listOf(MicrogCheck.PKG),
            "app.morphe.android.youtube" to listOf(MicrogCheck.PKG8),
            "app.morphe.android.apps.youtube.music" to listOf(MicrogCheck.PKG),
            "com.google.android.youtube" to emptyList(),
        )
        assertEquals(
            listOf("app.morphe.android.apps.youtube.music" to "YouTube Music", "app.morphe.android.apps.maps" to "Maps"),
            MicrogCheck.clientsToClose(needs, MicrogCheck.PKG),
        )
        assertEquals(listOf("app.morphe.android.youtube" to "YouTube"), MicrogCheck.clientsToClose(needs, MicrogCheck.PKG8))
        assertTrue(MicrogCheck.clientsToClose(emptyMap(), MicrogCheck.PKG).isEmpty())
    }

    @Test fun installedAppNamesItsMicrogInTheManifest() {
        assertEquals(listOf(MicrogCheck.PKG), MicrogCheck.neededBy("app.morphe.android.youtube", setOf("app.revanced.android.gms.SPOOFED_PACKAGE_NAME")))
        assertEquals(listOf(MicrogCheck.PKG8), MicrogCheck.neededBy("app.morphe.android.youtube", setOf("x", "app.morphe.android.gms.SPOOFED_PACKAGE_NAME")))
        assertEquals("an old TTS has no marker", listOf(MicrogCheck.PKG), MicrogCheck.neededBy("com.google.android.tts", emptySet()))
        assertTrue(MicrogCheck.neededBy("com.google.android.youtube", emptySet()).isEmpty())
    }

    @Test fun newTtsTakesEitherMicrog() {
        val either = listOf(MicrogCheck.PKG8, MicrogCheck.PKG)
        assertEquals(either, MicrogCheck.neededBy("com.google.android.tts", setOf(MicrogCheck.NEEDS_ANY), "app.morphe.android.gms,app.revanced.android.gms"))
        assertEquals("unknown names fall back", listOf(MicrogCheck.PKG), MicrogCheck.neededBy("com.google.android.tts", emptySet(), "app.morphe.android.gms,evil.gms"))
        assertTrue(MicrogCheck.parseNeeds(null).isEmpty()); assertTrue(MicrogCheck.parseNeeds("").isEmpty())
        assertFalse("the other one is still there", MicrogCheck.dependsOn(either, MicrogCheck.PKG, MicrogCheck.ALL))
        assertTrue("the last one", MicrogCheck.dependsOn(either, MicrogCheck.PKG, setOf(MicrogCheck.PKG)))
        assertTrue("needs exactly this one", MicrogCheck.dependsOn(listOf(MicrogCheck.PKG8), MicrogCheck.PKG8, MicrogCheck.ALL))
        assertFalse(MicrogCheck.dependsOn(emptyList(), MicrogCheck.PKG8, MicrogCheck.ALL))
    }

    @Test fun storeRowNeeds() {
        fun row(pkg: String, needs: String?) = AppStore.parseCatalog("""{"apps":[{"pkg":"$pkg","name":"n","versionCode":1,"versionName":"1","file":"$pkg-1.apk",
            "bytes":1,"sha256":"${"a".repeat(64)}"${needs?.let { ""","needs":"$it"""" } ?: ""}}]}""").single()
        assertEquals("same app, new build", listOf(MicrogCheck.PKG8), MicrogCheck.neededBy(row("app.morphe.android.apps.maps.automotive", MicrogCheck.PKG8)))
        assertEquals("either", listOf(MicrogCheck.PKG8, MicrogCheck.PKG), MicrogCheck.neededBy(row("com.google.android.tts", "app.morphe.android.gms,app.revanced.android.gms")))
        for (p in listOf("app.morphe.android.youtube", "app.morphe.android.apps.maps", "app.morphe.android.apps.maps.automotive", "com.google.android.tts"))
            assertEquals("older row: $p", listOf(MicrogCheck.PKG), MicrogCheck.neededBy(row(p, null)))
        assertEquals("unknown package is ignored", listOf(MicrogCheck.PKG), MicrogCheck.neededBy(row("app.morphe.android.youtube", "evil.gms")))
        for (p in listOf("com.spotify.music", "app.revanced.android.gms", "app.morphe.android.gms")) assertTrue(p, MicrogCheck.neededBy(row(p, null)).isEmpty())
    }

    @Test fun deleteTextNamesTheMicrogAndItsApps() {
        assertTrue(MicrogCheck.deleteBody(MicrogCheck.PKG, listOf("Maps", "Google TTS")).startsWith("แอปในรถที่ใช้ตัวนี้อยู่: Maps, Google TTS"))
        assertTrue(MicrogCheck.deleteBody(MicrogCheck.PKG8, emptyList()).startsWith("ลบ MicroG 8"))
        assertEquals("ลบ MicroG 8?", MicrogCheck.deleteTitle(MicrogCheck.PKG8))
    }
}
