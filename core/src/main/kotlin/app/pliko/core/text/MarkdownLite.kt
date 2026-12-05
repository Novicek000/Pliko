package app.pliko.core.text

/** A small Markdown subset for the text viewer's preview. */
object MarkdownLite {
    sealed interface Block {
        data class Heading(val level: Int, val text: String) : Block
        data class Paragraph(val text: String) : Block
        data class Item(val marker: String, val text: String, val indent: Int) : Block
        data class Quote(val text: String) : Block
        data class Code(val text: String) : Block
        data object Rule : Block
    }

    enum class Style { PLAIN, BOLD, ITALIC, CODE, LINK }
    data class Span(val text: String, val style: Style)

    private val ordered = Regex("^(\\d+)[.)]\\s+(.*)$")

    fun parse(md: String): List<Block> {
        val out = mutableListOf<Block>()
        val para = StringBuilder()
        val code = StringBuilder()
        var inCode = false
        fun flush() {
            if (para.isNotBlank()) out += Block.Paragraph(para.toString().trim())
            para.clear()
        }
        for (raw in md.lines()) {
            val trimmed = raw.trim()
            if (trimmed.startsWith("```")) {
                if (inCode) {
                    out += Block.Code(code.toString().trimEnd('\n'))
                    code.clear()
                    inCode = false
                } else {
                    flush()
                    inCode = true
                }
                continue
            }
            if (inCode) { code.append(raw).append('\n'); continue }
            val indent = (raw.length - raw.trimStart().length) / 2
            when {
                trimmed.isEmpty() -> flush()
                trimmed.startsWith("#") && trimmed.trimStart('#').startsWith(" ") -> {
                    flush()
                    out += Block.Heading(trimmed.takeWhile { it == '#' }.length.coerceAtMost(6), trimmed.trimStart('#').trim())
                }
                trimmed.length >= 3 && trimmed.all { it == '-' || it == '*' || it == '_' } && trimmed.toSet().size == 1 -> { flush(); out += Block.Rule }
                trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("+ ") -> {
                    flush()
                    val body = trimmed.substring(2)
                    val marker = when {
                        body.startsWith("[ ] ") -> "☐"
                        body.startsWith("[x] ") || body.startsWith("[X] ") -> "☑"
                        else -> "•"
                    }
                    out += Block.Item(marker, if (marker == "•") body else body.substring(4), indent)
                }
                ordered.matches(trimmed) -> {
                    flush()
                    val m = ordered.find(trimmed)!!
                    out += Block.Item(m.groupValues[1] + ".", m.groupValues[2], indent)
                }
                trimmed.startsWith(">") -> { flush(); out += Block.Quote(trimmed.trimStart('>').trim()) }
                else -> { if (para.isNotEmpty()) para.append(' '); para.append(trimmed) }
            }
        }
        if (inCode) out += Block.Code(code.toString().trimEnd('\n'))
        flush()
        return out
    }

    /** Splits inline markup into styled spans. Links keep their label only. */
    fun inline(text: String): List<Span> {
        val out = mutableListOf<Span>()
        val plain = StringBuilder()
        fun emit(t: String, s: Style) {
            if (plain.isNotEmpty()) { out += Span(plain.toString(), Style.PLAIN); plain.clear() }
            if (t.isNotEmpty()) out += Span(t, s)
        }
        var i = 0
        while (i < text.length) {
            val c = text[i]
            fun closing(token: String, from: Int): Int = text.indexOf(token, from).takeIf { it > from } ?: -1
            when {
                c == '`' -> {
                    val end = closing("`", i + 1)
                    if (end > 0) { emit(text.substring(i + 1, end), Style.CODE); i = end + 1; continue }
                }
                text.startsWith("**", i) || text.startsWith("__", i) -> {
                    val token = text.substring(i, i + 2)
                    val end = closing(token, i + 2)
                    if (end > 0) { emit(text.substring(i + 2, end), Style.BOLD); i = end + 2; continue }
                }
                c == '*' || c == '_' -> {
                    val end = closing(c.toString(), i + 1)
                    val wordStart = i == 0 || !text[i - 1].isLetterOrDigit()
                    if (end > 0 && wordStart && !text[i + 1].isWhitespace()) { emit(text.substring(i + 1, end), Style.ITALIC); i = end + 1; continue }
                }
                c == '[' -> {
                    val close = text.indexOf("](", i)
                    val paren = if (close > 0) text.indexOf(')', close) else -1
                    if (close > i && paren > close) { emit(text.substring(i + 1, close), Style.LINK); i = paren + 1; continue }
                }
            }
            plain.append(c)
            i++
        }
        if (plain.isNotEmpty()) out += Span(plain.toString(), Style.PLAIN)
        return out
    }
}
