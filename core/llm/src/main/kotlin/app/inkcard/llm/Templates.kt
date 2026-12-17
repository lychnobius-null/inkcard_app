package app.inkcard.llm

import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * `{{name}}` templates (design §3.8). Substitution is a single pass: values are inserted literally and never
 * re-expanded, so `{{…}}` inside user input stays as typed. Unknown variables are left unchanged.
 */
object PromptTemplate {
    private val VAR = Regex("""\{\{\s*([A-Za-z_][A-Za-z0-9_]*)\s*\}\}""")

    fun render(template: String, vars: Map<String, String>): String =
        VAR.replace(template) { m -> vars[m.groupValues[1]] ?: m.value }

    fun variablesIn(template: String): Set<String> = VAR.findAll(template).map { it.groupValues[1] }.toSet()

    private val NOW = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm EEEE xxx '['VV']'", Locale.US)

    fun standardVars(
        input: String,
        width: Int,
        height: Int,
        palette: String,
        lang: String,
        now: ZonedDateTime = ZonedDateTime.now(),
    ): Map<String, String> = mapOf(
        "input" to input,
        "width" to width.toString(),
        "height" to height.toString(),
        "palette" to palette,
        "lang" to lang,
        "now" to NOW.format(now),
    )
}

/** Pulls the HTML document out of a model reply (design §3.6, §8: limit 512 KB). */
object HtmlExtractor {
    const val DEFAULT_MAX_BYTES = 512 * 1024

    private val THINK = Regex("""<think>.*?</think>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val FENCE = Regex("""```[ \t]*([A-Za-z0-9_-]*)[ \t]*\r?\n(.*?)```""", RegexOption.DOT_MATCHES_ALL)
    private val DOC_START = Regex("""<!doctype\s+html|<html[\s>]""", RegexOption.IGNORE_CASE)
    private val DOC_END = Regex("""</html\s*>""", RegexOption.IGNORE_CASE)
    private val TAG = Regex("""<[A-Za-z][A-Za-z0-9-]*[\s>/]""")

    /**
     * Returns a full document or a fragment (the renderer wraps fragments in its shell), or null when the
     * reply has no markup. Throws [LlmException.TooLarge] above [maxBytes].
     */
    fun extract(reply: String, maxBytes: Int = DEFAULT_MAX_BYTES): String? {
        val text = THINK.replace(reply, "")
        val candidate = fenced(text) ?: text
        val start = DOC_START.find(candidate)?.range?.first
        val html = if (start != null) {
            val end = DOC_END.findAll(candidate).lastOrNull()?.range?.last?.plus(1) ?: candidate.length
            candidate.substring(start, maxOf(start, end))
        } else {
            candidate.trim().takeIf { TAG.containsMatchIn(it) }
        } ?: return null
        if (html.toByteArray(Charsets.UTF_8).size > maxBytes) throw LlmException.TooLarge(maxBytes.toLong())
        return html.trim()
    }

    fun isFullDocument(html: String): Boolean = DOC_START.containsMatchIn(html.take(1024))

    /** First fenced block labelled html, else the first unlabelled block that contains markup. */
    private fun fenced(text: String): String? {
        val blocks = FENCE.findAll(text).map { it.groupValues[1].lowercase() to it.groupValues[2] }.toList()
        return blocks.firstOrNull { it.first == "html" }?.second
            ?: blocks.firstOrNull { it.first.isEmpty() && TAG.containsMatchIn(it.second) }?.second
    }
}
