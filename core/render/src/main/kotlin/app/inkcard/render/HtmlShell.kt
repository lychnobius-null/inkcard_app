package app.inkcard.render

/**
 * Wraps model HTML in the card shell (design §3.5 step 3): fixed W×H body, `lang` for CJK glyph selection, and a
 * viewport of exactly W CSS px so that one CSS px is one card pixel.
 */
object HtmlShell {
    private val DOC_START = Regex("""<!doctype\s+html|<html[\s>]""", RegexOption.IGNORE_CASE)
    private val HTML_OPEN = Regex("""<html(\s[^>]*)?>""", RegexOption.IGNORE_CASE)
    private val HEAD_OPEN = Regex("""<head(\s[^>]*)?>""", RegexOption.IGNORE_CASE)
    private val LANG_ATTR = Regex("""\slang\s*=""", RegexOption.IGNORE_CASE)
    private val DOCTYPE = Regex("""<!doctype[^>]*>""", RegexOption.IGNORE_CASE)

    /**
     * The body height is deliberately not fixed and overflow is not hidden: a clipped body would hide overflow from
     * `WebView.contentHeight`, which the overflow retry (§3.5 step 5) relies on. The bitmap is cropped to W×H anyway.
     */
    fun headFor(width: Int): String =
        """<meta charset="utf-8"><meta name="viewport" content="width=$width">""" +
            """<style>html,body{margin:0;padding:0;width:${width}px!important}html{background:#fff}</style>"""

    fun wrap(html: String, width: Int, height: Int, lang: String): String {
        require(width > 0 && height > 0) { "invalid size ${width}x$height" }
        val safeLang = lang.filter { it.isLetterOrDigit() || it == '-' }.ifEmpty { "en" }
        val head = headFor(width)
        if (!DOC_START.containsMatchIn(html.take(4096))) {
            return "<!DOCTYPE html><html lang=\"$safeLang\"><head>$head</head><body>$html</body></html>"
        }
        var doc = html
        val htmlTag = HTML_OPEN.find(doc)
        doc = if (htmlTag == null) {
            // Only a doctype: put an <html> element right after it.
            val dt = DOCTYPE.find(doc)
            val at = dt?.range?.last?.plus(1) ?: 0
            doc.substring(0, at) + "<html lang=\"$safeLang\">" + doc.substring(at) + "</html>"
        } else if (!LANG_ATTR.containsMatchIn(htmlTag.value)) {
            doc.replaceRange(htmlTag.range, htmlTag.value.dropLast(1) + " lang=\"$safeLang\">")
        } else {
            doc
        }
        val headTag = HEAD_OPEN.find(doc)
        return if (headTag != null) {
            doc.substring(0, headTag.range.last + 1) + head + doc.substring(headTag.range.last + 1)
        } else {
            val open = HTML_OPEN.find(doc)!!
            doc.substring(0, open.range.last + 1) + "<head>$head</head>" + doc.substring(open.range.last + 1)
        }
    }
}

/**
 * Normalized crop (0..1) in the coordinates of the source image after rotating it clockwise by [rotation] degrees
 * and then, if [flipH], mirroring it left to right.
 */
data class CropSpec(
    val rotation: Int = 0,
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f,
    val flipH: Boolean = false,
) {
    init {
        require(rotation % 90 == 0) { "rotation must be a multiple of 90" }
        require(left < right && top < bottom) { "empty crop" }
    }

    val normalizedRotation: Int get() = ((rotation % 360) + 360) % 360

    companion object {
        /** Largest centered rectangle with the target aspect ratio (design §3.4: default centered crop). */
        fun center(srcWidth: Int, srcHeight: Int, targetWidth: Int, targetHeight: Int, rotation: Int = 0): CropSpec {
            val swap = (((rotation % 360) + 360) % 360) % 180 != 0
            val w = (if (swap) srcHeight else srcWidth).toDouble()
            val h = (if (swap) srcWidth else srcHeight).toDouble()
            val target = targetWidth.toDouble() / targetHeight
            return if (w / h > target) {
                val fw = (h * target / w).toFloat()
                CropSpec(rotation, (1 - fw) / 2, 0f, (1 + fw) / 2, 1f)
            } else {
                val fh = (w / target / h).toFloat()
                CropSpec(rotation, 0f, (1 - fh) / 2, 1f, (1 + fh) / 2)
            }
        }
    }
}
