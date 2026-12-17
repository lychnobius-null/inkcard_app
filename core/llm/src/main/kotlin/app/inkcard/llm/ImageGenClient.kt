package app.inkcard.llm

import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

object LlmHttp {
    /** Shared client for all LLM traffic: cleartext only to local addresses, no redirects to plain HTTP. */
    fun client(base: OkHttpClient = OkHttpClient()): OkHttpClient = base.newBuilder()
        .addNetworkInterceptor(CleartextGuardInterceptor())
        .connectTimeout(15, TimeUnit.SECONDS)
        .build()
}

data class ImageConfig(
    val url: String,
    val apiKey: String?,
    val model: String,
    /** Provider size string, e.g. `1024x1536`. */
    val size: String,
    val readTimeoutMs: Long = 120_000,
    val maxImageBytes: Long = 20L * 1024 * 1024,
) {
    override fun toString() = "ImageConfig(url=$url, model=$model, size=$size, apiKey=${if (apiKey.isNullOrEmpty()) "none" else "***"})"
}

object ImageSizes {
    val COMMON = listOf("1024x1024", "1024x1536", "1536x1024", "768x1024", "1024x768")

    /** The candidate whose aspect ratio is closest to the card's (compared in log space). */
    fun closest(cardWidth: Int, cardHeight: Int, candidates: List<String> = COMMON): String? {
        val target = Math.log(cardWidth.toDouble() / cardHeight)
        return candidates.mapNotNull { s -> parse(s)?.let { s to it } }
            .minByOrNull { (_, wh) -> Math.abs(Math.log(wh.first.toDouble() / wh.second) - target) }?.first
    }

    fun parse(size: String): Pair<Int, Int>? {
        val parts = size.lowercase().split('x')
        if (parts.size != 2) return null
        val w = parts[0].trim().toIntOrNull() ?: return null
        val h = parts[1].trim().toIntOrNull() ?: return null
        return if (w > 0 && h > 0) w to h else null
    }
}

/** OpenAI Images `…/images/generations`. Returns encoded image bytes (PNG/JPEG/WebP). */
class ImageGenClient(http: OkHttpClient, private val config: ImageConfig, private val retry: RetryPolicy = RetryPolicy()) {

    private val http = http.newBuilder().readTimeout(config.readTimeoutMs, TimeUnit.MILLISECONDS).build()

    init {
        if (Endpoints.detect(config.url) != ApiKind.OPENAI_IMAGES) {
            throw LlmException.UnsupportedEndpoint(config.url, listOf(ApiKind.OPENAI_IMAGES))
        }
    }

    private val key = config.apiKey?.takeIf { it.isNotBlank() }

    suspend fun generate(prompt: String): ByteArray = withContext(Dispatchers.IO) {
        val body = buildJsonObject {
            put("model", config.model)
            put("prompt", prompt)
            put("n", 1)
            put("size", config.size)
            // gpt-image-* always return base64 and reject this field.
            if (!config.model.startsWith("gpt-image")) put("response_format", "b64_json")
        }
        val request = Request.Builder().url(Endpoints.parse(config.url)!!).post(body.toString().jsonBody())
            .apply { key?.let { header("Authorization", "Bearer $it") } }
            .build()
        val json = retrying(retry) {
            http.execute(request) { resp ->
                resp.throwIfError(key)
                val raw = resp.body.readLimited(config.maxImageBytes * 4 / 3 + 65_536).decodeToString()
                runCatching { LlmJson.parseToJsonElement(raw) as JsonObject }
                    .getOrElse { throw LlmException.BadResponse(raw.take(200)) }
            }
        }
        val item = (json["data"] as? JsonArray)?.firstOrNull() as? JsonObject
            ?: throw LlmException.BadResponse("no data")
        val bytes = item.str("b64_json")?.let { decodeBase64(it) }
            ?: item.str("url")?.let { download(it) }
            ?: throw LlmException.BadResponse("neither b64_json nor url")
        if (!looksLikeImage(bytes)) throw LlmException.BadResponse("not a PNG/JPEG/WebP image")
        bytes
    }

    private fun decodeBase64(s: String): ByteArray {
        if (s.length / 4 * 3 > config.maxImageBytes) throw LlmException.TooLarge(config.maxImageBytes)
        return runCatching { Base64.getMimeDecoder().decode(s) }
            .getOrElse { throw LlmException.BadResponse("invalid base64") }
    }

    private suspend fun download(url: String): ByteArray {
        val u = url.toHttpUrlOrNull() ?: throw LlmException.BadResponse("invalid image url")
        return http.execute(Request.Builder().url(u).build()) { resp ->
            resp.throwIfError(key)
            resp.body.readLimited(config.maxImageBytes)
        }
    }

    companion object {
        fun looksLikeImage(b: ByteArray): Boolean {
            fun at(i: Int, vararg v: Int) = b.size >= i + v.size && v.indices.all { b[i + it].toInt() and 0xFF == v[it] }
            return at(0, 0x89, 0x50, 0x4E, 0x47) || at(0, 0xFF, 0xD8, 0xFF) ||
                (at(0, 0x52, 0x49, 0x46, 0x46) && at(8, 0x57, 0x45, 0x42, 0x50))
        }
    }
}
