package app.inkcard.llm

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** Shared MockWebServer plumbing. Loopback counts as LAN, so the cleartext guard lets these through. */
abstract class ServerTest {
    protected lateinit var server: MockWebServer
    protected val http: OkHttpClient = LlmHttp.client()
    protected val fastRetry = RetryPolicy(maxRetries = 2, baseDelayMs = 1, maxDelayMs = 50)

    @BeforeEach fun start() { server = MockWebServer(); server.start() }
    @AfterEach fun stop() { server.close() }

    protected fun url(path: String) = server.url(path).toString()

    protected fun sse(vararg events: String) = MockResponse.Builder()
        .code(200)
        .setHeader("Content-Type", "text/event-stream")
        .body(events.joinToString("") { "$it\n\n" })
        .build()

    protected fun json(code: Int, body: String, vararg headers: Pair<String, String>) = MockResponse.Builder()
        .code(code)
        .setHeader("Content-Type", "application/json")
        .apply { headers.forEach { (k, v) -> setHeader(k, v) } }
        .body(body)
        .build()

    protected fun RecordedRequest.json(): JsonObject = LlmJson.parseToJsonElement(body!!.utf8()) as JsonObject
}

class AnthropicClientTest : ServerTest() {

    private fun client(
        key: String? = "sk-ant-secret-123",
        auth: AuthMode = AuthMode.AUTO,
        maxTokens: Int? = null,
        enableThinking: Boolean = false,
        reasoningEffort: String? = null,
    ) =
        ChatClients.create(
            http,
            ChatConfig(
                url("/v1/messages"),
                key,
                "claude-opus-4-6",
                enableThinking = enableThinking,
                reasoningEffort = reasoningEffort,
                maxTokens = maxTokens,
                authMode = auth,
            ),
            fastRetry,
        )

    private val happy = arrayOf(
        "event: message_start\ndata: {\"type\":\"message_start\",\"message\":{\"id\":\"m\"}}",
        "event: content_block_start\ndata: {\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"text\",\"text\":\"\"}}",
        "event: ping\ndata: {\"type\":\"ping\"}",
        "event: content_block_delta\ndata: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"<html>\"}}",
        "event: content_block_delta\ndata: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"thinking_delta\",\"thinking\":\"hmm\"}}",
        "event: content_block_delta\ndata: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"</html>\"}}",
        "event: content_block_stop\ndata: {\"type\":\"content_block_stop\",\"index\":0}",
        "event: message_delta\ndata: {\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"end_turn\"}}",
        "event: message_stop\ndata: {\"type\":\"message_stop\"}",
    )

    @Test
    fun `streams text deltas and sends anthropic request`() = runBlocking {
        server.enqueue(sse(*happy))
        val result = client().complete(ChatRequest("sys", "hello"))
        assertEquals(ChatResult("<html></html>", truncated = false), result)

        val req = server.takeRequest()
        assertEquals("sk-ant-secret-123", req.headers["x-api-key"])
        assertEquals("2023-06-01", req.headers["anthropic-version"])
        assertNull(req.headers["Authorization"])
        val body = req.json()
        assertEquals("claude-opus-4-6", body["model"]!!.jsonPrimitive.content)
        assertEquals(8192, body["max_tokens"]!!.jsonPrimitive.content.toInt())
        assertEquals("sys", body["system"]!!.jsonPrimitive.content)
        assertFalse(body.containsKey("temperature"))
        assertFalse(body.containsKey("thinking"))
        assertEquals("true", body["stream"]!!.jsonPrimitive.content)
    }

