package app.inkcard.llm

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

sealed interface ConnectionResult {
    /** The chat endpoint answered; [sample] is the start of the reply. */
    data class ChatOk(val kind: ApiKind, val sample: String) : ConnectionResult

    /** `GET …/models` accepted the key. */
    data object ImageKeyOk : ConnectionResult

    /** The server is reachable but has no `…/models`; the key is checked on the first generation. */
    data object ImageReachable : ConnectionResult
}

/** "Test connection" in settings (design §3.11). Failures are thrown as [LlmException]. */
class ConnectionTester(private val http: OkHttpClient) {

    suspend fun testChat(config: ChatConfig): ConnectionResult {
        val client = ChatClients.create(
            http,
            config.copy(maxTokens = 16, enableThinking = false, reasoningEffort = null),
            RetryPolicy.NONE,
        )
        val result = client.complete(ChatRequest(system = null, user = "Reply with: ok"))
        return ConnectionResult.ChatOk(client.kind, result.text.take(80))
    }

    suspend fun testImages(config: ImageConfig): ConnectionResult = withContext(Dispatchers.IO) {
        val url = Endpoints.modelsUrlFor(config.url)
            ?: throw LlmException.UnsupportedEndpoint(config.url, listOf(ApiKind.OPENAI_IMAGES))
        val key = config.apiKey?.takeIf { it.isNotBlank() }
        val request = Request.Builder().url(url).get()
            .apply { key?.let { header("Authorization", "Bearer $it") } }
            .build()
        http.execute(request) { resp ->
            when {
                resp.isSuccessful -> ConnectionResult.ImageKeyOk
                resp.code == 404 || resp.code == 405 -> ConnectionResult.ImageReachable
                else -> { resp.throwIfError(key); error("unreachable") }
            }
        }
    }
}
