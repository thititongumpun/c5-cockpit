package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtrasJsonTest {
    @Test fun nestedMapArrayCharSequenceNull() {
        val m = linkedMapOf<String, Any?>(
            "t" to StringBuilder("a\"b"),
            "n" to null,
            "i" to 5,
            "arr" to arrayOf<Any?>("x", null),
            "b" to mapOf("inner" to arrayListOf(1L)),
            "icon" to Object()
        )
        val j = ExtrasJson.extras(m) { if (it.javaClass == Object::class.java) "abc.png" else null }
        assertTrue(j, j.contains(""""t":{"class":"java.lang.StringBuilder","value":"a\"b"}"""))
        assertTrue(j, j.contains(""""n":{"class":null,"value":null}"""))
        assertTrue(j, j.contains(""""i":{"class":"java.lang.Integer","value":5}"""))
        assertTrue(j, j.contains(""""arr":{"class":"[Ljava.lang.Object;","value":[{"class":"java.lang.String","value":"x"},{"class":null,"value":null}]}"""))
        assertTrue(j, j.contains(""""inner":{"class":"java.util.ArrayList","value":[{"class":"java.lang.Long","value":1}]}"""))
        assertTrue(j, j.contains(""""icon":{"class":"java.lang.Object","img":"abc.png"}"""))
        assertEquals('{', j.first()); assertEquals('}', j.last())
    }
}
