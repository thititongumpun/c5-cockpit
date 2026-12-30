package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Source scan (plan 114 task 3): a new Worker caller or log writer fails here until it is gated for the public build. */
class EditionGateTest {
    private val src = java.io.File("src/main/java/app/ojapp").listFiles { f -> f.name.endsWith(".kt") }!!
    private fun text(name: String) = java.io.File("src/main/java/app/ojapp/$name").readText()

    /** Every file that can reach the owner's Worker. In public the token and URL are empty, so each call fails closed; LogUploader, PhoneShare and Tg also return early (see gates). */
    private val WORKER = setOf("AppStore.kt", "Backup.kt", "EvStations.kt", "JunctionMap.kt", "LogUploader.kt", "MapSpikeService.kt", "OwnerTpms.kt", "PhoneShare.kt", "RouteLine.kt", "Tg.kt", "Updater.kt", "VoiceAssistant.kt", "VoiceTools.kt", "WifiWatch.kt")

    @Test fun savedTestChannelCannotSelectAnotherCatalog() {
        assertTrue(src.none { file -> file.readText().let { "\"storeTest\"" in it || "test.json" in it } })
        assertTrue("url(\"apps.json\")" in text("AppStore.kt"))
        assertEquals(1, text("MainStoreDialog.kt").split("AppStore.fetchCatalog(").size - 1)
    }

    @Test fun workerCallersAreKnown() {
        val found = src.filter { f -> Regex("BuildConfig\\.UPLOAD_(TOKEN|URL)|workerGet\\(|workerPost\\(").containsMatchIn(f.readText()) }.map { it.name }.toSet()
        assertEquals("a new Worker caller: gate it for the public build, then list it here", WORKER, found)
    }

    /** The public README promises it: a report leaves the car only from the dialog's own button. */
    @Test fun onlyTheDialogSendsAReport() {
        assertEquals(listOf("MainReportDialog.kt"), src.filter { "Report.send(" in it.readText() }.map { it.name })
    }

    /** Every writer under files/probe is switched off in public. */
    @Test fun probeWritersAreGated() {
        src.filter { "\"probe" in it.readText() }.forEach { assertTrue("${it.name} writes probe/ without Edition.PUBLIC", "Edition.PUBLIC" in it.readText() || it.name == "Telemetry.kt") }
    }

    /** The gate line itself, not just the word, so a moved or inverted check fails here. */
    private val GATES = mapOf(
        "ProbeLog.kt" to listOf("if (Edition.PUBLIC) return // public build records no logs", "fun append(ctx: Context, line: String) {\n        if (Edition.PUBLIC) return"),
        "AutoUpload.kt" to listOf("if (h != null || Edition.PUBLIC) return"),
        "LogUploader.kt" to listOf("if (Edition.PUBLIC || token.isEmpty() || url.isEmpty()) return \"upload not configured\""),
        "PhoneShare.kt" to listOf("stop()\n        if (Edition.PUBLIC) return"),
        "Tg.kt" to listOf("fun postStatus(c: Context) {\n        if (Edition.PUBLIC) return", "if (Edition.PUBLIC) return false"),
        "Capture.kt" to listOf("if (Edition.PUBLIC) return done(\"not available\")"),
        "CarProbe.kt" to listOf("if (ttsWatch != null || Edition.PUBLIC) return"),
        "VoiceKey.kt" to listOf("if (Edition.PUBLIC || !Prefs.voiceKey(ctx)) return"),
        "MainSetupFlows.kt" to listOf("if (Edition.PUBLIC || Backup.restoreChecked) return"),
        "ServiceMode.kt" to listOf("val up = if (Edition.PUBLIC) null else {", "if (!Edition.PUBLIC) step(out, \"แสดงแผนที่เดิมของรถ\")", "if (up != null) step(out, \"สำรองข้อมูลขึ้นคลาวด์\")"),
        "LowBattAlert.kt" to listOf("val voice = !Edition.PUBLIC && "),
        "NotifProbeService.kt" to listOf("if (!Edition.PUBLIC) Thread { CarProbe.probePackages(this) }.start()", "if (!Edition.PUBLIC) { // public: hash only"),
        "WifiWatch.kt" to listOf("if (!Edition.PUBLIC) for (d in longArrayOf(8_000, 45_000)) main.postDelayed({ netTest(n) }, d)"),
        "RouteLine.kt" to listOf("searchArgs(if (Edition.PUBLIC) null else core.status)"),
        "MapSpikeService.kt" to listOf("if (Edition.PUBLIC) return done(null)"),
        "ParkedCar.kt" to listOf("fun capture(c: Context): Point? {\n        if (Edition.PUBLIC) return null"),
        "StatusPills.kt" to listOf("if (!Edition.PUBLIC) {\n                // owner 2026-12-17"),
        "OwnerTpms.kt" to listOf("if (Edition.PUBLIC) return Res.Err(\"ไม่มีในรุ่นนี้\")", "conn.instanceFollowRedirects = false"),
        "MainTabTrips.kt" to listOf("if (!Edition.PUBLIC) addView(line {"),
    )

    @Test fun gatedStarts() {
        GATES.forEach { (f, lines) -> val t = text(f); lines.forEach { assertTrue("$f lost its public gate: $it", it in t) } }
    }

    /** Task 2 gates that only the UI reaches: keep them from being dropped silently. */
    @Test fun uiGatesStay() {
        assertTrue("GestureCam.kt", "Edition.actions()" in text("GestureCam.kt"))
        assertTrue("Bubble.kt", "Edition.shows(OwnerRow.VOICE)" in text("Bubble.kt"))
    }
}
