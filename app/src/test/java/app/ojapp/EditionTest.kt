package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EditionTest {
    @Test fun storeHasNoTestChannelRow() {
        assertFalse(OwnerRow.values().any { it.name == "STORE_TEST" })
    }

    @Test fun publicHidesEveryOwnerRow() {
        OwnerRow.entries.forEach { assertFalse(it.name, Edition.shows(it, public = true)); assertTrue(it.name, Edition.shows(it, public = false)) }
    }

    @Test fun publicTabsAndActions() {
        assertFalse(MainActivity.Tab.EV in Edition.tabs(true)); assertEquals(7, Edition.tabs(false).size); assertEquals(6, Edition.tabs(true).size)
        val a = Edition.actions(true)
        assertFalse(GestureActions.Action.VOICE in a); assertFalse(GestureActions.Action.EV_TOGGLE in a)
        assertEquals(GestureActions.Action.entries, Edition.actions(false))
    }

    /** Fails when an owner-only row is added or left outside owner(...): every quoted owner label in Main*.kt sits on a line with `owner(OwnerRow.`, and every OwnerRow is used. */
    @Test fun ownerLabelsAreWrapped() {
        val files = java.io.File("src/main/java/app/ojapp").listFiles { f -> f.name.startsWith("Main") && f.name.endsWith(".kt") }!!
        val lines = files.flatMap { f -> f.readLines().map { f.name to it } }
        OwnerRow.entries.forEach { r ->
            assertTrue("${r.name} unused", lines.any { "OwnerRow.${r.name}" in it.second })
            r.label?.let { l -> lines.filter { "\"$l\"" in it.second }.forEach { assertTrue("${it.first}: \"$l\" outside owner()", "owner(OwnerRow." in it.second || "OwnerRow.${r.name}" in it.second) } }
        }
    }
}
