package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Source-reading checks for the two languages (docs/superpowers/specs/2026-12-30-i18n-public-design.md). */
class LangSourceTest {
    /** Thai lines that stay bare on purpose: owner-only screens, text matched against other apps, stored or logged values. */
    private val allowed = mapOf(
        // owner lines inside public screens (Edition gates): EV tab, voice, capture, backup, parking, junction, TPMS, Telegram
        "MainActivity.kt" to 3, "MainSetupFlows.kt" to 4, "MainTabCar.kt" to 4, "MainTabHome.kt" to 1,
        "MainTabMap.kt" to 8, "MainTabSystem.kt" to 4, "MainDialogs.kt" to 1, "MainStoreDialog.kt" to 1, "MainTabTrips.kt" to 12,
        // owner-only files
        "Backup.kt" to 3, "CarProbe.kt" to 1, "Edition.kt" to 2, "EvStations.kt" to 20, "GestureHud.kt" to 1,
        "MainTabEv.kt" to 18, "OsmParking.kt" to 1, "OwnerTpms.kt" to 10, "ShareActivity.kt" to 1, "Tg.kt" to 8,
        "TpmsPanel.kt" to 23, "TripPlan.kt" to 20, "VoiceAssistant.kt" to 33, "VoiceService.kt" to 2,
        // owner-only: the voice model's tools, the mic tile, the phone-share card (PhoneShare.start returns when public), the trip-resume offer (saved by trip_go only)
        "VoiceTools.kt" to 107, "Bubble.kt" to 1, "PhoneShareActivity.kt" to 3, "TripResume.kt" to 4,
        // owner lines in public files: voice opening and plan, Device Owner / backup steps, TPMS pressures, voice temperature answers, search card
        // (RouteLine also has 1 line matched against Maps text)
        "LowBattAlert.kt" to 3, "ServiceMode.kt" to 2, "StatusPills.kt" to 4, "Telemetry.kt" to 2, "RouteLine.kt" to 6,
        // matched against other apps (slice S3)
        "LauncherTap.kt" to 19, "Parking.kt" to 5, "TurnText.kt" to 7,
        // stored or logged values; Ui.kt = the Thai words of the ERR regex
        "FavKey.kt" to 5, "Ui.kt" to 1, "Freeform.kt" to 8, "HvacControl.kt" to 9,
        // theme names no screen shows
        "HomeTheme.kt" to 3,
        // the report dialog's own table of four languages (ReportText.TH), not tr() pairs
        "Report.kt" to 3, "Lang.kt" to 1,
    )

    /** Public files not converted yet: none left. */
    private val pending = emptySet<String>()

    /** English texts whose meaning differs from how the Thai one is read today; the Thai stays as it is. */
    private val meaning = setOf(
        // neutral sentences with ไม่ได้ in Thai (an error there), not errors
        "Not set", "Off (cable / web setup)", "Saved, not connected", "Wi-Fi: same password, no change", "No per-app data (the system has not measured app sizes yet)",
        // a real failure whose Thai says ไม่ผ่าน, which the regex does not know
        "1: download failed the SHA check",
    )

    private val thai = Regex("[\u0e00-\u0e3e\u0e40-\u0e7f]") // not the baht sign
    private val call = Regex("(?<![\\w.])tr\\(")
    private val files = java.io.File("src/main/java/app/ojapp").listFiles { f -> f.name.endsWith(".kt") }!!.sortedBy { it.name }

    private fun comment(line: String) = line.trimStart().let { it.startsWith("//") || it.startsWith("*") || it.startsWith("/*") }

    /** Index after the closing quote of the literal that opens at [at]; knows that ${...} may hold more literals. */
    private fun end(s: String, at: Int): Int {
        var i = at + 1
        var depth = 0
        while (i < s.length) {
            val c = s[i]
            when {
                depth == 0 && c == '\\' -> i++
                depth == 0 && c == '"' -> return i + 1
                depth == 0 && c == '$' && s.getOrNull(i + 1) == '{' -> { depth = 1; i++ }
                depth > 0 && c == '"' -> { i = end(s, i); continue }
                depth > 0 && c == '{' -> depth++
                depth > 0 && c == '}' -> depth--
            }
            i++
        }
        return s.length
    }

    private fun literals(line: String): List<String> {
        val out = mutableListOf<String>()
        var i = 0
        while (i < line.length) {
            when {
                line.startsWith("//", i) -> break
                line.startsWith("'\"'", i) -> i += 3
                line[i] == '"' -> { val e = end(line, i); out += line.substring(i, e); i = e }
                else -> i++
            }
        }
        return out
    }

