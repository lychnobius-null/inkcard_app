package app.inkcard.llm

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

data class ChatConfig(
    val url: String,
    val apiKey: String?,
    val model: String,
    /** Enable model thinking / reasoning mode when supported by the endpoint. */
    val enableThinking: Boolean = false,
    /** Reasoning effort level when [enableThinking] is true (e.g. "low", "medium", "high", "max", or custom). */
    val reasoningEffort: String? = null,
    /** null = do not send for OpenAI; Anthropic requires it and uses [ANTHROPIC_DEFAULT_MAX_TOKENS]. */
    val maxTokens: Int? = null,
    val authMode: AuthMode = AuthMode.AUTO,
    /** SSE idle timeout: fail only when no byte arrives for this long. There is no total timeout. */
    val idleTimeoutMs: Long = 60_000,
    val maxOutputChars: Int = 512 * 1024,
) {
    override fun toString() = "ChatConfig(url=$url, model=$model, apiKey=${if (apiKey.isNullOrEmpty()) "none" else "***"})"

    companion object {
        const val ANTHROPIC_DEFAULT_MAX_TOKENS = 8192
        val REASONING_EFFORT_PRESETS = listOf("low", "medium", "high", "max")
    }
}

/** Image attached to a chat request, base64-encoded with its MIME type (e.g. `image/jpeg`). */
data class ChatImage(val mimeType: String, val base64: String)

data class ChatRequest(
    val system: String?,
    val user: String,
    val image: ChatImage? = null,
)

sealed interface ChatEvent {
    data class Delta(val text: String) : ChatEvent

    /** Last event of a successful stream. [truncated] means the output hit the token limit. */
    data class Done(val truncated: Boolean) : ChatEvent
}

data class ChatResult(val text: String, val truncated: Boolean)

/** One protocol adapter; the rest of the app only sees the unified [ChatEvent] stream. */
interface ChatClient {
    val kind: ApiKind
    fun stream(request: ChatRequest): Flow<ChatEvent>
}

suspend fun ChatClient.complete(request: ChatRequest, onDelta: (String) -> Unit = {}): ChatResult {
    val sb = StringBuilder()
    var truncated = false
    stream(request).collect {
        when (it) {
            is ChatEvent.Delta -> { sb.append(it.text); onDelta(it.text) }
            is ChatEvent.Done -> truncated = it.truncated
        }
    }
    return ChatResult(sb.toString(), truncated)
}

object ChatClients {
    /** [http] should carry [CleartextGuardInterceptor] as a network interceptor (see [LlmHttp.client]). */
    fun create(http: OkHttpClient, config: ChatConfig, retry: RetryPolicy = RetryPolicy()): ChatClient =
        when (Endpoints.detect(config.url)) {
            ApiKind.OPENAI_CHAT -> OpenAiChatClient(http, config, retry)
            ApiKind.ANTHROPIC_MESSAGES -> AnthropicChatClient(http, config, retry)
            else -> throw LlmException.UnsupportedEndpoint(
                config.url, listOf(ApiKind.OPENAI_CHAT, ApiKind.ANTHROPIC_MESSAGES),
            )
        }
}

/** What one SSE event or a whole JSON reply contributed. */
internal data class Chunk(val text: String? = null, val truncated: Boolean = false, val end: Boolean = false)

internal abstract class BaseChatClient(
    http: OkHttpClient,
    protected val config: ChatConfig,
    private val retry: RetryPolicy,
) : ChatClient {

    private val http = http.newBuilder()
        .readTimeout(config.idleTimeoutMs, TimeUnit.MILLISECONDS)
        .callTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    protected abstract fun body(request: ChatRequest, compat: Boolean): JsonObject
    protected abstract fun Request.Builder.auth(key: String): Request.Builder
    protected open fun Request.Builder.common(): Request.Builder = this
    protected abstract fun parseEvent(event: SseEvent): Chunk
    protected abstract fun parseFull(json: JsonObject): Chunk

    /** A 400 that asks for the compatibility variant of the body (see [body]). */
    protected open fun needsCompat(e: LlmException.Api): Boolean = false

    override fun stream(request: ChatRequest): Flow<ChatEvent> = flow {
        var emitted = false
        var compat = false
        val out = Emitter(this, config.maxOutputChars) { emitted = true }
        retrying(retry, canRetry = { !emitted }) {
            try {
                attempt(request, compat, out)
            } catch (e: LlmException.Api) {
                if (emitted || compat || !needsCompat(e)) throw e
                compat = true
                attempt(request, true, out)
            }
        }
    }.flowOn(Dispatchers.IO)

    private suspend fun attempt(request: ChatRequest, compat: Boolean, out: Emitter) {
        val key = config.apiKey?.takeIf { it.isNotBlank() }
        val builder = Request.Builder()
            .url(Endpoints.parse(config.url) ?: throw LlmException.UnsupportedEndpoint(config.url, listOf(kind)))
            .header("Accept", "text/event-stream, application/json")
            .post(body(request, compat).toString().jsonBody())
            .common()
        if (key != null) builder.auth(key)
        http.execute(builder.build()) { resp -> read(resp, key, out) }
    }

    private suspend fun read(resp: Response, key: String?, out: Emitter) {
        resp.throwIfError(key)
        var truncated = false
        if (resp.body.isEventStream()) {
            resp.body.source().readSse { ev ->
                if (ev.data == "[DONE]") return@readSse false
                val c = parseEvent(ev)
                c.text?.let { out.text(it) }
                truncated = truncated || c.truncated
                !c.end
            }
        } else {
            // Some self-hosted servers ignore "stream": true and answer with one JSON object.
            val raw = resp.body.readLimited(config.maxOutputChars * 4L + 65_536).decodeToString()
            val json = runCatching { LlmJson.parseToJsonElement(raw) as JsonObject }
                .getOrElse { throw LlmException.BadResponse(raw.take(200)) }
            json.obj("error")?.let { throw ErrorParser.parse(resp.code, raw, resp.headers, key) }
            val c = parseFull(json)
            c.text?.let { out.text(it) }
            truncated = c.truncated
        }
        out.done(truncated)
    }

    private class Emitter(
        val collector: FlowCollector<ChatEvent>,
        val limit: Int,
        val onFirst: () -> Unit,
    ) {
        private var chars = 0

        suspend fun text(s: String) {
            if (s.isEmpty()) return
            chars += s.length
            if (chars > limit) throw LlmException.TooLarge(limit.toLong())
            onFirst()
            collector.emit(ChatEvent.Delta(s))
        }

        suspend fun done(truncated: Boolean) = collector.emit(ChatEvent.Done(truncated))
    }
}