    @Test
    fun `thinking sends enabled budget and raises max_tokens`() = runBlocking {
        server.enqueue(sse(*happy))
        server.enqueue(sse(*happy))
        client(maxTokens = 2048, enableThinking = true, reasoningEffort = "high").complete(ChatRequest(null, "x"))
        client(enableThinking = true, reasoningEffort = "6000").complete(ChatRequest(null, "x"))

        val presetBody = server.takeRequest().json()
        assertEquals("enabled", presetBody["thinking"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals(8192, presetBody["thinking"]!!.jsonObject["budget_tokens"]!!.jsonPrimitive.content.toInt())
        assertTrue(presetBody["max_tokens"]!!.jsonPrimitive.content.toInt() > 8192)

        val customBody = server.takeRequest().json()
        assertEquals(6000, customBody["thinking"]!!.jsonObject["budget_tokens"]!!.jsonPrimitive.content.toInt())
    }

    @Test
    fun `image attachment sends base64 image block before text`() = runBlocking {
        server.enqueue(sse(*happy))
        val img = ChatImage("image/jpeg", "YWJj")
        client().complete(ChatRequest(null, "layout this", image = img))
        val userMsg = server.takeRequest().json()["messages"]!!.jsonArray[0].jsonObject
        val content = userMsg["content"]!!.jsonArray
        assertEquals(2, content.size)
        assertEquals("image", content[0].jsonObject["type"]!!.jsonPrimitive.content)
        val source = content[0].jsonObject["source"]!!.jsonObject
        assertEquals("base64", source["type"]!!.jsonPrimitive.content)
        assertEquals("image/jpeg", source["media_type"]!!.jsonPrimitive.content)
        assertEquals("YWJj", source["data"]!!.jsonPrimitive.content)
        assertEquals("text", content[1].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("layout this", content[1].jsonObject["text"]!!.jsonPrimitive.content)
    }

    @Test
    fun `bearer mode and empty key`() = runBlocking {
        server.enqueue(sse(*happy))
        server.enqueue(sse(*happy))
        client(auth = AuthMode.BEARER).complete(ChatRequest(null, "x"))
        client(key = "").complete(ChatRequest(null, "x"))
        val bearer = server.takeRequest()
        assertEquals("Bearer sk-ant-secret-123", bearer.headers["Authorization"])
        assertNull(bearer.headers["x-api-key"])
        val anonymous = server.takeRequest()
        assertNull(anonymous.headers["x-api-key"])
        assertNull(anonymous.headers["Authorization"])
        assertEquals("2023-06-01", anonymous.headers["anthropic-version"])
        assertFalse(anonymous.json().containsKey("system"))
    }

    @Test
    fun `max_tokens stop is reported as truncated`() = runBlocking {
        server.enqueue(
            sse(
                "data: {\"type\":\"content_block_delta\",\"delta\":{\"type\":\"text_delta\",\"text\":\"<div>\"}}",
                "data: {\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"max_tokens\"}}",
                "data: {\"type\":\"message_stop\"}",
            ),
        )
        assertTrue(client(maxTokens = 100).complete(ChatRequest(null, "x")).truncated)
        assertEquals(100, server.takeRequest().json()["max_tokens"]!!.jsonPrimitive.content.toInt())
    }

    @Test
    fun `error event in stream is raised`() = runBlocking {
        server.enqueue(
            sse(
                "data: {\"type\":\"content_block_delta\",\"delta\":{\"type\":\"text_delta\",\"text\":\"a\"}}",
                "event: error\ndata: {\"type\":\"error\",\"error\":{\"type\":\"overloaded_error\",\"message\":\"Overloaded\"}}",
            ),
        )
        val e = assertThrows<LlmException.Api> { runBlocking { client().stream(ChatRequest(null, "x")).toList() } }
        assertEquals("overloaded_error", e.type)
        assertEquals(1, server.requestCount) // text was already emitted, so no retry
    }

    @Test
    fun `529 is retried then succeeds`() = runBlocking {
        server.enqueue(json(529, """{"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}"""))
        server.enqueue(json(500, """{"type":"error","error":{"type":"api_error","message":"boom"}}""", "retry-after" to "0"))
        server.enqueue(sse(*happy))
        assertEquals("<html></html>", client().complete(ChatRequest(null, "x")).text)
        assertEquals(3, server.requestCount)
    }

    @Test
    fun `4xx is not retried and key is redacted`() {
        server.enqueue(
            json(401, """{"type":"error","error":{"type":"authentication_error","message":"invalid x-api-key sk-ant-secret-123"}}"""),
        )
        val e = assertThrows<LlmException.Api> { runBlocking { client().complete(ChatRequest(null, "x")) } }
        assertEquals(401, e.status)
        assertEquals("authentication_error", e.type)
        assertEquals("invalid x-api-key ***", e.serverMessage)
        assertFalse(e.retryable)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `non streaming json reply is accepted`() = runBlocking {
        server.enqueue(
            json(200, """{"content":[{"type":"thinking","thinking":"x"},{"type":"text","text":"hi"}],"stop_reason":"end_turn"}"""),
        )
        assertEquals(ChatResult("hi", false), client().complete(ChatRequest(null, "x")))
    }
}
