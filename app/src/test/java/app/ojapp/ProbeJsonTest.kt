package app.ojapp

import org.junit.Assert.assertEquals
import org.junit.Test

class ProbeJsonTest {
    @Test fun mark() = assertEquals("""{"time":5,"event":"mark","n":3}""", ProbeJson.mark(5, 3))
    @Test fun broadcast_nullExtras() = assertEquals("""{"time":1,"event":"broadcast","action":"a\"b","extras":null,"error":"boom"}""", ProbeJson.broadcast(1, "a\"b", null, "boom"))
    @Test fun broadcast_withExtras() = assertEquals("""{"time":1,"event":"broadcast","action":"x","extras":{"k":1},"error":null}""", ProbeJson.broadcast(1, "x", """{"k":1}"""))
    @Test fun pkg_notInstalled() = assertEquals("""{"time":2,"event":"pkgprobe","pkg":"p","installed":false}""", ProbeJson.pkg(2, "p", false, emptyMap()))
    @Test fun pkg_fields() = assertEquals("""{"time":2,"event":"pkgprobe","pkg":"p","installed":true,"enabled":true,"receivers":[{"name":"R","exported":true,"permission":null}]}""",
        ProbeJson.pkg(2, "p", true, linkedMapOf("enabled" to true, "receivers" to listOf(linkedMapOf("name" to "R", "exported" to true, "permission" to null)))))
    @Test fun row_nested() = assertEquals("""{"time":1,"event":"hb","up":5,"nav":true,"net":"wifi","power":null,"perms":{"logs":true}}""", ProbeJson.row(1, "hb", linkedMapOf("up" to 5L, "nav" to true, "net" to "wifi", "power" to null, "perms" to linkedMapOf("logs" to true))))
    @Test fun row_quotes() = assertEquals("""{"time":2,"event":"capture","msg":"a\"b"}""", ProbeJson.row(2, "capture", mapOf("msg" to "a\"b")))
    @Test fun pkg_quotesNames() = assertEquals("""{"time":2,"event":"pkgprobe","pkg":"a\"b","installed":true,"p":"x\ny"}""", ProbeJson.pkg(2, "a\"b", true, mapOf("p" to "x\ny")))
}
