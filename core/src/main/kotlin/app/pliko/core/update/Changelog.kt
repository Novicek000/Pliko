package app.pliko.core.update

/** Minimal parser for docs/changelog/<version>.md (paragraphs, "**Heading**" lines, "- " bullets). */
object Changelog {
    sealed interface Block {
        val text: String
    }
    data class Paragraph(override val text: String) : Block
    data class Heading(override val text: String) : Block
    data class Bullet(override val text: String) : Block

    /** A text span, bold or not ("**x**" in Markdown). */
    data class Span(val text: String, val bold: Boolean)

    fun parse(markdown: String): List<Block> {
        val out = mutableListOf<Block>()
        val paragraph = StringBuilder()
        fun flush() {
            if (paragraph.isNotBlank()) out += Paragraph(paragraph.toString().trim())
            paragraph.clear()
        }
        for (raw in markdown.lines()) {
            val line = raw.trim()
            when {
                line.isEmpty() -> flush()
                line.startsWith("#") -> { flush(); out += Heading(line.trimStart('#').trim()) }
                line.startsWith("**") && line.endsWith("**") && line.length > 4 && line.count { it == '*' } == 4 -> {
                    flush(); out += Heading(line.removeSurrounding("**").trim())
                }
                line.startsWith("- ") || line.startsWith("* ") -> { flush(); out += Bullet(line.substring(2).trim()) }
                raw.startsWith("  ") && out.lastOrNull() is Bullet && paragraph.isEmpty() -> {
                    val last = out.removeAt(out.lastIndex) as Bullet
                    out += Bullet(last.text + " " + line)
                }
                else -> { if (paragraph.isNotEmpty()) paragraph.append(' '); paragraph.append(line) }
            }
        }
        flush()
        return out
    }

    fun spans(text: String): List<Span> {
        val parts = text.split("**")
        return parts.mapIndexedNotNull { i, s -> if (s.isEmpty()) null else Span(s, bold = i % 2 == 1 && i < parts.lastIndex) }
    }

    /**
     * Versions whose notes to show after an update from [lastSeen] to [current], newest first.
     * With no [lastSeen] only the current version is shown.
     */
    fun versionsToShow(available: List<String>, lastSeen: String?, current: String): List<String> =
        available
            .filter { Versions.compare(it, current) <= 0 && (if (lastSeen == null) Versions.compare(it, current) == 0 else Versions.compare(it, lastSeen) > 0) }
            .sortedWith { a, b -> Versions.compare(b, a) }
}
