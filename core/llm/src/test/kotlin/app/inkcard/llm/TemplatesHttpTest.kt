package app.inkcard.llm

import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.runBlocking
import okhttp3.Headers.Companion.headersOf
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class TemplatesTest {

    @Test
    fun `render is single pass and keeps unknown variables`() {
        val out = PromptTemplate.render(
            "Hi {{ name }}, {{input}} {{missing}}",
            mapOf("name" to "{{input}}", "input" to "x"),
        )
        assertEquals("Hi {{input}}, x {{missing}}", out)
        assertEquals(setOf("name", "input", "missing"), PromptTemplate.variablesIn("Hi {{ name }}, {{input}} {{missing}}"))
    }

    @Test
    fun `standard vars format now with weekday and zone`() {
        val now = ZonedDateTime.of(2026, 11, 10, 9, 5, 0, 0, ZoneId.of("Asia/Shanghai"))
        val vars = PromptTemplate.standardVars("in", 528, 792, "black,white", "zh-CN", now)
        assertEquals("2026-11-10 09:05 Tuesday +08:00 [Asia/Shanghai]", vars["now"])
        assertEquals("528", vars["width"])
        assertEquals("792", vars["height"])
    }

    @Test
    fun `fenced html wins and think blocks are stripped`() {
        val reply = "<think>```html\n<p>no</p>```</think>Here:\n```html\n" +
            "<!DOCTYPE html><html><body>hi</body></html>\n```\nDone"
        assertEquals("<!DOCTYPE html><html><body>hi</body></html>", HtmlExtractor.extract(reply))
    }

    @Test
    fun `bare document fragment and prose`() {
        assertEquals("<html><body>x</body></html>", HtmlExtractor.extract("Sure! <html><body>x</body></html> trailing"))
        assertEquals("<div class=\"card\">hi</div>", HtmlExtractor.extract("  <div class=\"card\">hi</div>\n"))
        assertNull(HtmlExtractor.extract("I cannot do that."))
        assertTrue(HtmlExtractor.isFullDocument("<!doctype html><html></html>"))
        assertFalse(HtmlExtractor.isFullDocument("<div></div>"))
    }

    @Test
    fun `size limit`() {
        assertThrows<LlmException.TooLarge> { HtmlExtractor.extract("<div>0123456789</div>", maxBytes = 10) }
    }

    @Test
    fun `closest image size by aspect ratio`() {
        assertEquals("1024x1536", ImageSizes.closest(528, 792))
        assertEquals("768x1024", ImageSizes.closest(300, 400))
        assertEquals(1024 to 768, ImageSizes.parse("1024X768"))
        assertNull(ImageSizes.parse("0x10"))
    }
}

class HttpHelpersTest {

    private val now = ZonedDateTime.of(2026, 11, 10, 1, 0, 0, 0, ZoneId.of("GMT"))

    @Test
    fun `retry-after variants`() {
        assertEquals(1500L, ErrorParser.retryAfterMs(headersOf("retry-after-ms", "1500", "retry-after", "9"), now))
        assertEquals(2000L, ErrorParser.retryAfterMs(headersOf("retry-after", "2"), now))
        val date = DateTimeFormatter.RFC_1123_DATE_TIME.format(now.plusSeconds(30))
        assertEquals(30_000L, ErrorParser.retryAfterMs(headersOf("retry-after", date), now))
        assertNull(ErrorParser.retryAfterMs(headersOf("retry-after", "soon"), now))
        assertNull(ErrorParser.retryAfterMs(headersOf(), now))
    }

    @Test
    fun `backoff is exponential and capped`() {
        val e = LlmException.Api(429, null, "x")
        assertEquals(50L, RetryPolicy(baseDelayMs = 1000, maxDelayMs = 50).delayFor(e, 0))
        assertEquals(4000L, RetryPolicy().delayFor(e, 2))
        assertEquals(100L, RetryPolicy().delayFor(LlmException.Api(429, null, "x", retryAfterMs = 100), 2))
    }

    @Test
    fun `error body shapes`() {
        assertEquals("bad input", ErrorParser.parse(422, """{"detail":"bad input"}""", null, null).serverMessage)
        val coded = ErrorParser.parse(400, """{"error":{"message":"m","code":"model_not_found"}}""", null, null)
        assertEquals("model_not_found", coded.type)
        assertEquals("plain", ErrorParser.parse(400, """{"error":"plain"}""", null, null).serverMessage)
        assertEquals("HTTP 400", ErrorParser.parse(400, "", null, null).serverMessage)
        assertEquals("k=***", ErrorParser.parse(400, "k=abcdefgh1", null, "abcdefgh1").serverMessage)
        assertEquals("k=short", ErrorParser.parse(400, "k=short", null, "short").serverMessage)
    }

    private fun events(raw: String): List<Pair<String?, String>> = runBlocking {
        val out = mutableListOf<Pair<String?, String>>()
        Buffer().writeUtf8(raw).readSse { out += it.event to it.data; true }
        out
    }

    @Test
    fun `sse multiline data comments and missing final blank line`() {
        assertEquals(
            listOf("a" to "x\ny", null to "z"),
            events("event: a\ndata: x\ndata:y\n\n: comment\nid: 1\n\ndata: z"),
        )
    }

    @Test
    fun `sse stops when handler returns false`() = runBlocking {
        var n = 0
        Buffer().writeUtf8("data: 1\n\ndata: 2\n\n").readSse { n++; false }
        assertEquals(1, n)
    }
}
