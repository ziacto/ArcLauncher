package dev.arc.launcher.data.zim

/** Turns ZIM article HTML into readable plain text (for Read aloud, AI summaries and agent tools). */
object ZimText {
    private val dropBlocks = Regex(
        "<(script|style|noscript|template|svg|math|head|nav|footer)\\b[^>]*>.*?</\\1\\s*>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val comments = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
    /** Wikipedia furniture that reads badly aloud: reference markers, edit links, hidden bits. */
    private val dropInline = Regex(
        "<(sup)\\b[^>]*class=\"[^\"]*reference[^\"]*\"[^>]*>.*?</sup>|<span\\b[^>]*class=\"[^\"]*mw-editsection[^\"]*\"[^>]*>.*?</span>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val breaks = Regex("<(br|/p|/div|/h[1-6]|/li|/tr|/table|/section|/blockquote|/dd|/dt|p|h[1-6]|li|tr)\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val cells = Regex("</t[dh]\\s*>", RegexOption.IGNORE_CASE)
    private val tags = Regex("<[^>]+>")
    private val numeric = Regex("&#(x?)([0-9a-fA-F]+);")
    private val named = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ", "ndash" to "–",
        "mdash" to "—", "hellip" to "…", "laquo" to "«", "raquo" to "»", "copy" to "©", "deg" to "°", "middot" to "·",
        "rsquo" to "’", "lsquo" to "‘", "rdquo" to "”", "ldquo" to "“", "times" to "×", "minus" to "−",
    )
    private val namedRe = Regex("&([a-zA-Z]+);")
    private val title = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

    fun decodeEntities(s: String): String = numeric.replace(namedRe.replace(s) { m -> named[m.groupValues[1]] ?: m.value }) { m ->
        val cp = m.groupValues[2].toIntOrNull(if (m.groupValues[1].isEmpty()) 10 else 16)
        if (cp == null || cp !in 1..0x10FFFF) "" else String(Character.toChars(cp))
    }

    /** The document's <title>, if any. */
    fun titleOf(html: String): String? = title.find(html)?.groupValues?.get(1)?.let { decodeEntities(it).trim() }?.ifEmpty { null }

    /** Visible text of [html]: scripts, styles, navigation and reference markers removed; paragraphs kept. */
    fun htmlToText(html: String): String {
        var s = comments.replace(html, " ")
        s = dropBlocks.replace(s, " ")
        s = dropInline.replace(s, "")
        s = breaks.replace(s, "\n")
        s = cells.replace(s, " \t ")
        s = tags.replace(s, "")
        s = decodeEntities(s)
        return s.lines()
            .map { it.replace(Regex("[ \\t\\u00A0]+"), " ").trim() }
            .fold(StringBuilder()) { sb, line ->
                if (line.isEmpty()) { if (sb.isNotEmpty() && !sb.endsWith("\n\n")) sb.append('\n') } else sb.append(line).append('\n')
                sb
            }.toString().trim()
    }

    /** At most [max] characters, cut at a sentence or word end when possible. */
    fun clip(text: String, max: Int): String {
        if (text.length <= max) return text
        val cut = text.substring(0, max)
        val sentence = maxOf(cut.lastIndexOf(". "), cut.lastIndexOf(".\n"))
        val end = if (sentence > max / 2) sentence + 1 else cut.lastIndexOf(' ').takeIf { it > max / 2 } ?: max
        return cut.substring(0, end).trimEnd() + "…"
    }
}
