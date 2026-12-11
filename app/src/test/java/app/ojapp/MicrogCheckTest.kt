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
        assertTrue(MicrogCheck.needsDeleteWarning("app.revanced.android.gms"))
        assertFalse(MicrogCheck.needsDeleteWarning("app.morphe.android.youtube"))
        assertFalse(MicrogCheck.needsDeleteWarning("app.morphe.android.apps.maps"))
    }

    @Test fun microgInstalledMatch() {
        assertTrue(MicrogCheck.isMicrogInstalled("app.revanced.android.gms", 0))
        assertFalse(MicrogCheck.isMicrogInstalled("app.revanced.android.gms", 5))
        assertFalse(MicrogCheck.isMicrogInstalled("app.revanced.android.gms", -1))
        assertFalse(MicrogCheck.isMicrogInstalled("app.morphe.android.youtube", 0))
        assertFalse(MicrogCheck.isMicrogInstalled(null, 0))
    }

    @Test fun clientsToCloseFiltersInstalledInOrder() {
        val installed = setOf(
            "app.morphe.android.apps.maps",
            "app.morphe.android.youtube",
            "app.morphe.android.apps.youtube.music",
            "com.spotify.music",
        )
        assertEquals(
            listOf(
                "app.morphe.android.youtube" to "YouTube",
                "app.morphe.android.apps.youtube.music" to "YouTube Music",
                "app.morphe.android.apps.maps" to "Maps",
            ),
            MicrogCheck.clientsToClose(installed),
        )
        assertTrue(MicrogCheck.clientsToClose(setOf("com.spotify.music")).isEmpty())
    }
}
