package app.inkcard.llm

import java.io.IOException
import kotlin.math.min
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource

/** 429/5xx are retried with exponential backoff; `retry-after` wins when present (design §3.11). */
data class RetryPolicy(
    val maxRetries: Int = 2,
    val baseDelayMs: Long = 1_000,
    val maxDelayMs: Long = 60_000,
) {
    fun delayFor(error: LlmException.Api, attempt: Int): Long =
        min(error.retryAfterMs ?: (baseDelayMs shl attempt), maxDelayMs)

    companion object {
        val NONE = RetryPolicy(maxRetries = 0)
    }
}

internal suspend fun <T> retrying(
    policy: RetryPolicy,
    canRetry: () -> Boolean = { true },
    block: suspend () -> T,
): T {
    var attempt = 0
    while (true) {
        try {
            return block()
        } catch (e: LlmException.Api) {
            if (!e.retryable || attempt >= policy.maxRetries || !canRetry()) throw e
            delay(policy.delayFor(e, attempt))
            attempt++
        }
    }
}

/**
 * Executes [request] on the calling thread (use Dispatchers.IO) and passes the open response to [block].
 * Coroutine cancellation cancels the OkHttp call, which unblocks any pending socket read.
 * IOExceptions become [LlmException]s.
 */
internal suspend fun <T> OkHttpClient.execute(request: Request, block: suspend (Response) -> T): T {
    val call = newCall(request)
    return coroutineScope {
        val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                call.cancel()
            }
        }
        try {
            call.execute().use { block(it) }
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            throw e.toLlm()
        } finally {
            watcher.cancel()
        }
    }
}

internal fun Response.throwIfError(apiKey: String?) {
    if (isSuccessful) return
    val text = runCatching { body.readLimitedUtf8(64 * 1024) }.getOrDefault("")
    throw ErrorParser.parse(code, text, headers, apiKey)
}

internal fun ResponseBody.readLimited(limit: Long): ByteArray {
    val src = source()
    val out = Buffer()
    while (true) {
        val n = src.read(out, 8192)
        if (n == -1L) break
        if (out.size > limit) throw LlmException.TooLarge(limit)
    }
    return out.readByteArray()
}

/** Error bodies are truncated rather than rejected. */
internal fun ResponseBody.readLimitedUtf8(limit: Long): String {
    val src = source()
    src.request(limit)
    return src.buffer.let { if (it.size > limit) it.snapshot(limit.toInt()).utf8() else it.readUtf8() }
}

internal val JSON_MEDIA = "application/json".toMediaType()
internal fun String.jsonBody(): RequestBody = toRequestBody(JSON_MEDIA)

internal fun ResponseBody.isEventStream(): Boolean = contentType()?.let {
    it.type == "text" && it.subtype == "event-stream"
} ?: false

internal class SseEvent(val event: String?, val data: String)

/**
 * Minimal `text/event-stream` reader. Comments and `id`/`retry` fields are ignored.
 * [onEvent] returns false to stop reading.
 */
internal suspend fun BufferedSource.readSse(onEvent: suspend (SseEvent) -> Boolean) {
    var event: String? = null
    val data = StringBuilder()
    var hasData = false
    suspend fun dispatch(): Boolean {
        if (!hasData && event == null) return true
        val keepGoing = onEvent(SseEvent(event, data.toString()))
        event = null
        data.setLength(0)
        hasData = false
        return keepGoing
    }
    while (true) {
        val line = readUtf8Line() ?: break
        if (line.isEmpty()) {
            if (!dispatch()) return
            continue
        }
        if (line.startsWith(':')) continue
        val colon = line.indexOf(':')
        val field = if (colon < 0) line else line.substring(0, colon)
        var value = if (colon < 0) "" else line.substring(colon + 1)
        if (value.startsWith(' ')) value = value.substring(1)
        when (field) {
            "event" -> event = value
            "data" -> {
                if (hasData) data.append('\n')
                data.append(value)
                hasData = true
            }
        }
    }
    dispatch()
}
