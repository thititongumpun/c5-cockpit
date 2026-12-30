package app.ojapp

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportTest {
    @Test fun crashKeepsCodeLinesAndDropsMessages() {
        val t = Report.crashText(IllegalStateException("home 13.7563,100.5018", RuntimeException("wifi MyHouse")))
        assertTrue(t.startsWith("java.lang.IllegalStateException\n  ")); assertTrue("caused by java.lang.RuntimeException" in t); assertTrue("ReportTest" in t)
        assertFalse("13.7563" in t); assertFalse("MyHouse" in t)
        assertTrue(Report.crashText(generateSequence(0) { it + 1 }.take(50).fold(RuntimeException()) { e, _ -> RuntimeException(e) }).length <= 4000)
    }
    @Test fun bodyIsJsonWithTheTextCut() {
        val o = JSONObject(Report.body(Report.Topic.VOICE, " \"quiet\"\n" + "x".repeat(600), mapOf("app" to mapOf("ver" to "1"), "crash" to null)))
        assertEquals("voice", o.getString("topic")); assertEquals(Report.MAX_TEXT, o.getString("text").length); assertTrue(o.getString("text").startsWith("\"quiet\"\n"))
        assertEquals("1", o.getJSONObject("data").getJSONObject("app").getString("ver"))
    }
    @Test fun onlyAProperAnswerCountsAsSent() {
        assertEquals("AB23-CD45", Report.parseId(201, """{"id":"AB23-CD45"}"""))
        assertNull(Report.parseId(429, """{"id":"AB23-CD45"}""")); assertNull(Report.parseId(201, "<html>")); assertNull(Report.parseId(201, """{"id":"../x"}"""))
    }
    @Test fun everyLanguageNamesEveryTopic() {
        listOf("th", "vi", "ms", "en").map(ReportText::of).also { assertEquals(4, it.toSet().size) }.forEach { assertEquals(Report.Topic.entries.size, it.topics.size) }
        assertEquals(ReportText.EN, ReportText.of("fr"))
    }
    /** The topics the server takes (worker/src/report.js) are the ones the app sends. The public tree has no worker/. */
    @Test fun topicsMatchTheServer() {
        val js = java.io.File("../worker/src/report.js").takeIf { it.exists() }?.readText() ?: return
        assertEquals(Report.Topic.entries.map { it.id }, Regex("\"([a-z]+)\"").findAll(js.substringAfter("REPORT_TOPICS = [").substringBefore("]")).map { it.groupValues[1] }.toList())
    }
    @Test fun previewShowsEveryValue() {
        assertEquals("app\n    ver: 1\nscreens: 0: 1x2 · 2: 3x4\ncrash: -", JsonText.of(linkedMapOf("app" to mapOf("ver" to 1), "screens" to listOf("0: 1x2", "2: 3x4"), "crash" to null)))
    }
}
