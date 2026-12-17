package app.inkcard.llm

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.util.Base64

class OpenAiClientTest : ServerTest() {

    private fun client(
        key: String? = "sk-test-abcdefgh",
        maxTokens: Int? = 4096,
        maxChars: Int = 512 * 1024,
        enableThinking: Boolean = false,
        reasoningEffort: String? = null,
    ) =
        ChatClients.create(
            http,
            ChatConfig(
                url("/v1/chat/completions?api-version=1"),
                key,
                "gpt-x",
                enableThinking = enableThinking,
                reasoningEffort = reasoningEffort,
                maxTokens = maxTokens,
                maxOutputChars = maxChars,
            ),
            fastRetry,
        )

    private fun delta(text: String, finish: String? = null) =
        "data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"$text\"},\"finish_reason\":${finish?.let { "\"$it\"" } ?: "null"}}]}"

    @Test
    fun `streams deltas until DONE`() = runBlocking {
        server.enqueue(
            sse(
                "data: {\"choices\":[{\"delta\":{\"role\":\"assistant\"}}]}",
                ": keep-alive comment",
                delta("Hel"), delta("lo", "stop"),
                "data: [DONE]",
            ),
        )
        assertEquals(ChatResult("Hello", false), client().complete(ChatRequest("sys", "hi")))
        val req = server.takeRequest()
        assertEquals("Bearer sk-test-abcdefgh", req.headers["Authorization"])
        val body = req.json()
        val messages = body["messages"]!!.jsonArray
        assertEquals("system", messages[0].jsonObject["role"]!!.jsonPrimitive.content)
        assertEquals("hi", messages[1].jsonObject["content"]!!.jsonPrimitive.content)
        assertEquals(4096, body["max_tokens"]!!.jsonPrimitive.content.toInt())
        assertEquals("api-version=1", req.url.query)
    }

    @Test
    fun `length finish reason is truncated`() = runBlocking {
        server.enqueue(sse(delta("<div>", "length"), "data: [DONE]"))
        assertTrue(client().complete(ChatRequest(null, "x")).truncated)
    }

    @Test
    fun `max_completion_tokens fallback`() = runBlocking {
        server.enqueue(
            json(400, """{"error":{"message":"Unsupported parameter: 'max_tokens'. Use 'max_completion_tokens' instead.","type":"invalid_request_error","code":"unsupported_parameter"}}"""),
        )
        server.enqueue(sse(delta("ok"), "data: [DONE]"))
        assertEquals("ok", client().complete(ChatRequest(null, "x")).text)
        assertTrue(server.takeRequest().json().containsKey("max_tokens"))
        val second = server.takeRequest().json()
        assertFalse(second.containsKey("max_tokens"))
        assertEquals(4096, second["max_completion_tokens"]!!.jsonPrimitive.content.toInt())
    }

    @Test
    fun `no key and no limits omits fields`() = runBlocking {
        server.enqueue(sse(delta("ok"), "data: [DONE]"))
        ChatClients.create(http, ChatConfig(url("/v1/chat/completions"), null, "llama3"), fastRetry)
            .complete(ChatRequest(null, "x"))
        val req = server.takeRequest()
        assertNull(req.headers["Authorization"])
        assertFalse(req.json().containsKey("max_tokens"))
        assertFalse(req.json().containsKey("temperature"))
        assertFalse(req.json().containsKey("reasoning_effort"))
    }

    @Test
    fun `thinking sends preset or custom reasoning_effort`() = runBlocking {
        server.enqueue(sse(delta("ok"), "data: [DONE]"))
        server.enqueue(sse(delta("ok"), "data: [DONE]"))
        client(enableThinking = true, reasoningEffort = "high").complete(ChatRequest(null, "x"))
        client(enableThinking = true, reasoningEffort = "xhigh").complete(ChatRequest(null, "x"))
        assertEquals("high", server.takeRequest().json()["reasoning_effort"]!!.jsonPrimitive.content)
        assertEquals("xhigh", server.takeRequest().json()["reasoning_effort"]!!.jsonPrimitive.content)
    }

    @Test
    fun `image attachment sends multimodal content array`() = runBlocking {
        server.enqueue(sse(delta("ok"), "data: [DONE]"))
        val img = ChatImage("image/jpeg", "YWJj")
        client().complete(ChatRequest(null, "describe this", image = img))
        val userMsg = server.takeRequest().json()["messages"]!!.jsonArray[0].jsonObject
        val content = userMsg["content"]!!.jsonArray
        assertEquals(2, content.size)
        assertEquals("text", content[0].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("describe this", content[0].jsonObject["text"]!!.jsonPrimitive.content)
        assertEquals("image_url", content[1].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals(
            "data:image/jpeg;base64,YWJj",
            content[1].jsonObject["image_url"]!!.jsonObject["url"]!!.jsonPrimitive.content,
        )
    }

    @Test
    fun `429 honours retry-after and gives up after two retries`() {
        repeat(3) { server.enqueue(json(429, """{"error":{"message":"slow down","type":"rate_limit"}}""", "retry-after" to "0")) }
        val e = assertThrows<LlmException.Api> { runBlocking { client().complete(ChatRequest(null, "x")) } }
        assertEquals(429, e.status)
        assertEquals(3, server.requestCount)
        assertEquals(0L, e.retryAfterMs)
    }

    @Test
    fun `oversized output is rejected`() {
        server.enqueue(sse(delta("12345"), delta("67890"), "data: [DONE]"))
        assertThrows<LlmException.TooLarge> { runBlocking { client(maxChars = 8).complete(ChatRequest(null, "x")) } }
    }

    @Test
    fun `plain text error body`() {
        server.enqueue(MockResponse.Builder().code(502).body("Bad Gateway").build())
        server.enqueue(MockResponse.Builder().code(502).body("Bad Gateway").build())
        server.enqueue(MockResponse.Builder().code(502).body("Bad Gateway").build())
        val e = assertThrows<LlmException.Api> { runBlocking { client().complete(ChatRequest(null, "x")) } }
        assertEquals("Bad Gateway", e.serverMessage)
    }

    @Test
    fun `non streaming fallback`() = runBlocking {
        server.enqueue(json(200, """{"choices":[{"message":{"role":"assistant","content":"full"},"finish_reason":"stop"}]}"""))
        assertEquals(ChatResult("full", false), client().complete(ChatRequest(null, "x")))
    }

    @Test
    fun `wrong suffix is rejected`() {
        assertThrows<LlmException.UnsupportedEndpoint> {
            ChatClients.create(http, ChatConfig(url("/v1"), null, "m"))
        }
    }
}

class ImageGenClientTest : ServerTest() {

    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3)

    private fun client(model: String = "dall-e-3", max: Long = 1 shl 20) =
        ImageGenClient(http, ImageConfig(url("/v1/images/generations"), "sk-img-12345678", model, "1024x1536", maxImageBytes = max), fastRetry)

    @Test
    fun `b64 response is decoded`() = runBlocking {
        server.enqueue(json(200, """{"data":[{"b64_json":"${Base64.getEncoder().encodeToString(png)}"}]}"""))
        assertTrue(png.contentEquals(client().generate("a cat")))
        val body = server.takeRequest().json()
        assertEquals("b64_json", body["response_format"]!!.jsonPrimitive.content)
        assertEquals("1024x1536", body["size"]!!.jsonPrimitive.content)
    }

    @Test
    fun `gpt-image omits response_format and url fallback downloads`() = runBlocking {
        server.enqueue(json(200, """{"data":[{"url":"${url("/img.png")}"}]}"""))
        server.enqueue(MockResponse.Builder().code(200).body(okio.Buffer().write(png)).build())
        assertTrue(png.contentEquals(client(model = "gpt-image-1").generate("a cat")))
        assertFalse(server.takeRequest().json().containsKey("response_format"))
        assertNull(server.takeRequest().headers["Authorization"]) // key is not sent to the image host
    }

    @Test
    fun `non image payload is rejected`() {
        server.enqueue(json(200, """{"data":[{"b64_json":"${Base64.getEncoder().encodeToString("hello".toByteArray())}"}]}"""))
        assertThrows<LlmException.BadResponse> { runBlocking { client().generate("x") } }
    }

    @Test
    fun `too large image is rejected`() {
        val big = Base64.getEncoder().encodeToString(ByteArray(4096))
        server.enqueue(json(200, """{"data":[{"b64_json":"$big"}]}"""))
        assertThrows<LlmException.TooLarge> { runBlocking { client(max = 1024).generate("x") } }
    }

    @Test
    fun `connection test uses sibling models endpoint`() = runBlocking {
        server.enqueue(json(200, """{"data":[]}"""))
        server.enqueue(json(404, """{"error":{"message":"not found"}}"""))
        server.enqueue(json(401, """{"error":{"message":"bad key"}}"""))
        val tester = ConnectionTester(http)
        val cfg = ImageConfig(url("/v1/images/generations"), "k", "m", "1024x1024")
        assertEquals(ConnectionResult.ImageKeyOk, tester.testImages(cfg))
        assertEquals("/v1/models", server.takeRequest().url.encodedPath)
        assertEquals(ConnectionResult.ImageReachable, tester.testImages(cfg))
        val e = assertThrows<LlmException.Api> { runBlocking { tester.testImages(cfg) } }
        assertEquals(401, e.status)
    }
}
