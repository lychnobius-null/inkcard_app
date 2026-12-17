package app.inkcard.llm

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Protocol chosen from the path suffix of the endpoint URL (design §3.11). */
enum class ApiKind(val suffix: String) {
    OPENAI_CHAT("/chat/completions"),
    ANTHROPIC_MESSAGES("/messages"),
    OPENAI_IMAGES("/images/generations"),
    ;

    val isChat: Boolean get() = this != OPENAI_IMAGES
}

/** How the API key is sent. [AUTO] follows the protocol; [BEARER] forces `Authorization: Bearer`. */
enum class AuthMode { AUTO, BEARER }

object Endpoints {

    /** Only http(s) URLs with a host are accepted. Query and a trailing `/` are ignored. */
    fun parse(url: String): HttpUrl? = url.trim().toHttpUrlOrNull()?.takeIf { it.host.isNotEmpty() }

    fun detect(url: String): ApiKind? {
        val path = parse(url)?.encodedPath?.trimEnd('/') ?: return null
        // Check the longest suffix first: "/chat/completions" must not be taken for something shorter.
        return ApiKind.entries.sortedByDescending { it.suffix.length }.firstOrNull { path.endsWith(it.suffix) }
    }

    /**
     * Completions offered under the URL field when the user typed a base URL such as `https://host/v1`.
     * Empty when the URL is invalid or already recognized.
     */
    fun suggestions(url: String, kinds: Collection<ApiKind>): List<String> {
        val parsed = parse(url) ?: return emptyList()
        if (detect(url) != null) return emptyList()
        val base = parsed.newBuilder().query(null).fragment(null).build().toString().trimEnd('/')
        return kinds.map { base + it.suffix }
    }

    /** Sibling `…/models` of an images endpoint, used to check the key without paying for a generation. */
    fun modelsUrlFor(imagesUrl: String): HttpUrl? {
        val parsed = parse(imagesUrl) ?: return null
        val path = parsed.encodedPath.trimEnd('/')
        if (!path.endsWith(ApiKind.OPENAI_IMAGES.suffix)) return null
        val newPath = path.removeSuffix(ApiKind.OPENAI_IMAGES.suffix) + "/models"
        return parsed.newBuilder().encodedPath(newPath).build()
    }
}
