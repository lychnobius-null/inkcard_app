package app.inkcard.llm

import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource

class EndpointsTest {

    @ParameterizedTest
    @CsvSource(
        "https://api.openai.com/v1/chat/completions, OPENAI_CHAT",
        "https://x.openai.azure.com/openai/deployments/d/chat/completions?api-version=2024-10-21, OPENAI_CHAT",
        "http://192.168.1.5:11434/v1/chat/completions/, OPENAI_CHAT",
        "https://api.anthropic.com/v1/messages, ANTHROPIC_MESSAGES",
        "https://proxy.example/anthropic/v1/messages?beta=true, ANTHROPIC_MESSAGES",
        "https://api.openai.com/v1/images/generations, OPENAI_IMAGES",
    )
    fun `detects protocol from path suffix`(url: String, kind: ApiKind) {
        assertEquals(kind, Endpoints.detect(url))
    }

    @ParameterizedTest
    @ValueSource(strings = ["https://host/v1", "ftp://host/v1/messages", "not a url", "https://host/v1/messagesx"])
    fun `unknown or invalid urls are not detected`(url: String) {
        assertNull(Endpoints.detect(url))
    }

    @Test
    fun `suggestions append suffixes to a base url`() {
        assertEquals(
            listOf("https://host/v1/chat/completions", "https://host/v1/messages"),
            Endpoints.suggestions("https://host/v1/", listOf(ApiKind.OPENAI_CHAT, ApiKind.ANTHROPIC_MESSAGES)),
        )
        assertTrue(Endpoints.suggestions("https://host/v1/messages", ApiKind.entries).isEmpty())
        assertTrue(Endpoints.suggestions("nope", ApiKind.entries).isEmpty())
    }

    @Test
    fun `models url keeps the query`() {
        assertEquals(
            "https://host/v1/models?k=1",
            Endpoints.modelsUrlFor("https://host/v1/images/generations?k=1").toString(),
        )
        assertNull(Endpoints.modelsUrlFor("https://host/v1/chat/completions"))
    }
}

class LanGuardTest : ServerTest() {

    @ParameterizedTest
    @CsvSource(
        "127.0.0.1, true",
        "10.1.2.3, true",
        "172.16.0.1, true",
        "172.31.255.255, true",
        "172.32.0.1, false",
        "192.168.1.1, true",
        "169.254.10.10, true",
        "100.64.0.1, true",
        "100.127.255.255, true",
        "100.128.0.1, false",
        "8.8.8.8, false",
        "::1, true",
        "fe80::1, true",
        "fd12:3456::1, true",
        "2001:4860::8888, false",
        "::ffff:192.168.1.1, true",
    )
    fun `lan ranges`(ip: String, lan: Boolean) {
        assertEquals(lan, LanAddress.isLan(InetAddress.getByName(ip)))
    }

    @Test
    fun `cleartext to loopback is allowed`() = runBlocking {
        server.enqueue(json(200, "{}"))
        val code = http.execute(Request.Builder().url(url("/x")).build()) { it.code }
        assertEquals(200, code)
    }

    @Test
    fun `cleartext through a proxy is blocked before any byte is sent`() {
        val proxied = http.newBuilder()
            .proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress(server.hostName, server.port)))
            .build()
        val e = assertThrows<LlmException.CleartextBlocked> {
            runBlocking { proxied.execute(Request.Builder().url("http://example.com/v1/models").build()) { it.code } }
        }
        assertEquals("example.com", e.host)
        assertEquals(0, server.requestCount)
    }
}
