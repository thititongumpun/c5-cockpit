package app.ojapp

import org.junit.Assert.*
import org.junit.Test

class MapsGpsLogTest {
    private val prefix = "         1797564630.242 10170  3332  3512 I "
    private fun parse(line: String) = MapsGpsLog.parse(line) { 10170 }
    private fun rhythm(message: String) = parse(prefix + "MorpheTunnelRhythm: " + message)
    private fun keeper(message: String) = parse(prefix + "MorpheLocationKeeper: " + message)

    @Test fun gapAndRecoveryKeepSourceTimeAndDurationWithoutRawMessage() {
        assertEquals(mapOf("at" to 1797564630242L, "pid" to 3332, "what" to "gap", "seconds" to 4L),
            rhythm("no GPS for 4 s: a position every 1000 ms (Maps: every 1333 ms + computing, 0 ms this time)"))
        assertEquals(mapOf("at" to 1797564630242L, "pid" to 3332, "what" to "resumed", "seconds" to 164L),
            rhythm("location input again after 164 s: 165 timer positions, computing median 0 ms max 2 ms"))
    }

    @Test fun keeperOnAndroid11IsOnlyAStatus() {
        assertEquals("keeperUnsupported", keeper("not on Android 10 (API 30): Maps' own location in the background")?.get("what"))
        assertEquals("keeperStart", keeper("no Maps screen visible (paused): keeping location in the background")?.get("what"))
        assertEquals("keeperStop", keeper("background service stopped (visible)")?.get("what"))
        assertEquals("keeperError", parse(prefix.replace(" I ", " W ") + "MorpheLocationKeeper: start failed")?.get("what"))
        assertEquals("rhythmOff", rhythm("switch -> off")?.get("what"))
    }

    @Test fun onlySystemCrashEventsForMicrogWithoutStackOrMessage() {
        val crash = "1797564832.510  1000   482   532 I am_crash: [2348,0,app.revanced.android.gms,-1261846972,java.lang.StackOverflowError,stack size 8192KB,Job.kt,118]"
        assertEquals(mapOf("at" to 1797564832510L, "pid" to 2348, "what" to "microgStackOverflow"), parse(crash))
        assertEquals("microgCrash", parse(crash.replace("StackOverflowError", "RuntimeException"))?.get("what"))
        assertNull(parse(crash.replace("1000", "10170")))
        assertNull(parse(crash.replace(".gms,", ".gms.other,")))
    }

    @Test fun rejectsOtherTagsWrongFormatsAndUnrelatedOutput() {
        assertNull(parse("--------- beginning of main"))
        assertNull(parse(prefix + "Other: MorpheTunnelRhythm: no GPS for 4 s: test"))
        assertNull(parse(prefix.replace("10170", "10168") + "MorpheTunnelRhythm: no GPS for 4 s: test"))
        assertNull(keeper("no GPS for 4 s: test"))
        assertNull(rhythm("no GPS for x s: test"))
        assertNull(keeper("unknown message with user data"))
    }
}