    /** The line without its tr(...) pairs, so a pair does not excuse a bare Thai literal beside it. */
    private fun outsidePairs(line: String): String {
        var s = line
        while (true) {
            val m = call.find(s) ?: return s
            val a = skip(s, m.range.last + 1)
            val aEnd = if (s.getOrNull(a) == '"') end(s, a) else a
            val c = skip(s, aEnd)
            val b = if (s.getOrNull(c) == ',') skip(s, c + 1) else c
            s = s.removeRange(m.range.first, if (s.getOrNull(b) == '"') end(s, b) else b)
        }
    }

    @Test fun bareThaiLinesPerFile() {
        val bare = files.filter { it.name !in pending }.associate { f ->
            f.name to f.readLines().withIndex().filter { (_, l) -> !comment(l) && literals(outsidePairs(l)).any { thai.containsMatchIn(it) } }.map { it.index + 1 }
        }
        val wrong = bare.filter { (name, lines) -> lines.size != (allowed[name] ?: 0) }.map { (name, lines) -> "$name: ${lines.size} bare, ${allowed[name] ?: 0} allowed $lines" }
        assertEquals("", wrong.joinToString("\n"))
    }

    /** The text a pair shows, with every template replaced by "1" ("HTTP $code" must still read as an HTTP error). */
    private fun shown(literal: String): String {
        val s = literal.substring(1, literal.length - 1)
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            when {
                s[i] == '\\' && s.getOrNull(i + 1) == 'u' -> { out.append(s.substring(i + 2, i + 6).toInt(16).toChar()); i += 6 }
                s[i] == '\\' -> { out.append(if (s[i + 1] == 'n') '\n' else s[i + 1]); i += 2 }
                s.startsWith("\${", i) -> {
                    var depth = 1
                    i += 2
                    while (i < s.length && depth > 0) {
                        if (s[i] == '"') { i = end(s, i); continue }
                        if (s[i] == '{') depth++ else if (s[i] == '}') depth--
                        i++
                    }
                    out.append('1')
                }
                s[i] == '$' && s.getOrNull(i + 1)?.isLetter() == true -> {
                    i++
                    while (i < s.length && (s[i].isLetterOrDigit() || s[i] == '_')) i++
                    out.append('1')
                }
                else -> out.append(s[i++])
            }
        }
        return out.toString()
    }

    private fun skip(s: String, at: Int): Int { var i = at; while (i < s.length && s[i] == ' ') i++; return i }

    private fun <T> inEnglish(block: () -> T): T {
        val was = java.util.Locale.getDefault()
        try { java.util.Locale.setDefault(java.util.Locale.ENGLISH); return block() } finally { java.util.Locale.setDefault(was) }
    }

    @Test fun pairsAgreeOnResult() {
        val wrong = mutableListOf<String>()
        val seen = mutableSetOf<String>()
        var pairs = 0
        for (f in files) f.readLines().forEachIndexed { n, line ->
            if (comment(line) || "fun tr(" in line) return@forEachIndexed
            for (m in call.findAll(line)) {
                val at = "${f.name}:${n + 1}"
                val a = skip(line, m.range.last + 1)
                val aEnd = if (line.getOrNull(a) == '"') end(line, a) else -1
                val comma = if (aEnd > 0) skip(line, aEnd) else -1
                val b = if (comma > 0 && line.getOrNull(comma) == ',') skip(line, comma + 1) else -1
                val bEnd = if (b > 0 && line.getOrNull(b) == '"') end(line, b) else -1
                if (bEnd < 0 || line.getOrNull(skip(line, bEnd)) != ')') { wrong += "$at: not a one-line tr(\"en\", \"th\")"; continue }
                pairs++
                val en = shown(line.substring(a, aEnd))
                val th = shown(line.substring(b, bEnd))
                if (thai.containsMatchIn(en)) wrong += "$at: Thai in the English text"
                if (inEnglish { Ui.result(en) } == Ui.result(th)) continue
                if (en in meaning) seen += en else wrong += "$at: ${inEnglish { Ui.result(en) }} \"$en\" / ${Ui.result(th)} \"$th\""
            }
        }
        assertTrue("no pairs found", pairs > 0)
        assertEquals("", wrong.joinToString("\n"))
        assertEquals("unused exceptions", meaning, seen)
    }
}
