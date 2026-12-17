package app.inkcard.llm

import java.io.IOException
import java.net.SocketTimeoutException
import java.time.Duration
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Headers

sealed class LlmException(message: String, cause: Throwable? = null) : Exception(message, cause) {

    /** Error reported by the server: an HTTP status, or an `error` event/object inside a 200 stream. */
    class Api(
        val status: Int,
        val type: String?,
        val serverMessage: String,
        val retryAfterMs: Long? = null,
    ) : LlmException("HTTP $status${type?.let { " $it" } ?: ""}: $serverMessage") {
        val retryable: Boolean
            get() = status == 429 || status >= 500 ||
                type in setOf("overloaded_error", "rate_limit_error", "api_error")
    }

    class Network(cause: IOException) : LlmException(cause.message ?: cause.javaClass.simpleName, cause)
    class Timeout(cause: SocketTimeoutException) : LlmException("no data from server in time", cause)
    class CleartextBlocked(val host: String) : LlmException("cleartext HTTP to $host blocked: not a local address")
    class TooLarge(val limitBytes: Long) : LlmException("response larger than $limitBytes bytes")
    class BadResponse(detail: String) : LlmException("unexpected response: $detail")
    class UnsupportedEndpoint(val url: String, val expected: Collection<ApiKind>) :
        LlmException("endpoint must end with ${expected.joinToString(" or ") { it.suffix }}")
}

internal val LlmJson = Json { ignoreUnknownKeys = true; explicitNulls = false }

internal fun IOException.toLlm(): LlmException = when (this) {
    is CleartextBlockedException -> LlmException.CleartextBlocked(host)
    is SocketTimeoutException -> LlmException.Timeout(this)
    else -> LlmException.Network(this)
}

internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

internal object ErrorParser {

    /**
     * Understands OpenAI `{"error":{"message","type","code"}}`, Anthropic `{"type":"error","error":{..}}`,
     * FastAPI `{"detail":".."}`, a bare `{"message":".."}`, and falls back to the start of the raw body.
     */
    fun parse(status: Int, body: String, headers: Headers?, apiKey: String?): LlmException.Api {
        var type: String? = null
        var message: String? = null
        val json = runCatching { LlmJson.parseToJsonElement(body) as? JsonObject }.getOrNull()
        if (json != null) {
            val err = json.obj("error")
            if (err != null) {
                message = err.str("message")
                type = err.str("type") ?: err["code"]?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }
            } else {
                message = json.str("error") ?: json.str("detail") ?: json.str("message")
            }
        }
        val text = (message ?: body.trim().take(300)).ifEmpty { "HTTP $status" }
        return LlmException.Api(status, type, redact(text, apiKey), headers?.let(::retryAfterMs))
    }

    /** `retry-after-ms`, then `retry-after` as seconds or an HTTP date. */
    fun retryAfterMs(headers: Headers, now: ZonedDateTime = ZonedDateTime.now()): Long? {
        headers["retry-after-ms"]?.trim()?.toDoubleOrNull()?.let { return it.toLong().coerceAtLeast(0) }
        val v = headers["retry-after"]?.trim() ?: return null
        v.toDoubleOrNull()?.let { return (it * 1000).toLong().coerceAtLeast(0) }
        return runCatching {
            Duration.between(now, ZonedDateTime.parse(v, DateTimeFormatter.RFC_1123_DATE_TIME)).toMillis()
                .coerceAtLeast(0)
        }.getOrNull()
    }

    fun redact(text: String, apiKey: String?): String =
        if (apiKey != null && apiKey.length >= 8) text.replace(apiKey, "***") else text
}
