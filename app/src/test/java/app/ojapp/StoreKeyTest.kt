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

    private val src = java.io.File("src/main/java/app/ojapp").listFiles { f -> f.name.endsWith(".kt") }!!

    /** The key lives only in its own prefs file: Backup never names it, and only the store code reads it (nothing logs it). */
    @Test fun keyStaysPrivate() {
        assertFalse("Backup must not carry the store key", "store_key" in java.io.File("src/main/java/app/ojapp/Backup.kt").readText())
        assertEquals(setOf("AppStore.kt"), src.filter { "StoreKey.get(" in it.readText() }.map { it.name }.toSet())
        assertTrue("own private prefs file", "getSharedPreferences(FILE, Context.MODE_PRIVATE)" in java.io.File("src/main/java/app/ojapp/StoreKey.kt").readText())
    }
}
