package app.inkcard.llm

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import okhttp3.Request

private fun parseObject(data: String): JsonObject =
    runCatching { LlmJson.parseToJsonElement(data) as JsonObject }
        .getOrElse { throw LlmException.BadResponse(data.take(200)) }

/** OpenAI Chat Completions, including Azure, Ollama, llama.cpp, vLLM and similar compatible servers. */
internal class OpenAiChatClient(http: OkHttpClient, config: ChatConfig, retry: RetryPolicy) :
    BaseChatClient(http, config, retry) {

    override val kind = ApiKind.OPENAI_CHAT

    /** [compat]: newer OpenAI models reject `max_tokens` and want `max_completion_tokens`. */
    override fun body(request: ChatRequest, compat: Boolean) = buildJsonObject {
        put("model", config.model)
        putJsonArray("messages") {
            request.system?.let { s -> addJsonObject { put("role", "system"); put("content", s) } }
            addJsonObject {
                put("role", "user")
                val img = request.image
                if (img == null) {
                    put("content", request.user)
                } else {
                    putJsonArray("content") {
                        addJsonObject {
                            put("type", "text")
                            put("text", request.user)
                        }
                        addJsonObject {
                            put("type", "image_url")
                            putJsonObject("image_url") {
                                put("url", "data:${img.mimeType};base64,${img.base64}")
                            }
                        }
                    }
                }
            }
        }
        put("stream", true)
        if (config.enableThinking) {
            val effort = config.reasoningEffort?.trim()?.takeIf { it.isNotEmpty() } ?: "medium"
            put("reasoning_effort", effort)
        }
        config.maxTokens?.let { put(if (compat) "max_completion_tokens" else "max_tokens", it) }
    }

    override fun needsCompat(e: LlmException.Api) =
        e.status == 400 && config.maxTokens != null && "max_completion_tokens" in e.serverMessage

    override fun Request.Builder.auth(key: String) = header("Authorization", "Bearer $key")

    override fun parseEvent(event: SseEvent): Chunk {
        val json = parseObject(event.data)
        json.obj("error")?.let { throw streamError(it) }
        val choice = (json["choices"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return Chunk()
        return Chunk(
            text = choice.obj("delta")?.str("content"),
            truncated = choice.str("finish_reason") == "length",
        )
    }

    override fun parseFull(json: JsonObject): Chunk {
        val choice = (json["choices"] as? JsonArray)?.firstOrNull() as? JsonObject
            ?: throw LlmException.BadResponse("no choices")
        return Chunk(
            text = choice.obj("message")?.str("content"),
            truncated = choice.str("finish_reason") == "length",
            end = true,
        )
    }

    private fun streamError(err: JsonObject) = LlmException.Api(
        200, err.str("type") ?: err.str("code"), ErrorParser.redact(err.str("message") ?: err.toString(), config.apiKey),
    )
}

/** Anthropic Messages and compatible proxies. Only text deltas are used; thinking blocks are ignored in output. */
internal class AnthropicChatClient(http: OkHttpClient, config: ChatConfig, retry: RetryPolicy) :
    BaseChatClient(http, config, retry) {

    override val kind = ApiKind.ANTHROPIC_MESSAGES

    override fun body(request: ChatRequest, compat: Boolean) = buildJsonObject {
        val budget = if (config.enableThinking) anthropicThinkingBudget(config.reasoningEffort) else null
        val baseMaxTokens = config.maxTokens ?: ChatConfig.ANTHROPIC_DEFAULT_MAX_TOKENS
        val effectiveMaxTokens = if (budget != null) maxOf(baseMaxTokens, budget + 4096) else baseMaxTokens
        put("model", config.model)
        put("max_tokens", effectiveMaxTokens)
        request.system?.let { put("system", it) }
        putJsonArray("messages") {
            addJsonObject {
                put("role", "user")
                val img = request.image
                if (img == null) {
                    put("content", request.user)
                } else {
                    putJsonArray("content") {
                        addJsonObject {
                            put("type", "image")
                            putJsonObject("source") {
                                put("type", "base64")
                                put("media_type", img.mimeType)
                                put("data", img.base64)
                            }
                        }
                        addJsonObject {
                            put("type", "text")
                            put("text", request.user)
                        }
                    }
                }
            }
        }
        put("stream", true)
        if (budget != null) {
            putJsonObject("thinking") {
                put("type", "enabled")
                put("budget_tokens", budget)
            }
        }
    }

    override fun Request.Builder.common() = header("anthropic-version", VERSION)

    override fun Request.Builder.auth(key: String): Request.Builder {
        return when (config.authMode) {
            AuthMode.AUTO -> header("x-api-key", key)
            AuthMode.BEARER -> header("Authorization", "Bearer $key")
        }
    }

    override fun parseEvent(event: SseEvent): Chunk {
        val json = parseObject(event.data)
        return when (json.str("type") ?: event.event) {
            "content_block_delta" -> {
                val delta = json.obj("delta")
                Chunk(text = if (delta?.str("type") == "text_delta") delta.str("text") else null)
            }
            "message_delta" -> Chunk(truncated = json.obj("delta")?.str("stop_reason") == "max_tokens")
            "message_stop" -> Chunk(end = true)
            "error" -> {
                val err = json.obj("error")
                throw LlmException.Api(
                    200, err?.str("type"),
                    ErrorParser.redact(err?.str("message") ?: json.toString(), config.apiKey),
                )
            }
            else -> Chunk() // message_start, content_block_start/stop, ping, unknown future events
        }
    }

    override fun parseFull(json: JsonObject): Chunk {
        val content = json["content"] as? JsonArray ?: throw LlmException.BadResponse("no content")
        val text = content.filterIsInstance<JsonObject>()
            .filter { it.str("type") == "text" }
            .joinToString("") { it.str("text").orEmpty() }
        return Chunk(text = text, truncated = json.str("stop_reason") == "max_tokens", end = true)
    }

    companion object {
        const val VERSION = "2023-06-01"

        internal fun anthropicThinkingBudget(effort: String?): Int {
            val normalized = effort?.trim()?.lowercase().orEmpty()
            normalized.toIntOrNull()?.let { return it.coerceAtLeast(1024) }
            return when (normalized) {
                "minimal" -> 1024
                "low" -> 2048
                "", "medium" -> 4096
                "high" -> 8192
                "max", "xhigh" -> 16384
                else -> 4096
            }
        }
    }
}
