package app.ojapp

import org.junit.Assert.*
import org.junit.Test

class StoreKeyTest {
    @Test fun keyFormat() {
        val body = "A".repeat(20) + "z09_-" + "b".repeat(18)
        assertTrue(StoreKey.valid("c5k_$body"))
        assertFalse("42 chars", StoreKey.valid("c5k_" + body.drop(1)))
        assertFalse("44 chars", StoreKey.valid("c5k_${body}x"))
        assertFalse("bad char", StoreKey.valid("c5k_" + body.dropLast(1) + "+"))
        assertFalse("prefix", StoreKey.valid("c5x_$body"))
        assertFalse("padded", StoreKey.valid(" c5k_$body"))
        assertFalse(StoreKey.valid(""))
        assertFalse(StoreKey.valid(null))
    }

    @Test fun ids() {
        val a = StoreKey.newId()
        assertTrue(Regex("^[0-9a-f]{32}$").matches(a)); assertNotEquals(a, StoreKey.newId())
        assertEquals("https://w.example/k/$a", StoreKey.pairUrl("https://w.example", a))
        assertEquals("https://w.example/pair/$a", StoreKey.pollUrl("https://w.example", a))
    }

    @Test fun codes() {
        val cs = List(200) { StoreKey.newCode() }
        assertTrue(cs.all { Regex("^[0-9]{4}$").matches(it) })
        assertTrue("random, not one value", cs.toSet().size > 100)
    }

    @Test fun poll() {
        val k = "c5k_" + "b".repeat(43)
        assertEquals(StoreKey.Poll(k, true), StoreKey.parsePoll(200, """{"key":"$k","code":"4821"}""", "4821"))
        assertEquals("wrong code", StoreKey.Poll(k, false), StoreKey.parsePoll(200, """{"key":"$k","code":"4822"}""", "4821"))
        assertEquals("no code", StoreKey.Poll(k, false), StoreKey.parsePoll(200, """{"key":"$k"}""", "4821"))
        assertEquals("number code", StoreKey.Poll(k, false), StoreKey.parsePoll(200, """{"key":"$k","code":4821}""", "4821"))
        assertNull(StoreKey.parsePoll(404, null, "4821"))
        assertNull(StoreKey.parsePoll(500, """{"key":"$k","code":"4821"}""", "4821"))
        assertNull(StoreKey.parsePoll(200, """{"key":"nope","code":"4821"}""", "4821"))
        assertNull(StoreKey.parsePoll(200, "not json", "4821"))
    }

    @Test fun qrIsSquareAndStable() {
        val m = StoreKey.qr("https://w.example/k/" + "0".repeat(32))
        assertEquals(m.width, m.height); assertTrue(m.width >= 21)
        assertFalse("quiet zone", m.get(1, 1)); assertTrue("finder corner after the 2-module margin", m.get(2, 2))
        assertEquals(m, StoreKey.qr("https://w.example/k/" + "0".repeat(32)))
    }

    private val src = java.io.File("src/main/java/app/ojapp").listFiles { f -> f.name.endsWith(".kt") }!!

    /** The key lives only in its own prefs file: Backup never names it, and only the store code reads it (nothing logs it). */
    @Test fun keyStaysPrivate() {
        assertFalse("Backup must not carry the store key", "store_key" in java.io.File("src/main/java/app/ojapp/Backup.kt").readText())
        assertEquals(setOf("AppStore.kt"), src.filter { "StoreKey.get(" in it.readText() }.map { it.name }.toSet())
        assertTrue("own private prefs file", "getSharedPreferences(FILE, Context.MODE_PRIVATE)" in java.io.File("src/main/java/app/ojapp/StoreKey.kt").readText())
    }
}
